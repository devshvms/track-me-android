package `in`.shvms.trackme.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeekSummarySheetTest {
    @get:Rule val rule = createRobolectricComposeRule()

    @Test
    fun `week sheet strings exist and are translated across all 7 languages`() {
        val en = getAppStrings("en")
        assertEquals("%1\$d of %2\$d trips done", en.weekSheetDone)
        assertEquals("Weekly goal", en.weekSheetGoal)
        assertEquals("How many trips do you want to take each week?", en.weekSheetGoalAsk)
        assertEquals("Fewer trips", en.weekSheetGoalLess)
        assertEquals("More trips", en.weekSheetGoalMore)
        assertEquals("%1\$d trip a week", en.weekSheetGoalValueOne)
        assertEquals("%1\$d trips a week", en.weekSheetGoalValueOther)
        assertEquals("Your weekly goal resets every Monday.", en.weekSheetResets)
        assertEquals("回数を増やす", getAppStrings("ja").weekSheetGoalMore)

        for (lang in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(lang)
            assertTrue("weekSheetDone blank in $lang", s.weekSheetDone.isNotBlank())
            assertTrue("weekSheetGoal blank in $lang", s.weekSheetGoal.isNotBlank())
            assertTrue("weekSheetGoalAsk blank in $lang", s.weekSheetGoalAsk.isNotBlank())
            assertTrue("weekSheetGoalLess blank in $lang", s.weekSheetGoalLess.isNotBlank())
            assertTrue("weekSheetGoalMore blank in $lang", s.weekSheetGoalMore.isNotBlank())
            assertTrue("weekSheetGoalValueOne blank in $lang", s.weekSheetGoalValueOne.isNotBlank())
            assertTrue("weekSheetGoalValueOther blank in $lang", s.weekSheetGoalValueOther.isNotBlank())
            assertTrue("weekSheetResets blank in $lang", s.weekSheetResets.isNotBlank())
            if (lang != "en") {
                assertFalse("weekSheetDone English in $lang", s.weekSheetDone == en.weekSheetDone)
                assertFalse("weekSheetGoal English in $lang", s.weekSheetGoal == en.weekSheetGoal)
                assertFalse("weekSheetGoalAsk English in $lang", s.weekSheetGoalAsk == en.weekSheetGoalAsk)
                assertFalse("weekSheetResets English in $lang", s.weekSheetResets == en.weekSheetResets)
            }
        }
    }

    @Test
    fun `formatWeekDateRange anchors Monday through Sunday for both Monday and Sunday inputs`() {
        val mondayMillis = LocalDate.of(2026, 12, 28).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val sundayMillis = LocalDate.of(2027, 1, 3).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val monRange = formatWeekDateRange(Locale.UK, mondayMillis)
        val sunRange = formatWeekDateRange(Locale.UK, sundayMillis)
        assertEquals(monRange, sunRange)
        assertTrue("Expected 28 Dec and 3 Jan in $monRange", monRange.contains("28") && monRange.contains("Dec") && monRange.contains("3") && monRange.contains("Jan"))
    }

    @Test
    fun `subtitle uses nudge singular, plural, and goal-done copy`() {
        val en = AppStrings()
        assertEquals("2 more trips complete this week", formatWeekSheetSubtitle(1, 3, en, Locale.UK))
        assertEquals("One more trip completes this week", formatWeekSheetSubtitle(2, 3, en, Locale.UK))
        assertEquals("This week's goal is done", formatWeekSheetSubtitle(3, 3, en, Locale.UK))
        assertEquals("This week's goal is done", formatWeekSheetSubtitle(5, 3, en, Locale.UK))
    }

    @Test
    fun `stepper updates goal cleanly, clamps 1 to 7, and Done dismisses`() {
        val en = AppStrings()
        var dismissed = 0
        var lastGoal = 3
        rule.setContent {
            var goal by remember { mutableIntStateOf(3) }
            WeekSummarySheetContent(
                tripsDone = 2,
                goal = goal,
                distanceMeters = 24_600.0,
                activeDurationMillis = 102 * 60_000L,
                imperial = false,
                strings = en,
                darkSurface = true,
                onSelectGoal = {
                    goal = it
                    lastGoal = it
                },
                onDismiss = { dismissed++ },
                locale = Locale.UK,
            )
        }
        rule.onNodeWithText("2/3").assertIsDisplayed()
        rule.onNodeWithText("2 of 3 trips done").assertIsDisplayed()
        rule.onNodeWithText("One more trip completes this week").assertIsDisplayed()
        rule.onNodeWithText("3 trips a week").assertIsDisplayed()
        rule.onNodeWithText("Your weekly goal resets every Monday.").assertIsDisplayed()

        // Down to 1: singular label + minus disabled.
        rule.onNodeWithContentDescription(en.weekSheetGoalLess).performClick().performClick()
        assertEquals(1, lastGoal)
        rule.onNodeWithText("1 trip a week").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.weekSheetGoalLess).assertIsNotEnabled()
        rule.onNodeWithContentDescription(en.weekSheetGoalMore).assertIsEnabled()

        // Up to 7: plus disabled.
        repeat(6) { rule.onNodeWithContentDescription(en.weekSheetGoalMore).performClick() }
        assertEquals(7, lastGoal)
        rule.onNodeWithText("7 trips a week").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.weekSheetGoalMore).assertIsNotEnabled()
        assertEquals(0, dismissed)

        rule.onNodeWithText(en.done).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `capture dark week sheet screenshot for side-by-side review`() {
        captureWeekSheet(dark = true, fileName = "week_sheet_dark.png")
    }

    @Test
    fun `capture light week sheet screenshot for side-by-side review`() {
        captureWeekSheet(dark = false, fileName = "week_sheet_light.png")
    }

    private fun captureWeekSheet(dark: Boolean, fileName: String) {
        val en = AppStrings()
        val mondayMillis = LocalDate.of(2026, 12, 28).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val outDir = File("build/test-screens/week-sheet").apply { mkdirs() }
        lateinit var hostView: View
        rule.setContent {
            hostView = LocalView.current
            androidx.compose.foundation.layout.Box(Modifier.width(390.dp)) {
                WeekSummarySheetContent(
                    tripsDone = 2,
                    goal = 3,
                    distanceMeters = 24_600.0,
                    activeDurationMillis = 102 * 60_000L,
                    imperial = false,
                    strings = en,
                    darkSurface = dark,
                    onSelectGoal = {},
                    onDismiss = {},
                    locale = Locale.UK,
                    nowMillis = mondayMillis,
                )
            }
        }
        rule.waitForIdle()
        val bmp = Bitmap.createBitmap(hostView.width.coerceAtLeast(1), hostView.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        hostView.draw(canvas)
        FileOutputStream(File(outDir, fileName)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > 0 && bmp.height > 0)
    }
}
