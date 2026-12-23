package `in`.shvms.trackme.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TASK-444: a "—" placeholder is drawn as "—" and read by TalkBack as its description. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp")
class StatGridValueDescriptionTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun `a placeholder value is read as its description`() {
        composeRule.setContent {
            StatGrid(listOf(Stat("Max Speed", "41.2 km/h"), Stat("Elevation Gain", "—", valueDescription = "Unknown")))
        }
        composeRule.onNodeWithText("—").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Unknown").assertIsDisplayed()
        // A value without a description is still read as itself.
        composeRule.onNodeWithText("41.2 km/h").assertIsDisplayed()
    }
}
