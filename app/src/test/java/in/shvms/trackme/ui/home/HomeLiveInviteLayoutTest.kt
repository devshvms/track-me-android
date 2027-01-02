package `in`.shvms.trackme.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.WatcherInboxInvite
import `in`.shvms.trackme.domain.gamification.GamificationLedger
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.domain.home.RecentActivity
import `in`.shvms.trackme.domain.home.WeeklyBucket
import `in`.shvms.trackme.domain.model.RidePersona
import java.time.LocalDate
import java.time.ZoneId
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.world.ClassicSwitch
import `in`.shvms.trackme.ui.world.WorldHomeScreen
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLiveInviteLayoutTest {
    @get:Rule val rule = createRobolectricComposeRule()

    private val nehaInvite = WatcherInboxInvite(
        sessionId = "sess-neha-demo",
        shareUrl = "https://trackme.shvms.in/live/sess-neha-demo",
        riderName = "Neha",
        startedAt = Instant.parse("2026-12-27T15:00:00Z"),
        expiresAt = Instant.parse("2026-12-27T17:00:00Z"),
    )

    private fun sampleSummary() = HomeDashboardSummary(
        currentWeek = WeeklyBucket(
            weekStartEpochDay = LocalDate.of(2026, 12, 21).toEpochDay(),
            activityCount = 2,
            distanceMeters = 24_600.0,
            activeDurationMillis = 102L * 60_000L,
            distanceByPersona = emptyList(),
        ),
        lifetimeActivityCount = 8,
        lifetimeDistanceMeters = 84_200.0,
        lifetimeActiveDurationMillis = 164L * 60_000L,
        gamificationActivityCount = 8,
        gamificationActiveDurationMillis = 164L * 60_000L,
        levelAchievements = GamificationLedger.derive(emptyList()),
        displayStreakWeeks = 2,
        latestActivity = RecentActivity(
            localId = 42L,
            persona = RidePersona.CYCLING,
            startedAtEpochMillis = LocalDate.of(2026, 12, 22)
                .atTime(9, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli(),
            distanceMeters = 12_400.0,
            activeDurationMillis = 36L * 60_000L,
            avgSpeedMps = 5.7,
            hasRoute = false,
        ),
        weeklyBuckets = listOf(
            WeeklyBucket(LocalDate.of(2026, 12, 21).toEpochDay(), 2, 24_600.0, 102 * 60_000L, emptyList()),
        ),
        personaCounts = emptyList(),
        insight = null,
    )

    // Review screenshots go to the module's build folder (the test's working directory), so the
    // tests also run on CI runners, where a path on a developer's machine does not exist.
    private fun outDir(): File = File("build/test-screens/p0-2054").apply { mkdirs() }

    private fun savePng(name: String) {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.first()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        FileOutputStream(File(outDir(), name)).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun `classic home with switch keeps 12dp gap above live invite card`() {
        val strings = AppStrings()
        rule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                MaterialTheme {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color.White),
                    ) {
                        // Simulate a 28dp status bar so the rendered PNG reflects real spacing.
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .background(Color(0xFFE2E8F0))
                                .testTag("mock_status_bar"),
                        )
                        Box(Modifier.testTag("switch_wrap")) {
                            ClassicSwitch("en", false, {}, {})
                        }
                        HomeDashboardScreen(
                            summary = sampleSummary(),
                            routePoints = emptyList(),
                            isSummaryResolved = true,
                            isReconciling = false,
                            groupActive = false,
                            groupMemberCount = 0,
                            syncNeedsAction = false,
                            isOffline = false,
                            locationPermissionRevoked = false,
                            imperial = false,
                            onOpenRecent = { _, _ -> },
                            onOpenHistory = {},
                            onOpenCommunity = {},
                            onOpenProgress = {},
                            onOpenGroupMap = {},
                            onCreateGroup = {},
                            onJoinGroup = {},
                            onOpenSettings = {},
                            onDismissPermissionNotice = {},
                            rxLiveRide = true,
                            liveRideState = LiveRideState(),
                            watcherInboxInvite = nehaInvite,
                            classicLayoutOn = true,
                            applyStatusBarsPadding = false,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val switchBottom = rule.onNodeWithTag("switch_wrap").getUnclippedBoundsInRoot().bottom.value
        val inviteTop = rule.onNodeWithTag("live_ride_invite_card").getUnclippedBoundsInRoot().top.value
        assertTrue("invite top ($inviteTop) must sit >= 12dp below switch bottom ($switchBottom)", inviteTop >= switchBottom + 11.5f)
        savePng("android_classic_with_switch_invite.png")
    }

    @Test
    fun `classic home without switch clears status bar by 12dp above live invite card`() {
        val strings = AppStrings()
        rule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                MaterialTheme {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Color.White),
                    ) {
                        // Mirrors HomeScreen's outer Column statusBarsPadding() when ClassicSwitch is absent.
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .background(Color(0xFFE2E8F0))
                                .testTag("mock_status_bar"),
                        )
                        HomeDashboardScreen(
                            summary = sampleSummary(),
                            routePoints = emptyList(),
                            isSummaryResolved = true,
                            isReconciling = false,
                            groupActive = false,
                            groupMemberCount = 0,
                            syncNeedsAction = false,
                            isOffline = false,
                            locationPermissionRevoked = false,
                            imperial = false,
                            onOpenRecent = { _, _ -> },
                            onOpenHistory = {},
                            onOpenCommunity = {},
                            onOpenProgress = {},
                            onOpenGroupMap = {},
                            onCreateGroup = {},
                            onJoinGroup = {},
                            onOpenSettings = {},
                            onDismissPermissionNotice = {},
                            rxLiveRide = true,
                            liveRideState = LiveRideState(),
                            watcherInboxInvite = nehaInvite,
                            classicLayoutOn = true,
                            applyStatusBarsPadding = false,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val statusBottom = rule.onNodeWithTag("mock_status_bar").getUnclippedBoundsInRoot().bottom.value
        val inviteTop = rule.onNodeWithTag("live_ride_invite_card").getUnclippedBoundsInRoot().top.value
        assertTrue("invite top ($inviteTop) must sit >= 12dp below status bar ($statusBottom)", inviteTop >= statusBottom + 11.5f)
        savePng("android_classic_no_switch_invite.png")
    }

    @Test
    fun `world 2027 home renders live invite card under top row and hides it when cleared`() {
        val strings = AppStrings()
        var currentInvite by mutableStateOf<WatcherInboxInvite?>(nehaInvite)
        rule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                MaterialTheme {
                    WorldHomeScreen(
                        summary = sampleSummary(),
                        resolved = true,
                        language = "en",
                        motion = false,
                        mode = "Walk",
                        onStart = {},
                        onMode = {},
                        onHistory = {},
                        onSelectWorld = {},
                        imperial = false,
                        onSettings = {},
                        onProgress = {},
                        watcherInboxInvite = currentInvite,
                        rxLiveRide = true,
                    )
                }
            }
        }
        rule.waitUntil(10_000) {
            runCatching {
                rule.onNodeWithText("Neha", substring = true).assertIsDisplayed()
            }.isSuccess
        }
        val switchBottom = rule.onNodeWithContentDescription("2027").getUnclippedBoundsInRoot().bottom.value
        val inviteTop = rule.onNodeWithTag("live_ride_invite_card").getUnclippedBoundsInRoot().top.value
        assertTrue("world invite top ($inviteTop) must sit >= 12dp below 2026/2027 switch ($switchBottom)", inviteTop >= switchBottom + 11.5f)
        savePng("android_world_2027_invite.png")

        currentInvite = null
        rule.waitForIdle()
        rule.onNodeWithText("Neha", substring = true).assertDoesNotExist()
    }

    @Test
    fun `world 2027 home hides live ride invite card when rxLiveRide is off`() {
        val strings = AppStrings()
        rule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                MaterialTheme {
                    WorldHomeScreen(
                        summary = sampleSummary(),
                        resolved = true,
                        language = "en",
                        motion = false,
                        mode = "Walk",
                        onStart = {},
                        onMode = {},
                        onHistory = {},
                        onSelectWorld = {},
                        imperial = false,
                        onSettings = {},
                        onProgress = {},
                        watcherInboxInvite = nehaInvite,
                        rxLiveRide = false,
                    )
                }
            }
        }
        rule.waitUntil(10_000) {
            runCatching {
                rule.onNodeWithText("Sunflower Fields").assertIsDisplayed()
            }.isSuccess
        }
        rule.onNodeWithText("Neha", substring = true).assertDoesNotExist()
    }
}
