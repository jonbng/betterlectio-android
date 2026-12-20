package dk.betterlectio.android.support

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Reads app string resources from the source tree in plain JVM tests. */
object ResXml {
    fun projectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "app/src/main/res/values/strings.xml").isFile) return dir
            if (File(dir, "src/main/res/values/strings.xml").isFile) return dir.parentFile ?: dir
            dir = dir.parentFile ?: return File(".")
        }
        return File(".")
    }

    private fun file(locale: String?): File =
        File(projectRoot(), "app/src/main/res/${if (locale == null) "values" else "values-$locale"}/strings.xml")

    private fun doc(locale: String?) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(locale)).documentElement

    /** `<string name=…>` text, unescaped as Android would show it (apostrophes only). */
    fun string(name: String, locale: String? = null): String? {
        val nodes = doc(locale).getElementsByTagName("string")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            if (e.getAttribute("name") == name) return e.textContent.replace("\\'", "'")
        }
        return null
    }

    /** `<plurals name=…>` items by quantity. */
    fun plurals(name: String, locale: String? = null): Map<String, String>? {
        val nodes = doc(locale).getElementsByTagName("plurals")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            if (e.getAttribute("name") != name) continue
            val items = e.getElementsByTagName("item")
            return (0 until items.length).associate { j ->
                val item = items.item(j) as Element
                item.getAttribute("quantity") to item.textContent
            }
        }
        return null
    }
}
