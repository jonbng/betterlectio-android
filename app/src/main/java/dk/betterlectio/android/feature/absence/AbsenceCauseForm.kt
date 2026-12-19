package dk.betterlectio.android.feature.absence

import dk.betterlectio.android.core.lectio.scrape.LectioHtml
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** One choice in Lectio's "Fraværsårsag" dropdown. Values and labels differ per school. */
data class AbsenceCauseOption(
    /** What Lectio expects back in the POST. */
    val value: String,
    /** What the school calls it (shown to the student). */
    val label: String,
)

/**
 * Lectio's own edit form for one absence registration (`fravaer_aarsag.aspx`).
 * Holds every form field so a save can post the page's real state back.
 */
data class AbsenceCauseForm(
    val fields: List<Pair<String, String>>,
    val reasonFieldName: String,
    val noteFieldName: String,
    val saveTarget: String,
    val options: List<AbsenceCauseOption>,
    val selectedValue: String?,
    val note: String,
) {
    val selectedOption: AbsenceCauseOption?
        get() = options.firstOrNull { it.value == selectedValue }

    fun hasOption(value: String): Boolean = options.any { it.value == value }
}

/** What Lectio's answer to a cause save tells us. */
sealed interface AbsenceCauseSaveCheck {
    data object Saved : AbsenceCauseSaveCheck

    /** Lectio re-rendered the form: with a validation text when it gave one. */
    data class Rejected(val message: String?) : AbsenceCauseSaveCheck

    /** Lectio answered with its login page: the session ran out and nothing was saved. */
    data object LoggedOut : AbsenceCauseSaveCheck

    /**
     * Lectio answered with a page we can't read as either outcome (its error page, or
     * somewhere unexpected). The save may or may not have landed: re-read before retrying.
     */
    data object Unclear : AbsenceCauseSaveCheck
}

object AbsenceCauseFormParser {
    const val DEFAULT_REASON_FIELD = "s\$m\$Content\$Content\$StudentReasonDD\$dd"
    const val DEFAULT_NOTE_FIELD = "s\$m\$Content\$Content\$cancelStudentNote\$tb"
    const val DEFAULT_SAVE_TARGET = "s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn"

    /** Path of Lectio's edit page, built exactly like the link on the reasons list. */
    fun editPath(studentId: String, registrationId: String): String =
        "fravaer_aarsag.aspx?elevid=$studentId&id=$registrationId" +
            "&prevurl=subnav%2ffravaerelev_fravaersaarsager.aspx"

    /** @return null when the page has no cause dropdown or no usable options. */
    fun parse(html: String): AbsenceCauseForm? = parse(Jsoup.parse(html))

    fun parse(doc: Document): AbsenceCauseForm? {
        val select = doc.selectFirst("select[name*=StudentReasonDD]") ?: return null
        val options = select.select("option").mapNotNull { option ->
            val value = option.attr("value").trim()
            val label = option.text().trim()
            val isPrompt = label.lowercase().startsWith("vælg")
            if (value.isEmpty() || label.isEmpty() || isPrompt || option.hasAttr("disabled")) {
                null
            } else {
                AbsenceCauseOption(value = value, label = label)
            }
        }.distinctBy { it.value }
        if (options.isEmpty()) return null

        val selectedValue = select.selectFirst("option[selected]")
            ?.attr("value")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val noteElement = doc.selectFirst(
            "textarea[name*=cancelStudentNote], input[name*=cancelStudentNote]",
        )
        val note = when {
            noteElement == null -> ""
            noteElement.tagName() == "textarea" -> noteElement.wholeText().trim()
            else -> noteElement.attr("value")
        }

        return AbsenceCauseForm(
            fields = formFields(doc),
            reasonFieldName = select.attr("name"),
            noteFieldName = noteElement?.attr("name")?.takeIf { it.isNotBlank() } ?: DEFAULT_NOTE_FIELD,
            saveTarget = saveTarget(doc),
            options = options,
            selectedValue = selectedValue,
            note = note,
        )
    }

    /**
     * The POST body for saving [value] + [note]: every field of the page as the browser
     * would send it, with the dropdown, the note and the save button's event target set.
     */
    fun postFields(form: AbsenceCauseForm, value: String, note: String): Map<String, String> {
        val overrides = mapOf(form.reasonFieldName to value, form.noteFieldName to note)
        val out = linkedMapOf(
            "__EVENTTARGET" to form.saveTarget,
            "__EVENTARGUMENT" to "",
        )
        for ((name, fieldValue) in form.fields) {
            if (name == "__EVENTTARGET" || name == "__EVENTARGUMENT" || name in overrides) continue
            if (name !in out) out[name] = fieldValue
        }
        out.putAll(overrides)
        return out
    }

