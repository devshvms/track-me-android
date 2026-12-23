package `in`.shvms.trackme.ui.home.components

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TASK-428: the Live Share speed-dial behind `rx_live_controls_v2`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp")
class LiveShareSpeedDialTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()
    private val active = LiveShareState(status = LiveShareStatus.ACTIVE, shareLink = "https://example.test/t/abc", activeViewers = 3)

    private var starts = 0
    private var stops = 0
    private var sends = 0
    private var copies = 0

    private fun show(state: () -> LiveShareState, authenticated: Boolean = true, controlsV2: Boolean = true) {
        composeRule.setContent {
            InteractiveShareLocationButton(
                liveShareState = state(),
                isAuthenticated = authenticated,
                onStartShare = { starts++ },
                onStopShare = { stops++ },
                onSendShare = { sends++ },
                onCopyShare = { copies++ },
                controlsV2 = controlsV2
            )
        }
    }

    private fun openActions() {
        composeRule.onNodeWithContentDescription(strings.sharePin).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun aTapWhileNotSharingStartsSharingWithoutOpeningActions() {
        show({ LiveShareState() })
        openActions()
        assertEquals(1, starts)
        composeRule.onNodeWithText(strings.shareLink).assertDoesNotExist()
    }

    @Test
    fun whileSharingATapOpensTheThreeActionsAndTheViewerStatus() {
        show({ active })
        openActions()
        composeRule.onNodeWithText("3 watching live").assertExists()
        composeRule.onNodeWithText(strings.shareLink).assertExists()
        composeRule.onNodeWithText(strings.copyLink).assertExists()
        composeRule.onNodeWithText(strings.stopSharing).assertExists()
        assertEquals(0, starts)
    }

    @Test
    fun eachActionRunsOnceAndClosesTheSpeedDial() {
        show({ active })
        for ((label, count) in listOf(strings.shareLink to { sends }, strings.copyLink to { copies }, strings.stopSharing to { stops })) {
            openActions()
            composeRule.onNodeWithText(label).performClick()
            composeRule.waitForIdle()
            assertEquals(label, 1, count())
            composeRule.onNodeWithText(label).assertDoesNotExist()
        }
        assertEquals(0, starts)
    }

    @Test
    fun screenReadersGoStatusShareCopyStop() {
        show({ active })
        openActions()
        fun index(label: String): Float =
            composeRule.onNodeWithText(label).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.TraversalIndex) ?: 0f
        // Each action row is one merged button carrying its index. The status chip keeps index 0,
        // so it is read before them even though Stop is drawn above Copy and Share.
        assertEquals(listOf(1f, 2f, 3f), listOf(strings.shareLink, strings.copyLink, strings.stopSharing).map(::index))
        assertTrue(index("3 watching live") < index(strings.shareLink))
    }

    @Test
    fun theStackIsStopCopyShareTopToBottomWithTheExtraGapAboveCopy() {
        show({ active })
        openActions()
        fun bounds(label: String) = composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        val stop = bounds(strings.stopSharing)
        val copy = bounds(strings.copyLink)
        val share = bounds(strings.shareLink)
        val status = bounds("3 watching live")
        assertTrue(status.bottom <= stop.top && stop.bottom <= copy.top && copy.bottom <= share.top)
        // Stop sits farther from the others: the 8 dp spacing plus its own extra 8 dp.
        val extra = (copy.top - stop.bottom) - (share.top - copy.bottom)
        val eightDp = with(composeRule.density) { 8.dp.toPx() }
        assertEquals(eightDp, extra, 1f)
    }

    @Test
    fun actionCaptionsAre14sp() {
        show({ active })
        openActions()
        for (label in listOf(strings.stopSharing, strings.copyLink, strings.shareLink)) {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(label).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertEquals("$label caption size", 14.sp, layouts.single().layoutInput.style.fontSize)
        }
    }

    @Test
    fun signedOutTheButtonIsDisabled() {
        show({ LiveShareState() }, authenticated = false)
        composeRule.onNodeWithContentDescription(strings.liveShareAuthRequired).assertIsNotEnabled()
    }

    @Test
    fun aShareThatJustStartedOpensTheActionsAndCopiesTheLinkOnce() {
        var state by mutableStateOf(LiveShareState(status = LiveShareStatus.STARTING))
        show({ state })
        composeRule.waitForIdle()
        state = active
        composeRule.waitForIdle()
        assertEquals(1, copies)
        composeRule.onNodeWithText(strings.stopSharing).assertExists()
        state = LiveShareState()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(strings.stopSharing).assertDoesNotExist()
        assertEquals(1, copies)
    }

    @Test
    fun withTheFlagOffTheShippedControlIsUnchanged() {
        show({ active }, controlsV2 = false)
        // The shipped button draws its icon from text glyphs; the speed-dial never does.
        composeRule.onNodeWithText("((").assertExists()
    }

    @Test
    fun withTheFlagOnThereAreNoTextGlyphs() {
        show({ active })
        composeRule.onNodeWithText("((").assertDoesNotExist()
    }
}
