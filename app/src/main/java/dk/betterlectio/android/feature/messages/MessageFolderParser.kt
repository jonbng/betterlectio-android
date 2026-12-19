package dk.betterlectio.android.feature.messages

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.Collator
import java.util.Locale

/**
 * Lectio's message folder tree as read from a `beskeder2.aspx` list page.
 *
 * @property folders every folder the student can open: the fixed ones first, in the app's own
 * order (see [MessageFolder.defaults]), then the hold and group folders in Lectio's order.
 * @property selectedFolderId the folder Lectio says it is showing (`ListGridSelectionTree$folders`),
 * or null when the page doesn't say.
 * @property fromLectio false when nothing could be read and [folders] is just the defaults.
 */
data class MessageFolderTree(
    val folders: List<MessageFolder>,
    val selectedFolderId: String?,
    val fromLectio: Boolean,
) {
    /** Folders for the picker: fixed first, then Hold, Indbyggede grupper, Egne grupper, each A–Å. */
    fun sections(locale: Locale = DANISH): List<MessageFolderSection> = MessageFolderSections.of(folders, locale)

    companion object {
        val DEFAULT = MessageFolderTree(MessageFolder.defaults, selectedFolderId = null, fromLectio = false)
        private val DANISH: Locale = Locale.forLanguageTag("da-DK")
    }
}

/** One block of the folder picker. [group] FIXED has no header. */
data class MessageFolderSection(
    val group: MessageFolderGroup,
    val folders: List<MessageFolder>,
)

object MessageFolderSections {
    private val ORDER = listOf(
        MessageFolderGroup.HOLD,
        MessageFolderGroup.BUILT_IN_GROUPS,
        MessageFolderGroup.OWN_GROUPS,
        MessageFolderGroup.OTHER,
    )

    /**
     * Fixed folders keep the order they come in (the app's chip order); every other group is
     * sorted alphabetically with a Danish collator, so "Åbent …" lands after "Z…".
     */
    fun of(folders: List<MessageFolder>, locale: Locale = Locale.forLanguageTag("da-DK")): List<MessageFolderSection> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        val fixed = folders.filter { it.isFixed }
        val sections = mutableListOf<MessageFolderSection>()
        if (fixed.isNotEmpty()) sections += MessageFolderSection(MessageFolderGroup.FIXED, fixed)
        for (group in ORDER) {
            val inGroup = folders.filter { it.group == group }
            if (inGroup.isEmpty()) continue
            sections += MessageFolderSection(group, inGroup.sortedWith { a, b -> collator.compare(a.displayName, b.displayName) })
        }
        return sections
    }
}

/**
 * Reads the folder tree on Lectio's messages page.
 *
 * Lectio renders the tree three ways, tried in this order:
 * 1. The current tree view: `div[lec-role=treeviewnodecontainer][lec-node-id=…]`, with child
 *    folders nested in a `ltv-sublist` under the "Hold" (-20), "Indbyggede grupper" (-30) and
 *    "Egne grupper" (-35) nodes.
 * 2. Older ASP.NET tree markup: anchors calling
 *    `__doPostBack('…ListGridSelectionTree…', '<id>')`, where the argument may be a value path
 *    (`s-20\26636627515`) that names the parent.
 * 3. The mobile `<select>` on `ListGridSelectionTree`, where header options start a group.
 *
 * When none of these finds a folder, the result is [MessageFolderTree.DEFAULT]. Pure: no
 * network, safe on any HTML.
 */
object MessageFolderParser {
    const val HOLD_NODE_ID = "-20"
    const val BUILT_IN_GROUPS_NODE_ID = "-30"
    const val OWN_GROUPS_NODE_ID = "-35"

    private const val TREE_ROOT_ID = "s_m_Content_Content_ListGridSelectionTree"
    private const val SELECTED_FIELD_ID = "s_m_Content_Content_ListGridSelectionTree_folders"
    private val HEADER_IDS = setOf(HOLD_NODE_ID, BUILT_IN_GROUPS_NODE_ID, OWN_GROUPS_NODE_ID)
    private val FOLDER_ID = Regex("""-?\d+""")
    private val UNREAD_SUFFIX = Regex("""^(.*\S)\s*\((\d{1,4})\)$""")
    /** `__doPostBack('target','argument')`, also with `\'` quotes (setTimeout) and `\\` in the argument. */
    private val POSTBACK = Regex("""__doPostBack\(\s*\\?['"]([^'"\\]*)\\?['"]\s*,\s*\\?['"]((?:[^'"\\]|\\.)*?)\\?['"]\s*\)""")

    /** A tree node before grouping. [parentId] is null for a top-level node. */
    private data class Node(val id: String, val name: String, val parentId: String?)

    fun parse(html: String): MessageFolderTree {
        if (html.isBlank()) return MessageFolderTree.DEFAULT
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return MessageFolderTree.DEFAULT
        val selected = selectedFolderId(doc)
        val nodes = treeViewNodes(doc).ifEmpty { postbackNodes(doc) }.ifEmpty { selectNodes(doc) }
        val folders = assemble(nodes) ?: return MessageFolderTree.DEFAULT.copy(selectedFolderId = selected)
        return MessageFolderTree(folders, selected, fromLectio = true)
    }

