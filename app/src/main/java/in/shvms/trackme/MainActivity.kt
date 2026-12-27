package `in`.shvms.trackme

import android.app.ActivityManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import `in`.shvms.trackme.theme.TrackMeTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.localization.getAppStrings

import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import androidx.core.content.ContextCompat
import androidx.annotation.RequiresApi
import `in`.shvms.trackme.data.AgeSignalDecision
import `in`.shvms.trackme.ui.agegate.AgeRestrictedScreen
import `in`.shvms.trackme.ui.agegate.AgeSignalCheckingScreen
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.service.TrackingService
import `in`.shvms.trackme.ui.home.components.PiPDashboard
import `in`.shvms.trackme.ui.home.components.PiPDashboardStateSource
import `in`.shvms.trackme.ui.home.components.PiPEntryTrigger
import `in`.shvms.trackme.ui.home.components.PiPModePolicy
import `in`.shvms.trackme.ui.home.components.PiPRemoteActionKind
import `in`.shvms.trackme.ui.home.components.PiPRideState
import `in`.shvms.trackme.ui.home.components.PiPSessionDurationBucket
import `in`.shvms.trackme.ui.home.components.toPiPRideState

class MainActivity : AppCompatActivity() {

  private var pipMode by mutableStateOf(false)
  private var pipEligible = false
  private var pipRideState = PiPRideState.INACTIVE
  private var pendingPiPTrigger: PiPEntryTrigger? = null
  private var pipSessionStartedElapsedMillis: Long? = null
  private lateinit var pipDashboardStateSource: PiPDashboardStateSource

