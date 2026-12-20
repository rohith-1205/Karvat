package karvat.app.i18n

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies every string key in default English (`values/strings.xml`) exists in Tamil (`values-ta`)
 * and Hindi (`values-hi`) with non-empty text and identical format placeholders.
 */
class StringsParityTest {

    private val placeholderRegex = Regex("%\\d+\\$[sd]|%[sd]")

    @Test
    fun `values-ta and values-hi contain every key from values with matching placeholders`() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res")

        val enStrings = parseStrings(File(resDir, "values/strings.xml"))
        val taStrings = parseStrings(File(resDir, "values-ta/strings.xml"))
        val hiStrings = parseStrings(File(resDir, "values-hi/strings.xml"))

        assertTrue(enStrings.isNotEmpty(), "Expected English strings to be non-empty")

        for ((locale, localized) in listOf("values-ta" to taStrings, "values-hi" to hiStrings)) {
            val missing = enStrings.keys - localized.keys
            assertTrue(missing.isEmpty(), "$locale missing string keys: $missing")

            for ((key, enValue) in enStrings) {
                val locValue = localized.getValue(key)
                assertFalse(locValue.isBlank(), "$locale key '$key' is blank")

                val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.sorted().toList()
                val locPlaceholders = placeholderRegex.findAll(locValue).map { it.value }.sorted().toList()
                assertEquals(
                    enPlaceholders,
                    locPlaceholders,
                    "$locale key '$key' placeholder mismatch: EN=$enPlaceholders vs $locale=$locPlaceholders"
                )
            }
        }
    }

    private fun parseStrings(file: File): Map<String, String> {
        assertTrue(file.isFile, "Missing strings file: ${file.path}")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val nameAttr = node.attributes?.getNamedItem("name")?.nodeValue ?: continue
            map[nameAttr] = node.textContent ?: ""
        }
        return map
    }
}
