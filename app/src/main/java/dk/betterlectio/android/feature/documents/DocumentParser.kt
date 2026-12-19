package dk.betterlectio.android.feature.documents

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.util.Locale

/**
 * Read-only parser for Lectio's document overview (`DokumentOversigt.aspx`).
 *
 * - The folder tree comes from `lec-role="treeviewnodecontainer"` nodes (their `lec-node-id` is
 *   the `folderid` a folder page is fetched with); the folder Lectio lists is the one whose link
 *   carries `selectedFolder`.
 * - The file grid is read by header (the sort command, else the exact header text), never by
 *   fixed column positions: Lectio shows different columns per folder type, and an unknown
 *   column stays unknown instead of shifting the others.
 * - Only download links on lectio.dk are kept, so the app session never goes to another host.
 */
object DocumentParser {

    private const val TREE_ID = "s_m_Content_Content_FolderTreeView"
    private const val LABEL_ID = "s_m_Content_Content_FolderLabel"
    private val GRID_IDS = listOf("s_m_Content_Content_DocumentGridView", "s_m_Content_Content_DocumentGridView_ctl00")
    private const val FILE_LINK = "a[href*=dokumenthent], a[href*=DokumentHent], a[href*=/lc/]"
    private const val DEFAULT_BASE = "https://www.lectio.dk/lectio/0/DokumentOversigt.aspx"

    /** Parses a whole page. [baseUrl] resolves relative links (the page's own URL). */
    fun parse(html: String, baseUrl: String = DEFAULT_BASE): DocumentFolderPage =
        parse(Jsoup.parse(html, baseUrl), baseUrl)

    fun parse(doc: Document, baseUrl: String = DEFAULT_BASE): DocumentFolderPage {
        val tree = doc.getElementById(TREE_ID)
        val folders = tree?.let { root -> nodeContainers(root).mapNotNull(::parseNode) }.orEmpty()
        val selectedId = tree?.let(::selectedFolderId)
        val label = doc.getElementById(LABEL_ID)?.text()?.clean()?.takeIf { it.isNotEmpty() }
        val comment = doc.selectFirst(".lectiofilepicker-right .infoText, .ls-lectiofilepicker-container .infoText")
            ?.text()?.clean()?.takeIf { it.isNotEmpty() }
        val grid = GRID_IDS.firstNotNullOfOrNull { doc.getElementById(it) }
        return DocumentFolderPage(
            folders = folders,
            selectedFolderId = selectedId,
            folderName = label ?: selectedId?.let { findFolder(it, folders)?.name },
            folderComment = comment,
            files = grid?.let { parseFiles(it, baseUrl) }.orEmpty(),
            signals = DocumentPageSignals(
                treePresent = tree != null,
                gridPresent = grid != null,
                emptyMarker = doc.selectFirst(".noRecord") != null,
                nativeFileLinks = nativeFileLinks(doc, baseUrl),
            ),
        )
    }

    /** Depth-first search for a folder id. */
    fun findFolder(id: String, folders: List<DocumentFolder>): DocumentFolder? {
        for (folder in folders) {
            if (folder.id == id) return folder
            findFolder(id, folder.children)?.let { return it }
        }
        return null
    }

    /** Folders from the top of the tree down to (and including) [id]; empty when it isn't there. */
    fun path(id: String, folders: List<DocumentFolder>): List<DocumentFolder> {
        for (folder in folders) {
            if (folder.id == id) return listOf(folder)
            val below = path(id, folder.children)
            if (below.isNotEmpty()) return listOf(folder) + below
        }
        return emptyList()
    }

    // ── Folder tree ─────────────────────────────────────────────────────

    private fun nodeContainers(parent: Element): List<Element> =
        parent.children().filter { it.attr("lec-role") == "treeviewnodecontainer" }

    private fun parseNode(container: Element): DocumentFolder? {
        val id = container.attr("lec-node-id").trim()
        if (id.isEmpty()) return null
        val header = container.children().firstOrNull { it.hasClass("TreeNode-container") }
        val title = header?.selectFirst(".TreeNode-title")
        val name = (title?.text() ?: header?.text()).orEmpty().clean()
        val sublist = container.children().firstOrNull { it.attr("lec-role") == "ltv-sublist" }
        return DocumentFolder(
            id = id,
            name = name.ifEmpty { id },
            kind = folderKind(header?.selectFirst(".TreeNode-icon")?.attr("src").orEmpty()),
            comment = title?.attr("title")?.clean()?.takeIf { it.isNotEmpty() },
            children = sublist?.let { nodeContainers(it).mapNotNull(::parseNode) }.orEmpty(),
        )
    }

