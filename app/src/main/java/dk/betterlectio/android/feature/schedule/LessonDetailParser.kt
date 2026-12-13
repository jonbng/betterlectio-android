package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.core.lectio.scrape.AspNetForm
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Lesson detail page (aktivitetforside2.aspx).
 * iOS: [ScheduleParser.parseLessonContent] — homeworkContentContainer, ACH articles, sections.
 * Extension: [activity-detail.ts] — holdActLink / HE* for members.aspx.
 *
 * Participants are **not** on this page — load via [DirectoryRepository.loadMembers] using [LessonDetail.holdId].
 */
object LessonDetailParser {
    private val HOMEWORK_TEXT_KINDS = setOf("heading", "paragraph", "note")

    fun parse(html: String, eventId: String, fallbackTitle: String = ""): LessonDetail {
        val doc = Jsoup.parse(html)

        val homeworkContainer = doc.selectFirst("#homeworkContentContainer")
        // iOS: textarea.activity-note inside container (before empty-content early return)
        val note = homeworkContainer?.selectFirst("textarea.activity-note")
            ?.text()?.trim()?.ifBlank { null }
            ?: doc.getElementById("s_m_Content_Content_tocAndToolbar_ActNoteTB_tb")
                ?.text()?.trim()?.ifBlank { null }
            ?: doc.selectFirst("textarea[id*=ActNote], #m_Content_commentTextBox_tb")
                ?.text()?.trim()?.ifBlank { null }

        val holdId = parseHoldId(doc)
        val title = doc.selectFirst("#s_m_Content_Content_ActivityTitle, .ls-activity-title, h1")
            ?.text()?.trim()?.ifBlank { fallbackTitle } ?: fallbackTitle

        val inlineDiv = homeworkContainer
            ?.selectFirst("#s_m_Content_Content_tocAndToolbar_inlineHomeworkDiv")
            ?: doc.getElementById("s_m_Content_Content_tocAndToolbar_inlineHomeworkDiv")
            ?: homeworkContainer?.selectFirst("[id*=inlineHomework]")
            ?: doc.selectFirst("[id*=inlineHomework]")

        val blocks = mutableListOf<LessonContentBlock>()
        val resources = mutableListOf<LessonResource>()

        if (inlineDiv != null) {
            val empty = inlineDiv.text().contains("ikke noget indhold", ignoreCase = true)
            if (!empty) {
                parseInlineContent(inlineDiv, blocks, resources)
            }
        }

        val homework = blocks
            .filter { it.isHomework && it.kind in HOMEWORK_TEXT_KINDS }
            .joinToString("\n") { it.text }
            .ifBlank { null }

        return LessonDetail(
            eventId = eventId,
            title = title,
            note = note,
            homework = homework,
            contentBlocks = blocks.distinctBy { it.kind + it.text + (it.url ?: "") },
            participants = emptyList(),
            resources = resources.distinctBy { it.url },
            holdId = holdId,
        )
    }

    /**
     * Extension: `#s_m_Content_Content_holdActLink` → holdelementid;
     * fallback: `data-lectiocontextcard="HE…"`.
     */
    fun parseHoldId(doc: org.jsoup.nodes.Document): String? {
        val holdHref = doc.selectFirst("#s_m_Content_Content_holdActLink")?.attr("href")
        val fromQuery = AspNetForm.queriesFromUrl(holdHref)["holdelementid"]
            ?.takeIf { it.isNotBlank() }
            ?.let { id -> if (id.startsWith("HE", ignoreCase = true)) id else "HE$id" }
        if (fromQuery != null) return fromQuery

        val card = doc.selectFirst("[data-lectiocontextcard^=HE], [data-lectiocontextcard^=he]")
            ?.attr("data-lectiocontextcard")
            ?.trim()
            ?.ifBlank { null }
        return card
    }

