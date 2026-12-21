package `in`.shvms.trackme.ui.achievements

import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementLabelsTest {

    @Test
    fun `every award has its own name in every language`() {
        for (code in SUPPORTED_LANGUAGE_CODES) {
            val strings = getAppStrings(code)
            val names = AchievementType.entries.map { strings.achievementName(it) }
            assertTrue(code, names.all { it.isNotBlank() })
            assertEquals(code, names.size, names.toSet().size)
        }
    }

    @Test
    fun `only runs and walks get the earned heading`() {
        val strings = getAppStrings("en")
        assertEquals("Earned on this run", strings.earnedOnThisActivity(RidePersona.RUN))
        assertEquals("Earned on this walk", strings.earnedOnThisActivity(RidePersona.WALK))
        assertNull(strings.earnedOnThisActivity(RidePersona.CYCLING))
    }
}