    fun folderKind(iconSrc: String): DocumentFolderKind {
        val src = iconSrc.lowercase(Locale.ROOT)
        return when {
            "newdocsfolder" in src -> DocumentFolderKind.RECENT
            "mydocfolder" in src -> DocumentFolderKind.PERSONAL
            "class.auto" in src -> DocumentFolderKind.HOLD
            "lesson.auto" in src -> DocumentFolderKind.ACTIVITY
            "book.auto" in src -> DocumentFolderKind.MATERIALS
            else -> DocumentFolderKind.FOLDER
        }
    }

    private fun selectedFolderId(tree: Element): String? {
        var el: Element? = tree.selectFirst(".selectedFolder") ?: return null
        while (el != null && el !== tree) {
            if (el.attr("lec-role") == "treeviewnodecontainer") return el.attr("lec-node-id").trim().ifEmpty { null }
            el = el.parent()
        }
        return null
    }

    // ── File grid ───────────────────────────────────────────────────────

    private enum class Column { NAME, COMMENT, CHANGED_BY, DATE, SIZE, CHECKBOX, UNKNOWN }

    private val SORT_COMMANDS = listOf(
        Regex("""Sort\${'$'}Name\b""", RegexOption.IGNORE_CASE) to Column.NAME,
        Regex("""Sort\${'$'}Comments\b""", RegexOption.IGNORE_CASE) to Column.COMMENT,
        Regex("""Sort\${'$'}ChangedBy\b""", RegexOption.IGNORE_CASE) to Column.CHANGED_BY,
        Regex("""Sort\${'$'}(UploadedDate|StartDateTime)\b""", RegexOption.IGNORE_CASE) to Column.DATE,
        Regex("""Sort\${'$'}Bytes\b""", RegexOption.IGNORE_CASE) to Column.SIZE,
    )

    private fun parseFiles(grid: Element, baseUrl: String): List<DocumentFile> {
        val table = if (grid.tagName() == "table") grid else grid.selectFirst("table") ?: return emptyList()
        // Only this table's own rows, never those of a nested table.
        val rows = table.select("tr").filter { it.closest("table") === table }
        val headerIndex = rows.indexOfFirst { row -> row.children().any { it.tagName() == "th" } }
        if (headerIndex < 0) return emptyList()
        val columns = headerColumns(rows[headerIndex])
        val seen = HashSet<String>()
        val files = ArrayList<DocumentFile>()
        for (row in rows.drop(headerIndex + 1)) {
            if (row.selectFirst(".noRecord") != null || row.hasClass("noRecord")) continue
            val file = parseRow(row, columns, baseUrl) ?: parseMobileRow(row, baseUrl) ?: continue
            if (seen.add(file.url)) files += file
        }
        return files
    }

    private fun headerColumns(row: Element): List<Column> =
        row.children().filter { it.tagName() == "th" || it.tagName() == "td" }.map { cell ->
            if (cell.selectFirst("input[type=checkbox]") != null) return@map Column.CHECKBOX
            cell.selectFirst("a")?.let { link ->
                val command = link.attr("onclick") + " " + link.attr("href")
                SORT_COMMANDS.firstOrNull { (re, _) -> re.containsMatchIn(command) }?.let { return@map it.second }
            }
            when (cell.text().clean().lowercase(Locale.ROOT)) {
                "filnavn", "navn" -> Column.NAME
                "kommentar" -> Column.COMMENT
                "ændret af", "aendret af", "andret af" -> Column.CHANGED_BY
                "dato", "ændret", "uploadet" -> Column.DATE
                "størrelse", "storrelse" -> Column.SIZE
                else -> Column.UNKNOWN
            }
        }