  /**
   * Receives the result of Play's in-app update flow. Registered as a field so it is in place
   * before `onCreate` finishes, as the Activity Result API requires. The result itself needs no
   * handling — a cancelled or failed update simply leaves the prompt to reappear on the next
   * check.
   */
  private val updateLauncher =
    registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }

  override fun onCreate(savedInstanceState: Bundle?) {
    val app = applicationContext as TrackMeApp
    // The first call hands the legacy TrackMe preference to AndroidX before AppCompat attaches
    // its resources. The second imports a choice made from Android's App language settings.
    app.preferencesManager.prepareApplicationLocale()
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    app.preferencesManager.reconcileApplicationLocale()
    if (!handleLiveRideDeepLink(intent)) {
      handleGroupInvite(intent)
      handleLiveShareDeepLink(intent)
    }
    handleQuickStart(intent)
    handleWeeklyRecap(intent)
    handleRecapVideoIntent(intent)
    handleFirstTripNudge(intent)

    pipDashboardStateSource = PiPDashboardStateSource(
      trackingManager = app.trackingManager,
      preferencesManager = app.preferencesManager,
      alertStore = app.pipAlertStore,
      scope = lifecycleScope,
    )
    observePiPLifecycle(app)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      pipMode = isInPictureInPictureMode
    }

    setContent {
      if (pipMode) {
        val state by pipDashboardStateSource.state.collectAsState()
        PiPDashboard(state = state)
      } else {
      val themeMode by app.preferencesManager.themeMode.collectAsState()
      val dynamicColor by app.preferencesManager.dynamicColor.collectAsState()
      val appLanguage by app.preferencesManager.appLanguage.collectAsState()
      // SCOPE_1.8.7 §6.3: the in-app half of an operator broadcast. Collected here rather than
      // inside Home because a broadcast is about the app, not about riding — it has to reach
      // someone who opens straight into History or Settings too.
      val storedBroadcasts by app.broadcastStore.broadcasts.collectAsState()
      val lastSeenBroadcast by app.broadcastStore.lastSeenCreatedAt.collectAsState()
      val appStrings = remember(appLanguage) { getAppStrings(appLanguage) }
      val updatePrompt by app.appUpdateChecker.prompt.collectAsState()
      val updateReadyToInstall by app.appUpdateChecker.readyToInstall.collectAsState()
      val ageDecision by app.ageSignalManager.decision().collectAsState()

      CompositionLocalProvider(LocalAppStrings provides appStrings) {
        TrackMeTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
          Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (ageDecision) {
              null -> AgeSignalCheckingScreen()
              AgeSignalDecision.BLOCKED -> AgeRestrictedScreen()
              AgeSignalDecision.ALLOWED -> {
                var showOnboarding by remember {
                  mutableStateOf(
                    app.onboardingState == `in`.shvms.trackme.ui.onboarding.OnboardingState.PENDING
                  )
                }
                if (showOnboarding) {
                  // Everything below is deliberately not composed underneath this. A fresh install
                  // has nothing to update from, and a dialog over the first screen someone ever
                  // sees would be its own answer to "what is this app like".
                  `in`.shvms.trackme.ui.onboarding.OnboardingScreen(
                    onFinish = { outcome ->
                      app.completeOnboarding(outcome)
                      showOnboarding = false
                    }
                  )
                } else {
                // Only the newest unread one. A stack of banners is a wall, and an operator with
                // three outstanding notices has a bigger problem than the UI can solve.
                val broadcast = storedBroadcasts.firstOrNull {
                  it.isUnread(lastSeenBroadcast) && it.appliesTo(`in`.shvms.trackme.BuildConfig.VERSION_NAME)
                }
                if (broadcast != null) {
                  `in`.shvms.trackme.ui.notifications.BroadcastBanner(
                    broadcast = broadcast,
                    onDismiss = { app.broadcastStore.markSeen(broadcast.createdAtMillis) },
                  )
                }
                MainNavigation()
                updatePrompt?.let { prompt ->
                  `in`.shvms.trackme.ui.update.AppUpdateDialog(
                    prompt = prompt,
                    onUpdate = {
                      // Play installs in-app. Only if that flow can't start — a sideloaded build,
                      // or Play unavailable — do we fall back to opening the listing.
                      if (!app.appUpdateChecker.startUpdate(updateLauncher)) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prompt.updateUrl)))
                      }
                    },
                    onDismiss = { app.appUpdateChecker.dismissUpdate(prompt.latestVersionCode) }
                  )
                }
                if (updateReadyToInstall) {
                  `in`.shvms.trackme.ui.update.UpdateReadyDialog(
                    onRestart = { app.appUpdateChecker.completeUpdate() },
                    onDismiss = { app.appUpdateChecker.dismissInstallPrompt() }
                  )
                }
                }
              }
            }
          }
        }
      }
      }
    }
    if (!app.ageSignalManager.hasCheckedBefore()) {
      lifecycleScope.launch {
        app.ageSignalManager.checkAndPersist(this@MainActivity)
      }
    }
  }



  /**
   * §7.1's cadence lever. The relay picks 10s when a human is actually looking at the map and 20s
   * when the phone is pocketed — but only if the client says which, and nothing was saying. Left
   * unset, every member reported `foreground = false` forever and the group always ran at the
   * slower interval: the difference between a map that feels live and one that lags by twenty
   * seconds.
   */
  /**
   * Reads a group invite out of the launching intent.
   *
   * Runs on both `onCreate` and `onNewIntent`: a cold start delivers it to the former, and a tap
   * while the app is already open delivers it to the latter. Missing the second would mean the
   * button silently did nothing for anyone who happened to have the app in the background —
   * which is most people, most of the time.
   */
  private fun handleGroupInvite(intent: android.content.Intent?) {
      val data = intent?.data
      val invite = `in`.shvms.trackme.domain.group.GroupInviteLink.parse(
          uriString = data?.toString(),
          fragment = data?.fragment,
          queryCode = runCatching {
              data?.getQueryParameter(`in`.shvms.trackme.domain.group.GroupInviteLink.QUERY_CODE)
          }.getOrNull(),
          extraToken = intent?.getStringExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_TOKEN),
          extraCode = intent?.getStringExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_CODE),
      ) ?: return
      // Top of the link half of the join funnel. Fired on arrival rather than on join, so an
      // invite that opens the app and is then abandoned is distinguishable from one nobody tapped.
      `in`.shvms.trackme.analytics.AnalyticsManager.trackGroupInviteOpened(viaCode = false)
      (applicationContext as? TrackMeApp)?.setPendingGroupInvite(invite)
      // CIE-004: Consumed so activity recreation or configuration changes (e.g. rotation) do not re-queue
      // duplicate group joins or fire duplicate analytics.
      intent?.removeExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_TOKEN)
      intent?.removeExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_CODE)
      if (data != null && (data.scheme == "trackme" || data.path?.startsWith("/g") == true)) {
          intent?.data = null
      }
  }

  /**
   * TASK-357: a launcher shortcut or the Quick Settings tile asked to start a ride. Parsed here,
   * acted on by Home (see `QuickStartRequest`) so the normal permission/undo path still runs.
   * Runs on both `onCreate` and `onNewIntent` for the same cold/warm reasons as group invites.
   */
  private fun handleQuickStart(intent: android.content.Intent?) {
      val request = `in`.shvms.trackme.domain.quickstart.QuickStartRequest.parse(
          action = intent?.action,
          personaName = intent?.getStringExtra(`in`.shvms.trackme.domain.quickstart.QuickStartRequest.EXTRA_PERSONA),
          sourceName = intent?.getStringExtra(`in`.shvms.trackme.domain.quickstart.QuickStartRequest.EXTRA_SOURCE),
          nowMillis = System.currentTimeMillis(),
      ) ?: return
      (applicationContext as? TrackMeApp)?.setPendingQuickStart(request)
      // Consumed: a rotation or re-delivery of this same intent must not queue a second start.
      intent?.action = null
  }

  override fun onNewIntent(intent: android.content.Intent) {
      super.onNewIntent(intent)
      setIntent(intent)
      if (!handleLiveRideDeepLink(intent)) {
          handleGroupInvite(intent)
          handleLiveShareDeepLink(intent)
      }
      handleQuickStart(intent)
      handleWeeklyRecap(intent)
      handleRecapVideoIntent(intent)
      handleFirstTripNudge(intent)
  }

  private fun handleLiveRideDeepLink(intent: android.content.Intent?): Boolean {
      val app = applicationContext as? TrackMeApp ?: return false
      if (!app.featureFlagsManager.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_LIVE_RIDE)) {
          return false
      }
      val data = intent?.data
      val uriString = data?.toString()
      if (!uriString.isNullOrBlank() &&
          `in`.shvms.trackme.data.remote.TrustedWatchersRepository.parseWatcherInviteUri(uriString) != null
      ) {
          // Watcher add-links continue through handleLiveShareDeepLink unchanged.
          return false
      }
      val parsed = `in`.shvms.trackme.domain.live.LiveRideLink.parse(
          uriString = uriString,
          fragment = data?.fragment,
          queryCode = runCatching {
              data?.getQueryParameter(`in`.shvms.trackme.domain.group.GroupInviteLink.QUERY_CODE)
          }.getOrNull(),
          extraToken = intent?.getStringExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_TOKEN),
          extraCode = intent?.getStringExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_CODE),
          extraSessionId = intent?.getStringExtra("sessionId"),
          extraType = intent?.getStringExtra("type"),
          extraShareUrl = intent?.getStringExtra("shareUrl"),
      ) ?: return false

      val pushType = intent?.getStringExtra("type")
      if (pushType == "live_share_started" || pushType == "live_share_ended") {
          AnalyticsManager.trackWatcherPushOpened()
      }
      AnalyticsManager.trackLiveRideOpened(
          platform = `in`.shvms.trackme.domain.live.LiveRideOpenPlatform.APP,
          hasInvite = parsed.canJoin,
      )
      app.setPendingLiveRideInvite(parsed)
      intent?.removeExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_TOKEN)
      intent?.removeExtra(`in`.shvms.trackme.domain.group.GroupInviteLink.EXTRA_CODE)
      intent?.removeExtra("type")
      intent?.removeExtra("sessionId")
      intent?.removeExtra("shareUrl")
      if (data != null && (data.scheme == "trackme" || data.path?.startsWith("/g") == true || data.path?.startsWith("/live") == true)) {
          intent?.data = null
      }
      return true
  }

  private fun handleLiveShareDeepLink(intent: android.content.Intent?) {
      val parsed = `in`.shvms.trackme.domain.live.LiveShareLink.parse(
          uriString = intent?.data?.toString(),
          extraSessionId = intent?.getStringExtra("sessionId"),
          extraType = intent?.getStringExtra("type"),
          extraShareUrl = intent?.getStringExtra("shareUrl"),
      ) ?: return

      val app = applicationContext as? TrackMeApp ?: return
      when (parsed) {
          is `in`.shvms.trackme.domain.live.LiveShareDeepLink.WatcherInvite -> {
              app.setPendingWatcherInvite(parsed)
              intent?.data = null
          }
          is `in`.shvms.trackme.domain.live.LiveShareDeepLink.Session -> {
              val pushType = intent?.getStringExtra("type")
              if (pushType == "live_share_started" || pushType == "live_share_ended") {
                  AnalyticsManager.trackWatcherPushOpened()
              }
              app.openLiveSessionViewer(parsed.sessionId)
              intent?.removeExtra("type")
              intent?.removeExtra("sessionId")
              intent?.removeExtra("shareUrl")
              if (`in`.shvms.trackme.domain.live.LiveShareLink.parseSessionUri(intent?.data?.toString().orEmpty()) != null) {
                  intent?.data = null
              }
          }
      }
  }

  /**
   * TASK-358: local notification clicked for completed weekly recap.
   * Marks the open source as "notification" and prompts TrackMeApp to surface the recap dialog,
   * which emits `recap_opened` once upon presentation.
   */
  private fun handleWeeklyRecap(intent: android.content.Intent?) {
      if (intent?.action != ACTION_OPEN_WEEKLY_RECAP) return
      (applicationContext as? TrackMeApp)?.apply {
          markRecapOpenedFromNotification()
          checkWeeklyRecap()
      }
      intent.action = null
  }

  private fun handleRecapVideoIntent(intent: android.content.Intent?) {
      if (intent?.action != ACTION_OPEN_RECAP_VIDEO) return
      val periodKey = intent.getStringExtra(EXTRA_RECAP_PERIOD)
      val period = `in`.shvms.trackme.domain.recap.RecapPeriod.entries.firstOrNull { it.key == periodKey }
          ?: `in`.shvms.trackme.domain.recap.RecapPeriod.MONTH
      (applicationContext as? TrackMeApp)?.requestOpenRecapVideo(period)
      intent.action = null
  }

  private fun handleFirstTripNudge(intent: android.content.Intent?) {
      if (intent?.action != ACTION_OPEN_FIRST_TRIP_NUDGE) return
      AnalyticsManager.trackFirstTripNudgeOpened()
      intent.action = null
  }

  /** Keeps Android's auto-enter bit and the single Pause/Resume action aligned to live ride state. */
  private fun observePiPLifecycle(app: TrackMeApp) {
      lifecycleScope.launch {
          repeatOnLifecycle(Lifecycle.State.STARTED) {
              combine(
                  app.trackingManager.trackingState,
                  app.preferencesManager.pipDashboardEnabled,
              ) { trackingState, enabled -> trackingState.toPiPRideState() to enabled }
                  .collect { (rideState, enabled) ->
                      pipRideState = rideState
                      pipEligible = PiPModePolicy.isEligible(rideState, enabled) && supportsPiP()
                      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) updatePiPParams()
                      if (!pipEligible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                          isInPictureInPictureMode
                      ) {
                          // Ending/finalizing a ride closes the floating window. Finishing the
                          // task leaves the user's map in front instead of resurrecting TrackMe.
                          finishPiPSession()
                          finishAndRemoveTask()
                      }
                  }
          }
      }
  }

  private fun supportsPiP(): Boolean {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
      val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
      return PiPModePolicy.isDevicePiPSupported(
          hasSystemFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE),
          isLowRamDevice = am?.isLowRamDevice == true,
      )
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun updatePiPParams() {
      if (!supportsPiP() || isDestroyed || isFinishing) return
      try {
          setPictureInPictureParams(buildPiPParams())
      } catch (_: IllegalStateException) {
          // Android Go / restricted OEM ROMs can advertise FEATURE_PICTURE_IN_PICTURE while rejecting PiP at runtime.
          pipEligible = false
      } catch (_: IllegalArgumentException) {
          pipEligible = false
      }
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun buildPiPParams(): PictureInPictureParams {
      val builder = PictureInPictureParams.Builder()
          .setAspectRatio(Rational(16, 9))
          .setActions(PiPModePolicy.remoteAction(pipRideState)?.let(::remoteAction)?.let(::listOf).orEmpty())
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          builder
              .setAutoEnterEnabled(pipEligible)
              .setSeamlessResizeEnabled(false)
      }
      return builder.build()
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun remoteAction(kind: PiPRemoteActionKind): RemoteAction {
      val app = applicationContext as TrackMeApp
      val strings = getAppStrings(app.preferencesManager.appLanguage.value)
      val (action, iconRes, label, requestCode) = when (kind) {
          PiPRemoteActionKind.PAUSE -> RemoteActionSpec(
              action = TrackingService.ACTION_PAUSE_SERVICE,
              iconRes = R.drawable.ic_notif_pause,
              label = strings.pauseTracking,
              requestCode = 41,
          )
          PiPRemoteActionKind.RESUME -> RemoteActionSpec(
              action = TrackingService.ACTION_START_OR_RESUME_SERVICE,
              iconRes = R.drawable.ic_notif_resume,
              label = strings.resumeTracking,
              requestCode = 42,
          )
      }
      val pendingIntent = PendingIntent.getService(
          this,
          requestCode,
          Intent(this, TrackingService::class.java).apply { this.action = action },
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      return RemoteAction(
          Icon.createWithResource(this, iconRes),
          label,
          label,
          pendingIntent,
      )
  }

  private data class RemoteActionSpec(
      val action: String,
      val iconRes: Int,
      val label: String,
      val requestCode: Int,
  )

  /** 1-tap PiP entry from the Active Ride HUD pill (TASK-337). */
  fun enterPiPFromHud() {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && pipEligible) {
          pendingPiPTrigger = PiPEntryTrigger.HUD_BUTTON
          if (!enterPictureInPictureMode(buildPiPParams())) pendingPiPTrigger = null
      }
  }

  /** Android 8–11 fallback. Android 12+ uses setAutoEnterEnabled for gesture navigation. */
  override fun onUserLeaveHint() {
      super.onUserLeaveHint()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
          Build.VERSION.SDK_INT < Build.VERSION_CODES.S
      ) {
          val powerManager = getSystemService(PowerManager::class.java)
          if (!pipEligible || powerManager?.isInteractive != true) return
          pendingPiPTrigger = PiPEntryTrigger.USER_LEAVE_HINT
          if (!enterPictureInPictureMode(buildPiPParams())) pendingPiPTrigger = null
      }
  }

  override fun onPictureInPictureModeChanged(
      isInPictureInPictureMode: Boolean,
      newConfig: Configuration,
  ) {
      super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
      pipMode = isInPictureInPictureMode
      if (isInPictureInPictureMode) {
          pipSessionStartedElapsedMillis = SystemClock.elapsedRealtime()
          val trigger = pendingPiPTrigger
              ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                  PiPEntryTrigger.AUTO_ENTER
              } else {
                  PiPEntryTrigger.USER_LEAVE_HINT
              }
          pendingPiPTrigger = null
          AnalyticsManager.trackPiPEntered(trigger.analyticsValue)
      } else {
          finishPiPSession()
      }
  }

  private fun finishPiPSession() {
      val started = pipSessionStartedElapsedMillis ?: return
      pipSessionStartedElapsedMillis = null
      val seconds = ((SystemClock.elapsedRealtime() - started).coerceAtLeast(0L) / 1_000L)
      AnalyticsManager.trackPiPSession(
          PiPSessionDurationBucket.fromSeconds(seconds).analyticsValue,
      )
  }

  override fun onDestroy() {
      finishPiPSession()
      super.onDestroy()
  }

  private fun setGroupForeground(inForeground: Boolean) {
      val app = applicationContext as? TrackMeApp ?: return
      app.groupSessionManager.isForeground = inForeground
      app.isAppInForeground = inForeground
      // A presence start refused while backgrounded (Android 12+ forbids a background
      // startForegroundService, and §16.4 keeps background location undeclared) is picked up here.
      if (inForeground) app.resumeGroupPresenceIfNeeded()
  }

  override fun onResume() {
      super.onResume()
      setGroupForeground(true)
      val app = applicationContext as TrackMeApp
      // Service restoration belongs to the foreground lifecycle. Starting from onCreate can
      // race the activity launch and is rejected by Android 12+ background-start policy.
      app.resumePersistedTrackingIfNeeded()
      val locationPermissionGranted = ContextCompat.checkSelfPermission(
          this@MainActivity,
          android.Manifest.permission.ACCESS_FINE_LOCATION
      ) == android.content.pm.PackageManager.PERMISSION_GRANTED
      if (locationPermissionGranted) {
          app.setLocationPermissionRevokedNotice(false)
      }
      // B2: surface a weekly recap for a just-completed week (shared foreground trigger).
      app.checkWeeklyRecap()
      lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
          runCatching { app.liveRideManager.retryPendingStops() }
      }
      if (app.authManager.currentUser.value != null) {
          lifecycleScope.launch {
              app.trustedWatchersRepository.refreshInbox()
          }
      }
  }
  override fun onPause() {
      super.onPause()
      setGroupForeground(false)
  }

  companion object {
      const val ACTION_OPEN_WEEKLY_RECAP = "in.shvms.trackme.action.OPEN_WEEKLY_RECAP"
      const val ACTION_OPEN_RECAP_VIDEO = "in.shvms.trackme.action.OPEN_RECAP_VIDEO"
      const val ACTION_OPEN_FIRST_TRIP_NUDGE = "in.shvms.trackme.action.OPEN_FIRST_TRIP_NUDGE"
      const val EXTRA_WEEK_KEY = "extra_week_key"
      const val EXTRA_RECAP_PERIOD = "extra_recap_period"
      const val EXTRA_RIDE_COUNT = "extra_ride_count"
      const val EXTRA_DISTANCE_KM = "extra_distance_km"
  }

}
