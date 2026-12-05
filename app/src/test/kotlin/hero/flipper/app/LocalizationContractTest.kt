package hero.flipper.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalizationContractTest {
    @Test fun allLanguagesHaveConsistentSemanticKeysAndCleanPlayIsolation() {
        val folders = File("src/main/res").listFiles()!!.filter { File(it, "catalog.xml").isFile }
        assertEquals(15, folders.size)
        val fullFolders = File("src/full/res").listFiles()!!.filter { File(it, "full-catalog.xml").isFile }
        assertEquals(15, fullFolders.size)

        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val iosOnlyPattern = Regex("""\b(?:iOS|iPhone|Keychain|Siri|App Store|Live Activity)\b""")
        val forbiddenPlayPattern = Regex(
            """badusb_execute|rpc_raw|set_engagement_mode|generate_engagement_report|marauder|proxmark5|Proxmark 5|Flipper Bridge|Hold to arm|Engagement mode|\bDisarm\b|\bENGAGED\b""",
        )
        val legacyHashName = Regex("""^k[0-9a-f]{12}$""")

        var commonReference: Set<String>? = null
        for (folder in folders) {
            val strings = parser.parse(File(folder, "catalog.xml")).getElementsByTagName("string")
            val keys = HashSet<String>()
            for (index in 0 until strings.length) {
                val node = strings.item(index)
                val name = node.attributes.getNamedItem("name").nodeValue
                assertFalse(legacyHashName.matches(name), "Legacy hash resource name in ${folder.name}: $name")
                assertTrue(name.startsWith("fh_"), "Unexpected catalog name in ${folder.name}: $name")
                keys.add(name)

                val text = node.textContent
                assertFalse(Regex("%(?:\\d+\\$)?(?:@|lld|llu)").containsMatchIn(text), text)
                assertFalse(iosOnlyPattern.containsMatchIn(text), "iOS-specific text in ${folder.name}: $text")
                assertFalse(forbiddenPlayPattern.containsMatchIn(text), "Full-edition text in main/${folder.name}: $text")

                if (node.attributes.getNamedItem("formatted")?.nodeValue != "false") {
                    val slots = Regex("%(\\d+)[${'$'}]s").findAll(text).map { it.groupValues[1].toInt() }.maxOrNull() ?: 0
                    val formatted = String.format(text, *Array(slots) { "value" })
                    assertFalse(formatted.contains("%1\$s"), formatted)
                }
            }
            assertTrue(keys.size >= 300)
            if (commonReference == null) commonReference = keys else assertEquals(commonReference, keys, folder.name)

            val android = parser.parse(File(folder, "android.xml")).getElementsByTagName("string")
            assertEquals(15, android.length, folder.name)
            val support = parser.parse(File(folder, "support.xml")).getElementsByTagName("string")
            assertEquals(17, support.length, folder.name)
        }

        var fullReference: Set<String>? = null
        for (folder in fullFolders) {
            val strings = parser.parse(File(folder, "full-catalog.xml")).getElementsByTagName("string")
            val keys = HashSet<String>()
            for (index in 0 until strings.length) {
                val node = strings.item(index)
                val name = node.attributes.getNamedItem("name").nodeValue
                assertFalse(legacyHashName.matches(name), "Legacy hash resource name in full/${folder.name}: $name")
                assertTrue(name.startsWith("fh_"), "Unexpected full-catalog name in ${folder.name}: $name")
                keys.add(name)
            }
            assertTrue(keys.size >= 25)
            if (fullReference == null) fullReference = keys else assertEquals(fullReference, keys, folder.name)
        }
    }
}
