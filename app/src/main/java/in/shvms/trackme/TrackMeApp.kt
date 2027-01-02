package `in`.shvms.trackme

import `in`.shvms.trackme.data.local.joinMembership
import android.app.Application
import android.os.StrictMode
import androidx.room.Room
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.service.TrackingManager
import `in`.shvms.trackme.service.ForegroundStartOutcome
import `in`.shvms.trackme.service.ForegroundStartPolicy

import `in`.shvms.trackme.auth.AuthManager
import `in`.shvms.trackme.data.local.AppPreferencesManager
import `in`.shvms.trackme.data.remote.FirestoreSyncManager
import `in`.shvms.trackme.data.remote.LiveShareManager

import `in`.shvms.trackme.utils.logger.ErrorLogger
import `in`.shvms.trackme.utils.logger.CrashlyticsErrorLogger
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TrackMeApp : Application() {
    internal val homeExposure = `in`.shvms.trackme.ui.world.HomeExposure()
    internal val homeDefaultArm by lazy { `in`.shvms.trackme.ui.world.loadHomeDefault(this) }

    lateinit var database: AppDatabase
    lateinit var homeDashboardRepository: `in`.shvms.trackme.data.local.HomeDashboardRepository
        private set
    lateinit var trackingManager: TrackingManager
    internal lateinit var pipAlertStore: `in`.shvms.trackme.ui.home.components.PiPAlertStore
        private set
    lateinit var firestoreSyncManager: FirestoreSyncManager
        private set

    lateinit var liveShareManager: LiveShareManager
    lateinit var trustedWatchersRepository: `in`.shvms.trackme.data.remote.TrustedWatchersRepository
        private set
    lateinit var liveSessionViewerRepository: `in`.shvms.trackme.data.remote.LiveSessionViewerRepository
        private set

    /**
     * Group Ride session state and the sync loop (§4.6). Created here rather than injected because
     * the app has no DI (§6.2 H5) — every dependency is a lateinit on this class plus a hand-written
     * factory.
     */
    lateinit var groupSessionStore: `in`.shvms.trackme.data.local.GroupSessionStore

    lateinit var groupSessionManager: `in`.shvms.trackme.data.remote.GroupSessionManager

        private set

    lateinit var liveRideManager: `in`.shvms.trackme.data.remote.LiveRideManager
        private set

    lateinit var authManager: AuthManager
        private set

    lateinit var errorLogger: ErrorLogger
        private set

    /** Resolved as the first statement of [onCreate]; see the comment there before moving it. */
    var onboardingState: `in`.shvms.trackme.ui.onboarding.OnboardingState =
        `in`.shvms.trackme.ui.onboarding.OnboardingState.LEGACY
        private set

    /**
     * Records the walkthrough's outcome.
     *
     * The analytics value is written explicitly rather than left to the stored default, so what
     * lands in preferences is a decision the user made on a screen they saw — not an assumption.
     */
    fun completeOnboarding(outcome: `in`.shvms.trackme.ui.onboarding.OnboardingOutcome) {
        // Persist eligibility before marking onboarding done. If the process dies between those
        // writes, launch recovery sees PENDING onboarding and refuses to seed early; completing the
        // walkthrough again resumes the same request without creating a duplicate.
        `in`.shvms.trackme.ui.onboarding.OnboardingSampleRideSeeder.request(this)

        // Consent first, capture second. AnalyticsManager drops every event while the flag is off,
        // so emitting before this line would silently discard the one event describing the very
        // screen the user just answered — and it would deserve to, because at that instant they
        // had not yet agreed to anything.
        preferencesManager.setTelemetryEnabled(outcome.analyticsEnabled)
        `in`.shvms.trackme.analytics.AnalyticsManager.updateLocalConsent(outcome.analyticsEnabled)

        val pendingFunnel = `in`.shvms.trackme.ui.onboarding.OnboardingGate.consumePendingFunnelEvents(this)
        pendingFunnel.stepIndices.forEach { stepIndex ->
            `in`.shvms.trackme.analytics.Week1FunnelTelemetry.OnboardingStep.fromIndex(stepIndex)?.let { step ->
                `in`.shvms.trackme.analytics.AnalyticsManager.trackOnboardingStepViewed(
                    step = step.id,
                    stepIndex = step.index,
                )
            }
        }
        pendingFunnel.locationResults.forEach { (resultWire, surfaceWire) ->
            val result = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.LocationPermissionResult.entries
                .firstOrNull { it.wire == resultWire }
            val surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.entries
                .firstOrNull { it.wire == surfaceWire }
            if (result != null && surface != null) {
                `in`.shvms.trackme.analytics.AnalyticsManager.trackLocationPermissionResult(
                    result = result,
                    background = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.BackgroundLocationState.NOT_ASKED,
                    surface = surface,
                )
            }
        }

        `in`.shvms.trackme.analytics.AnalyticsManager.trackOnboardingCompleted(
            attempts = outcome.attempts,
            furthestPage = outcome.furthestPage,
            usedSkip = outcome.usedSkip,
            seconds = outcome.seconds,
            welcomeDwellSeconds = outcome.welcomeDwellSeconds,
            rideDwellSeconds = outcome.rideDwellSeconds,
            historyDwellSeconds = outcome.historyDwellSeconds,
            togetherDwellSeconds = outcome.togetherDwellSeconds,
            permissionsDwellSeconds = outcome.permissionsDwellSeconds,
            readyDwellSeconds = outcome.readyDwellSeconds,
            analyticsOptIn = outcome.analyticsEnabled,
            locationGranted = outcome.locationGranted,
            notificationsGranted = outcome.notificationsGranted,
        )

        `in`.shvms.trackme.ui.onboarding.OnboardingGate.markDone(this)
        onboardingState = `in`.shvms.trackme.ui.onboarding.OnboardingState.DONE
        // The CTA lands on Home rather than starting a permission-gated recording. The chosen
        // persona becomes the idle Start control's explicit default for that first real gesture.
        trackingManager.setSelectedPersona(outcome.selectedPersona)
        preferencesManager.setOnboardingPersona(outcome.selectedPersona)

        applicationScope.launch(Dispatchers.IO) { seedOnboardingSampleRideIfNeeded() }
    }

    lateinit var preferencesManager: AppPreferencesManager
        private set

    /**
     * SCOPE_1.8.7 §6.3 — operator broadcasts, and the durable record of them.
     *
     * Application-scoped because `TrackMeMessagingService` writes to it from a background delivery
     * with no Activity alive, and the UI reads the same instance. Two instances would let a push
     * and the foreground read disagree about what the user has already been shown.
     */
    lateinit var broadcastStore: `in`.shvms.trackme.data.local.BroadcastStore
        private set

    /**
     * SCOPE_1.8.7 §6.1.7 — the bulletin, and the reason the one-per-week notification cap is a
     * trade rather than a loss. Everything the budget refuses lands here instead.
     *
     * Application-scoped for the same reason as [broadcastStore]: background workers write to it
     * with no Activity alive, and the UI must read the same instance or the badge will disagree
     * with the feed.
     */
    lateinit var bulletinStore: `in`.shvms.trackme.data.local.BulletinStore
        private set

    lateinit var ageSignalManager: `in`.shvms.trackme.data.AgeSignalManager
        private set

    /** Shared v1.6.0 ride-stats aggregate (A1). Feeds B1 reveal / B2 recap / B3 streak. */
    lateinit var rideStatsStore: `in`.shvms.trackme.data.local.RideStatsStore
        private set

    /** B1: durable one-shot post-ride reveal, produced at finalize, consumed once by Home. */
    lateinit var pendingRevealStore: `in`.shvms.trackme.data.local.PendingRevealStore
        private set

    lateinit var appUpdateChecker: `in`.shvms.trackme.ui.update.AppUpdateChecker
        private set

    /** TASK-418 / SCOPE_1.9.6 §3: fail-closed `config/feature_flags` reader (decoupled from telemetry). */
    lateinit var featureFlagsManager: `in`.shvms.trackme.data.remote.FeatureFlagsManager
        private set

    /** TASK-465 / SCOPE_1.9.8 §13: Recap v1 preferences (dedicated prefs file, never touches trackme_prefs). */
    lateinit var recapPreferencesStore: `in`.shvms.trackme.data.local.RecapPreferencesStore
        private set

    internal val recapOpenState = `in`.shvms.trackme.domain.recap.RecapOpenState()
    val pendingRecapPeriod = recapOpenState.pendingPeriod

    fun requestOpenRecapVideo(
        period: `in`.shvms.trackme.domain.recap.RecapPeriod,
        source: String = `in`.shvms.trackme.domain.recap.PendingRecapRequest.SOURCE_NOTIFICATION,
    ) {
        recapOpenState.request(period, source)
    }

    fun consumePendingRecapPeriod(): `in`.shvms.trackme.domain.recap.RecapPeriod? =
        recapOpenState.consume()?.period

    fun consumePendingRecapRequest(): `in`.shvms.trackme.domain.recap.PendingRecapRequest? =
        recapOpenState.consume()

    /** TASK-422 Slice 2b: keeps stored Run/Walk awards in step with the history ("Wait" gate). */
    internal lateinit var achievementSync: `in`.shvms.trackme.domain.achievements.AchievementSync
        private set

    private val _recoveryNotice = MutableStateFlow<`in`.shvms.trackme.domain.recovery.OrphanedRideRecoveryManager.RecoverySummary?>(null)
    val recoveryNotice = _recoveryNotice.asStateFlow()

    private val _locationPermissionRevokedNotice = MutableStateFlow(false)
    val locationPermissionRevokedNotice = _locationPermissionRevokedNotice.asStateFlow()

    /** B2: pending weekly recap for a completed week, surfaced once on foreground. */
    private val _weeklyRecap = MutableStateFlow<`in`.shvms.trackme.domain.stats.WeeklyRecap?>(null)
    val weeklyRecap = _weeklyRecap.asStateFlow()

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()

        // FIRST. Not "early" — first. Almost everything below writes a preference sooner or
        // later, and after any of them a brand-new install is indistinguishable from an upgrade by
        // preference contents alone — so the walkthrough would never show for anyone. The gate
        // has to read the file while it is still genuinely empty. See OnboardingGate.
        onboardingState = `in`.shvms.trackme.ui.onboarding.OnboardingGate.resolve(this)
        // Keep the install cohort across updates even if the World flag is initially off.
        homeDefaultArm

        if (BuildConfig.STRICT_MODE) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build()
            )
        }

        // TASK-309: the SOS feature and every reader of its state are gone, but a notification
        // channel outlives the code that created it — it survives until uninstall. Without this,
        // an install upgraded from pre-1.6.4 still lists "Emergency alerts" under system
        // notification settings for a feature the app no longer has. Deleting a channel that was
        // never created is a documented no-op, so this is safe on every other install.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            getSystemService(android.app.NotificationManager::class.java)
                ?.deleteNotificationChannel("sos_channel")
        }

        _locationPermissionRevokedNotice.value = getSharedPreferences("trackme_prefs", MODE_PRIVATE)
            .getBoolean("location_permission_revoked_notice", false)

        `in`.shvms.trackme.analytics.TelemetryEnvironment.configure(this)
        errorLogger = CrashlyticsErrorLogger()
        errorLogger.init()
        broadcastStore = `in`.shvms.trackme.data.local.BroadcastStore(this)
        bulletinStore = `in`.shvms.trackme.data.local.BulletinStore(this)
        // §6.3: the subscription follows the OS permission and never asks for it — TASK-284's rule
        // still holds, so a broadcast arriving must not trigger a permission request. Run on every
        // launch because this is the only thing that recovers the subscription after a reinstall,
        // a restore, or the user turning notifications back on outside our settings.
        `in`.shvms.trackme.service.notifications.BroadcastSubscription.sync(this, errorLogger)
        // §6.3: push is the fast path, not the only one. Anyone the push missed — permission
        // declined, device off, FCM dropped it, subscription not yet complete — picks the
        // broadcast up here instead, silently, because the moment to interrupt has passed.
        applicationScope.launch(Dispatchers.IO) {
            `in`.shvms.trackme.data.remote.BroadcastReconciler.reconcile(
                store = broadcastStore,
                release = `in`.shvms.trackme.BuildConfig.VERSION_NAME,
                errorLogger = errorLogger,
                bulletin = bulletinStore,
            )
        }
        `in`.shvms.trackme.analytics.AnalyticsManager.init(this)

        // Install the Maps SDK's static delegates before any screen can reach for them.
        //
        // `CameraUpdateFactory` is a façade over a delegate the SDK installs when it loads, and
        // until then every factory call throws `NullPointerException: CameraUpdateFactory is not
        // initialized` — fatally. Four screens animate a camera from a `LaunchedEffect` or a tap,
        // and those race map initialisation: a quick first location fix wins on a slow device.
        //
        // After errorLogger.init() on purpose, so a failure here is reportable rather than silent.
        // Best-effort: `animateSafely`/`moveSafely` guard the call sites for the cases this cannot
        // cover — no Play Services, or a renderer the device refuses to load.
        try {
            com.google.android.gms.maps.MapsInitializer.initialize(this)
        } catch (e: Exception) {
            errorLogger.recordException(e)
        }

        preferencesManager = AppPreferencesManager(this)
        // TASK-425 (G8): versioned one-time split strictly AFTER OnboardingGate.resolve() above.
        preferencesManager.migrateHandsFreePrefsIfNeeded()
        featureFlagsManager = `in`.shvms.trackme.data.remote.FeatureFlagsManager(this)
        featureFlagsManager.startRemoteSync()
        recapPreferencesStore = `in`.shvms.trackme.data.local.RecapPreferencesStore(this)
        ageSignalManager = `in`.shvms.trackme.data.AgeSignalManager(this)
        rideStatsStore = `in`.shvms.trackme.data.local.RideStatsStore(this)
        pendingRevealStore = `in`.shvms.trackme.data.local.PendingRevealStore(this)

        database = Room.databaseBuilder(
            this,
            AppDatabase::class.java,
            "trackme_db"
        )
        .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_21, AppDatabase.MIGRATION_21_22, AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24)
        .addCallback(`in`.shvms.trackme.data.local.CloudRideCleanup(
            getSharedPreferences("trackme_prefs", MODE_PRIVATE)
        ) { removed ->
            applicationScope.launch(Dispatchers.IO) {
                `in`.shvms.trackme.analytics.AnalyticsManager.trackCloudRideCleanup(removed)
            }
        })
        .fallbackToDestructiveMigration()
        .build()

        homeDashboardRepository = `in`.shvms.trackme.data.local.HomeDashboardRepository(
            dashboardDao = database.homeDashboardDao(),
            membership = database.joinMembership(featureFlagsManager),
            rideDao = database.rideDao(),
            preferencesManager = preferencesManager,
        )
        // Upgrade work starts with the application, not with Home. Home only observes the
        // authoritative aggregate flow and its loading state; it never rebuilds ride metrics.
        applicationScope.launch(Dispatchers.IO) {
            try {
                homeDashboardRepository.reconcileLegacyMetadata()
            } catch (e: Exception) {
                errorLogger.recordException(e)
            }
        }
        
        trackingManager = TrackingManager()
        pipAlertStore = `in`.shvms.trackme.ui.home.components.PiPAlertStore(applicationScope)
        authManager = AuthManager()
        liveShareManager = LiveShareManager(this)
        // Restore any active live share (and kick off retries for pending offline stops) before
        // GroupSessionManager / LiveRideManager wire up. Ride-tied shares only restore if a
        // persisted active ride is still pending, and remain upload-gated until TrackingService
        // confirms that ride actually resumed.
        val hasPersistedActiveRide = getSharedPreferences(
            `in`.shvms.trackme.service.TrackingService.TRACKING_PREFS,
            MODE_PRIVATE,
        ).getBoolean(
            `in`.shvms.trackme.service.TrackingService.ACTIVE_TRACKING_SESSION_KEY,
            false,
        )
        liveShareManager.restore(hasPersistedActiveRide = hasPersistedActiveRide)
        trustedWatchersRepository = `in`.shvms.trackme.data.remote.TrustedWatchersRepository()
        trustedWatchersRepository.bindToAuth(authManager, applicationScope)
        liveSessionViewerRepository = `in`.shvms.trackme.data.remote.LiveSessionViewerRepository()
        groupSessionStore = `in`.shvms.trackme.data.local.GroupSessionStore(this)
        groupSessionManager = `in`.shvms.trackme.data.remote.GroupSessionManager(groupSessionStore)
        liveRideManager = `in`.shvms.trackme.data.remote.LiveRideManager(liveShareManager, groupSessionManager)
        // §6.1 B6: a session orphaned by an OS kill has to come back on its own, before any UI
        // exists to ask for it. restore() is a no-op when there is nothing to restore.
        groupSessionManager.restore()
        // A Live ride hosted here whose share did not come back is over. Closed before
        // observeGroupPresence() can turn presence on for it.
        liveRideManager.closeHostedGroupWithoutShare()
        observeGroupPresence()
        observeLiveRideTermination()
        observeNetworkReconnectForPendingStops()

        // Wire up AuthManager state changes to ErrorLogger
        authManager.currentUser.onEach { user ->
            errorLogger.setUserId(user?.uid)
        }.launchIn(applicationScope)

        firestoreSyncManager = FirestoreSyncManager(database.rideDao(), authManager, errorLogger, preferencesManager, database, featureFlagsManager)
        achievementSync = `in`.shvms.trackme.domain.achievements.AchievementSync(
            recorder = `in`.shvms.trackme.domain.achievements.AchievementRecorder(
                `in`.shvms.trackme.data.local.RoomAchievementStore(database.rideDao())
            ),
            achievementsOn = { featureFlagsManager.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_ACHIEVEMENTS) },
            fastestSplitsOn = { featureFlagsManager.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_FASTEST_SPLITS) },
            historyComplete = {
                val uid = authManager.currentUser.value?.uid
                `in`.shvms.trackme.domain.achievements.HistoryCompleteness.isComplete(
                    signedIn = uid != null,
                    serverCloudRideCount = `in`.shvms.trackme.domain.achievements.ServerCloudRideCount.countFor(
                        firestoreSyncManager.serverCloudRideCount.value, uid
                    ),
                    localCloudRideCount = database.rideDao().getKnownFirestoreIds().size,
                )
            },
            earned = `in`.shvms.trackme.analytics.AnalyticsManager::trackAchievementEarned,
            reportError = { errorLogger.recordException(it) },
        )
        // TASK-422 Slice 2b: a silent recompute whenever the gate's inputs change: launch, a switch
        // turning on, sign-in or out, a fresh server count, or cloud rides arriving (how the history
        // completes). Keyed on cloud-linked rides only: a ride just recorded gains its cloud id after
        // `rideSaved` has run, so this can't store its awards first and swallow `achievement_earned`.
        // Idempotent: an unchanged history writes nothing.
        val cloudLinkedRides = database.rideDao().getAllCompletedRideSummaries()
            .map { rides -> rides.count { it.firestoreId != null } }
            .distinctUntilChanged()
        combine(
            featureFlagsManager.flags,
            firestoreSyncManager.serverCloudRideCount,
            authManager.currentUser,
            cloudLinkedRides,
        ) { _, _, _, _ -> }
            .onEach {
                withContext(Dispatchers.IO) {
                    runCatching { achievementSync.reconcile() }.onFailure { errorLogger.recordException(it) }
                }
            }
            .launchIn(applicationScope)
        appUpdateChecker = `in`.shvms.trackme.ui.update.AppUpdateChecker(this)
        `in`.shvms.trackme.data.remote.SyncWorker.schedulePeriodicSync(this)
        // §6.1.2 scenario 8: the recap has to reach people who do not open the app, so it runs on a
        // schedule rather than on foreground. Inexact and daily — nothing here needs an exact
        // alarm, so SCHEDULE_EXACT_ALARM stays undeclared.
        `in`.shvms.trackme.service.notifications.ProactiveNotificationWorker.schedule(this)
        // §6.1.3 #12a. Re-registered on launch because a reinstall or a "clear data" drops the
        // WorkManager queue while `ActivityReminderStore` may still hold an enabled reminder —
        // the worker itself is a no-op for anyone who has not set one, so this costs nothing for
        // the population that never turns it on.
        `in`.shvms.trackme.service.notifications.ActivityReminderWorker.schedule(this)

        applicationScope.launch(Dispatchers.IO) {
            seedOnboardingSampleRideIfNeeded()
            `in`.shvms.trackme.service.EmergencyDataPurge.purgeOnce(
                prefs = getSharedPreferences("trackme_prefs", MODE_PRIVATE),
                authManager = authManager,
                errorLogger = errorLogger,
            )
            try {
                val activeSessionPending = getSharedPreferences(
                    `in`.shvms.trackme.service.TrackingService.TRACKING_PREFS,
                    MODE_PRIVATE
                ).getBoolean(
                    `in`.shvms.trackme.service.TrackingService.ACTIVE_TRACKING_SESSION_KEY,
                    false
                )
                if (!activeSessionPending) {
                    val summary = `in`.shvms.trackme.domain.recovery.OrphanedRideRecoveryManager.recoverOrphanedRides(
                        database.rideDao(),
                        `in`.shvms.trackme.service.TrackingService.activeRideId
                    )
                    if (summary.hasChanges) {
                        _recoveryNotice.value = summary
                        // TASK-356 / TASK-383: make rescued rides + battery optimization status visible to PostHog.
                        `in`.shvms.trackme.analytics.AnalyticsManager.trackRideRecovered(
                            recoveredCount = summary.recoveredCount,
                            discardedCount = summary.discardedCount,
                            totalMeters = summary.recovered.sumOf { it.distanceMeters },
                            batteryOptimized = !`in`.shvms.trackme.utils.BatteryOptimizationSettings.isIgnoringBatteryOptimizations(this@TrackMeApp),
                        )
                        // §6.1.7: one row per recovered ride. The notification says "3 rides were
                        // saved" because it has one line; the feed has room to say which three, and
                        // checking whether a particular ride survived is the reason to look.
                        `in`.shvms.trackme.data.local.BulletinAdapters.from(summary)
                            .forEach { bulletinStore.add(it) }
                        // §6.1.1 scenario 1: the in-app banner above only fires if the app is
                        // opened, and the people who most need this are the ones whose phone died
                        // and have stopped expecting the ride to be there. Class A — never
                        // rationed by the proactive budget.
                        `in`.shvms.trackme.service.notifications.RecoveryNotifier.notify(
                            context = this@TrackMeApp,
                            summary = summary,
                            strings = `in`.shvms.trackme.ui.localization.getAppStrings(
                                preferencesManager.appLanguage.value
                            ),
                            imperialUnits = preferencesManager.unitSystem.value == "imperial",
                        )
                        `in`.shvms.trackme.domain.recovery.OrphanedRideRecoveryManager.creditRecoveredRides(
                            summary = summary,
                            rideStatsStore = rideStatsStore,
                            pendingRevealStore = pendingRevealStore,
                            rideDao = database.rideDao(),
                            onFirstRideOfWeek = { streakWeeks, froze ->
                                `in`.shvms.trackme.analytics.AnalyticsManager.trackWeeklyStreakUpdated(
                                    streakWeeks = streakWeeks,
                                    froze = froze,
                                )
                            },
                        )
                    }
                }
            } catch (e: Exception) {
                errorLogger.recordException(e)
            }
            appUpdateChecker.checkForUpdate()
        }
    }

    private suspend fun seedOnboardingSampleRideIfNeeded() {
        try {
            val strings = `in`.shvms.trackme.ui.localization.getAppStrings(
                preferencesManager.appLanguage.value
            )
            `in`.shvms.trackme.ui.onboarding.OnboardingSampleRideSeeder.seedIfNeeded(
                context = this,
                database = database,
                onboardingState = onboardingState,
                title = strings.obDemoSampleRideTitle,
            )
        } catch (error: Exception) {
            // Leave the seed request pending so a later launch can retry atomically.
            errorLogger.recordException(error)
        }
    }

    fun consumeRecoveryNotice() {
        _recoveryNotice.value = null
    }

    /**
     * TASK-119: the live "is now a calm moment to celebrate" snapshot, built from the app-scoped
     * sources of truth. This is the one place the `TrackingState.IDLE` mapping is made outside the
     * UI layer; `HomeScreen` builds the equivalent moment from its already-collected UI state so
     * the dialog also disappears if the app leaves idle while a recap is queued.
     */
    /**
     * The running build number.
     *
     * `Int.MAX_VALUE` when it cannot be read: a device whose own version we cannot determine must
     * never be told to update to fix a bug it may not have. Silence is the safe direction for a
     * message about correctness.
     */
    fun appVersionCode(): Int = runCatching {
        val info = packageManager.getPackageInfo(packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }.getOrDefault(Int.MAX_VALUE)

    fun currentCalmMoment(): `in`.shvms.trackme.domain.stats.CalmMomentGate.AppMoment =
        `in`.shvms.trackme.domain.stats.CalmMomentGate.AppMoment(
            isTrackingIdle = trackingManager.trackingState.value ==
                `in`.shvms.trackme.service.TrackingState.IDLE,
            hasPendingReveal = pendingRevealStore.pending.value != null
        )

    /**
     * B2: shared foreground trigger (called from [MainActivity.onResume], mirroring the
     * recovery-notice pattern). Asks the store whether a completed week is worth recapping;
     * the store computes weeks, this just surfaces the result. Idempotent while one is pending.
     *
     * TASK-119: prompt 09 requires this to fire only when the app is calmly idle. Foregrounding
     * mid-ride or into a GPS-lost/storage-low state must skip the cycle. Skipping does
     * NOT consume the recap — nothing is acknowledged here — so it stays eligible for the rest of
     * its week and surfaces on the next calm foreground.
     */
    fun checkWeeklyRecap() {
        if (_weeklyRecap.value != null) return
        if (!`in`.shvms.trackme.domain.stats.CalmMomentGate.isCalm(currentCalmMoment())) return
        _weeklyRecap.value = rideStatsStore.pendingWeeklyRecap()
    }

    /** B2: acknowledge the recap after it has actually been presented (dedupe by week). */
    fun consumeWeeklyRecap() {
        val recap = _weeklyRecap.value ?: return
        _weeklyRecap.value = null
        applicationScope.launch { rideStatsStore.acknowledgeWeeklyRecap(recap.weekStartEpochDay) }
    }

    fun resumePersistedTrackingIfNeeded() {
        val hasActiveSession = getSharedPreferences(
            `in`.shvms.trackme.service.TrackingService.TRACKING_PREFS,
            MODE_PRIVATE
        ).getBoolean(
            `in`.shvms.trackme.service.TrackingService.ACTIVE_TRACKING_SESSION_KEY,
            false
        )
        if (hasActiveSession && !`in`.shvms.trackme.service.TrackingService.isRunning) {
            val intent = android.content.Intent(this, `in`.shvms.trackme.service.TrackingService::class.java).apply {
                action = `in`.shvms.trackme.service.TrackingService.ACTION_START_OR_RESUME_SERVICE
            }
            try {
                androidx.core.content.ContextCompat.startForegroundService(this, intent)
            } catch (e: Exception) {
                errorLogger.recordException(e)
                val outcome = ForegroundStartPolicy.classify(e, android.os.Build.VERSION.SDK_INT)
                abandonPersistedTrackingSession(outcome)
            }
        }
    }

    /**
     * Clears only the persisted service flags after a failed start. The unfinished ride itself is
     * intentionally retained so OrphanedRideRecoveryManager can recover it on the next launch.
     */
    fun abandonPersistedTrackingSession(outcome: ForegroundStartOutcome) {
        getSharedPreferences(
            `in`.shvms.trackme.service.TrackingService.TRACKING_PREFS,
            MODE_PRIVATE
        ).edit()
            .putBoolean(`in`.shvms.trackme.service.TrackingService.ACTIVE_TRACKING_SESSION_KEY, false)
            .putBoolean(`in`.shvms.trackme.service.TrackingService.PAUSED_TRACKING_SESSION_KEY, false)
            .apply()

        if (liveShareManager.abandonRestoredRideTiedShare(
                reason = "Ride could not resume ($outcome).",
            )
        ) {
            groupSessionManager.closeHostedLiveRide(reason = "leader_ended")
        }

        if (outcome.shouldShowLocationPermissionRevokedNotice) {
            setLocationPermissionRevokedNotice(true)
        }
    }

    fun setLocationPermissionRevokedNotice(isRevoked: Boolean) {
        _locationPermissionRevokedNotice.value = isRevoked
        getSharedPreferences("trackme_prefs", MODE_PRIVATE)
            .edit()
            .putBoolean("location_permission_revoked_notice", isRevoked)
            .apply()
    }

    /**
     * Hides the location-revoked banner for this app session only. The persisted flag is left
     * untouched so the notice returns on the next launch while location is still denied; the
     * permanent clear happens in MainActivity.onResume once the permission is actually granted.
     */
    fun dismissLocationPermissionRevokedNoticeForSession() {
        _locationPermissionRevokedNotice.value = false
    }

    /**
     * Turns the tracking service's presence mode on and off as group membership changes.
     *
     * **This is what makes §6.1 B1's fix actually run.** `TrackingService` grew
     * `ACTION_START_GROUP_PRESENCE` and the whole orthogonal presence path, but nothing was
     * sending the intent — so a member could join a group, see the roster, and never push a single
     * position. Everyone would have appeared permanently absent, with no error anywhere: exactly
     * the silent-failure shape this feature keeps producing.
     *
     * One observer rather than a call at each call site, because "in a group" is reached six ways
     * — create, join, restore-after-process-death, leave, end, and TTL expiry — and five of them
     * would eventually be missed.
     */
    private fun observeGroupPresence() {
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
        )
        scope.launch {
            var presenceRequested = false
            var noticeMayStand = true
            groupSessionManager.state.collect { session ->
                // Also on the first pass: 1.9.8 could leave "you are still sharing" in the shade and
                // the bulletin after the group had ended.
                if (session.isActive) {
                    noticeMayStand = true
                } else if (noticeMayStand) {
                    noticeMayStand = false
                    `in`.shvms.trackme.service.notifications.GroupPresenceNotifier.cancel(this@TrackMeApp)
                }
                if (session.isActive && !presenceRequested) {
                    presenceRequested = true
                    sendTrackingServiceCommand(
                        `in`.shvms.trackme.service.TrackingService.ACTION_START_GROUP_PRESENCE,
                    )
                } else if (!session.isActive && presenceRequested) {
                    presenceRequested = false
                    pipAlertStore.clear()
                    // A ride that ends with its Live ride has already dropped presence itself.
                    if (`in`.shvms.trackme.service.TrackingService.isPresenceOn) {
                        sendTrackingServiceCommand(
                            `in`.shvms.trackme.service.TrackingService.ACTION_STOP_GROUP_PRESENCE,
                        )
                    }
                }
            }
        }
    }

    /**
     * Whether an Activity is currently resumed.
     *
     * Android 12+ only permits `startForegroundService()` from the foreground, and presence has no
     * background-start exemption — §16.4 keeps `ACCESS_BACKGROUND_LOCATION` undeclared on purpose.
     */
    @Volatile var isAppInForeground: Boolean = false

    /**
     * Re-asserts presence when the app returns to the foreground.
     *
     * Idempotent: `startGroupPresence()` promotes and then no-ops when presence is already on.
     */
    fun resumeGroupPresenceIfNeeded() {
        if (groupSessionManager.state.value.isActive) {
            sendTrackingServiceCommand(`in`.shvms.trackme.service.TrackingService.ACTION_START_GROUP_PRESENCE)
        }
    }

    private fun sendTrackingServiceCommand(action: String) {
        val stopping = action == `in`.shvms.trackme.service.TrackingService.ACTION_STOP_GROUP_PRESENCE

        // Never START a service just to tell it to stop. Beyond being pointless,
        // startForegroundService() would then oblige that brand-new service to promote itself to
        // the foreground within five seconds or have the process killed.
        if (stopping && !`in`.shvms.trackme.service.TrackingService.isRunning) return

        try {
            val intent = android.content.Intent(this, `in`.shvms.trackme.service.TrackingService::class.java)
                .apply { this.action = action }
            when {
                // Already running: a plain startService carries no promotion obligation and is
                // allowed from the background, so it is right for both stop AND a start that only
                // needs to reach a service that already exists.
                `in`.shvms.trackme.service.TrackingService.isRunning -> startService(intent)

                // Not running, and we are in the background. Android 12+ refuses a background
                // startForegroundService() with ForegroundServiceStartNotAllowedException. This is
                // reachable in normal use: a group can end remotely, or its TTL can fire, while the
                // phone is in a pocket. Attempting it would throw, be swallowed, and leave the
                // member believing they were sharing.
                //
                // §16.4 rules out ACCESS_BACKGROUND_LOCATION, so presence genuinely cannot start
                // from the background — the honest answer is not to pretend. MainActivity.onResume
                // re-evaluates the session, so presence resumes the moment the app is opened.
                stopping || !isAppInForeground -> Unit

                else -> androidx.core.content.ContextCompat.startForegroundService(this, intent)
            }
        } catch (e: Exception) {
            // A foreground-service start can be refused (background start restrictions, or the
            // user revoking notification access). The group session itself is unaffected — the
            // member simply is not sharing, which §8 already has an honest banner for.
            errorLogger.recordException(e)
        }
    }


    private fun observeNetworkReconnectForPendingStops() {
        val connectivityManager =
            getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                applicationScope.launch(Dispatchers.IO) {
                    runCatching { liveRideManager.retryPendingStops() }
                }
            }

            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: android.net.NetworkCapabilities,
            ) {
                val validated =
                    networkCapabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (validated) {
                    applicationScope.launch(Dispatchers.IO) {
                        runCatching { liveRideManager.retryPendingStops() }
                    }
                }
            }
        }
        try {
            connectivityManager.registerDefaultNetworkCallback(callback)
        } catch (_: Exception) {
            // Safe when network callback registration is unavailable.
        }
    }

    private fun observeLiveRideTermination() {
        applicationScope.launch {
            var previousState = trackingManager.trackingState.value
            trackingManager.trackingState.collect { currentState ->
                val wasActive = previousState != `in`.shvms.trackme.service.TrackingState.IDLE
                val nowIdle = currentState == `in`.shvms.trackme.service.TrackingState.IDLE
                previousState = currentState
                if (wasActive && nowIdle &&
                    featureFlagsManager.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_LIVE_RIDE) &&
                    liveRideManager.state.value.isActive
                ) {
                    liveRideManager.stopOrLeave(
                        reason = `in`.shvms.trackme.domain.live.LiveRideLeaveReason.RIDER_STOPPED,
                    )
                }
            }
        }
    }

    private val _pendingGroupInvite =
        MutableStateFlow<`in`.shvms.trackme.domain.group.GroupInviteLink.Invite?>(null)

    /**
     * An invite that arrived from outside the app and has not been acted on yet.
     *
     * Held on the application rather than passed through the activity because the deep link can
     * land before any UI exists — a cold start from a browser tap creates the activity, the
     * navigation graph and the Community screen in that order, and the intent is already gone by
     * the time the screen that needs it is composed.
     */
    val pendingGroupInvite: StateFlow<`in`.shvms.trackme.domain.group.GroupInviteLink.Invite?> =
        _pendingGroupInvite.asStateFlow()

    fun setPendingGroupInvite(invite: `in`.shvms.trackme.domain.group.GroupInviteLink.Invite?) {
        _pendingGroupInvite.value = invite
    }

    fun consumePendingGroupInvite() {
        _pendingGroupInvite.value = null
    }

    private val _pendingQuickStart =
        MutableStateFlow<`in`.shvms.trackme.domain.quickstart.QuickStartRequest?>(null)

    /**
     * TASK-357: a ride-start request from a launcher shortcut or the Quick Settings tile.
     * Held here for the same reason as [pendingGroupInvite]: it can arrive before Home exists.
     * Home consumes it through the normal start path, so every permission/undo safeguard applies.
     */
    val pendingQuickStart: StateFlow<`in`.shvms.trackme.domain.quickstart.QuickStartRequest?> =
        _pendingQuickStart.asStateFlow()

    fun setPendingQuickStart(request: `in`.shvms.trackme.domain.quickstart.QuickStartRequest?) {
        _pendingQuickStart.value = request
    }

    fun consumePendingQuickStart() {
        _pendingQuickStart.value = null
    }

    @Volatile
    private var recapOpenedFromNotification: Boolean = false

    /**
     * TASK-358: Marks that the upcoming weekly recap presentation was initiated by tapping the
     * proactive local notification rather than an organic in-app launch.
     */
    fun markRecapOpenedFromNotification() {
        recapOpenedFromNotification = true
    }

    /**
     * Consumes and resets the weekly recap open source so `recap_opened` fires once per recap
     * presentation with accurate attribution ("notification" vs "in_app").
     */
    fun consumeRecapOpenSource(): String {
        val fromNotification = recapOpenedFromNotification
        recapOpenedFromNotification = false
        return if (fromNotification) "notification" else "in_app"
    }

    /**
     * TASK-254: which group sheet Home asked Community to open.
     *
     * Home now carries the entry point for group rides, but the Create and Join sheets stay where
     * they were built, on Community. Rather than duplicate them, Home records the intent here and
     * switches tabs; Community opens the sheet and consumes it. Same shape as
     * [pendingGroupInvite] directly above, and for the same reason — the requesting surface and
     * the surface that can act are not composed at the same moment.
     */
    enum class GroupEntryAction { CREATE, JOIN }

    private val _pendingGroupAction = MutableStateFlow<GroupEntryAction?>(null)

    val pendingGroupAction: StateFlow<GroupEntryAction?> = _pendingGroupAction.asStateFlow()

    fun requestGroupAction(action: GroupEntryAction) {
        _pendingGroupAction.value = action
    }

    fun consumePendingGroupAction() {
        _pendingGroupAction.value = null
    }

    private val _pendingMemberFocus =
        MutableStateFlow<`in`.shvms.trackme.domain.group.MemberFocusPolicy.Focus?>(null)

    /**
     * SCOPE_1.7.3 §4 — a roster row the rider tapped, waiting for Home to point at it.
     *
     * Held here rather than passed as a nav argument, for the reason `Navigation.kt` already gives
     * about the pending invite: the tabs navigate through one `navigateToTab` helper that relies on
     * `popUpTo(start) { saveState = true }` / `restoreState`, and a parameterised `home?uid=…` route
     * would both miss the `routes.indexOf(currentRoute)` tab highlight and reintroduce exactly the
     * back-stack corruption that helper's comment documents. Same observable outcome — Home opens
     * focused on that member — with none of the blast radius.
     *
     * A **one-shot**: Home consumes it as it applies it. §4 is explicit that it must clear, or
     * returning to Home later would re-focus a member the rider has moved on from.
     */
    val pendingMemberFocus: StateFlow<`in`.shvms.trackme.domain.group.MemberFocusPolicy.Focus?> =
        _pendingMemberFocus.asStateFlow()

    fun setPendingMemberFocus(focus: `in`.shvms.trackme.domain.group.MemberFocusPolicy.Focus) {
        _pendingMemberFocus.value = focus
    }

    fun consumePendingMemberFocus() {
        _pendingMemberFocus.value = null
    }

    private val _activeViewingLiveSessionId = MutableStateFlow<String?>(null)
    val activeViewingLiveSessionId: StateFlow<String?> = _activeViewingLiveSessionId.asStateFlow()

    fun openLiveSessionViewer(sessionId: String) {
        sessionId.trim().takeIf { it.isNotEmpty() }?.let {
            _activeViewingLiveSessionId.value = it
        }
    }

    fun dismissLiveSessionViewer() {
        _activeViewingLiveSessionId.value = null
        if (::trustedWatchersRepository.isInitialized) {
            trustedWatchersRepository.requestInboxRefresh()
        }
    }

    private val _pendingWatcherInvite =
        MutableStateFlow<`in`.shvms.trackme.domain.live.LiveShareDeepLink.WatcherInvite?>(null)
    val pendingWatcherInvite: StateFlow<`in`.shvms.trackme.domain.live.LiveShareDeepLink.WatcherInvite?> =
        _pendingWatcherInvite.asStateFlow()

    fun setPendingWatcherInvite(invite: `in`.shvms.trackme.domain.live.LiveShareDeepLink.WatcherInvite?) {
        _pendingWatcherInvite.value = invite
    }

    fun consumePendingWatcherInvite() {
        _pendingWatcherInvite.value = null
    }

    private val _pendingLiveRideInvite =
        MutableStateFlow<`in`.shvms.trackme.domain.live.LiveRideDeepLink?>(null)
    val pendingLiveRideInvite: StateFlow<`in`.shvms.trackme.domain.live.LiveRideDeepLink?> =
        _pendingLiveRideInvite.asStateFlow()

    fun setPendingLiveRideInvite(invite: `in`.shvms.trackme.domain.live.LiveRideDeepLink?) {
        _pendingLiveRideInvite.value = invite
    }

    fun consumePendingLiveRideInvite() {
        _pendingLiveRideInvite.value = null
    }

}
