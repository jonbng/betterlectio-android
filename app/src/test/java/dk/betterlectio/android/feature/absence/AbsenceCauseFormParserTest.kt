package dk.betterlectio.android.feature.absence

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbsenceCauseFormParserTest {

    private fun resource(path: String): String =
        requireNotNull(javaClass.classLoader!!.getResourceAsStream(path)) { "missing $path" }
            .bufferedReader(Charsets.UTF_8).readText()

    private val formHtml by lazy { resource("lectio/fixtures/absence_cause_form.html") }

    @Test
    fun `parses the school's own options with value, label and selection`() {
        val form = AbsenceCauseFormParser.parse(formHtml)!!

        assertEquals(
            listOf(
                AbsenceCauseOption("11", "Andet"),
                AbsenceCauseOption("12", "Kom for sent"),
                AbsenceCauseOption("13", "Sygdom"),
                AbsenceCauseOption("14", "Private forhold"),
                AbsenceCauseOption("15", "Skolerelaterede aktiviteter"),
                AbsenceCauseOption("17", "Lægebesøg"),
            ),
            form.options,
        )
        assertEquals("13", form.selectedValue)
        assertEquals("Sygdom", form.selectedOption?.label)
        assertEquals("Feber om morgenen", form.note)
        assertEquals("s\$m\$Content\$Content\$StudentReasonDD\$dd", form.reasonFieldName)
        assertEquals("s\$m\$Content\$Content\$cancelStudentNote\$tb", form.noteFieldName)
    }

    @Test
    fun `save target comes from the Gem link's postback options`() {
        val form = AbsenceCauseFormParser.parse(formHtml)!!
        assertEquals("s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn", form.saveTarget)
    }

    @Test
    fun `post fields send the option value, not the label, with the page state`() {
        val form = AbsenceCauseFormParser.parse(formHtml)!!
        val fields = AbsenceCauseFormParser.postFields(form, value = "14", note = "Familie & læge")

        assertEquals("s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn", fields["__EVENTTARGET"])
        assertEquals("", fields["__EVENTARGUMENT"])
        assertEquals("14", fields["s\$m\$Content\$Content\$StudentReasonDD\$dd"])
        assertEquals("Familie & læge", fields["s\$m\$Content\$Content\$cancelStudentNote\$tb"])
        assertEquals("state+/=", fields["__VIEWSTATEX"])
        assertEquals("validation", fields["__EVENTVALIDATION"])
        assertEquals("X1!ÆØÅ", fields["masterfootervalue"])
        // Browsers only send checked boxes and never disabled fields.
        assertEquals("on", fields["s\$m\$Content\$Content\$notifyCb"])
        assertFalse(fields.containsKey("s\$m\$Content\$Content\$otherCb"))
        assertFalse(fields.containsKey("s\$m\$ChooseTerm\$term"))
        // __EVENTTARGET first, as WebForms expects, and no field twice.
        assertEquals("__EVENTTARGET", fields.keys.first())
        assertFalse(fields.values.contains("Private forhold"))
    }

    @Test
    fun `classic schools where value equals label still work`() {
        val html = """
            <form><select name="s${'$'}m${'$'}Content${'$'}Content${'$'}StudentReasonDD${'$'}dd">
              <option value="">Vælg årsag</option>
              <option value="Sygdom">Sygdom</option>
              <option value="Andet">Andet</option>
            </select>
            <input type="submit" name="s${'$'}m${'$'}Content${'$'}Content${'$'}savecancelapplyBtn${'$'}svbtn" value="Gem" /></form>
        """.trimIndent()
        val form = AbsenceCauseFormParser.parse(html)!!
        assertEquals(listOf("Sygdom", "Andet"), form.options.map { it.value })
        assertNull(form.selectedValue)
        assertEquals("", form.note)
        assertEquals(AbsenceCauseFormParser.DEFAULT_NOTE_FIELD, form.noteFieldName)
        assertEquals("s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn", form.saveTarget)
    }

    @Test
    fun `pages without the dropdown or without real options give null`() {
        assertNull(AbsenceCauseFormParser.parse("<html><body>Ingen adgang</body></html>"))
        assertNull(
            AbsenceCauseFormParser.parse(
                """<select name="x${'$'}StudentReasonDD${'$'}dd"><option value="">Vælg</option></select>""",
            ),
        )
    }

    @Test
    fun `hidden validators are not errors, visible ones are`() {
        assertNull(AbsenceCauseFormParser.validationMessage(formHtml))
        val shown = formHtml.replace(
            """class="alert" style="display:none;">Teksten""",
            """class="alert">Teksten""",
        )
        assertEquals("Teksten må maksimalt være 1000 tegn lang", AbsenceCauseFormParser.validationMessage(shown))
    }

    @Test
    fun `save check - redirect to the list is saved`() {
        val list = resource("test-corpus/fixtures/fravaer-aarsager/24.092-real.html")
        assertEquals(
            AbsenceCauseSaveCheck.Saved,
            AbsenceCauseFormParser.checkSaveResponse(
                html = list,
                finalPath = "/lectio/999/subnav/fravaerelev_fravaersaarsager.aspx",
                sentValue = "14",
                sentNote = "",
            ),
        )
    }

    @Test
    fun `save check - form back with the old choice is rejected, with our choice is saved`() {
        val path = "/lectio/999/fravaer_aarsag.aspx"
        assertEquals(
            AbsenceCauseSaveCheck.Rejected(null),
            AbsenceCauseFormParser.checkSaveResponse(formHtml, path, sentValue = "14", sentNote = "Feber om morgenen"),
        )
        assertEquals(
            AbsenceCauseSaveCheck.Saved,
            AbsenceCauseFormParser.checkSaveResponse(formHtml, path, sentValue = "13", sentNote = "Feber om morgenen"),
        )
    }

    @Test
    fun `save check - Lectio's login page means logged out, not saved`() {
        assertEquals(
            AbsenceCauseSaveCheck.LoggedOut,
            AbsenceCauseFormParser.checkSaveResponse(
                html = "<html><body>Log ind</body></html>",
                finalPath = "/lectio/999/login.aspx",
                sentValue = "14",
                sentNote = "",
            ),
        )
    }

    @Test
    fun `save check - Lectio's error page or an unknown page is unclear, never saved`() {
        assertEquals(
            AbsenceCauseSaveCheck.Unclear,
            AbsenceCauseFormParser.checkSaveResponse(
                html = "<html><body>Der opstod en ukendt fejl</body></html>",
                finalPath = "/lectio/999/fejlhandled.aspx",
                sentValue = "14",
                sentNote = "",
            ),
        )
        assertEquals(
            AbsenceCauseSaveCheck.Unclear,
            AbsenceCauseFormParser.checkSaveResponse(
                html = "<html><body>Forside</body></html>",
                finalPath = "/lectio/999/forside.aspx",
                sentValue = "14",
                sentNote = "",
            ),
        )
    }

    @Test
    fun `save check - validation text wins`() {
        val html = """<form><span class="field-validation-error">Vælg en årsag</span>
            <select name="s${'$'}m${'$'}Content${'$'}Content${'$'}StudentReasonDD${'$'}dd"><option value="1">Sygdom</option></select></form>"""
        assertEquals(
            AbsenceCauseSaveCheck.Rejected("Vælg en årsag"),
            AbsenceCauseFormParser.checkSaveResponse(html, "/lectio/1/fravaer_aarsag.aspx", "1", ""),
        )
    }

    /**
     * The edit URL must be the one Lectio links to from the reasons list, for every
     * registration in both anonymized corpus captures (24.031 and 24.092).
     */
    @Test
    fun `edit path matches Lectio's own links in the corpus`() {
        for (version in listOf("24.031", "24.092")) {
            val html = resource("test-corpus/fixtures/fravaer-aarsager/$version-real.html")
            val doc = Jsoup.parse(html)
            val links = doc.select("a[href*=fravaer_aarsag]").map { it.attr("href").substringAfterLast('/') }.toSet()
            assertTrue("$version has edit links", links.isNotEmpty())
            val registrations = AbsenceParser.parseRegistrations(html)
            val editable = registrations.filter { reg -> links.any { it.contains("id=${reg.id}&") } }
            assertTrue("$version: registrations map to edit links", editable.isNotEmpty())
            for (reg in editable) {
                val link = links.first { it.contains("id=${reg.id}&") }
                val studentId = Regex("""elevid=(\d+)""").find(link)!!.groupValues[1]
                assertEquals(link, AbsenceCauseFormParser.editPath(studentId, reg.id))
            }
            // The reasons list itself is not an edit form.
            assertNull(AbsenceCauseFormParser.parse(html))
        }
    }

    @Test
    fun `demo form offers the classic causes with the registration's current choice`() {
        val demo = DemoAbsenceState()
        demo.reset(
            listOf(
                AbsenceRegistration("r1", null, "1x MA", "Sygdom", "Fravær", note = "Feber"),
                AbsenceRegistration("r2", null, "1x DA", "", "Fravær", missingCause = true),
            ),
        )
        val form = demo.causeForm("r1")
        assertEquals(AbsenceCauses.all, form.options.map { it.label })
        assertEquals("Sygdom", form.selectedValue)
        assertEquals("Feber", form.note)
        assertNull(demo.causeForm("r2").selectedValue)
    }
}
