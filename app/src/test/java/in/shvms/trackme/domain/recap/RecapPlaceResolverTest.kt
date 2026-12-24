package `in`.shvms.trackme.domain.recap

import android.app.Application
import android.content.Context
import android.location.Address
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
}