    /** First validation text Lectio shows on a re-rendered form, if any. */
    fun validationMessage(html: String): String? = validationMessage(Jsoup.parse(html))

    private fun validationMessage(doc: Document): String? =
        // Lectio keeps its validators in the page and hides the idle ones with display:none.
        doc.select(
            ".field-validation-error, .validation-summary-errors, span.error, div.error, span.alert[id\$=_lv]",
        )
            .filter { isVisible(it) }
            .map { it.text().trim() }
            .firstOrNull { it.isNotEmpty() }

    /**
     * Judge Lectio's answer to a save. A successful save leaves the edit page (Lectio
     * redirects to the reasons list). If the form comes back, the save only counts when
     * the form now shows exactly what we sent. Anything else is [AbsenceCauseSaveCheck.Unclear].
     */
    fun checkSaveResponse(
        html: String,
        finalPath: String,
        sentValue: String,
        sentNote: String,
    ): AbsenceCauseSaveCheck {
        // Logged out mid-save: Lectio shows its login page and nothing was stored.
        if (LectioHtml.isLoginPageUrl(finalPath)) return AbsenceCauseSaveCheck.LoggedOut
        val lowerPath = finalPath.lowercase()
        // Lectio's error page: the request blew up somewhere, we can't tell where.
        if (lowerPath.contains("fejlhandled.aspx")) return AbsenceCauseSaveCheck.Unclear
        val doc = Jsoup.parse(html)
        validationMessage(doc)?.let { return AbsenceCauseSaveCheck.Rejected(it) }
        // The normal success path: Lectio redirects back to the reasons list (prevurl).
        if (lowerPath.contains("fravaerelev_fravaersaarsager.aspx")) return AbsenceCauseSaveCheck.Saved
        val stillOnForm = lowerPath.contains("fravaer_aarsag.aspx")
        val form = parse(doc)
        if (!stillOnForm || form == null) return AbsenceCauseSaveCheck.Unclear
        return if (form.selectedValue == sentValue && form.note.trim() == sentNote.trim()) {
            AbsenceCauseSaveCheck.Saved
        } else {
            AbsenceCauseSaveCheck.Rejected(null)
        }
    }

    private fun saveTarget(doc: Document): String {
        doc.selectFirst(
            "input[name*=savecancelapplyBtn][name\$=svbtn], button[name*=savecancelapplyBtn][name\$=svbtn], " +
                "input[name\$=savebtn]",
        )?.attr("name")?.takeIf { it.isNotBlank() }?.let { return it }
        // Lectio 24.x renders "Gem" as a link that calls WebForm_DoPostBackWithOptions.
        val link = doc.selectFirst("a[id*=savecancelapplyBtn][id\$=svbtn]")
            ?: doc.selectFirst("a[onclick*=savecancelapplyBtn], a[href*=savecancelapplyBtn]")
        if (link != null) {
            val blob = link.attr("onclick") + " " + link.attr("href")
            Regex("""PostBackOptions\(\s*["']([^"']+)["']""").find(blob)?.let { return it.groupValues[1] }
            Regex("""__doPostBack\(\s*["']([^"']+)["']""").find(blob)?.let { return it.groupValues[1] }
        }
        return DEFAULT_SAVE_TARGET
    }

    /** Named fields as a browser would submit them (no buttons, only checked boxes). */
    private fun formFields(doc: Document): List<Pair<String, String>> {
        val root: Element = doc.selectFirst("form#aspnetForm") ?: doc.selectFirst("form") ?: doc
        val fields = mutableListOf<Pair<String, String>>()
        for (el in root.select("input[name], select[name], textarea[name]")) {
            if (el.hasAttr("disabled")) continue
            val name = el.attr("name")
            when (el.tagName()) {
                "input" -> {
                    when (el.attr("type").lowercase()) {
                        "submit", "button", "image", "file", "reset" -> Unit
                        "checkbox", "radio" -> if (el.hasAttr("checked")) {
                            fields += name to el.attr("value").ifEmpty { "on" }
                        }
                        else -> fields += name to el.attr("value")
                    }
                }
                "select" -> {
                    val chosen = el.selectFirst("option[selected]") ?: el.selectFirst("option")
                    if (chosen != null) fields += name to chosen.attr("value")
                }
                "textarea" -> fields += name to el.wholeText().trim()
            }
        }
        return fields
    }

    private fun isVisible(el: Element): Boolean {
        var cur: Element? = el
        while (cur != null) {
            if (cur.attr("style").replace(" ", "").contains("display:none")) return false
            cur = cur.parent()
        }
        return true
    }
}
