package dk.betterlectio.android.core.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Ensures Danish default and English string resources stay in lockstep.
 * Follow-up translation agents must keep both files' key sets equal.
 */
class I18nStringParityTest {

    @Test
    fun danishAndEnglishStringKeysMatch() {
        val root = projectRoot()
        val da = stringKeys(File(root, "app/src/main/res/values/strings.xml"))
        val en = stringKeys(File(root, "app/src/main/res/values-en/strings.xml"))

        val missingInEn = da - en
        val missingInDa = en - da

        assertTrue(
            "Keys in Danish but missing in English: $missingInEn",
            missingInEn.isEmpty(),
        )
        assertTrue(
            "Keys in English but missing in Danish: $missingInDa",
            missingInDa.isEmpty(),
        )
        assertEquals(da.size, en.size)
        assertTrue("Expected non-empty string catalogs", da.isNotEmpty())
    }

    @Test
    fun noEmptyTranslationValues() {
        val root = projectRoot()
        for (rel in listOf(
            "app/src/main/res/values/strings.xml",
            "app/src/main/res/values-en/strings.xml",
        )) {
            val empties = emptyNamedStrings(File(root, rel))
            assertTrue("Empty string values in $rel: $empties", empties.isEmpty())
        }
    }

    /**
     * Every string and plural must use the same placeholders in Danish and English,
     * and must format with arguments of the types its placeholders declare.
     * Guards against `IllegalFormatConversionException` crashes (1.0.7: `d != String`).
     */
    @Test
    fun formatSpecifiersMatchAndFormatWithTheirTypes() {
        val root = projectRoot()
        val da = formatTemplates(File(root, "app/src/main/res/values/strings.xml"))
        val en = formatTemplates(File(root, "app/src/main/res/values-en/strings.xml"))
        val problems = mutableListOf<String>()
        for ((name, daTexts) in da) {
            val daSpecs = daTexts.map { specifiers(it) }.toSet()
            val enSpecs = en[name].orEmpty().map { specifiers(it) }.toSet()
            if (en.containsKey(name) && daSpecs != enSpecs) {
                problems += "$name: da=$daSpecs en=$enSpecs"
            }
            for ((locale, texts) in listOf("da" to daTexts, "en" to en[name].orEmpty())) {
                for (text in texts) {
                    val args = sampleArgs(specifiers(text)) ?: continue
                    try {
                        String.format(java.util.Locale.ROOT, text, *args)
                    } catch (e: java.util.IllegalFormatException) {
                        problems += "$name ($locale): ${e::class.simpleName} ${e.message}"
                    }
                }
            }
        }
        assertTrue("Format problems:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** The Modulregnskab screen passes pre-formatted Strings to these resources. */
    @Test
    fun moduleStatsLinesTakeStringArguments() {
        val root = projectRoot()
        for (rel in listOf(
            "app/src/main/res/values/strings.xml",
            "app/src/main/res/values-en/strings.xml",
        )) {
            val templates = formatTemplates(File(root, rel))
            for (name in listOf("module_stats_line", "module_stats_teaching_line", "module_stats_other_line")) {
                val text = templates.getValue(name).single()
                val count = specifiers(text).size
                String.format(text, *Array(count) { "1,5" })
            }
        }
    }

    private val specifierRegex = Regex("""%(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([a-zA-Z%])""")

    /** Placeholder index -> conversion char, e.g. {1=s, 2=d}. */
    private fun specifiers(text: String): Map<Int, Char> {
        val out = sortedMapOf<Int, Char>()
        var next = 1
        for (m in specifierRegex.findAll(text)) {
            val conv = m.groupValues[2].single()
            if (conv == '%' || conv == 'n') continue
            val index = m.groupValues[1].toIntOrNull() ?: next++
            out[index] = conv
        }
        return out
    }

    private fun sampleArgs(specs: Map<Int, Char>): Array<Any>? {
        if (specs.isEmpty()) return null
        val max = specs.keys.max()
        return Array(max) { i ->
            when (specs[i + 1]?.lowercaseChar()) {
                'd', 'x', 'o' -> 3
                'f', 'e', 'g', 'a' -> 1.5
                'c' -> 'x'
                'b' -> true
                else -> "x"
            }
        }
    }

    /** name -> texts (one for <string>, one per quantity for <plurals>). */
    private fun formatTemplates(file: File): Map<String, List<String>> {
        assertTrue("Missing ${file.absolutePath}", file.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = linkedMapOf<String, List<String>>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val el = strings.item(i) as Element
            if (el.getAttribute("formatted") == "false") continue
            out[el.getAttribute("name")] = listOf(el.textContent.orEmpty())
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val el = plurals.item(i) as Element
            val items = el.getElementsByTagName("item")
            out[el.getAttribute("name")] = (0 until items.length).map { items.item(it).textContent.orEmpty() }
        }
        return out
    }

    private fun projectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        // Unit tests may run with cwd = project root or :app module.
        repeat(4) {
            if (File(dir, "app/src/main/res/values/strings.xml").isFile) return dir
            if (File(dir, "src/main/res/values/strings.xml").isFile) {
                return dir.parentFile ?: dir
            }
            dir = dir.parentFile ?: return File(".")
        }
        return File(".")
    }

    private fun stringKeys(file: File): Set<String> {
        assertTrue("Missing ${file.absolutePath}", file.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val keys = mutableSetOf<String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            keys += el.getAttribute("name")
        }
        return keys
    }

    private fun emptyNamedStrings(file: File): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val empties = mutableListOf<String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name")
            val text = el.textContent?.trim().orEmpty()
            if (text.isEmpty()) empties += name
        }
        return empties
    }
}