    private fun parseRow(row: Element, columns: List<Column>, baseUrl: String): DocumentFile? {
        val cells = row.children().filter { it.tagName() == "td" }
        if (cells.isEmpty()) return null
        val byColumn = HashMap<Column, Element>()
        columns.forEachIndexed { index, column ->
            if (column != Column.UNKNOWN && index < cells.size) byColumn.putIfAbsent(column, cells[index])
        }
        val link = byColumn[Column.NAME]?.selectFirst(FILE_LINK) ?: return null
        val url = documentUrl(link.attr("href"), baseUrl) ?: return null
        val name = link.text().clean().ifEmpty { url.substringAfterLast('/').substringBefore('?') }

        val comment = byColumn[Column.COMMENT]?.let { cell ->
            cell.selectFirst("span[title]")?.attr("title")?.clean()?.takeIf { it.isNotEmpty() } ?: cell.text().clean()
        }.orEmpty()

        var changedBy: String? = null
        var teacher = false
        byColumn[Column.CHANGED_BY]?.let { cell ->
            val person = cell.selectFirst(".prepend-fonticon-teacher, .prepend-fonticon-student")
            if (person != null) {
                teacher = person.hasClass("prepend-fonticon-teacher")
                changedBy = person.attr("title").clean().ifEmpty { person.text().clean() }.ifEmpty { null }
            } else {
                changedBy = cell.text().clean().ifEmpty { null }
            }
        }

        return DocumentFile(
            id = documentId(url) ?: url,
            name = name,
            extension = fileExtension(name),
            comment = comment,
            changedBy = changedBy,
            changedByTeacher = teacher,
            date = byColumn[Column.DATE]?.text()?.clean().orEmpty(),
            size = byColumn[Column.SIZE]?.text()?.clean().orEmpty(),
            url = url,
        )
    }

    /** Lectio's narrow layout puts everything in one `td.OnlyMobile` cell. */
    private fun parseMobileRow(row: Element, baseUrl: String): DocumentFile? {
        val cell = row.selectFirst("td.OnlyMobile") ?: return null
        val link = cell.selectFirst(FILE_LINK) ?: return null
        val url = documentUrl(link.attr("href"), baseUrl) ?: return null
        val name = link.text().clean().ifEmpty { url.substringAfterLast('/').substringBefore('?') }
        val person = cell.selectFirst(".prepend-fonticon-teacher, .prepend-fonticon-student")
        return DocumentFile(
            id = documentId(url) ?: url,
            name = name,
            extension = fileExtension(name),
            changedBy = person?.let { it.attr("title").clean().ifEmpty { it.text().clean() } }?.ifEmpty { null },
            changedByTeacher = person?.hasClass("prepend-fonticon-teacher") == true,
            date = cell.selectFirst(".document-list-datetime")?.text()?.clean().orEmpty(),
            url = url,
        )
    }

    /**
     * Download links Lectio shows in the folder content, found without the grid's id or headers
     * (a second route for the page contract). The folder tree and page header never count.
     */
    private fun nativeFileLinks(doc: Document, baseUrl: String): Int {
        val content = doc.getElementById("printfoldercontent")
            ?: doc.selectFirst(".lectiofilepicker-foldercontent-col")
            ?: doc.body()
            ?: return 0
        return content.select(FILE_LINK)
            .filter { it.closest("#$TREE_ID") == null && it.closest("[id^=s_m_HeaderContent]") == null }
            .mapNotNull { documentUrl(it.attr("href"), baseUrl) }
            .toSet()
            .size
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /** Absolute https URL on lectio.dk, or null (other hosts are never fetched with the session). */
    fun documentUrl(href: String, baseUrl: String = DEFAULT_BASE): String? {
        val raw = href.trim()
        if (raw.isEmpty() || raw.startsWith("javascript:", ignoreCase = true) || raw.startsWith("#")) return null
        val resolved = try {
            URI(baseUrl).resolve(URI(raw.replace(" ", "%20")))
        } catch (_: Exception) {
            return null
        }
        val host = resolved.host?.lowercase(Locale.ROOT) ?: return null
        if (host != "lectio.dk" && !host.endsWith(".lectio.dk")) return null
        val scheme = resolved.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return null
        // Same host, path and query; always https, never a fragment.
        return buildString {
            append("https://").append(resolved.rawAuthority).append(resolved.rawPath.orEmpty())
            resolved.rawQuery?.let { append('?').append(it) }
        }
    }

    /** `documentid=123` (or `dokumentid=`), or the resource id of `/lc/<activity>/res/<id>`. */
    fun documentId(url: String): String? =
        Regex("""(?:documentid|dokumentid)=(\d+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)
            ?: Regex("""/lc/\d+/res/(\d+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)

    /** Lower-case extension of a file name ("pdf"), or "" when it has none. */
    fun fileExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.lastIndex) return ""
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext.length <= 6 && ext.all { it.isLetterOrDigit() }) ext else ""
    }

    private fun String.clean(): String = replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
}
