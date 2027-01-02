package `in`.shvms.trackme

import `in`.shvms.trackme.data.local.runWalkRecords
import androidx.compose.runtime.produceState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import `in`.shvms.trackme.ui.layout.rememberWindowClass
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import `in`.shvms.trackme.ui.home.HomeScreen
import `in`.shvms.trackme.ui.history.HistoryScreen
import `in`.shvms.trackme.ui.history.RideDetailScreen
import `in`.shvms.trackme.ui.history.MultiRideCompareRoute
import `in`.shvms.trackme.ui.settings.SettingsScreen
import `in`.shvms.trackme.ui.community.CommunityScreen
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.navigation.AboveTabBar
import `in`.shvms.trackme.ui.navigation.LocalTabBarSpace
import `in`.shvms.trackme.ui.navigation.TabDoubleTapDetector
import `in`.shvms.trackme.ui.navigation.TransparentSystemNavigation
import `in`.shvms.trackme.ui.navigation.floatingTabWidths

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import `in`.shvms.trackme.domain.gamification.toGamificationFacts
import kotlinx.coroutines.launch

val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState> {
    error("No SnackbarHostState provided")
}

@Composable
fun MainNavigation() {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val strings = LocalAppStrings.current
    val app = LocalContext.current.applicationContext as TrackMeApp
    val featureFlags by app.featureFlagsManager.flags.collectAsStateWithLifecycle()
    val rxLiveRide = featureFlags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_LIVE_RIDE] == true
    val rxHomeWorld = featureFlags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_HOME_WORLD] == true
    val rxRecap = featureFlags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_RECAP] == true
    val classicLayoutOn = `in`.shvms.trackme.domain.home.ClassicHomeLayout.isOn(
        homeWorldFlagOn = rxHomeWorld,
        forcedHomeView = `in`.shvms.trackme.domain.home.ClassicHomeLayout.readForcedHomeView(app),
    )
    val tabs = `in`.shvms.trackme.domain.home.ClassicHomeLayout.tabs(rxLiveRide)
    val routes = tabs.map { it.route }
    val items = tabs.map { tab ->
        when (tab) {
            `in`.shvms.trackme.domain.home.AppTab.HOME -> strings.navHome
            `in`.shvms.trackme.domain.home.AppTab.HISTORY -> strings.navHistory
            `in`.shvms.trackme.domain.home.AppTab.COMMUNITY -> strings.navCommunity
            `in`.shvms.trackme.domain.home.AppTab.SETTINGS ->
                if (classicLayoutOn) strings.navYou else strings.navSettings
        }
    }
    val icons = tabs.map { tab ->
        when (tab) {
            `in`.shvms.trackme.domain.home.AppTab.HOME ->
                if (classicLayoutOn) Icons.Outlined.Home else Icons.Default.Home
            `in`.shvms.trackme.domain.home.AppTab.HISTORY ->
                if (classicLayoutOn) Icons.Outlined.Schedule else Icons.Default.History
            `in`.shvms.trackme.domain.home.AppTab.COMMUNITY ->
                if (classicLayoutOn) Icons.Outlined.Group else Icons.Default.Group
            `in`.shvms.trackme.domain.home.AppTab.SETTINGS ->
                if (classicLayoutOn) Icons.Outlined.Person else Icons.Default.Settings
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()

    // §4.6: selectedItem was a local `remember` int, not derived from the back stack — so any
    // navigation the user did not initiate from the bar (a back press, or a deep link once App
    // Links land in 1.7.1) left the wrong tab highlighted. With a fourth destination that becomes
    // visible immediately, so it is derived here rather than tracked.
    val currentRoute = navBackStackEntry?.destination?.route
    val selectedItem = routes.indexOf(currentRoute).takeIf { it >= 0 } ?: -1
    var tabScrollToTopRequest by remember { mutableIntStateOf(0) }
    // TASK-226. The platform's own double-tap timeout, so the gesture feels the same here as it
    // does everywhere else on the device.
    var tabDoubleTap by remember {
        mutableStateOf(
            TabDoubleTapDetector(
                windowMillis = android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
            )
        )
    }

    /**
     * The ONE way to move between top-level tabs.
     *
     * Mixing this with a bare `navController.navigate(route)` corrupts the back stack in a way
     * that looks like the nav bar has stopped working: a raw push does not `saveState`, so a later
     * tab tap with `popUpTo(start) { saveState = true }` saves the whole pushed sub-stack under the
     * destination it is leaving. Tapping that tab again then *restores* that sub-stack — whose top
     * is the screen you were trying to leave — so you land back where you started and the tab
     * appears dead.
     *
     * That is exactly what "click sign in on Community, then Community won't open again" was.
     * Every tab-level navigation goes through here so the two idioms cannot diverge again.
     */
    fun navigateToTab(route: String) {
        if (currentRoute == route && (route == "home" || route == "history")) {
            tabScrollToTopRequest++
        }
        navController.navigate(route) {
            launchSingleTop = true
            restoreState = true
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        }
    }

    /**
     * TASK-226: the bottom bar's and rail's own entry point, so a double-tap is only ever a
     * *rider's* two taps. Programmatic hops -- a deep-linked invite, "show member on map" -- keep
     * calling [navigateToTab] directly and cannot pair up with a real tap that follows them.
     *
     * shvm asked for this three times; the scroll-to-top of SS4.4 stays exactly as it was and this
     * sits on top of it.
     */
    fun onTabItemTapped(route: String) {
        val outcome = tabDoubleTap.tap(route, android.os.SystemClock.uptimeMillis())
        tabDoubleTap = outcome.detector
        navigateToTab(route)
        if (outcome.isDoubleTap) {
            // The tab's main page, guaranteed: drop anything still sitting above it, whether it was
            // pushed just now or restored by `restoreState`. A no-op when the route is already the
            // top of the stack, which is why the common case costs nothing.
            navController.popBackStack(route, inclusive = false)
        }
    }
    val choice = `in`.shvms.trackme.ui.world.rememberHomeChoice(app)
    val shouldObserveRecap = `in`.shvms.trackme.domain.home.ClassicRecapAvailability.shouldObserve(
        classicLayoutOn = classicLayoutOn,
        worldHome = choice.gamified,
        rxRecapEnabled = rxRecap,
        currentRoute = currentRoute,
    )
    val navLifecycleOwner = LocalLifecycleOwner.current
    val recapResumeTicks = remember(navLifecycleOwner) {
        callbackFlow {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    trySend(Unit)
                }
            }
            navLifecycleOwner.lifecycle.addObserver(observer)
            awaitClose { navLifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }
    val readyStats by remember(app, shouldObserveRecap, recapResumeTicks) {
        `in`.shvms.trackme.domain.home.ClassicRecapAvailability.observeReadyStats(
            shouldQuery = shouldObserveRecap,
            rowsFlowProvider = { app.database.rideDao().getClassicRecapEligibleRows() },
            resumeTicks = recapResumeTicks,
        )
    }.collectAsStateWithLifecycle(initialValue = null)
    val preparedStats by app.recapPreferencesStore.preparedStats.collectAsStateWithLifecycle()
    val homeRecapClosedKey by app.recapPreferencesStore.homeCardClosedKey.collectAsStateWithLifecycle()
    // Product 28 Dec: Home's one recap card shows only while that recap is new; opening it or its
    // X closes it for that recap. History reaches past recaps from its top bar instead.
    val homeRecapStats = `in`.shvms.trackme.domain.home.ClassicRecapAvailability.visibleOnHome(
        readyStats, homeRecapClosedKey,
    )
    val classicRecapPeriod = homeRecapStats?.period
    val classicRecapReady = classicRecapPeriod != null
    val closeClassicRecap: (() -> Unit)? = homeRecapStats?.let { stats ->
        {
            app.recapPreferencesStore.closeHomeCard(
                `in`.shvms.trackme.domain.home.ClassicRecapAvailability.homeCardKey(stats)
            )
        }
    }
    val openClassicRecap: (() -> Unit)? = classicRecapPeriod?.let { period ->
        {
            closeClassicRecap?.invoke()
            `in`.shvms.trackme.domain.home.ClassicRecapAvailability.openSelectedRecap(
                period = period,
                requestOpenRecapVideo = app::requestOpenRecapVideo,
            )
        }
    }

    var currentScreenStartTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var currentScreenName by remember { mutableStateOf("") }

    LaunchedEffect(navBackStackEntry) {
        val route = navBackStackEntry?.destination?.route ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (currentScreenName.isNotEmpty() && currentScreenName != route) {
            val duration = (now - currentScreenStartTime) / 1000L
            `in`.shvms.trackme.analytics.AnalyticsManager.trackScreenViewed(currentScreenName, duration)
        }
        if (currentScreenName != route) {
            currentScreenName = route
            currentScreenStartTime = now
        }
    }

    // §4.6 flagged this: "NavController is created inside MainNavigation()… must be hoisted for a
    // deep link to land on the Community tab." Rather than hoist the controller out to the
    // activity — which would touch every existing destination — the invite is held on the
    // application and observed here, where the controller already lives. Same outcome, none of the
    // blast radius.
    // §6.1.7: "a subtle unread badge". A dot on the tab that already leads there, not a count —
    // a number turns a feed of things the app happened to notice into a queue the reader owes
    // something to, which is the pressure the whole interruption budget exists to avoid.
    val bulletinEntries by app.bulletinStore.entries.collectAsStateWithLifecycle()
    val bulletinLastSeen by app.bulletinStore.lastSeenCreatedAt.collectAsStateWithLifecycle()
    val showBulletinBadge = bulletinEntries.any { it.isUnread(bulletinLastSeen) }
    val exposure = app.homeExposure
    // The 2027 shell owns all its destinations, even after Home leaves composition.
    val hideNavigation = choice.gamified
    val worldBack: (() -> Unit)? = if (hideNavigation) {
        { navController.popBackStack(); Unit }
    } else null
    val pendingInvite by app.pendingGroupInvite.collectAsState()
    LaunchedEffect(pendingInvite, rxLiveRide) {
        val legacyInvite = pendingInvite ?: return@LaunchedEffect
        if (rxLiveRide) {
            app.consumePendingGroupInvite()
            app.setPendingLiveRideInvite(
                `in`.shvms.trackme.domain.live.LiveRideDeepLink(
                    sessionId = null,
                    inviteToken = legacyInvite.token,
                    joinCode = legacyInvite.code,
                    isLegacyGroupLink = true,
                ),
            )
        } else {
            navigateToTab("community")
        }
    }
    LaunchedEffect(rxLiveRide, currentRoute) {
        if (rxLiveRide && currentRoute == "community") {
            navigateToTab("home")
        }
    }
    val pendingRecapPeriod by app.pendingRecapPeriod.collectAsStateWithLifecycle()
    LaunchedEffect(pendingRecapPeriod) {
        if (pendingRecapPeriod != null) navigateToTab("history")
    }

    val pendingLiveRideInvite by app.pendingLiveRideInvite.collectAsStateWithLifecycle()
    val activeViewingLiveSessionId by app.activeViewingLiveSessionId.collectAsStateWithLifecycle()
    val groupSessionState by app.groupSessionManager.state.collectAsStateWithLifecycle()
    val currentUser by app.authManager.currentUser.collectAsStateWithLifecycle()
    val navCoroutineScope = rememberCoroutineScope()
    var isJoiningLiveRide by remember { mutableStateOf(false) }
    var liveRideJoinError by remember { mutableStateOf<String?>(null) }
    val pendingJoinInviteState = remember {
        mutableStateOf<Triple<`in`.shvms.trackme.domain.live.LiveRideDeepLink, `in`.shvms.trackme.domain.live.LiveRideActivity, Int?>?>(null)
    }
    val navContext = LocalContext.current

    fun launchJoinAndRecorder(
        invite: `in`.shvms.trackme.domain.live.LiveRideDeepLink,
        activity: `in`.shvms.trackme.domain.live.LiveRideActivity,
        watchersCount: Int?,
        hasFine: Boolean,
        hasCoarse: Boolean,
    ) {
        if (isJoiningLiveRide) return
        isJoiningLiveRide = true
        liveRideJoinError = null
        navCoroutineScope.launch {
            val outcome = `in`.shvms.trackme.ui.live.LiveRideJoinCoordinator.joinAndStartRecorder(
                hasFineLocation = hasFine,
                hasCoarseLocation = hasCoarse,
                invite = invite,
                activity = activity,
                watchersCount = watchersCount,
                displayName = currentUser?.displayName,
                photoUrl = currentUser?.photoUrl?.toString(),
                strings = strings,
                liveRideManager = app.liveRideManager,
                currentTrackingState = { app.trackingManager.trackingState.value },
                onSelectPersona = { persona -> app.trackingManager.setSelectedPersona(persona) },
                startRecorderService = {
                    val startIntent = android.content.Intent(
                        navContext,
                        `in`.shvms.trackme.service.TrackingService::class.java,
                    ).apply {
                        action = `in`.shvms.trackme.service.TrackingService.ACTION_START_OR_RESUME_SERVICE
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        navContext.startForegroundService(startIntent)
                    } else {
                        navContext.startService(startIntent)
                    }
                },
            )
            isJoiningLiveRide = false
            when (outcome) {
                `in`.shvms.trackme.ui.live.LiveRideJoinCoordinator.Outcome.JoinedAndStarted -> {
                    liveRideJoinError = null
                    app.consumePendingLiveRideInvite()
                    navigateToTab("home")
                }
                is `in`.shvms.trackme.ui.live.LiveRideJoinCoordinator.Outcome.PermissionRequired -> {
                    liveRideJoinError = outcome.message
                }
                is `in`.shvms.trackme.ui.live.LiveRideJoinCoordinator.Outcome.Failed -> {
                    liveRideJoinError = outcome.message
                }
            }
        }
    }

    val joinLocationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { permissions ->
            val pending = pendingJoinInviteState.value
            pendingJoinInviteState.value = null
            if (pending == null) return@rememberLauncherForActivityResult
            val fineGranted = permissions[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    navContext,
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val coarseGranted = permissions[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    navContext,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            launchJoinAndRecorder(
                invite = pending.first,
                activity = pending.second,
                watchersCount = pending.third,
                hasFine = fineGranted,
                hasCoarse = coarseGranted,
            )
        },
    )
    val pendingWatcherInvite by app.pendingWatcherInvite.collectAsStateWithLifecycle()
    val unitSystem by app.preferencesManager.unitSystem.collectAsStateWithLifecycle()
    val imperial = unitSystem == "imperial"
    var promptedWatcherSignInCode by remember { mutableStateOf<String?>(null) }

    // App-scoped so a message survives the screen that sent it being popped — "Ride deleted"
    // is shown immediately before popBackStack(). See Messenger.kt.
    val messenger = `in`.shvms.trackme.ui.components.rememberAppMessenger(snackbarHostState)

    LaunchedEffect(pendingWatcherInvite, currentUser) {
        val invite = pendingWatcherInvite ?: return@LaunchedEffect
        if (currentUser == null) {
            if (promptedWatcherSignInCode != invite.code) {
                promptedWatcherSignInCode = invite.code
                messenger.show(strings.watcherInviteSignInRequired, duration = SnackbarDuration.Long)
                navigateToTab("settings")
            }
            return@LaunchedEffect
        }
        promptedWatcherSignInCode = null
        app.consumePendingWatcherInvite()
        val result = app.trustedWatchersRepository.acceptWatcherInvite(
            code = invite.code,
            inviterName = invite.inviterName,
        )
        if (result.isSuccess) {
            messenger.show(
                String.format(
                    java.util.Locale.getDefault(),
                    strings.watcherInviteAcceptedToast,
                    invite.inviterName ?: "TrackMe Rider",
                ),
                duration = SnackbarDuration.Long,
            )
        } else {
            messenger.show(
                result.exceptionOrNull()?.message ?: strings.unknown,
                duration = SnackbarDuration.Long,
            )
        }
    }

    CompositionLocalProvider(
        LocalSnackbarHostState provides snackbarHostState,
        `in`.shvms.trackme.ui.components.LocalTrackMeMessenger provides messenger,
    ) {
        // A bottom bar on a wide, short window spends the axis that is already scarce, and on a
        // tablet it strands the destinations at the far edge of the screen. M3 answers both with
        // the rail above 600dp. Below it nothing changes — a phone in portrait renders exactly
        // the bar it rendered before.
        val useRail = rememberWindowClass().usesNavigationRail
        val tabBarFloats = classicLayoutOn && !useRail && !hideNavigation
        TransparentSystemNavigation(
            active = tabBarFloats,
            lightTheme = MaterialTheme.colorScheme.background.red > 0.5f,
        )

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                androidx.compose.animation.AnimatedVisibility(
                    visible = !useRail && !hideNavigation,
                    enter = androidx.compose.animation.slideInVertically { it },
                    exit = androidx.compose.animation.slideOutVertically { it },
                ) {
                    if (classicLayoutOn) {
                        ClassicBottomNavigationBar(
                            items = items,
                            icons = icons,
                            routes = routes,
                            selectedItem = selectedItem,
                            showBulletinBadge = showBulletinBadge,
                            onSelectRoute = ::onTabItemTapped,
                        )
                    } else {
                        NavigationBar {
                            items.forEachIndexed { index, item ->
                                NavigationBarItem(
                                    icon = { TabIcon(icons[index], item, showBulletinBadge && routes[index] == "settings") },
                                    label = { Text(item) },
                                    alwaysShowLabel = true,
                                    selected = selectedItem == index,
                                    onClick = { onTabItemTapped(routes[index]) }
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail && !hideNavigation) {
                    NavigationRail {
                        items.forEachIndexed { index, item ->
                            NavigationRailItem(
                                icon = { TabIcon(icons[index], item, showBulletinBadge && routes[index] == "settings") },
                                label = { Text(item) },
                                alwaysShowLabel = true,
                                selected = selectedItem == index,
                                onClick = { onTabItemTapped(routes[index]) }
                            )
                        }
                    }
                }
                // Only the bottom edge is padded here. Destinations still own their top inset.
                // A floating bar pads nothing here: the three tabs draw behind it, and every other
                // screen ends above it (screenAboveBar). SCOPE 1.9.9 B2.
                val barSpace = innerPadding.calculateBottomPadding()
                val hostPadding = PaddingValues(bottom = if (tabBarFloats) 0.dp else barSpace)
                CompositionLocalProvider(LocalTabBarSpace provides if (tabBarFloats) barSpace else 0.dp) {
                NavHost(
                    navController = navController,
                    startDestination = "home",
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(hostPadding)
                        .then(if (hideNavigation) Modifier.consumeWindowInsets(hostPadding) else Modifier)
                ) {
                    composable("home") {
                        HomeScreen(
                            worldEnabled = choice.gamified,
                            onSelectWorld = choice.select?.let { select ->
                                { next ->
                                    if (next != choice.gamified) exposure.selected(next)
                                    select(next)
                                }
                            },
                            onHomeShown = { world ->
                                exposure.shown(world)?.let { source ->
                                    `in`.shvms.trackme.ui.world.worldEvent("home_view_shown",
                                        "view" to `in`.shvms.trackme.ui.world.viewName(world), "source" to source)
                                }
                            },
                            showWorldHint = choice.hint,
                            dismissWorldHint = choice.dismiss,
                            onOpenSettingsTab = { navigateToTab("settings") },
                            onOpenCommunity = { navigateToTab("community") },
                            onOpenHistory = { navigateToTab("history") },
                            onOpenProgress = { navController.navigate("gamification_progress") },
                            onOpenRideDetail = { id -> navController.navigate("ride_detail/$id") },
                            onOpenRideDetailWithExport = { id -> navController.navigate("ride_detail/$id?export=true") },
                            scrollToTopRequest = tabScrollToTopRequest,
                            classicLayoutOn = classicLayoutOn,
                            recapStats = homeRecapStats?.withPreparedCountries(preparedStats),
                            classicRecapReady = classicRecapReady,
                            onOpenRecap = openClassicRecap,
                            onCloseRecap = closeClassicRecap,
                        )
                    }
                    screenAboveBar("gamification_progress") {
                        val app = LocalContext.current.applicationContext as `in`.shvms.trackme.TrackMeApp
                        val summary by app.homeDashboardRepository.summary.collectAsState(initial = null)
                        val runWalkSections = rememberRunWalkRecords()
                        
                        summary?.let { s ->
                            // TASK-275: through the adapter, not by reading the lifetime pair
                            // directly -- that pair counts imported rides and this screen must not.
                            val facts = s.toGamificationFacts()
                            val snapshot = `in`.shvms.trackme.domain.gamification.GamificationEngine.deriveSnapshot(facts)
                            `in`.shvms.trackme.ui.gamification.GamificationCollectionScreen(
                                snapshot = snapshot,
                                achievements = s.levelAchievements,
                                strings = strings,
                                imperial = imperial,
                                onOpenRunWalk = if (runWalkSections.isNullOrEmpty()) null else {
                                    { navController.navigate("progress_run_walk") }
                                },
                                latestPersona = s.latestActivity?.persona,
                                progressMinutes = s.gamificationActiveDurationMillis / 60_000.0,
                                onNavigateBack = { navController.navigateUp() }
                            )
                        }
                    }
                    screenAboveBar("progress_run_walk") {
                        val sections = rememberRunWalkRecords()
                        `in`.shvms.trackme.ui.achievements.RunWalkRecordsScreen(
                            sections = sections,
                            strings = strings,
                            imperial = imperial,
                            onOpenRide = { id -> navController.navigate("ride_detail/$id") },
                            onNavigateBack = { navController.navigateUp() },
                        )
                    }
                    composable("history") { 
                        HistoryScreen(
                            onWorldBack = worldBack,
                            onNavigateToDetail = { id -> navController.navigate("ride_detail/$id") },
                            onNavigateToComparison = { ids ->
                                navController.navigate("ride_compare/${ids.joinToString(",")}")
                            },
                            scrollToTopRequest = tabScrollToTopRequest,
                        )
                    }
                    screenAboveBar("ride_compare/{rideIds}") { backStackEntry ->
                        val ids = backStackEntry.arguments?.getString("rideIds")
                            ?.split(",")
                            ?.mapNotNull(String::toLongOrNull)
                            .orEmpty()
                        MultiRideCompareRoute(rideIds = ids, onBack = { navController.popBackStack() })
                    }
                    screenAboveBar(
                        route = "ride_detail/{rideId}?export={export}",
                        arguments = listOf(
                            androidx.navigation.navArgument("rideId") { type = androidx.navigation.NavType.StringType },
                            androidx.navigation.navArgument("export") {
                                type = androidx.navigation.NavType.BoolType
                                defaultValue = false
                            }
                        )
                    ) { backStackEntry ->
                        val id = backStackEntry.arguments?.getString("rideId")?.toLongOrNull() ?: return@screenAboveBar
                        val autoExport = backStackEntry.arguments?.getBoolean("export") ?: false
                        RideDetailScreen(rideId = id, navController = navController, autoOpenExport = autoExport, onWorldBack = worldBack)
                    }
                    screenAboveBar("community") {
                        CommunityScreen(
                            onWorldBack = worldBack,
                            onNavigateToSignIn = { navigateToTab("settings") },
                            onOpenHome = { navigateToTab("home") },
                            onOpenRideDetail = { id -> navController.navigate("ride_detail/$id") },
                            // 00a74: the focus travels on the application object rather than as a route
                            // argument, for the same reason the pending invite does 2014 a parameterised
                            // `home?uid=2026` route would miss the tab-highlight lookup above and would
                            // have to be pushed with a bare navigate(), which is precisely the
                            // back-stack corruption navigateToTab's comment documents.
                            onShowMemberOnMap = { focus ->
                                app.setPendingMemberFocus(focus)
                                navigateToTab("home")
                            },
                        )
                    }
                    composable("settings") {
                        Column(if (worldBack == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()) {
                            if (worldBack != null) {
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    WorldBackButton(worldBack)
                                    Text(strings.navSettings, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            SettingsScreen(
                                insetByParent = worldBack != null,
                                navController = navController,
                                onOpenGroups = if (!rxLiveRide && choice.gamified) {
                                    { navController.navigate("community") }
                                } else null,
                            )
                        }
                    }
                    // SCOPE_1.8.7 §6.1.7 — the bulletin. A route rather than a fifth tab: the bar
                    // already carries four, and a permanent tab for a surface that is empty most
                    // weeks would advertise itself far more loudly than "subtle unread badge".
                    screenAboveBar("bulletin") {
                        `in`.shvms.trackme.ui.notifications.BulletinScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }
                    screenAboveBar("account_management") {
                        `in`.shvms.trackme.ui.settings.AccountManagementScreen(navController = navController)
                    }
                    screenAboveBar("help_feedback") {
                        `in`.shvms.trackme.ui.settings.HelpFeedbackScreen(navController = navController)
                    }
                    screenAboveBar("debug_settings") {
                        `in`.shvms.trackme.ui.settings.DebugSettingsScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }
                    // 1.8.0 design system: the token gallery and phase-2 screenshot-test surface.
                    // Debug-only — the route does not exist in release builds, so the entry point in
                    // SettingsScreen cannot navigate to a missing destination.
                    if (BuildConfig.DEBUG) {
                        screenAboveBar("design_catalog") {
                            `in`.shvms.trackme.ui.catalog.DesignCatalogScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
                }
            }
        }
        activeViewingLiveSessionId?.let { liveSessionId ->
            `in`.shvms.trackme.ui.live.LiveSessionViewerSheet(
                sessionId = liveSessionId,
                repository = app.liveSessionViewerRepository,
                imperial = imperial,
                onDismiss = { app.dismissLiveSessionViewer() },
                liveRideEnabled = rxLiveRide,
                groupSession = groupSessionState,
                onSessionEnded = { app.trustedWatchersRepository.clearInboxInviteIfMatches(liveSessionId) },
            )
        }
        val liveRideInvite = pendingLiveRideInvite
        if (rxLiveRide && liveRideInvite != null && currentRoute != "settings") {
            `in`.shvms.trackme.ui.live.LiveRideJoinSheet(
                invite = liveRideInvite,
                repository = app.liveSessionViewerRepository,
                isAuthenticated = currentUser != null,
                isJoining = isJoiningLiveRide,
                imperial = imperial,
                errorMessage = liveRideJoinError,
                onDismiss = {
                    pendingJoinInviteState.value = null
                    liveRideJoinError = null
                    app.consumePendingLiveRideInvite()
                },
                onWatch = { sessionId ->
                    pendingJoinInviteState.value = null
                    liveRideJoinError = null
                    app.consumePendingLiveRideInvite()
                    app.openLiveSessionViewer(sessionId)
                },
                onJoin = { activity, watchersCount ->
                    if (!isJoiningLiveRide) {
                        liveRideJoinError = null
                        val hasFine = androidx.core.content.ContextCompat.checkSelfPermission(
                            navContext,
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        val hasCoarse = androidx.core.content.ContextCompat.checkSelfPermission(
                            navContext,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (!hasFine) {
                            pendingJoinInviteState.value = Triple(liveRideInvite, activity, watchersCount)
                            joinLocationPermissionLauncher.launch(
                                arrayOf(
                                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                                ),
                            )
                        } else {
                            launchJoinAndRecorder(
                                invite = liveRideInvite,
                                activity = activity,
                                watchersCount = watchersCount,
                                hasFine = true,
                                hasCoarse = hasCoarse,
                            )
                        }
                    }
                },
                onSignIn = {
                    liveRideJoinError = null
                    navigateToTab("settings")
                },
            )
        }
    }
}


/**
 * A tab icon with §6.1.7's "subtle unread badge".
 *
 * A dot rather than a count, deliberately. A number turns a feed of things the app happened to
 * notice into a queue the reader owes something to — which is precisely the pressure the whole
 * interruption budget exists to avoid.
 */
@Composable
private fun TabIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    showBadge: Boolean,
    iconModifier: Modifier = Modifier,
) {
    if (showBadge) {
        androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge() }) {
            Icon(icon, contentDescription = contentDescription, modifier = iconModifier)
        }
    } else {
        Icon(icon, contentDescription = contentDescription, modifier = iconModifier)
    }
}

/** A destination that is not a tab. The Classic bar floats over it, so it ends above the bar. */
private fun androidx.navigation.NavGraphBuilder.screenAboveBar(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry -> AboveTabBar { content(entry) } }

/**
 * Classic's tab bar: an oval pill that floats over the screen, only as wide as its tabs
 * (SCOPE 1.9.9 B1). Nothing is painted beside or below it, and taps there reach the screen behind;
 * the pill itself takes its own. Its height plus [LocalTabBarSpace] is what the tabs keep clear.
 */
@Composable
internal fun ClassicBottomNavigationBar(
    items: List<String>,
    icons: List<androidx.compose.ui.graphics.vector.ImageVector>,
    routes: List<String>,
    selectedItem: Int,
    showBulletinBadge: Boolean,
    onSelectRoute: (String) -> Unit,
) {
    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    val pillColor = if (isLight) Color.White else Color(0xFF1E293B)
    val selectedColor = if (isLight) Color(0xFF0077B6) else Color(0xFF29B6F6)
    val selectedPill = selectedColor.copy(alpha = if (isLight) 0.10f else 0.16f)
    val unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = if (isLight) Color(0xFFE2E8F0) else Color.White.copy(alpha = 0.12f)
    val labelStyle = MaterialTheme.typography.labelMedium
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val inner = 4.dp
        val widths = remember(items, labelStyle, density, maxWidth) {
            // SemiBold is the widest a label gets, so selecting a tab never moves the others.
            val labels = items.map { label ->
                with(density) {
                    textMeasurer.measure(label, labelStyle.copy(fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toDp()
                }
            }
            floatingTabWidths(labels, maxWidth - inner * 2)
        }
        Surface(
            modifier = Modifier.testTag("classic_tab_bar"),
            shape = CircleShape,
            color = pillColor,
            border = BorderStroke(1.dp, borderColor),
            shadowElevation = 6.dp,
        ) {
            Row(modifier = Modifier.padding(inner), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { index, item ->
                    val isSelected = selectedItem == index
                    val tint = if (isSelected) selectedColor else unselectedColor
                    Column(
                        modifier = Modifier
                            .width(widths.tabs[index])
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) selectedPill else Color.Transparent)
                            .clickable { onSelectRoute(routes[index]) }
                            .semantics {
                                role = androidx.compose.ui.semantics.Role.Tab
                                selected = isSelected
                            }
                            .padding(vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides tint) {
                            TabIcon(icons[index], item, showBulletinBadge && routes[index] == "settings", Modifier.size(22.dp))
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item,
                            style = labelStyle,
                            fontSize = labelStyle.fontSize * widths.labelScale,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * TASK-422: My Progress → Run / Walk, loaded off the main thread and reloaded when either switch
 * changes. Null while loading.
 */
@Composable
private fun rememberRunWalkRecords(): List<`in`.shvms.trackme.domain.achievements.RunWalkRecords.Section>? {
    val app = LocalContext.current.applicationContext as TrackMeApp
    val flags by app.featureFlagsManager.flags.collectAsState()
    val achievements = flags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_ACHIEVEMENTS] == true
    val fastestSplits = flags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_FASTEST_SPLITS] == true
    val sections by produceState<List<`in`.shvms.trackme.domain.achievements.RunWalkRecords.Section>?>(null, achievements, fastestSplits) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.database.rideDao().runWalkRecords(achievements, fastestSplits)
        }
    }
    return sections
}


@Composable
internal fun WorldBackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = LocalAppStrings.current.back)
    }
}