    /** The folder Lectio is showing: the hidden tree field, else the node marked `selectedFolder`. */
    fun selectedFolderId(html: String): String? =
        runCatching { selectedFolderId(Jsoup.parse(html)) }.getOrNull()

    private fun selectedFolderId(doc: Document): String? {
        doc.getElementById(SELECTED_FIELD_ID)?.attr("value")?.trim()?.takeIf { FOLDER_ID.matches(it) }?.let { return it }
        val marked = doc.selectFirst("a.TreeNode.selectedFolder") ?: return null
        return marked.parents().firstOrNull { it.hasAttr("lec-node-id") }
            ?.attr("lec-node-id")?.trim()?.takeIf { FOLDER_ID.matches(it) }
    }

    // region 1. tree view

    private fun treeViewNodes(doc: Document): List<Node> {
        val root: Element = doc.getElementById(TREE_ROOT_ID) ?: doc
        val containers = root.select("div[lec-role=treeviewnodecontainer][lec-node-id]")
        if (containers.isEmpty()) return emptyList()
        val nodes = mutableListOf<Node>()
        for (container in containers) {
            val id = container.attr("lec-node-id").trim()
            if (!FOLDER_ID.matches(id)) continue
            val row = container.children().firstOrNull { it.hasClass("TreeNode-container") } ?: continue
            val title = row.selectFirst(".TreeNode-title") ?: row.selectFirst("a.TreeNode") ?: continue
            val name = cleanName(title.text())
            if (name.isEmpty()) continue
            val parent = container.parents()
                .firstOrNull { it.attr("lec-role") == "treeviewnodecontainer" && it.hasAttr("lec-node-id") }
                ?.attr("lec-node-id")?.trim()
            nodes += Node(id, name, parent)
        }
        return nodes
    }

    // endregion

    // region 2. postback anchors

    private fun postbackNodes(doc: Document): List<Node> {
        val anchors = doc.select("a[onclick*=ListGridSelectionTree], a[href*=ListGridSelectionTree]")
        if (anchors.isEmpty()) return emptyList()
        val nodes = mutableListOf<Node>()
        for (a in anchors) {
            val source = a.attr("onclick").ifBlank { a.attr("href") }
            val match = POSTBACK.find(source) ?: continue
            if (!match.groupValues[1].contains("ListGridSelectionTree")) continue
            var arg = match.groupValues[2].replace("\\\\", "\\").trim()
            // ASP.NET TreeView: "s<valuepath>" selects, "t<valuepath>" only expands/collapses.
            if (arg.startsWith("t") && arg.length > 1 && (arg[1] == '-' || arg[1].isDigit())) continue
            if (arg.startsWith("s") && arg.length > 1 && (arg[1] == '-' || arg[1].isDigit())) arg = arg.substring(1)
            val path = arg.split('\\').map { it.trim() }.filter { it.isNotEmpty() }
            val id = path.lastOrNull() ?: continue
            if (!FOLDER_ID.matches(id)) continue
            val name = cleanName(a.text())
            if (name.isEmpty()) continue
            val parent = if (path.size > 1) path[path.size - 2] else aspNetParentId(a)
            nodes += Node(id, name, parent)
        }
        return nodes
    }

    /** ASP.NET TreeView puts children in `<div id="…Nodes">` right after the parent's row. */
    private fun aspNetParentId(anchor: Element): String? {
        val childBlock = anchor.parents().firstOrNull { it.tagName() == "div" && it.id().endsWith("Nodes") }
            ?: return null
        val parentRow = childBlock.previousElementSibling() ?: return null
        val parentAnchor = parentRow.select("a[onclick*=ListGridSelectionTree], a[href*=ListGridSelectionTree]")
            .lastOrNull() ?: return null
        val source = parentAnchor.attr("onclick").ifBlank { parentAnchor.attr("href") }
        val arg = POSTBACK.find(source)?.groupValues?.get(2)?.replace("\\\\", "\\")?.trim() ?: return null
        return arg.removePrefix("s").removePrefix("t").split('\\').lastOrNull()?.trim()?.takeIf { FOLDER_ID.matches(it) }
    }

    // endregion

    // region 3. mobile select

    private fun selectNodes(doc: Document): List<Node> {
        val select = doc.selectFirst("select[id*=ListGridSelectionTree], select[name*=ListGridSelectionTree]")
            ?: return emptyList()
        val nodes = mutableListOf<Node>()
        var currentHeader: String? = null
        for (option in select.select("option")) {
            val id = option.attr("value").trim()
            if (!FOLDER_ID.matches(id)) continue
            val name = cleanName(option.text())
            if (name.isEmpty()) continue
            val optgroup = option.parent()?.takeIf { it.tagName() == "optgroup" }
            val parent = when {
                optgroup != null -> {
                    val label = cleanName(optgroup.attr("label"))
                    val groupId = "optgroup:$label"
                    if (nodes.none { it.id == groupId }) nodes += Node(groupId, label, null)
                    groupId
                }
                id in HEADER_IDS || headerGroup(name) != null -> {
                    currentHeader = id
                    null
                }
                id.startsWith("-") -> {
                    currentHeader = null
                    null
                }
                else -> currentHeader
            }
            nodes += Node(id, name, parent)
        }
        return nodes
    }

