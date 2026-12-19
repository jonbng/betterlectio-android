package dk.betterlectio.android.core.radar

import org.jsoup.nodes.Document

/**
 * DOM mutations that simulate Lectio markup changes on real corpus pages
 * (same ideas as the extension's tools/corpus/mutations.ts). Deterministic.
 */
object Mutations {

    /** Replace [token] in every element id that contains it. */
    fun renameIdToken(doc: Document, token: String, replacement: String) {
        for (el in doc.select("[id*=$token]")) el.attr("id", el.id().replace(token, replacement))
    }

    /** Rename every non-empty header cell inside tables matching [scope], like a Lectio relabel. */
    fun renameHeaders(doc: Document, scope: String = "table") {
        for (table in doc.select(scope)) {
            for (th in table.select("th")) {
                val text = th.text().trim()
                if (text.isNotEmpty()) th.text("$text (ny)")
            }
        }
    }

    /** Replace a class token on every element matching [selector] that has it. */
    fun renameClass(doc: Document, from: String, to: String, selector: String = ".$from") {
        for (el in doc.select(selector)) {
            if (!el.hasClass(from)) continue
            el.removeClass(from)
            el.addClass(to)
        }
    }

    /** Rename an attribute on every element matching [selector]. */
    fun renameAttribute(doc: Document, selector: String, from: String, to: String) {
        for (el in doc.select(selector)) {
            if (!el.hasAttr(from)) continue
            val value = el.attr(from)
            el.removeAttr(from)
            el.attr(to, value)
        }
    }

    /** Remove every data row (a row with a `td`) of the tables matching [tableSelector]: an empty-state page. */
    fun removeDataRows(doc: Document, tableSelector: String) {
        for (table in doc.select(tableSelector)) {
            HtmlSignals.ownRows(table).filter { row -> row.children().any { it.tagName() == "td" } }.forEach { it.remove() }
        }
    }

    /** Remove every element matching [selector]. */
    fun remove(doc: Document, selector: String) {
        doc.select(selector).remove()
    }
}
