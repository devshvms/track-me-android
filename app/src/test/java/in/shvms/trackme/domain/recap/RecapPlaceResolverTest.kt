package `in`.shvms.trackme.domain.recap

import android.app.Application
import android.content.Context
import android.location.Address
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.w3c.dom.Element
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RecapPlaceResolverTest {
    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `rounds to 1 km, caches result, and never touches trackme_prefs`() = runBlocking {
        var calls = 0
        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val resolver = RecapPlaceResolver(prefs) { _, _, locale ->
            calls++
            Address(locale).apply {
                locality = "Rishikesh"
                countryCode = "IN"
                countryName = "India"
            }
        }

        val first = resolver.resolve(30.08694, 78.26761, "en")
        assertEquals("Rishikesh", first.city)
        assertEquals("IN", first.countryCode)
        assertEquals(1, calls)

        // Nearby coordinate rounding to same 0.01 deg bucket hits cache
        val second = resolver.resolve(30.08811, 78.26902, "en")
        assertEquals("Rishikesh", second.city)
        assertEquals(1, calls)

        assertTrue(context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `lookup failure returns null city rather than Unknown or coordinates`() = runBlocking {
        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val resolver = RecapPlaceResolver(prefs) { _, _, _ -> null }
        val result = resolver.resolve(28.6139, 77.2090, "en")
        assertNull(result.city)
        assertNull(result.countryCode)
    }

    @Test
    fun `flag emoji converts ISO alpha-2 codes and ignores invalid input`() {
        assertEquals("🇮🇳", RecapPlaceResolver.flagEmojiForCountryCode("in"))
        assertEquals("🇳🇵", RecapPlaceResolver.flagEmojiForCountryCode("NP"))
        assertEquals("", RecapPlaceResolver.flagEmojiForCountryCode("IND"))
        assertEquals("", RecapPlaceResolver.flagEmojiForCountryCode(null))
    }

    @Test
    fun `place cache preferences are excluded from cloud backup and device transfer rules`() {
        val expectedFile = "${RecapPlaceResolver.PREFS_NAME}.xml"
        val backupXml = resolveSourceFile("app/src/main/res/xml/backup_rules.xml")
        val extractionXml = resolveSourceFile("app/src/main/res/xml/data_extraction_rules.xml")
        val manifestXml = resolveSourceFile("app/src/main/AndroidManifest.xml")

        val manifestText = manifestXml.readText()
        assertTrue(manifestText.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue(manifestText.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))

        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val backupDoc = parser.parse(backupXml)
        assertTrue(
            "backup_rules.xml must exclude $expectedFile",
            hasSharedPrefExclude(backupDoc.documentElement, expectedFile),
        )

        val extractionDoc = parser.parse(extractionXml)
        val cloudBackup = extractionDoc.getElementsByTagName("cloud-backup").item(0) as? Element
        val deviceTransfer = extractionDoc.getElementsByTagName("device-transfer").item(0) as? Element
        assertTrue(
            "data_extraction_rules.xml <cloud-backup> must exclude $expectedFile",
            cloudBackup != null && hasSharedPrefExclude(cloudBackup, expectedFile),
        )
        assertTrue(
            "data_extraction_rules.xml <device-transfer> must exclude $expectedFile",
            deviceTransfer != null && hasSharedPrefExclude(deviceTransfer, expectedFile),
        )
    }

    private fun hasSharedPrefExclude(container: Element, prefFile: String): Boolean {
        val excludes = container.getElementsByTagName("exclude")
        for (i in 0 until excludes.length) {
            val node = excludes.item(i) as? Element ?: continue
            if (node.getAttribute("domain") == "sharedpref" && node.getAttribute("path") == prefFile) {
                return true
            }
        }
        return false
    }

    private fun resolveSourceFile(relative: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf(File::exists)?.let { return it }
            File(dir, relative.removePrefix("app/")).takeIf(File::exists)?.let { return it }
            dir = dir.parentFile
        }
        throw AssertionError("Source file not found: $relative")
    }
}