    private fun parseInlineContent(
        inlineDiv: Element,
        blocks: MutableList<LessonContentBlock>,
        resources: MutableList<LessonResource>,
    ) {
        // Section headings ("Lektier" / "Øvrigt indhold") are authoritative, like the
        // extension's parseContentSections. Before any heading, items default to
        // homework and the doc-homework icon may decide (iOS parity).
        var sectionIsHomework = true
        var sectionKnown = false
        var sawAch = false

        for (child in inlineDiv.children()) {
            val sectionHeading = child.selectFirst("h1.ls-paper-section-heading")
            if (sectionHeading != null) {
                sectionHeadingIsHomework(sectionHeading.text())?.let {
                    sectionIsHomework = it
                    sectionKnown = true
                }
                continue
            }

            val childId = child.id()
            if (childId.startsWith("ACH")) {
                val article = child.selectFirst("article.lc-display-fragment")
                    ?: child.selectFirst("article")
                if (article != null) {
                    sawAch = true
                    parseArticle(article, blocks, resources, sectionIsHomework, sectionKnown)
                }
                continue
            }

            // ACP presentations (extension) — treat as other content
            if (childId.startsWith("ACP")) {
                val article = child.selectFirst("article.lc-display-fragment")
                    ?: child.selectFirst("article")
                if (article != null) {
                    sawAch = true
                    parseArticle(article, blocks, resources, isHomework = false, sectionKnown = true)
                }
            }
        }

        // Fallback for fixtures / older markup without ACH wrappers
        if (!sawAch && blocks.isEmpty()) {
            for (child in inlineDiv.children()) {
                val tag = child.tagName().lowercase()
                val text = child.text().trim()
                when {
                    tag.matches(Regex("h[1-6]")) || child.hasClass("section-header") ||
                        child.hasClass("ls-paper-section-heading") -> {
                        sectionHeadingIsHomework(text)?.let {
                            sectionIsHomework = it
                            sectionKnown = true
                        }
                    }
                    tag == "article" || child.hasClass("ls-paper") || child.hasClass("activity-content") ||
                        child.hasClass("lc-display-fragment") -> {
                        parseArticle(child, blocks, resources, sectionIsHomework, sectionKnown)
                    }
                }
            }
            if (blocks.isEmpty()) {
                inlineDiv.select("article, .ls-paper, .activity-content, [id^=ACH]").forEach { article ->
                    val root = if (article.tagName().equals("article", ignoreCase = true)) {
                        article
                    } else {
                        article.selectFirst("article") ?: article
                    }
                    parseArticle(root, blocks, resources, sectionIsHomework, sectionKnown)
                }
            }
        }
    }

    /** `true` = Lektier, `false` = Øvrigt indhold / præsentation, `null` = not a section heading we know. */
    private fun sectionHeadingIsHomework(text: String): Boolean? {
        val t = text.trim()
        return when {
            t.contains("Øvrigt", ignoreCase = true) -> false
            t.contains("Præsentation", ignoreCase = true) -> false
            t.contains("Lektier", ignoreCase = true) || t.contains("Lektie", ignoreCase = true) -> true
            else -> null
        }
    }

    private fun parseArticle(
        article: Element,
        blocks: MutableList<LessonContentBlock>,
        resources: MutableList<LessonResource>,
        isHomework: Boolean = false,
        sectionKnown: Boolean = false,
    ) {
        // The section heading decides (dcd0b3cb: Lektier and Øvrigt indhold swapped).
        // Only without a heading do we fall back to Lectio's doc icon on the item.
        val articleHw = if (sectionKnown) {
            isHomework
        } else {
            val hasHwStyle = article.selectFirst("[style*=doc-homework]") != null
            val hasNotHwStyle = article.selectFirst("[style*=doc-not-homework]") != null
            when {
                article.className().contains("doc-not-homework") || hasNotHwStyle -> false
                article.className().contains("doc-homework") || hasHwStyle -> true
                else -> isHomework
            }
        }

        // Walk the article in document order so every text run is kept (b853249d:
        // text outside <p>, e.g. CKEditor divs or bare text after <br>, was dropped)
        // and headings/notes stay where the teacher put them.
        ArticleWalker(articleHw, blocks).walk(article)

        article.select("a[href]").forEach { a ->
            val href = a.attr("href")
            if (href.isBlank() || href.startsWith("#") || href.startsWith("javascript:", ignoreCase = true)) {
                return@forEach
            }
            resources += LessonResource(
                title = a.text().trim().ifBlank { href },
                url = absoluteUrl(href),
                isFile = a.attr("data-lc-display-linktype") == "file" ||
                    href.contains("GetFile", ignoreCase = true) ||
                    href.contains("document", ignoreCase = true),
            )
        }
    }

