package `in`.shvms.trackme.data.local

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.domain.recap.RecapPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RecapPreferencesStoreTest {
    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(RecapPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `reminders default on and persist in dedicated prefs without touching trackme_prefs`() {
        val store = RecapPreferencesStore(context)
        assertTrue(store.remindersEnabled.value)

        store.setRemindersEnabled(false)
        assertFalse(RecapPreferencesStore(context).remindersEnabled.value)

        store.recordNotified(RecapPeriod.MONTH, "2026-12")
        assertEquals("2026-12", RecapPreferencesStore(context).lastNotifiedKey(RecapPeriod.MONTH))

        assertTrue(context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).all.isEmpty())
    }

    // Product 28 Dec: Home's recap card stays away for the recap it was closed for.
    @Test
    fun `closing the Home recap card is kept for that recap across restarts`() {
        val store = RecapPreferencesStore(context)
        assertEquals(null, store.homeCardClosedKey.value)
        store.closeHomeCard("month:1764547200000")
        assertEquals("month:1764547200000", store.homeCardClosedKey.value)
        assertEquals("month:1764547200000", RecapPreferencesStore(context).homeCardClosedKey.value)
        assertTrue(context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).all.isEmpty())
    }
}