    // endregion

    /**
     * Groups nodes under their top-level ancestor. Returns null when no openable folder was found.
     * A node is a header when something sits under it, or it is one of Lectio's known header ids
     * (an empty "Egne grupper" shows no header and no folder).
     */
    private fun assemble(nodes: List<Node>): List<MessageFolder>? {
        if (nodes.isEmpty()) return null
        val byId = LinkedHashMap<String, Node>()
        nodes.forEach { byId.putIfAbsent(it.id, it) }

        fun rootOf(node: Node): Node? {
            var current = node
            val seen = mutableSetOf(node.id)
            var root: Node? = null
            while (true) {
                val parentId = current.parentId ?: return root
                val parent = byId[parentId] ?: return root ?: Node(parentId, "", null)
                if (!seen.add(parent.id)) return root
                root = parent
                current = parent
            }
        }

        val headerIds = byId.values.mapNotNull { node -> rootOf(node)?.id }.toMutableSet()
        byId.values.filter { it.parentId == null && it.id in HEADER_IDS }.forEach { headerIds += it.id }
        // Nested sub-headers (a node with children under a header) are not openable leaves either.
        val parentIds = byId.values.mapNotNull { it.parentId }.toSet()

        val fixedFromLectio = LinkedHashMap<String, MessageFolder>()
        val schoolFolders = mutableListOf<MessageFolder>()
        for (node in byId.values) {
            if (node.id in headerIds || node.id in parentIds) continue
            if (node.id.startsWith("optgroup:")) continue
            val (name, unread) = splitUnread(node.name)
            val root = rootOf(node)
            if (root == null) {
                fixedFromLectio[node.id] = MessageFolder(node.id, name, MessageFolderGroup.FIXED, unread)
            } else {
                val group = groupOf(root)
                schoolFolders += MessageFolder(node.id, name, group, unread)
            }
        }
        if (fixedFromLectio.isEmpty() && schoolFolders.isEmpty()) return null

        // The app's own names and order for the folders it knows; Lectio's for anything new.
        val fixed = MessageFolder.defaults.map { known ->
            val fromLectio = fixedFromLectio[known.id]
            if (fromLectio != null) known.copy(unreadCount = fromLectio.unreadCount) else known
        } + fixedFromLectio.values.filter { f -> MessageFolder.defaults.none { it.id == f.id } }
        return fixed + schoolFolders
    }

    private fun groupOf(root: Node): MessageFolderGroup = when (root.id) {
        HOLD_NODE_ID -> MessageFolderGroup.HOLD
        BUILT_IN_GROUPS_NODE_ID -> MessageFolderGroup.BUILT_IN_GROUPS
        OWN_GROUPS_NODE_ID -> MessageFolderGroup.OWN_GROUPS
        else -> headerGroup(root.name) ?: MessageFolderGroup.OTHER
    }

    private fun headerGroup(name: String): MessageFolderGroup? = when (splitUnread(name).first.lowercase(Locale.ROOT)) {
        "hold" -> MessageFolderGroup.HOLD
        "indbyggede grupper" -> MessageFolderGroup.BUILT_IN_GROUPS
        "egne grupper" -> MessageFolderGroup.OWN_GROUPS
        else -> null
    }

    private fun cleanName(raw: String): String =
        raw.replace(' ', ' ').replace(Regex("""\s+"""), " ").trim()

    /** "2v Ma (3)" → ("2v Ma", 3). */
    internal fun splitUnread(name: String): Pair<String, Int> {
        val m = UNREAD_SUFFIX.matchEntire(name) ?: return name to 0
        return m.groupValues[1] to (m.groupValues[2].toIntOrNull() ?: 0)
    }
}

/** Stores the last parsed tree per student, so the picker has the hold folders right after a restart. */
internal object MessageFolderTreeCodec {
    @Serializable
    private data class Stored(
        val id: String,
        val name: String,
        val group: String? = null,
        val unread: Int = 0,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Stored.serializer())

    fun encode(folders: List<MessageFolder>): String =
        json.encodeToString(serializer, folders.map { Stored(it.id, it.displayName, it.group?.name, it.unreadCount) })

    /** Null for anything unreadable or a list without the school folders (nothing worth using). */
    fun decode(raw: String?): List<MessageFolder>? {
        if (raw.isNullOrBlank()) return null
        val stored = runCatching { json.decodeFromString(serializer, raw) }.getOrNull() ?: return null
        val folders = stored.mapNotNull { s ->
            if (s.id.isBlank() || s.name.isBlank()) return@mapNotNull null
            val group = s.group?.let { g -> MessageFolderGroup.entries.firstOrNull { it.name == g } ?: MessageFolderGroup.OTHER }
            MessageFolder(s.id, s.name, group, s.unread.coerceAtLeast(0))
        }
        return folders.takeIf { list -> list.isNotEmpty() }
    }
}
