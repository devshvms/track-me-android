package `in`.shvms.trackme.ui.live

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import `in`.shvms.trackme.data.remote.LiveRideRole
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.LiveSessionSnapshot
import `in`.shvms.trackme.data.remote.LiveViewerPoint
import `in`.shvms.trackme.data.remote.TrustedWatcher
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCounts
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideMetadata
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * TASK-468 parity test against `#artboard-LiveShare`, `#artboard-LiveJoin`, and
 * `STRINGS_1.9.8_LIVE_RIDE.md`. Saves light & dark renders under `build/live-ride-renders/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveRideSheetsParityTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()
    private val sampleToken = "AbCdEfGhIjKlMnOpQrStUv"
    private val sampleFullUrl = "https://trackme.shvms.in/live/8f3k2q#$sampleToken"
    private val sampleWatchOnlyUrl = "https://trackme.shvms.in/live/8f3k2q"

    @Test
    fun `share sheet strips token when join toggle is off, gates notify switch, and renders light and dark`() {
        var dark by mutableStateOf(false)
        var notifyOnEnd by mutableStateOf(true)
        var allowJoin by mutableStateOf(true)
        var copiedUrl: String? = null
        var sharedUrl: String? = null
        val watchers = listOf(
            TrustedWatcher(uid = "w1", displayName = "Maya"),
            TrustedWatcher(uid = "w2", displayName = "Rohan"),
        )
        val activeState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.HOST,
            sessionId = "8f3k2q",
            groupId = "grp_1",
            activity = LiveRideActivity.WALK,
            shareLink = sampleFullUrl,
            ridersCount = 2,
            watchersCount = 3,
            notifiedWatchersCount = 2,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = if (dark) 2 else 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = activeState,
                            activity = LiveRideActivity.WALK,
                            isAuthenticated = true,
                            isRecordingActive = true,
                            trustedWatchers = watchers,
                            notifyWatchersOnEnd = notifyOnEnd,
                            notifiedWatchersCount = activeState.notifiedWatchersCount,
                            allowJoin = allowJoin,
                            onToggleAllowJoin = { allowJoin = it },
                            onToggleNotifyWatchersOnEnd = { notifyOnEnd = it },
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = { sharedUrl = it },
                            onCopyLink = { copiedUrl = it },
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }

        // Capture light & dark renders before toggling state
        val out = File("build/live-ride-renders").apply { mkdirs() }
        for (isDark in listOf(false, true)) {
            dark = isDark
            composeRule.waitForIdle()
            val bmp = drawRootWindow()
            assertTrue("non-blank render", bmp.width > 0 && bmp.height > 0)
            FileOutputStream(File(out, if (isDark) "android_live_share_dark.png" else "android_live_share_light.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        dark = false
        composeRule.waitForIdle()

        // Core copy & privacy invariant (#token never displayed visually)
        composeRule.onNodeWithText("Share this ride").assertIsDisplayed()
        composeRule.onNodeWithText("trackme.shvms.in/live/8f3k2q").assertIsDisplayed()
        composeRule.onNodeWithText("2 people get a notice when you stop").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("2 walking").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("3 watching").assertIsDisplayed()

        // Copy & Share carry full URL when "Let friends join" is ON
        composeRule.onNodeWithTag("live_share_copy_button").performClick()
        assertEquals(sampleFullUrl, copiedUrl)
        composeRule.onNodeWithText("Link copied").assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_link_button").performClick()
        assertEquals(sampleFullUrl, sharedUrl)

        // Turning "Let friends join" OFF strips #token from Copy & Share and switches to watch-only copy
        composeRule.onNodeWithTag("live_share_allow_join_switch").performClick()
        composeRule.onNodeWithText(strings.liveShareBodyWatchOnly).assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_copy_button").performClick()
        assertEquals(sampleWatchOnlyUrl, copiedUrl)
        composeRule.onNodeWithTag("live_share_link_button").performClick()
        assertEquals(sampleWatchOnlyUrl, sharedUrl)

        // Mid-ride notify switch delegates to callback
        composeRule.onNodeWithTag("live_share_notify_switch").performClick()
        assertFalse(notifyOnEnd)

        // Manage trusted watchers expands inline
        composeRule.onNodeWithTag("live_share_manage_watchers").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Maya").assertIsDisplayed()
        composeRule.onNodeWithText("Rohan").assertIsDisplayed()
    }

    @Test
    fun `share sheet hides notify switch when no trusted watchers exist`() {
        val activeState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.HOST,
            sessionId = "8f3k2q",
            activity = LiveRideActivity.CYCLE,
            shareLink = sampleFullUrl,
            ridersCount = 1,
            watchersCount = 0,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = activeState,
                            activity = LiveRideActivity.CYCLE,
                            isAuthenticated = true,
                            isRecordingActive = true,
                            trustedWatchers = emptyList(),
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("live_share_notify_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("live_share_manage_watchers").assertIsDisplayed()
    }

    @Test
    fun `share sheet counts only autoNotify watchers pre-start and hides row when zero`() {
        var watchers by mutableStateOf(
            listOf(
                TrustedWatcher(uid = "w1", displayName = "Maya", autoNotify = true),
                TrustedWatcher(uid = "w2", displayName = "Rohan", autoNotify = false),
                TrustedWatcher(uid = "w3", displayName = "Tara", autoNotify = false),
            ),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = LiveRideState(),
                            activity = LiveRideActivity.CYCLE,
                            isAuthenticated = true,
                            isRecordingActive = false,
                            trustedWatchers = watchers,
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("1 person gets a notice when you stop").assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_notify_switch").assertIsDisplayed()

        watchers = watchers.map { it.copy(autoNotify = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_share_notify_switch").assertDoesNotExist()
    }

    @Test
    fun `share sheet active live mode uses notifiedWatchersCount and hides row when zero`() {
        var notifiedCount by mutableStateOf(1)
        val watchers = listOf(
            TrustedWatcher(uid = "w1", displayName = "Maya", autoNotify = true),
            TrustedWatcher(uid = "w2", displayName = "Rohan", autoNotify = true),
            TrustedWatcher(uid = "w3", displayName = "Tara", autoNotify = true),
        )
        val activeState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.HOST,
            sessionId = "8f3k2q",
            activity = LiveRideActivity.WALK,
            shareLink = sampleFullUrl,
            ridersCount = 1,
            watchersCount = 0,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = activeState.copy(notifiedWatchersCount = notifiedCount),
                            activity = LiveRideActivity.WALK,
                            isAuthenticated = true,
                            isRecordingActive = true,
                            trustedWatchers = watchers,
                            notifiedWatchersCount = notifiedCount,
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("1 person gets a notice when you stop").assertIsDisplayed()

        notifiedCount = 0
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_share_notify_switch").assertDoesNotExist()
    }

    @Test
    fun `share sheet preserves allowJoin off across unmount and remount`() {
        var mounted by mutableStateOf(true)
        var allowJoin by mutableStateOf(true)
        var copiedUrl: String? = null
        var sharedUrl: String? = null
        val activeState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.HOST,
            sessionId = "8f3k2q",
            activity = LiveRideActivity.WALK,
            shareLink = sampleFullUrl,
            ridersCount = 1,
            watchersCount = 1,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    if (mounted) {
                        Surface(modifier = Modifier.fillMaxWidth()) {
                            LiveRideShareSheetContent(
                                liveRideState = activeState.copy(allowsJoining = allowJoin),
                                activity = LiveRideActivity.WALK,
                                isAuthenticated = true,
                                isRecordingActive = true,
                                trustedWatchers = emptyList(),
                                allowJoin = allowJoin,
                                onToggleAllowJoin = { allowJoin = it },
                                onDismiss = {},
                                onStartLiveRide = { _, _ -> },
                                onStopOrLeave = {},
                                onShareLink = { sharedUrl = it },
                                onCopyLink = { copiedUrl = it },
                                onInviteWatcher = {},
                                onToggleWatcherAutoNotify = { _, _ -> },
                                onRemoveWatcher = {},
                            )
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("live_share_allow_join_switch").performClick()
        assertFalse(allowJoin)

        // Unmount then remount (simulates closing and reopening sheet during the same ride).
        mounted = false
        composeRule.waitForIdle()
        mounted = true
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("live_share_copy_button").performClick()
        assertEquals(sampleWatchOnlyUrl, copiedUrl)
        composeRule.onNodeWithTag("live_share_link_button").performClick()
        assertEquals(sampleWatchOnlyUrl, sharedUrl)
    }

    @Test
    fun `join sheet shows minutes subtitle, icon counts, watch and join buttons, and renders light and dark`() {
        var dark by mutableStateOf(false)
        var watchedId: String? = null
        var joinedActivity: LiveRideActivity? = null
        val startMs = 1_798_260_000_000L
        val nowMs = startMs + 18 * 60_000L
        val startIso = java.time.Instant.ofEpochMilli(startMs).toString()
        val snapshot = LiveSessionSnapshot(
            sessionId = "8f3k2q",
            username = "Neha Rao",
            status = "active",
            startedAt = startIso,
            stopReason = null,
            endReason = null,
            endedAt = null,
            destination = null,
            deadlineAt = null,
            lastLocation = null,
            path = listOf(
                LiveViewerPoint(12.950, 77.590),
                LiveViewerPoint(12.968, 77.596),
                LiveViewerPoint(12.982, 77.606),
                LiveViewerPoint(13.001, 77.612),
            ),
            liveRide = LiveRideMetadata(
                activity = LiveRideActivity.CYCLE,
                counts = LiveRideCounts(riders = 2, watchers = 4),
            ),
        )
        val invite = LiveRideDeepLink(sessionId = "8f3k2q", inviteToken = sampleToken)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = if (dark) 2 else 1) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        LiveRideJoinSheetContent(
                            invite = invite,
                            activity = LiveRideActivity.CYCLE,
                            snapshot = snapshot,
                            ridersCount = 2,
                            watchersCount = 4,
                            imperial = false,
                            isFetchingPreview = false,
                            sessionEndedOrMissing = false,
                            isAuthenticated = true,
                            isJoining = false,
                            errorMessage = null,
                            nowEpochMillis = nowMs,
                            onDismiss = {},
                            onWatch = { watchedId = it },
                            onJoin = { act, _ -> joinedActivity = act },
                            onSignIn = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val out = File("build/live-ride-renders").apply { mkdirs() }
        for (isDark in listOf(false, true)) {
            dark = isDark
            composeRule.waitForIdle()
            val bmp = drawRootWindow()
            FileOutputStream(File(out, if (isDark) "android_live_join_dark.png" else "android_live_join_light.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        dark = false
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Neha's live ride").assertIsDisplayed()
        composeRule.onNodeWithText("Cycling · 18 min ·", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("2 riding").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("4 watching").assertIsDisplayed()
        composeRule.onNodeWithText("Joining starts your own recording", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("live_join_watch_button").performClick()
        assertEquals("8f3k2q", watchedId)
        composeRule.onNodeWithTag("live_join_primary_button").performClick()
        assertEquals(LiveRideActivity.CYCLE, joinedActivity)
    }

    @Test
    fun `join sheet handles watch-only, no-name, and ended states`() {
        var ended by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        LiveRideJoinSheetContent(
                            invite = LiveRideDeepLink(sessionId = "8f3k2q"),
                            activity = LiveRideActivity.WALK,
                            snapshot = null,
                            ridersCount = null,
                            watchersCount = null,
                            imperial = false,
                            isFetchingPreview = false,
                            sessionEndedOrMissing = ended,
                            isAuthenticated = false,
                            isJoining = false,
                            errorMessage = null,
                            onDismiss = {},
                            onWatch = {},
                            onJoin = { _, _ -> },
                            onSignIn = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Live walk").assertIsDisplayed()
        composeRule.onNodeWithTag("live_join_watch_only_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("live_join_watch_button").assertIsDisplayed()
        composeRule.onNodeWithTag("live_join_primary_button").assertDoesNotExist()

        ended = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_join_ended_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("live_join_watch_button").assertDoesNotExist()
    }

    @Test
    fun `joined rider share sheet shows link, counts, and leave only without host controls`() {
        val joinedState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.JOINED_RIDER,
            sessionId = "8f3k2q",
            groupId = "grp_1",
            activity = LiveRideActivity.CYCLE,
            shareLink = sampleFullUrl,
            ridersCount = 2,
            watchersCount = 3,
            notifiedWatchersCount = 2,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = joinedState,
                            activity = LiveRideActivity.CYCLE,
                            isAuthenticated = true,
                            isRecordingActive = true,
                            trustedWatchers = listOf(TrustedWatcher(uid = "w1", displayName = "Maya")),
                            notifyWatchersOnEnd = true,
                            notifiedWatchersCount = 2,
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("trackme.shvms.in/live/8f3k2q").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("2 riding").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("3 watching").assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_stop_button").assertIsDisplayed()
        composeRule.onNodeWithText(strings.liveRideLeaveSession).assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_allow_join_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("live_share_notify_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("live_share_manage_watchers").assertDoesNotExist()
    }

    @Test
    fun `watch-only host share sheet hides let friends join switch and keeps manage watchers`() {
        val watchOnlyState = LiveRideState(
            status = LiveRideStatus.ACTIVE,
            role = LiveRideRole.HOST,
            sessionId = "8f3k2q",
            groupId = null,
            activity = LiveRideActivity.WALK,
            shareLink = sampleWatchOnlyUrl,
            ridersCount = 1,
            watchersCount = 2,
            notifiedWatchersCount = 0,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = watchOnlyState,
                            activity = LiveRideActivity.WALK,
                            isAuthenticated = true,
                            isRecordingActive = true,
                            trustedWatchers = emptyList(),
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("trackme.shvms.in/live/8f3k2q").assertIsDisplayed()
        composeRule.onNodeWithText(strings.liveShareBodyWatchOnly).assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_allow_join_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("live_share_manage_watchers").assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_stop_button").assertIsDisplayed()
    }

    @Test
    fun `pre-start sheet switches to watch-only body copy when let friends join is toggled off`() {
        var allowJoin by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Surface(modifier = Modifier.fillMaxWidth()) {
                        LiveRideShareSheetContent(
                            liveRideState = LiveRideState(),
                            activity = LiveRideActivity.CYCLE,
                            isAuthenticated = true,
                            isRecordingActive = false,
                            trustedWatchers = emptyList(),
                            allowJoin = allowJoin,
                            onToggleAllowJoin = { allowJoin = it },
                            onDismiss = {},
                            onStartLiveRide = { _, _ -> },
                            onStopOrLeave = {},
                            onShareLink = {},
                            onCopyLink = {},
                            onInviteWatcher = {},
                            onToggleWatcherAutoNotify = { _, _ -> },
                            onRemoveWatcher = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText(strings.liveShareBodyRide).assertIsDisplayed()
        composeRule.onNodeWithTag("live_share_allow_join_switch").performClick()
        composeRule.onNodeWithText(strings.liveShareBodyWatchOnly).assertIsDisplayed()
    }

    @Test
    fun `formatLiveRideShareMessage uses watch-only copy without valid join token`() {
        assertEquals(
            "Join or watch my live ride on TrackMe: $sampleFullUrl",
            formatLiveRideShareMessage(LiveRideActivity.CYCLE, sampleFullUrl, strings),
        )
        assertEquals(
            "Watch me live on the map: $sampleWatchOnlyUrl",
            formatLiveRideShareMessage(LiveRideActivity.CYCLE, sampleWatchOnlyUrl, strings),
        )
    }

    private fun drawRootWindow(): Bitmap {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.first()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        return bitmap
    }
}