    /**
     * Turns an article's DOM into ordered [LessonContentBlock]s. Inline runs (text,
     * links, formatting) between block boundaries become one paragraph; a run made
     * only of link text is dropped because the link is listed under resources.
     */
    private class ArticleWalker(
        private val isHomework: Boolean,
        private val blocks: MutableList<LessonContentBlock>,
    ) {
        private val buffer = StringBuilder()
        private var bufferHasPlainText = false

        fun walk(root: Element) {
            visitChildren(root, insideLink = false)
            flush()
        }

        private fun visitChildren(el: Element, insideLink: Boolean) {
            for (node in el.childNodes()) {
                when (node) {
                    is TextNode -> appendInline(node.text(), plain = !insideLink)
                    is Element -> visit(node, insideLink)
                }
            }
        }

        private fun visit(el: Element, insideLink: Boolean) {
            val tag = el.tagName().lowercase()
            when {
                tag in SKIP_TAGS -> Unit
                tag == "br" -> flush()
                tag.matches(HEADING_TAG) || el.hasClass("ls-paper-header") -> {
                    flush()
                    add("heading", el.text())
                }
                tag == "blockquote" || el.attr("data-lc-role") == "note" -> {
                    flush()
                    add("note", el.text())
                }
                tag == "img" -> {
                    val src = el.attr("src")
                    if (src.isBlank() || src.contains("/lectio/img/", ignoreCase = true)) return
                    flush()
                    blocks += LessonContentBlock(
                        kind = "image",
                        text = el.attr("alt").ifBlank { "Billede" },
                        url = absoluteUrl(src),
                        isHomework = isHomework,
                    )
                }
                tag == "hr" -> {
                    flush()
                    blocks += LessonContentBlock("divider", "", isHomework = isHomework)
                }
                tag in INLINE_TAGS && el.selectFirst(BLOCKISH) == null -> {
                    visitChildren(el, insideLink = insideLink || tag == "a")
                }
                else -> {
                    // Block container (p, li, div, td, ul, a wrapping an image, …)
                    flush()
                    visitChildren(el, insideLink = insideLink || tag == "a")
                    flush()
                }
            }
        }

        private fun appendInline(text: String, plain: Boolean) {
            if (text.isBlank()) {
                if (buffer.isNotEmpty() && !buffer.endsWith(" ")) buffer.append(' ')
                return
            }
            buffer.append(text)
            if (plain) bufferHasPlainText = true
        }

        private fun flush() {
            val text = buffer.toString().replace(WHITESPACE, " ").trim()
            if (text.isNotEmpty() && bufferHasPlainText) add("paragraph", text)
            buffer.setLength(0)
            bufferHasPlainText = false
        }

        private fun add(kind: String, raw: String) {
            val text = raw.replace(WHITESPACE, " ").trim()
            if (text.isNotEmpty()) blocks += LessonContentBlock(kind, text, isHomework = isHomework)
        }

        private companion object {
            val HEADING_TAG = Regex("h[1-6]")
            val WHITESPACE = Regex("\\s+")
            val SKIP_TAGS = setOf("script", "style", "textarea", "input", "button", "select", "noscript")
            val INLINE_TAGS = setOf(
                "a", "span", "b", "strong", "i", "em", "u", "s", "sub", "sup", "small",
                "mark", "font", "code", "abbr", "cite", "q", "time", "label", "del", "ins",
            )
            const val BLOCKISH = "img, br, hr, p, div, li, ul, ol, table, blockquote, h1, h2, h3, h4, h5, h6"
        }
    }

    private fun absoluteUrl(href: String): String = when {
        href.startsWith("http") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> "https://www.lectio.dk$href"
        else -> "https://www.lectio.dk/$href"
    }
}
