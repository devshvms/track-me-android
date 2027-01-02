package `in`.shvms.trackme.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.data.remote.FeatureFlagsManager
import `in`.shvms.trackme.domain.home.ClassicHomeLayout
import `in`.shvms.trackme.domain.home.ClassicRecapAvailability
import `in`.shvms.trackme.domain.home.ClassicRecapPeriod
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.domain.gamification.GamificationLedger
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.domain.home.RecentActivity
import `in`.shvms.trackme.domain.home.WeeklyBucket
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

/**
 * TASK-470 (SCOPE_1.9.8 §6): verifies Classic Home card order, Start + activity chip behavior,
 * Home · History · You bar, and renders light/dark screenshots for visual inspection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClassicHomeScreenTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()
    private val mondayEpochDay = LocalDate.of(2026, 12, 21).toEpochDay()

    private fun sampleSummary(): HomeDashboardSummary = HomeDashboardSummary(
        currentWeek = WeeklyBucket(
            weekStartEpochDay = mondayEpochDay,
            activityCount = 2,
            distanceMeters = 24_600.0,
            activeDurationMillis = (60L + 42L) * 60_000L,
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
                .atZone(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli(),
            distanceMeters = 12_400.0,
            activeDurationMillis = 36L * 60_000L,
            avgSpeedMps = 5.7,
            hasRoute = true,
        ),
        weeklyBuckets = listOf(
            WeeklyBucket(mondayEpochDay - 21, 1, 8_000.0, 28 * 60_000L, emptyList()),
            WeeklyBucket(mondayEpochDay - 14, 2, 16_000.0, 62 * 60_000L, emptyList()),
            WeeklyBucket(mondayEpochDay - 7, 3, 22_000.0, 88 * 60_000L, emptyList()),
            WeeklyBucket(mondayEpochDay, 2, 24_600.0, 102 * 60_000L, emptyList()),
        ),
        personaCounts = emptyList(),
        insight = null,
    )

    private val sampleRoute = listOf(
        HomeDashboardRoutePoint(12.9716, 77.5946),
        HomeDashboardRoutePoint(12.9730, 77.5960),
        HomeDashboardRoutePoint(12.9752, 77.5978),
        HomeDashboardRoutePoint(12.9765, 77.6001),
    )

    @Test
    fun `classic home shows cards in canvas order, handles start and chip taps, and renders screenshots`() {
        var dark by mutableStateOf(false)
        var weekGoal by mutableIntStateOf(3)
        var startTapped = 0
        var sheetOpened = 0
        var recapOpened = 0
        var recapClosed = 0
        var liveRideOpened = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = if (dark) 2 else 1) {
                    Scaffold(
                        bottomBar = {
                            `in`.shvms.trackme.ClassicBottomNavigationBar(
                                items = listOf(strings.navHome, strings.navHistory, strings.navYou),
                                icons = listOf(Icons.Outlined.Home, Icons.Outlined.Schedule, Icons.Outlined.Person),
                                routes = listOf("home", "history", "settings"),
                                selectedItem = 0,
                                showBulletinBadge = false,
                                onSelectRoute = {},
                            )
                        },
                    ) { innerPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = innerPadding.calculateBottomPadding()),
                        ) {
                            `in`.shvms.trackme.ui.world.ClassicSwitch("en", false, {}) {}
                            Box(modifier = Modifier.weight(1f)) {
                                HomeDashboardScreen(
                                    summary = sampleSummary(),
                                    routePoints = sampleRoute,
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
                                    onOpenLiveSharing = { liveRideOpened++ },
                                    rxLiveRide = true,
                                    liveRideState = LiveRideState(),
                                    classicLayoutOn = true,
                                    classicWeekGoal = weekGoal,
                                    classicRecapReady = true,
                                    recapStats = `in`.shvms.trackme.domain.home.HomeRecapStats(
                                        period = ClassicRecapPeriod.MONTH,
                                        startMillis = LocalDate.of(2026, 12, 1)
                                            .atStartOfDay(java.time.ZoneOffset.UTC)
                                            .toInstant()
                                            .toEpochMilli(),
                                        trips = 8,
                                        distanceKm = 1243.0,
                                        countries = 2,
                                    ),
                                    onOpenRecap = { recapOpened++ },
                                    onCloseRecap = { recapClosed++ },
                                    onSelectWeekGoal = { weekGoal = it },
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                            ) {
                                ClassicStartDock(
                                    selectedPersona = RidePersona.CYCLING,
                                    personaLabel = strings.personaLabel(RidePersona.CYCLING),
                                    changeActivityLabel = strings.dashboardChangeActivity,
                                    startLabel = strings.notifReadyForNextTripStartAction,
                                    onOpenStartSheet = { sheetOpened++ },
                                    onStartImmediately = { startTapped++ },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom nav shows You instead of Settings
        composeRule.onNodeWithText("You").assertIsDisplayed()

        // Capture light & dark full Classic Home screens before scrolling
        val out = File("build/classic-home-renders").apply { mkdirs() }
        for (isDark in listOf(false, true)) {
            dark = isDark
            composeRule.waitForIdle()
            val bmp = drawRootWindow()
            val sampled = (0 until bmp.width step 32).flatMap { x ->
                (0 until bmp.height step 32).map { y -> bmp.getPixel(x, y) }
            }
            assertTrue("rendered frame is non-blank", sampled.toSet().size > 8)
            val file = File(out, if (isDark) "classic_home_dark.png" else "classic_home_light.png")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        dark = false
        composeRule.waitForIdle()

        // Verify Start bar interactions
        composeRule.onNodeWithTag("classic_activity_chip").performClick()
        composeRule.onNodeWithTag("classic_start_button").performClick()
        assertEquals(1, sheetOpened)
        assertEquals(1, startTapped)

        // Verify all 5 §6 cards in canvas order
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performScrollToNode(hasTestTag("home_classic_this_week_card"))
        composeRule.onNodeWithTag("home_classic_this_week_card").assertIsDisplayed()
        composeRule.onNodeWithText("2/3").assertIsDisplayed()
        composeRule.onNodeWithText(strings.movingTimeAxis).assertIsDisplayed()
        composeRule.onNodeWithText("2-week streak · one more trip completes this week").assertIsDisplayed()
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performScrollToNode(hasTestTag("home_classic_level_card"))
        composeRule.onNodeWithTag("home_classic_level_card").assertIsDisplayed()
        composeRule.onNodeWithText("164 / 600 min").assertIsDisplayed()
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performScrollToNode(hasTestTag("home_classic_last_trip_card"))
        composeRule.onNodeWithTag("home_classic_last_trip_card").assertIsDisplayed()
        composeRule.onNodeWithText("Last trip", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performScrollToNode(hasTestTag("home_classic_recap_card"))
        composeRule.onNodeWithTag("home_classic_recap_card").performClick()
        assertEquals(1, recapOpened)
        // Product 28 Dec: the card's X closes it without opening the recap.
        composeRule.onNodeWithTag("home_classic_recap_close").performClick()
        assertEquals(1, recapClosed)
        assertEquals(1, recapOpened)
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performScrollToNode(hasTestTag("home_live_ride_card"))
        composeRule.onNodeWithText(strings.homeLiveRideBody).assertIsDisplayed()
        composeRule.waitForIdle()
        FileOutputStream(File(out, "classic_home_scrolled.png")).use { drawRootWindow().compress(Bitmap.CompressFormat.PNG, 100, it) }
        composeRule.onNodeWithTag("home_live_ride_cta").performClick()
        assertEquals(1, liveRideOpened)
    }

    @Test
    fun `weekly goal syncs in both directions across 2027 and 2026 switches without recreating Home`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences(ClassicHomeLayout.WORLD_PREFS, android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        var showWorld by mutableStateOf(true)
        var observedGoalFromObserver = -1
        composeRule.setContent {
            val ctx = LocalContext.current
            val weekGoal by remember(ctx) { ClassicHomeLayout.observeWeeklyGoal(ctx) }
                .collectAsState(initial = ClassicHomeLayout.readWeeklyGoal(ctx))
            observedGoalFromObserver = weekGoal
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    if (showWorld) {
                        Box(Modifier.fillMaxSize().testTag("world_placeholder"))
                    } else {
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
                            classicLayoutOn = true,
                            classicWeekGoal = weekGoal,
                            onSelectWeekGoal = { ClassicHomeLayout.saveWeeklyGoal(ctx, it) },
                        )
                    }
                }
            }
        }

        // Direction 1 (2027 -> 2026): 2027 writes goal=5 to trackme_world while host stays alive.
        context.getSharedPreferences(ClassicHomeLayout.WORLD_PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putInt(ClassicHomeLayout.WEEKLY_GOAL_KEY, 5).apply()
        showWorld = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2/5").assertIsDisplayed()
        assertEquals(5, observedGoalFromObserver)

        // Direction 2 (2026 -> 2027): Classic updates goal=6 -> shared store + observer reflect 6 for 2027.
        ClassicHomeLayout.saveWeeklyGoal(context, 6)
        showWorld = true
        composeRule.waitForIdle()
        assertEquals(6, ClassicHomeLayout.readWeeklyGoal(context))
        assertEquals(6, observedGoalFromObserver)
    }

    @Test
    fun `production recap wiring shows card only when rx_recap enabled and completed rides qualify`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("classic_home_prod_recap_flags", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val flags = FeatureFlagsManager(prefs)
        val nov3Utc = LocalDate.of(2026, 11, 3).atTime(10, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val dec21Utc = LocalDate.of(2026, 12, 21).atTime(10, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

        try {
            db.rideDao().insertRide(
                RideEntity(
                    startTime = nov3Utc,
                    endTime = nov3Utc + 900_000L,
                    persona = "CYCLING",
                    postRideCalculation = PostRideCalculation(maxSpeed = 6f, distance = 3_200.0, avgSpeed = 4f, pauseDuration = 0L),
                ),
            )
            db.rideDao().insertRide(
                RideEntity(
                    startTime = nov3Utc + 7_200_000L,
                    endTime = nov3Utc + 8_100_000L,
                    persona = "RUN",
                    postRideCalculation = PostRideCalculation(maxSpeed = 4f, distance = 2_400.0, avgSpeed = 3f, pauseDuration = 0L),
                ),
            )

            val recapOpenState = `in`.shvms.trackme.domain.recap.RecapOpenState()
            var queryInvocations = 0
            composeRule.setContent {
                val flagsState by flags.flags.collectAsState()
                val shouldObserve = `in`.shvms.trackme.domain.home.ClassicRecapAvailability.shouldObserve(
                    classicLayoutOn = true,
                    rxRecapEnabled = flagsState[FeatureFlag.RX_RECAP] == true,
                    currentRoute = "home",
                )
                val readyPeriod by androidx.compose.runtime.remember(shouldObserve) {
                    ClassicRecapAvailability.observeReadyPeriod(
                        shouldQuery = shouldObserve,
                        rowsFlowProvider = {
                            queryInvocations++
                            db.rideDao().getClassicRecapEligibleRows()
                        },
                        clockMillis = { dec21Utc },
                        zoneIdProvider = { java.time.ZoneOffset.UTC },
                    )
                }.collectAsState(initial = null)
                val ready = readyPeriod != null
                val openAction: (() -> Unit)? = readyPeriod?.let { period ->
                    {
                        ClassicRecapAvailability.openSelectedRecap(
                            period = period,
                            requestOpenRecapVideo = recapOpenState::request,
                        )
                    }
                }
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    TrackMeTheme(themeMode = 1) {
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
                            classicLayoutOn = true,
                            classicWeekGoal = 3,
                            classicRecapReady = ready,
                            onOpenRecap = openAction,
                        )
                    }
                }
            }

            // 1. Disabled (`rx_recap = false`) -> card hidden without querying Room.
            composeRule.waitForIdle()
            assertEquals(0, queryInvocations)
            composeRule.onNodeWithTag("home_classic_recap_card").assertDoesNotExist()

            // 2. Ready (`rx_recap = true` + eligible DB rides) -> queries minimal projection once, card shown and clickable.
            flags.applyRemoteDocument(mapOf(FeatureFlag.RX_RECAP.key to true))
            composeRule.waitForIdle()
            assertEquals(1, queryInvocations)
            composeRule.onNodeWithTag("home_dashboard_lazy_list")
                .performScrollToNode(hasTestTag("home_classic_recap_card"))
            composeRule.onNodeWithTag("home_classic_recap_card").assertIsDisplayed().performClick()
            assertEquals(`in`.shvms.trackme.domain.recap.RecapPeriod.YEAR, recapOpenState.pendingPeriod.value)
            assertEquals(
                `in`.shvms.trackme.domain.recap.PendingRecapRequest(
                    `in`.shvms.trackme.domain.recap.RecapPeriod.YEAR,
                    `in`.shvms.trackme.domain.recap.PendingRecapRequest.SOURCE_HISTORY,
                ),
                recapOpenState.consume(),
            )
            assertEquals(null, recapOpenState.pendingPeriod.value)

            // 3. Ineligible (clear rides -> 0 qualifying trips) -> card disappears again.
            db.rideDao().deleteAllRides()
            assertTrue(db.rideDao().getAllCompletedRideSummaries().first().isEmpty())
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("home_classic_recap_card").assertDoesNotExist()
        } finally {
            db.close()
        }
    }

    @Test
    fun `tapping real Classic recap card for weekly rides requests RecapPeriod WEEK and resets on consume`() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("test_classic_home_week_flags", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val flags = FeatureFlagsManager(prefs)
        flags.applyRemoteDocument(mapOf(FeatureFlag.RX_RECAP.key to true))

        val prevWeekMonUtc = LocalDate.of(2026, 11, 9).atTime(9, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val prevWeekWedUtc = LocalDate.of(2026, 11, 11).atTime(9, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val monNov16Utc = LocalDate.of(2026, 11, 16).atTime(10, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

        try {
            db.rideDao().insertRide(
                RideEntity(
                    startTime = prevWeekMonUtc,
                    endTime = prevWeekMonUtc + 900_000L,
                    persona = "CYCLING",
                    postRideCalculation = PostRideCalculation(maxSpeed = 6f, distance = 3_200.0, avgSpeed = 4f, pauseDuration = 0L),
                ),
            )
            db.rideDao().insertRide(
                RideEntity(
                    startTime = prevWeekWedUtc,
                    endTime = prevWeekWedUtc + 900_000L,
                    persona = "RUN",
                    postRideCalculation = PostRideCalculation(maxSpeed = 4f, distance = 2_400.0, avgSpeed = 3f, pauseDuration = 0L),
                ),
            )

            val recapOpenState = `in`.shvms.trackme.domain.recap.RecapOpenState()
            composeRule.setContent {
                val readyPeriod by androidx.compose.runtime.remember {
                    ClassicRecapAvailability.observeReadyPeriod(
                        shouldQuery = true,
                        rowsFlowProvider = { db.rideDao().getClassicRecapEligibleRows() },
                        clockMillis = { monNov16Utc },
                        zoneIdProvider = { java.time.ZoneOffset.UTC },
                    )
                }.collectAsState(initial = null)
                val ready = readyPeriod != null
                val openAction: (() -> Unit)? = readyPeriod?.let { period ->
                    {
                        ClassicRecapAvailability.openSelectedRecap(
                            period = period,
                            requestOpenRecapVideo = recapOpenState::request,
                        )
                    }
                }
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    TrackMeTheme(themeMode = 1) {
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
                            classicLayoutOn = true,
                            classicWeekGoal = 3,
                            classicRecapReady = ready,
                            onOpenRecap = openAction,
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("home_dashboard_lazy_list")
                .performScrollToNode(hasTestTag("home_classic_recap_card"))
            composeRule.onNodeWithTag("home_classic_recap_card").assertIsDisplayed().performClick()
            assertEquals(`in`.shvms.trackme.domain.recap.RecapPeriod.WEEK, recapOpenState.pendingPeriod.value)
            assertEquals(
                `in`.shvms.trackme.domain.recap.PendingRecapRequest(
                    `in`.shvms.trackme.domain.recap.RecapPeriod.WEEK,
                    `in`.shvms.trackme.domain.recap.PendingRecapRequest.SOURCE_HISTORY,
                ),
                recapOpenState.consume(),
            )
            assertEquals(null, recapOpenState.pendingPeriod.value)
        } finally {
            db.close()
        }
    }

    @Test
    fun `level progress label formats localized units across all seven languages and renders Japanese`() {
        val level = `in`.shvms.trackme.domain.home.ClassicLevelSummary(
            currentLevelId = "moving",
            nextLevelId = "regular",
            currentMinutes = 164L,
            nextThresholdMinutes = 600L,
            minutesLabel = "164 / 600",
            fraction = 164f / 600f,
        )
        val maxLevel = level.copy(nextLevelId = null, nextThresholdMinutes = null, minutesLabel = "600", fraction = 1f)
        val expectedUnits = mapOf(
            "en" to "164 / 600 min",
            "es" to "164 / 600 min",
            "fr" to "164 / 600 min",
            "de" to "164 / 600 Min.",
            "hi" to "164 / 600 मि",
            "ja" to "164 / 600分",
            "zh" to "164 / 600 分钟",
        )
        val expectedOnlyUnits = mapOf(
            "en" to "164 min",
            "es" to "164 min",
            "fr" to "164 min",
            "de" to "164 Min.",
            "hi" to "164 मि",
            "ja" to "164分",
            "zh" to "164 分钟",
        )
        expectedUnits.forEach { (code, expected) ->
            val localized = `in`.shvms.trackme.ui.localization.getAppStrings(code)
            assertEquals("progress format mismatch for $code", expected, formatClassicLevelMinutes(level, localized, java.util.Locale.US))
            assertEquals("max-level format mismatch for $code", expectedOnlyUnits[code], formatClassicLevelMinutes(maxLevel, localized, java.util.Locale.US))
        }

        val jaStrings = `in`.shvms.trackme.ui.localization.getAppStrings("ja")
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides jaStrings) {
                TrackMeTheme(themeMode = 1) {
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
                        classicLayoutOn = true,
                        classicWeekGoal = 3,
                    )
                }
            }
        }
        composeRule.onNodeWithTag("home_dashboard_lazy_list")
            .performScrollToNode(hasTestTag("home_classic_level_card"))
        composeRule.onNodeWithText("164 / 600分").assertIsDisplayed()
        composeRule.onNodeWithText("164 / 600 min").assertDoesNotExist()
    }

    @Test
    fun `classic start dock pins just above bottom nav bar and live ride card scrolls clear of it`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 1) {
                    Scaffold(
                        bottomBar = {
                            Box(modifier = Modifier.testTag("test_bottom_bar")) {
                                `in`.shvms.trackme.ClassicBottomNavigationBar(
                                    items = listOf(strings.navHome, strings.navHistory, strings.navYou),
                                    icons = listOf(Icons.Outlined.Home, Icons.Outlined.Schedule, Icons.Outlined.Person),
                                    routes = listOf("home", "history", "settings"),
                                    selectedItem = 0,
                                    showBulletinBadge = false,
                                    onSelectRoute = {},
                                )
                            }
                        },
                    ) { innerPadding ->
                        // SCOPE 1.9.9 B2: Home runs behind the floating bar and keeps its space clear.
                        val barSpace = innerPadding.calculateBottomPadding()
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                `in`.shvms.trackme.ui.world.ClassicSwitch("en", false, {}) {}
                                HomeDashboardScreen(
                                    summary = sampleSummary(),
                                    routePoints = sampleRoute,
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
                                    onOpenLiveSharing = {},
                                    rxLiveRide = true,
                                    liveRideState = LiveRideState(),
                                    classicLayoutOn = true,
                                    classicWeekGoal = 3,
                                    classicRecapReady = true,
                                    recapStats = `in`.shvms.trackme.domain.home.HomeRecapStats(
                                        period = ClassicRecapPeriod.MONTH,
                                        startMillis = LocalDate.of(2026, 12, 1)
                                            .atStartOfDay(java.time.ZoneOffset.UTC)
                                            .toInstant()
                                            .toEpochMilli(),
                                        trips = 19,
                                        distanceKm = 370.0,
                                        countries = 1,
                                    ),
                                    onOpenRecap = {},
                                    onSelectWeekGoal = {},
                                    floatingBottomSpace = barSpace + 84.dp + 12.dp,
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 20.dp)
                                    .padding(bottom = 16.dp + barSpace),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ClassicStartDock(
                                    selectedPersona = RidePersona.WALK,
                                    personaLabel = strings.personaLabel(RidePersona.WALK),
                                    changeActivityLabel = strings.dashboardChangeActivity,
                                    startLabel = strings.notifReadyForNextTripStartAction,
                                    onOpenStartSheet = {},
                                    onStartImmediately = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val barBounds = composeRule.onNodeWithTag("classic_tab_bar").getUnclippedBoundsInRoot()
        val barHeight = barBounds.bottom - barBounds.top
        assertTrue("Expected a 56dp pill, got $barHeight", barHeight in 55.dp..57.dp)

        val startBounds = composeRule.onNodeWithTag("classic_start_button").getUnclippedBoundsInRoot()
        val chipBounds = composeRule.onNodeWithTag("classic_activity_chip").getUnclippedBoundsInRoot()
        val gapToBar = barBounds.top - startBounds.bottom
        assertTrue("Expected dock 16dp above tab bar, got $gapToBar", gapToBar in 15.dp..17.dp)

        val chipGap = startBounds.left - chipBounds.right
        assertTrue("Expected 12dp gap between activity chip and Start button, got $chipGap", chipGap in 11.dp..13.dp)

        val startCenterX = (startBounds.left + startBounds.right) / 2f
        val barCenterX = (barBounds.left + barBounds.right) / 2f
        val centerOffset = kotlin.math.abs((startCenterX - barCenterX).value)
        assertTrue("Expected Start button centered (offset <= 1dp), got ${centerOffset}dp", centerOffset <= 1f)

        composeRule.onNodeWithTag("home_dashboard_lazy_list")
            .performScrollToNode(hasTestTag("home_live_ride_card"))
        composeRule.waitForIdle()

        // To the very end: the last card stops clear of Start, its chip and the bar.
        composeRule.onNodeWithTag("home_dashboard_lazy_list").performTouchInput { swipeUp(durationMillis = 100) }
        composeRule.waitForIdle()
        val liveCardBottom = composeRule.onNodeWithTag("home_live_ride_card").getUnclippedBoundsInRoot().bottom
        assertTrue("Live ride card ($liveCardBottom) overlaps Start button (${startBounds.top})", liveCardBottom <= startBounds.top)
        assertTrue("Live ride card ($liveCardBottom) overlaps activity chip (${chipBounds.top})", liveCardBottom <= chipBounds.top)

        val out = File("build/classic-home-renders").apply { mkdirs() }
        FileOutputStream(File(out, "android_classic_home_m12_dock_fix.png")).use {
            drawRootWindow().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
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
