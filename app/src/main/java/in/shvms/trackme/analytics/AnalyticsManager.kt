package `in`.shvms.trackme.analytics

import android.app.Application
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import `in`.shvms.trackme.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.posthog.PostHog

object AnalyticsManager {
    private const val TAG = "AnalyticsManager"
    private const val PREFS_NAME = "trackme_prefs"
    private const val PREF_KEY_LOCAL_CONSENT = "telemetry_enabled"
    // TASK-355: persisted once-per-install `Application Installed` ownership (see InstallEventPolicy).
    private const val PREF_KEY_INSTALL_EVENT_STATE = "install_event_state"
    private const val PREF_KEY_ONBOARDING_STEPS_SENT = "funnel_onboarding_steps_sent"
    private var isInitialized = false
    private var configListener: ListenerRegistration? = null
    private var installPrefs: android.content.SharedPreferences? = null
    private val inMemoryOnboardingStepsSent = mutableSetOf<String>()
    internal var funnelCaptureSinkForTests: ((String, Map<String, Any>) -> Unit)? = null
    internal var funnelEnabledOverrideForTests: Boolean? = null
    private var installEventState: InstallEventState = InstallEventState.NOT_APPLICABLE
    private var installVersionName: String? = null
    private var installVersionCode: Long = 0L

    // Local consent is read synchronously from the same store Settings writes. The remote flag
    // remains an emergency kill switch, but it can never grant consent that the user did not give.
    private val _localConsent = MutableStateFlow(false)
    private val _remoteAllowed = MutableStateFlow(true)
    private val _isTelemetryEnabled = MutableStateFlow(false)
    val isTelemetryEnabled: StateFlow<Boolean> = _isTelemetryEnabled.asStateFlow()

    fun init(application: Application) {
        if (isInitialized) return

        TelemetryEnvironment.configure(application)

        val prefs = application.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        _localConsent.value = prefs.getBoolean(PREF_KEY_LOCAL_CONSENT, false)
        recomputeEffective()

        // TASK-250 / TASK-330: a build that may not deliver does not start the SDK at all.
        //
        // Opting out would already stop capture, and every track function below checks the same
        // flag -- but "no SDK, no queue, no network" is a guarantee that does not depend on getting
        // 50 call sites right, and it is the guarantee shvm asked for. The Firestore config
        // listener is skipped with it: its only job is to feed the remote kill switch, which cannot
        // change an answer that is already false.
        if (!TelemetryEnvironment.allowsDelivery) {
            Log.i(TAG, "Telemetry delivery suppressed: ${TelemetryEnvironment.suppressionReason}")
            isInitialized = true
            return
        }

        // 1. Setup Firestore Config Listener
        val firestore = FirebaseFirestore.getInstance()
        configListener = firestore.collection("config").document("telemetry_settings")
            .addSnapshotListener { snapshot, e ->
                if (e != null) {
                    Log.e(TAG, "Listen failed for telemetry_settings.", e)
                    return@addSnapshotListener
                }

                if (snapshot != null && snapshot.exists()) {
                    _remoteAllowed.value = snapshot.getBoolean("isTelemetryEnabled") ?: true
                    recomputeEffective()
                    Log.d(TAG, "Remote telemetry allow-state updated: ${_remoteAllowed.value}")
                } else {
                    Log.d(TAG, "telemetry_settings document does not exist, remote allow-state defaults to true")
                    _remoteAllowed.value = true
                    recomputeEffective()
                }
            }

        // 2. Initialize PostHog SDK
        // TASK-330: set optOut BEFORE PostHogAndroid.setup() so lifecycle observers registered
        // during setup() never emit Application Installed / Application Opened before consent.
        val config = PostHogAndroidConfig(
            projectToken = BuildConfig.POSTHOG_API_KEY,
            host = "https://eu.i.posthog.com"
        ).apply {
            captureApplicationLifecycleEvents = true
            captureScreenViews = false // We handle this manually in Compose
            optOut = !_isTelemetryEnabled.value
        }
        
        PostHogAndroid.setup(application, config)
        isInitialized = true
        resolveInstallEventState(application, prefs)
        applyOptState()
    }

    /**
     * TASK-355: decide, once, whether this process owns an install event that the SDK dropped.
     * The SDK emits it inside setup() while consent is still false (TASK-330), then never retries.
     */
    private fun resolveInstallEventState(
        application: Application,
        prefs: android.content.SharedPreferences,
    ) {
        installPrefs = prefs
        val stored = InstallEventState.fromStored(prefs.getString(PREF_KEY_INSTALL_EVENT_STATE, null))
        val info = runCatching {
            application.packageManager.getPackageInfo(application.packageName, 0)
        }.getOrNull()
        installVersionName = info?.versionName
        installVersionCode = info?.let {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) it.longVersionCode
            else @Suppress("DEPRECATION") it.versionCode.toLong()
        } ?: 0L
        // Unknown package info must never count as an install: it would inflate acquisition.
        installEventState = if (info == null && stored == null) {
            InstallEventState.NOT_APPLICABLE
        } else {
            InstallEventPolicy.resolveState(stored, info?.firstInstallTime ?: 0L, info?.lastUpdateTime ?: 0L)
        }
        if (stored != installEventState) {
            prefs.edit().putString(PREF_KEY_INSTALL_EVENT_STATE, installEventState.name).apply()
        }
    }

    private fun maybeEmitInstallEvent() {
        if (!InstallEventPolicy.shouldEmit(installEventState, _isTelemetryEnabled.value)) return
        installEventState = InstallEventState.SENT
        installPrefs?.edit()?.putString(PREF_KEY_INSTALL_EVENT_STATE, InstallEventState.SENT.name)?.apply()
        PostHog.capture(
            "Application Installed",
            properties = mapOf(
                "version" to (installVersionName ?: ""),
                "build" to installVersionCode,
                "install_event_source" to "first_consent",
            ),
        )
    }

    /** Update local consent immediately after the Settings toggle changes. */
    fun updateLocalConsent(enabled: Boolean) {
        _localConsent.value = enabled
        recomputeEffective()
    }

    private fun recomputeEffective() {
        _isTelemetryEnabled.value = TelemetryConsentState(
            localConsent = _localConsent.value,
            remoteAllowed = _remoteAllowed.value,
            environmentAllowsDelivery = TelemetryEnvironment.allowsDelivery,
        ).isEnabled
        applyOptState()
    }

    private fun applyOptState() {
        if (!isInitialized) return
        // TASK-250: nothing to opt in or out of when the SDK was never started.
        if (!TelemetryEnvironment.allowsDelivery) return
        if (_isTelemetryEnabled.value) PostHog.optIn() else PostHog.optOut()
        maybeEmitInstallEvent()
    }

    // Authentication
    fun identifyUser(userId: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.identify(userId)
    }
    
    fun trackUserLoggedIn() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("user_logged_in")
    }

    fun trackUserSignedUp() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("user_signed_up")
    }

    // Account Management
    fun trackAccountDeletionRequested(reason: String? = null) {
        if (!_isTelemetryEnabled.value) return
        val props = mutableMapOf<String, Any>()
        reason?.let { props["reason"] = it }
        PostHog.capture("account_deletion_requested", properties = props)
    }

    fun trackDataDownloadRequested() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("data_download_requested")
    }

    // App Performance & Errors — taxonomy parity with iOS. These remain unwired until a
    // crash handler/ANR watchdog is deliberately introduced on both platforms.
    fun trackAppCrashDetected(errorMessage: String, errorStack: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "app_crash_detected",
            properties = mapOf(
                "error_message" to errorMessage,
                "error_stack" to errorStack
            )
        )
    }

    fun trackScreenStuckDetected(screenName: String, stuckDurationSeconds: Long) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "screen_stuck_detected",
            properties = mapOf(
                "screen_name" to screenName,
                "stuck_duration_seconds" to stuckDurationSeconds
            )
        )
    }

    // Background Tracking Reliability — Android's GPS-staleness watchdog is the equivalent
    // of iOS's CLLocationManager pause/resume callbacks. These have no event properties.
    fun trackLocationUpdatesPaused() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("location_updates_paused")
    }

    fun trackLocationUpdatesResumed() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("location_updates_resumed")
    }

    fun trackHelpOpened() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("help_opened")
    }

    /** TASK-419 / SCOPE_1.9.6 §6 — coarse UI surface only; zero location/route data. */
    internal fun rideDetailExpandedProperties(surface: String): Map<String, Any> {
        val normalized = if (surface == "map") "map" else "chart"
        return mapOf("surface" to normalized)
    }

    fun trackRideJoin(undo: Boolean, legs: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(if (undo) "ride_join_undone" else "ride_join_created", properties = mapOf("legs" to legs))
    }

    fun trackRideDetailExpanded(surface: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("ride_detail_expanded", properties = rideDetailExpandedProperties(surface))
    }

    /** TASK-422 / SCOPE_1.9.6 §6 — the award type only; never a value, date, place or ride. */
    internal fun achievementProperties(type: `in`.shvms.trackme.domain.achievements.AchievementType): Map<String, Any> =
        mapOf("type" to type.wireName)

    /** A card badge's key as event properties, or null for a key that is not a TASK-422 award. */
    internal fun achievementAddedToCardProperties(badgeKey: String?): Map<String, Any>? =
        `in`.shvms.trackme.domain.achievements.AchievementType.fromWireName(badgeKey)?.let(::achievementProperties)

    /** For the ride just saved only, never for awards a backfill or restore recomputes. */
    fun trackAchievementEarned(type: `in`.shvms.trackme.domain.achievements.AchievementType) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("achievement_earned", properties = achievementProperties(type))
    }

    /** When a card carrying an award is saved or shared; [badgeKey] is that `ShareCardBadge.key`. */
    fun trackAchievementAddedToCard(badgeKey: String?) {
        if (!_isTelemetryEnabled.value) return
        val properties = achievementAddedToCardProperties(badgeKey) ?: return
        PostHog.capture("achievement_added_to_card", properties = properties)
    }

    /** TASK-419 / SCOPE_1.9.6 §6 — toggle state only; zero location/route data. */
    internal fun autoPauseToggledProperties(shown: Boolean): Map<String, Any> =
        mapOf("shown" to shown)

    fun trackAutoPauseToggled(shown: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("auto_pause_toggled", properties = autoPauseToggledProperties(shown))
    }

    fun trackSupportContactStarted(faqExpandedCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("support_contact_started", properties = mapOf("faq_expanded_count" to faqExpandedCount))
    }

    /** TASK-356 / TASK-383: orphaned-ride recovery ran and changed something. Coarse properties only. */
    fun trackRideRecovered(
        recoveredCount: Int,
        discardedCount: Int,
        totalMeters: Double,
        batteryOptimized: Boolean? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        if (!RecoveryTelemetry.shouldReport(recoveredCount, discardedCount)) return
        PostHog.capture(
            RecoveryTelemetry.EVENT,
            properties = RecoveryTelemetry.properties(
                recoveredCount = recoveredCount,
                discardedCount = discardedCount,
                totalMeters = totalMeters,
                batteryOptimized = batteryOptimized,
            ),
        )
    }

    fun trackRecoveryBatteryGuardShown(surface: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            RecoveryTelemetry.GUARD_SHOWN_EVENT,
            properties = RecoveryTelemetry.guardProperties(surface),
        )
    }

    fun trackRecoveryBatterySettingsOpened(surface: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            RecoveryTelemetry.GUARD_OPENED_EVENT,
            properties = RecoveryTelemetry.guardProperties(surface),
        )
    }

    // Core Rides
    fun trackRideStarted(rideId: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "ride_started",
            properties = mapOf(
                "ride_id" to rideId
            )
        )
    }

    // distance_km is Double for cross-platform type parity (decision_log 2026-07-20 — no
    // Float/Double fragmentation in PostHog). TASK-418 adds coarse `persona` and `source_kind`
    // only (zero coordinates, place names, or route data).
    internal fun rideCompletedProperties(
        rideId: String,
        durationSeconds: Long,
        distanceKm: Double,
        persona: String = "auto",
        sourceKind: String = "recorded",
    ): Map<String, Any> = mapOf(
        "ride_id" to rideId,
        "duration_seconds" to durationSeconds,
        "distance_km" to distanceKm,
        "persona" to normalizeRidePersona(persona),
        "source_kind" to normalizeRideSourceKind(sourceKind),
    )

    internal fun normalizeRidePersona(raw: String?): String = when (raw?.trim()?.uppercase()) {
        "WALK" -> "walk"
        "RUN" -> "run"
        "CYCLING" -> "cycling"
        "BIKE_DRIVE" -> "bike_drive"
        "CAR_DRIVE" -> "car_drive"
        else -> "auto"
    }

    internal fun normalizeRideSourceKind(raw: String?): String = when (raw?.trim()?.uppercase()) {
        "IMPORTED" -> "imported"
        else -> "recorded"
    }

    fun trackRideCompleted(
        rideId: String,
        durationSeconds: Long,
        distanceKm: Double,
        persona: String = "auto",
        sourceKind: String = "recorded",
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "ride_completed",
            properties = rideCompletedProperties(
                rideId = rideId,
                durationSeconds = durationSeconds,
                distanceKm = distanceKm,
                persona = persona,
                sourceKind = sourceKind,
            )
        )
    }

    // --- Export / share funnel (TASK-305) ---------------------------------------------------
    //
    // The share artifact is the only channel that compounds, and until 1.8.7 it was completely
    // dark: ReplayExportAction, ExportPreviewDialog and GalleryImageSaver all existed and fired
    // nothing, so nobody could say whether a single route image had ever been exported. The
    // acquisition plan scored the loop low "with low confidence" — the low confidence was the
    // absence of evidence, not evidence of absence.
    //
    // §Guardrails: count exports, never contents. No latitude, longitude, ride title, name or
    // email may appear in any property here. `kind` and counts only.

    /** The preview opened. Top of the funnel — everything below is measured against this. */
    fun trackExportPreviewOpened(surface: ExportSurface) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_preview_opened",
            properties = mapOf("surface" to surface.value)
        )
    }

    /**
     * A style control was changed. [control] is the control's identity, never its value, so this
     * says which knobs people reach for without recording what their export looks like.
     */
    fun trackExportStyleChanged(control: ExportStyleControl) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_style_changed",
            properties = mapOf("control" to control.value)
        )
    }

    /**
     * A render finished or failed. The duration is why this carries `success` rather than being
     * split in two: a render that fails after 40 seconds and one that fails instantly are
     * different bugs, and only a single event with both fields can tell them apart.
     */
    fun trackExportRendered(
        kind: ExportArtifactKind,
        success: Boolean,
        durationMillis: Long,
        failureReason: String? = null,
        /** SCOPE_1.8.9: which template produced it — see [trackExportTemplateSelected]. Null for Custom. */
        template: String? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_rendered",
            properties = buildMap {
                put("kind", kind.value)
                put("success", success)
                put("duration_ms", durationMillis)
                failureReason?.let { put("failure_reason", it) }
                template?.let { put("template", it) }
            }
        )
    }

    /**
     * SCOPE_1.8.9 §12 R2 — a template was chosen in the Templates tab.
     *
     * This is the one place this funnel records a control's *value*, and it is argued rather than
     * slipped in beside the others. The guardrail forbids describing someone's export; a template's
     * identity describes nothing about the ride — no place, no distance, no time, nothing drawn — and
     * it is the entire question five templates were built to answer. Five designs shipped without
     * this would be five designs and no way to learn which one anybody wanted.
     */
    fun trackExportTemplateSelected(template: `in`.shvms.trackme.domain.export.template.ExportTemplateId) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_template_selected",
            properties = mapOf("template" to template.analyticsValue)
        )
    }

    /** Written to the device gallery. A real outcome even when nothing is then shared. */
    fun trackExportSavedToGallery(
        kind: ExportArtifactKind,
        success: Boolean,
        /** A share card's `ShareCardContent.telemetryProperties`: what it shows, never a value. */
        card: Map<String, Any> = emptyMap(),
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_saved_to_gallery",
            properties = card + mapOf("kind" to kind.value, "success" to success)
        )
    }

    /** The OS share sheet was presented. Distinct from [trackExportShared] — see that comment. */
    fun trackExportShareSheetOpened(kind: ExportArtifactKind) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_share_sheet_opened",
            properties = mapOf("kind" to kind.value)
        )
    }

    /**
     * The user committed to a destination in the share sheet.
     *
     * These are two events, not one, because of TASK-289: `group_invite_sent` fired on sheet
     * *presentation*, so its 2-of-42 baseline counted openings and could not be compared with
     * anything measured afterwards. Opening a sheet and picking a destination are different
     * things, and conflating them makes a funnel that reads as real and is not.
     *
     * **The chosen app is deliberately not recorded**, though Android hands it to us and
     * `TASK_305_…md` phase 1 asks for it "where the OS exposes it". `GroupInviteChosenReceiver`
     * already settled this for the invite loop — *"which app someone invites their friend through
     * is not ours to collect"* — and the same reasoning applies harder here: a share target is a
     * record of what else is on someone's phone and how they use it, which is exactly the kind of
     * ambient collection this app's whole positioning refuses. Knowing Instagram versus WhatsApp
     * would genuinely inform the artifact design; it is not worth being the app that logs it.
     * Overruling this is shvm's call, and it should be a written one.
     */
    fun trackExportShared(kind: ExportArtifactKind, card: Map<String, Any> = emptyMap()) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "export_shared",
            properties = card + mapOf("kind" to kind.value)
        )
    }

    /** TASK-359: Route card shared to an external destination (attributed social acquisition). */
    fun trackRouteCardShared(
        template: String,
        channel: String? = null,
        mode: String? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        val props = mutableMapOf<String, Any>(
            "template" to template,
            "utm_source" to "route_card"
        )
        channel?.let { props["channel"] = it }
        mode?.let { props["mode"] = it }
        PostHog.capture("route_card_shared", properties = props)
    }

    fun trackRideStartAborted(method: RideStartAbortMethod) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "ride_start_aborted",
            properties = mapOf(
                "method" to method.analyticsValue
            )
        )
    }

    // Live Sharing
    // --- Group Ride (§9) ------------------------------------------------------------------
    //
    // §9's funnel, and its counter-metrics, which it insists are tracked "with equal
    // seriousness":
    //
    //   group_created -> invite_sent -> member_joined -> group_started -> co_presence_minutes
    //
    // What is deliberately NOT collected, per §9: "any coordinate, any group name, any member
    // relationship, any inference about who rides with whom. Aggregate counts only. This is a
    // constraint on the analytics, not just on the product." No uid is ever a property here — the
    // groupId is ephemeral and dies with the session, which is why it is safe to correlate on.

    fun trackGroupCreated(durationMinutes: Int, maxMembers: Int, hasDestination: Boolean, hasStartTime: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_created",
            properties = mapOf(
                "duration_minutes" to durationMinutes,
                "max_members" to maxMembers,
                "has_destination" to hasDestination,
                "has_start_time" to hasStartTime,
            )
        )
    }

    /**
     * Android Sharesheet proxy for the growth loop's first step (§2.5).
     *
     * Android reports that the rider selected a destination; it cannot report whether they then
     * pressed Send inside that other app. Calling this `group_invite_sent` made a stronger claim
     * than the platform can prove, so Android records the observable boundary explicitly. iOS can
     * keep `group_invite_sent` because UIActivityViewController reports completed activity.
     *
     * No destination/component is collected, so this still reveals nothing about whom the rider
     * invited or which app they chose.
     */
    fun trackGroupInviteDestinationChosen() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_invite_destination_chosen")
    }

    /**
     * An invite reached the app — a link opened, or a code was submitted.
     *
     * Sits between `invite_sent` and `member_joined`, which previously ran straight into each
     * other. Without it a link that opens the app and then fails is indistinguishable from a link
     * nobody ever tapped, so the growth loop cannot tell a distribution problem from a join
     * problem.
     */
    fun trackGroupInviteOpened(viaCode: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_invite_opened", properties = mapOf("via_code" to viaCode))
    }

    /**
     * Why a join attempt did not become a member.
     *
     * [reason] is a fixed vocabulary — the relay's own error codes plus the client-side ones — and
     * never the exception message, which is prose and could carry server text. §9's constraint
     * holds: no code, no token, no group identity, just the category.
     */
    fun trackGroupJoinFailed(reason: GroupJoinFailure, viaCode: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_join_failed",
            properties = mapOf("reason" to reason.analyticsValue, "via_code" to viaCode),
        )
    }

    /**
     * The leader removed a member — a safety control, counted for the same reason as
     * [trackGroupLeft]: to prove it is reachable. Never who was removed.
     */
    fun trackGroupMemberRemoved(memberCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_member_removed", properties = mapOf("member_count" to memberCount))
    }

    /**
     * A destination or start time was set after creation.
     *
     * `group_created` records both as they stood at creation, so without this a group that gains a
     * destination later is counted forever as one that never had one — and §2.9's ETA work is
     * sized off exactly that number. Booleans only: no coordinates, no times.
     */
    fun trackGroupMetaUpdated(hasDestination: Boolean, hasStartTime: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_meta_updated",
            properties = mapOf(
                "has_destination" to hasDestination,
                "has_start_time" to hasStartTime,
            ),
        )
    }

    fun trackGroupMemberJoined(memberCount: Int, viaCode: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_member_joined",
            properties = mapOf("member_count" to memberCount, "via_code" to viaCode)
        )
    }

    fun trackGroupStarted(memberCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_started", properties = mapOf("member_count" to memberCount))
    }

    /**
     * §9's north-star input: "co-presence retention — do members of a live group return more than
     * solo users?" Minutes only, no route, no coordinates.
     */
    fun trackGroupCoPresence(minutes: Int, memberCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_co_presence_minutes",
            properties = mapOf("minutes" to minutes, "member_count" to memberCount)
        )
    }

    /**
     * A SAFETY counter-metric, not a growth one.
     *
     * §9 is explicit and it is easy to get backwards: "heavy use of the exit controls is a healthy
     * signal, not a problem. Near-zero leave usage most likely means the control is
     * undiscoverable, which is a red flag. **Nobody should be tasked with reducing the leave
     * rate.**" This event exists to prove the exit is findable, and should never be optimised down.
     */
    fun trackGroupLeft(secondsInGroup: Int, wasLeader: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_left",
            properties = mapOf(
                "seconds_in_group" to secondsInGroup,
                "was_leader" to wasLeader,
            )
        )
    }

    fun trackGroupEnded(secondsAlive: Int, memberCount: Int, reason: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_ended",
            properties = mapOf(
                "seconds_alive" to secondsAlive,
                "member_count" to memberCount,
                "reason" to reason,
            )
        )
    }

    /**
     * §8's degraded state, so the ops metrics in §9 ("503 rate", "position staleness p95") have a
     * client-side counterpart. A relay outage the clients absorbed silently is still an outage.
     */
    /**
     * §7 — status usage, at the coarsest resolution that can answer the question.
     *
     * **The 4-character code deliberately never leaves the device.** The draft argued four
     * characters carry no PII; that was wrong. "Crashed", "Need help" and "Tired" are health- and
     * safety-adjacent information about a person, and the code *is* that information in compressed
     * form. Unlinked sensitive-category data is still sensitive-category data, and logging it would
     * also drag a health disclosure into Play Data Safety and the App Store privacy label —
     * directly against §5.1's posture.
     *
     * Severity tier is retained because it is the one aggregate that answers a question we must be
     * able to answer: is the alert tier being used, and is it being muted?
     */
    fun trackGroupStatusSet(severityDigit: Char) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_status_set", properties = mapOf("severity" to severityDigit.toString()))
    }

    fun trackGroupStatusCleared(byUser: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_status_cleared", properties = mapOf("by_user" to byUser))
    }

    /**
     * The alert-fatigue signal, and §7's **named falsifier**: if the mute rate climbs, E3 was the
     * wrong call and a later release demotes alerting to passive. Stated up front so it cannot be
     * rationalised away later.
     */
    fun trackGroupAlert(event: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(groupAlertEventName(event))
    }

    /** §7 — if most taps route to a stale age, §5.3's freshness gate is too loose. */
    fun trackGroupDirectionsOpened(ageBucket: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_directions_opened", properties = mapOf("age_bucket" to ageBucket))
    }

    /**
     * SCOPE_1.7.3 §2(a) — a cascade delete the cloud genuinely refused.
     *
     * **Two properties, and deliberately no more.** Not which ride, not when it was ridden, not
     * where, and not the point count — that would fingerprint a specific ride. A delete is the one
     * action where the user has said "stop holding this", and instrumenting it in detail would be
     * the wrong lesson to draw from having good telemetry.
     *
     * Only a rejection is reported. Offline-queued is a normal outcome (§0 contract 6) and firing
     * this for it would make the dashboard read as a permanent outage every time someone deletes a
     * ride in a tunnel.
     */
    fun trackRideDeleteFailed(cause: String, bulk: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "ride_delete_failed",
            properties = mapOf("cause" to cause, "bulk" to bulk),
        )
    }

    /**
     * §7 — finally distinguishes our outages from riders' dead zones, which we cannot tell apart
     * today. No uid, no group, no coordinates.
     */
    fun trackGroupPresencePaused(cause: String, durationBucket: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_presence_paused",
            properties = mapOf("cause" to cause, "duration_bucket" to durationBucket),
        )
    }

    fun trackGroupDegraded(consecutiveFailures: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("group_degraded", properties = mapOf("consecutive_failures" to consecutiveFailures))
    }

    /** SCOPE_1.8.4 §5.3 — method only; never ride, route, or group identity. */
    fun trackPiPEntered(trigger: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("pip_entered", properties = mapOf("trigger" to trigger))
    }

    /** Bucketed visible-session length; exact timestamps and exact ride duration stay local. */
    fun trackPiPSession(durationBucket: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "pip_session_seconds",
            properties = mapOf("duration_bucket" to durationBucket),
        )
    }

    internal fun cleanupRemovalBucket(count: Int): String = when (count) {
        0 -> "0"
        1 -> "1"
        in 2..5 -> "2_5"
        in 6..10 -> "6_10"
        else -> "11_plus"
    }

    fun trackCloudRideCleanup(removed: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("cloud_ride_cleanup", properties = mapOf("removed_bucket" to cleanupRemovalBucket(removed)))
    }

    // TASK-205 dashboard taxonomy. Every value is deliberately coarse and allowlisted here; route,
    // local ride ID, exact time, title, and raw metric history have no parameter slot.
    fun trackHomeDashboardViewed(historyBucket: String) {
        if (!_isTelemetryEnabled.value) return
        require(historyBucket in setOf("empty", "early", "established"))
        PostHog.capture("home_dashboard_viewed", properties = mapOf("history_bucket" to historyBucket))
    }

    fun trackActivityStartCtaTapped(
        persona: `in`.shvms.trackme.domain.model.RidePersona,
        method: ActivityStartMethod,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "activity_start_cta_tapped",
            properties = mapOf("persona" to persona.name, "method" to method.analyticsValue),
        )
    }

    fun trackActivityModeChipSelected(
        persona: `in`.shvms.trackme.domain.model.RidePersona,
        previousPersona: `in`.shvms.trackme.domain.model.RidePersona,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "activity_mode_chip_selected",
            properties = mapOf(
                "persona" to persona.name,
                "previous_persona" to previousPersona.name,
            ),
        )
    }

    fun trackHomeInsightShown(insightType: String) {
        if (!_isTelemetryEnabled.value) return
        require(insightType in setOf("return", "period_comparison", "dominant_persona", "early_journey_1", "early_journey_2"))
        PostHog.capture("home_insight_shown", properties = mapOf("insight_type" to insightType))
    }

    fun trackHomeRecentActivityOpened(persona: `in`.shvms.trackme.domain.model.RidePersona) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("home_recent_activity_opened", properties = mapOf("persona" to persona.name))
    }

    fun trackHomeGroupMapOpened() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("home_group_map_opened")
    }

    /** SCOPE_1.8.4 §5.3 — the pure contract admits only method/outcome properties. */
    fun trackVoiceEvent(event: `in`.shvms.trackme.domain.voice.VoiceTelemetryEvent) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(event.name, properties = event.properties)
    }

    /**
     * §2.9's calibration event — the reason ETA is built a release before it is shown.
     *
     * "No coordinates, no destination, no group identity — just two durations and a persona."
     */
    fun trackGroupEtaCalibration(sample: `in`.shvms.trackme.domain.group.EtaCalibration.Sample) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "group_eta_calibration",
            properties = mapOf(
                "predicted_seconds" to sample.predictedSeconds,
                "actual_seconds" to sample.actualSeconds,
                "absolute_error_seconds" to sample.absoluteErrorSeconds,
                "percentage_error" to sample.percentageError,
                "persona" to (sample.persona ?: "unknown"),
            )
        )
    }

    fun trackLiveShareStarted(shareId: String, recipientCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_started",
            properties = mapOf(
                "share_id" to shareId,
                "session_id" to shareId,
                "recipient_count" to recipientCount
            )
        )
    }

    fun trackLiveShareEnded(shareId: String, durationSeconds: Long) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_ended",
            properties = mapOf(
                "share_id" to shareId,
                "session_id" to shareId,
                "duration_seconds" to durationSeconds
            )
        )
    }

    /** TASK-382: Bucketed trusted watcher count so exact social graph sizes never enter analytics. */
    fun bucketWatcherCount(count: Int): String = when {
        count <= 0 -> "0"
        count == 1 -> "1"
        count <= 3 -> "2_3"
        else -> "4_5"
    }

    /** TASK-382: Fired when a rider starts sharing with trip-ended watcher assurance enabled. */
    fun trackTripAssuranceEnabled(watcherCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "trip_assurance_enabled",
            properties = mapOf(
                "watcher_count_bucket" to bucketWatcherCount(watcherCount),
            )
        )
    }

    /** TASK-382: Fired when rider-confirmed stop dispatches trip-ended watcher assurance. */
    fun trackTripAssuranceEndSent(stopKind: String, watcherCount: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "trip_assurance_end_sent",
            properties = mapOf(
                "stop_kind" to stopKind,
                "watcher_count_bucket" to bucketWatcherCount(watcherCount),
            )
        )
    }

    // Screen tracking
    fun trackScreenViewed(screenName: String, durationSeconds: Long) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "screen_viewed",
            properties = mapOf(
                "screen_name" to normalizeScreenName(screenName),
                "duration_seconds" to durationSeconds
            )
        )
    }

    // ------------------------------------------------------------------------------------
    // v1.6.0 retention taxonomy (A1). snake_case names + typed props, NO PII (no lat/lng,
    // no names/emails/titles). iOS MUST emit identical event names + property keys/types.
    // These are emitted by the feature layer (B1–B4), only when the surface is actually
    // shown/acted on — never speculatively.
    // ------------------------------------------------------------------------------------

    /** B1 — reveal_type in {"pr","first_ride","milestone","default"}. */
    fun trackPostRideRevealShown(revealType: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "post_ride_reveal_shown",
            properties = mapOf(
                "reveal_type" to revealType
            )
        )
    }

    /** B2 — weekly gain-framed recap surfaced. distance_km is Double (parity). */
    fun trackWeeklyRecapShown(weekKey: String, rideCount: Int, distanceKm: Double) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "weekly_recap_shown",
            properties = mapOf(
                "week_key" to weekKey,
                "ride_count" to rideCount,
                "distance_km" to distanceKm
            )
        )
    }

    /** TASK-358: Proactive local notification delivered for completed week recap. */
    fun trackRecapSent(weekKey: String, rideCount: Int, distanceKm: Double) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_sent",
            properties = mapOf(
                "week_key" to weekKey,
                "ride_count" to rideCount,
                "distance_km" to distanceKm
            )
        )
    }

    /** TASK-358: Weekly recap opened by the rider (source: "notification" or "in_app"). */
    fun trackRecapOpened(source: String, weekKey: String, rideCount: Int, distanceKm: Double) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_opened",
            properties = mapOf(
                "source" to source,
                "week_key" to weekKey,
                "ride_count" to rideCount,
                "distance_km" to distanceKm
            )
        )
    }

    /** TASK-379 (v1.9.5): One-time Day-1 first-trip local nudge delivered (zero PII). */
    fun trackFirstTripNudgeSent() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("first_trip_nudge_sent", properties = mapOf("platform" to "android"))
    }

    /** TASK-379 (v1.9.5): One-time Day-1 first-trip local nudge tapped to open Home (zero PII). */
    fun trackFirstTripNudgeOpened() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture("first_trip_nudge_opened", properties = mapOf("platform" to "android"))
    }

    /** TASK-358: Weekly recap card shared to external destination. */
    fun trackRecapShared(weekKey: String, rideCount: Int, distanceKm: Double) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_shared",
            properties = mapOf(
                "week_key" to weekKey,
                "ride_count" to rideCount,
                "distance_km" to distanceKm
            )
        )
    }

    /** TASK-465 / SCOPE_1.9.8 §13: Recap video ready for a period (enums only; no places/km/coords). */
    fun trackRecapVideoReady(period: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_ready",
            properties = mapOf("period" to period)
        )
    }

    /** TASK-465 / SCOPE_1.9.8 §13: Recap video preview opened (source: history|world_hub|notification). */
    fun trackRecapVideoOpened(period: String, source: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_opened",
            properties = mapOf(
                "period" to period,
                "source" to source
            )
        )
    }

    /** TASK-465 / SCOPE_1.9.8 §13: Recap video export finished (result: success|cancelled|failed). */
    fun trackRecapVideoExported(period: String, durationSeconds: Double, result: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_exported",
            properties = mapOf(
                "period" to period,
                "duration_bucket" to recapDurationBucket(durationSeconds),
                "result" to result
            )
        )
    }

    /** TASK-465 / SCOPE_1.9.8 §13: Recap video saved or shared (target: instagram|whatsapp|other|saved). */
    fun trackRecapVideoShared(period: String, target: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "recap_shared",
            properties = mapOf(
                "period" to period,
                "target" to target
            )
        )
    }

    private fun recapDurationBucket(durationSeconds: Double): String = when {
        durationSeconds < 15.0 -> "lt15"
        durationSeconds < 30.0 -> "15_30"
        durationSeconds < 45.0 -> "30_45"
        else -> "45_50"
    }

    /** B3 — active-week streak advanced. `froze` reserved for the freeze/tolerance path. */
    fun trackWeeklyStreakUpdated(streakWeeks: Int, froze: Boolean) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "weekly_streak_updated",
            properties = mapOf(
                "streak_weeks" to streakWeeks,
                "froze" to froze
            )
        )
    }

    /** B4 — in-app review prompt requested (system may or may not show it). */
    fun trackReviewPromptRequested(platform: String = "android") {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "review_prompt_requested",
            properties = mapOf(
                "platform" to platform
            )
        )
    }

    /**
     * The first-run walkthrough's funnel — one event, emitted when the walkthrough ends.
     *
     * Deliberately a single terminal event rather than a stream of page events. Everything before
     * the last screen happens before the user has answered the consent question, and transmitting
     * progress through the very screens that ask for consent would contradict the thing being
     * asked. [attempts] carries most of what a stream would have said: a tour abandoned and
     * re-entered arrives as `attempts > 1`, with nothing having left the device in between.
     *
     * **Read [analyticsOptIn] with care.** It can only ever arrive `true`, because a user who
     * declines is a user whose events are not sent — that is what declining means. It is recorded
     * so the event is self-describing, not so the opt-in *rate* can be read off it. That rate has
     * to come from install counts against completions, and anyone reading this property as a rate
     * will conclude everybody opts in.
     */
    fun trackOnboardingCompleted(
        attempts: Int,
        furthestPage: Int,
        usedSkip: Boolean,
        seconds: Int,
        welcomeDwellSeconds: Int,
        rideDwellSeconds: Int,
        historyDwellSeconds: Int,
        togetherDwellSeconds: Int,
        permissionsDwellSeconds: Int,
        readyDwellSeconds: Int,
        analyticsOptIn: Boolean,
        locationGranted: Boolean,
        notificationsGranted: Boolean,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "onboarding_completed",
            properties = mapOf(
                "attempts" to attempts,
                "furthest_page" to furthestPage,
                "used_skip" to usedSkip,
                "seconds" to seconds,
                "dwell_welcome_seconds" to welcomeDwellSeconds,
                "dwell_ride_seconds" to rideDwellSeconds,
                "dwell_history_seconds" to historyDwellSeconds,
                "dwell_together_seconds" to togetherDwellSeconds,
                "dwell_permissions_seconds" to permissionsDwellSeconds,
                "dwell_ready_seconds" to readyDwellSeconds,
                "analytics_opt_in" to analyticsOptIn,
                "location_granted" to locationGranted,
                "notifications_granted" to notificationsGranted,
            )
        )
    }

    // ------------------------------------------------------------------------------------
    // TASK-445 (SCOPE_1.9.7 C2 step 2): week-1 funnel events
    // ------------------------------------------------------------------------------------

    private fun isFunnelTelemetryEnabled(): Boolean =
        funnelEnabledOverrideForTests ?: _isTelemetryEnabled.value

    private fun emitFunnelEvent(name: String, properties: Map<String, Any>) {
        val sink = funnelCaptureSinkForTests
        if (sink != null) {
            sink(name, properties)
        } else {
            PostHog.capture(name, properties = properties)
        }
    }

    internal fun resetFunnelTestState() {
        inMemoryOnboardingStepsSent.clear()
        funnelCaptureSinkForTests = null
        funnelEnabledOverrideForTests = null
    }

    fun trackOnboardingStepViewed(step: String, stepIndex: Int) {
        if (!isFunnelTelemetryEnabled()) return
        val prefs = installPrefs
        val sent = prefs?.getStringSet(PREF_KEY_ONBOARDING_STEPS_SENT, emptySet())
            ?.toMutableSet()
            ?: inMemoryOnboardingStepsSent
        if (!sent.add(step)) return
        if (prefs != null) {
            prefs.edit().putStringSet(PREF_KEY_ONBOARDING_STEPS_SENT, sent).apply()
        }
        emitFunnelEvent(
            Week1FunnelTelemetry.EVENT_ONBOARDING_STEP_VIEWED,
            Week1FunnelTelemetry.onboardingStepViewedProperties(step, stepIndex),
        )
    }

    fun trackLocationPermissionResult(
        result: Week1FunnelTelemetry.LocationPermissionResult,
        background: Week1FunnelTelemetry.BackgroundLocationState,
        surface: Week1FunnelTelemetry.PermissionSurface,
    ) {
        if (!isFunnelTelemetryEnabled()) return
        emitFunnelEvent(
            Week1FunnelTelemetry.EVENT_LOCATION_PERMISSION_RESULT,
            Week1FunnelTelemetry.locationPermissionResultProperties(result, background, surface),
        )
    }

    fun trackNotificationPermissionResult(
        result: Week1FunnelTelemetry.NotificationPermissionResult,
        surface: Week1FunnelTelemetry.PermissionSurface,
    ) {
        if (!isFunnelTelemetryEnabled()) return
        emitFunnelEvent(
            Week1FunnelTelemetry.EVENT_NOTIFICATION_PERMISSION_RESULT,
            Week1FunnelTelemetry.notificationPermissionResultProperties(result, surface),
        )
    }

    fun trackRideFirstFix(
        waitMillis: Long,
        accuracyMeters: Float,
        isFirstRide: Boolean,
    ) {
        if (!isFunnelTelemetryEnabled()) return
        emitFunnelEvent(
            Week1FunnelTelemetry.EVENT_RIDE_FIRST_FIX,
            Week1FunnelTelemetry.rideFirstFixProperties(waitMillis, accuracyMeters, isFirstRide),
        )
    }

    fun trackRideNoFix(
        waitedMillis: Long,
        isFirstRide: Boolean,
    ) {
        if (!isFunnelTelemetryEnabled()) return
        emitFunnelEvent(
            Week1FunnelTelemetry.EVENT_RIDE_NO_FIX,
            Week1FunnelTelemetry.rideNoFixProperties(waitedMillis, isFirstRide),
        )
    }

    /** Age-signal compliance outcome. Category and decision are coarse, non-PII values. */
    fun trackAgeSignalChecked(platform: String = "android", category: String, decision: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "age_signal_checked",
            properties = mapOf(
                "platform" to platform,
                "category" to category,
                "decision" to decision
            )
        )
    }

    // ------------------------------------------------------------------------------------
    // v1.9.3 Live Share 1-tap & Trusted Watchers (zero PII, zero coordinates)
    // ------------------------------------------------------------------------------------

    fun trackLiveShareTappedHome(watcherAutoCount: Int = 0) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_tapped_home",
            properties = mapOf(
                "platform" to "android",
                "auto_watcher_count" to watcherAutoCount,
            )
        )
    }

    fun trackLiveShare1TapMidRide(watcherAutoCount: Int = 0) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_1tap_mid_ride",
            properties = mapOf(
                "platform" to "android",
                "auto_watcher_count" to watcherAutoCount,
            )
        )
    }

    fun trackLiveShareStoppedKeepRide() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_stopped_keep_ride",
            properties = mapOf("platform" to "android")
        )
    }

    fun trackLiveShareStoppedRide() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_stopped_ride",
            properties = mapOf("platform" to "android")
        )
    }

    fun trackLiveShareViewed(sessionId: String, surface: String = "in_app_viewer") {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_viewed",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "surface" to surface,
                "platform" to "android"
            )
        )
    }

    fun trackLiveShareLocationRendered(
        sessionId: String,
        pathPoints: Int,
        hasHeading: Boolean,
        isStopped: Boolean
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_location_rendered",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "path_points" to pathPoints,
                "pathPoints" to pathPoints,
                "has_heading" to hasHeading,
                "hasHeading" to hasHeading,
                "is_stopped" to isStopped,
                "isStopped" to isStopped,
                "platform" to "android"
            )
        )
    }

    fun trackLiveShareViewerLowBattery(sessionId: String, batteryLevel: Int) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_viewer_low_battery_shown",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "battery_level" to batteryLevel,
                "batteryLevel" to batteryLevel,
                "platform" to "android"
            )
        )
    }

    fun trackLiveShareViewerShareClicked(sessionId: String) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_viewer_share_clicked",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "platform" to "android"
            )
        )
    }

    fun trackLiveShareDirectionsClicked(sessionId: String, provider: String = "google_maps") {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_directions_clicked",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "provider" to provider,
                "platform" to "android"
            )
        )
    }

    fun trackLiveShareViewerHealthSampled(
        sessionId: String,
        pollLatencyMs: Long,
        statusCode: Int,
        isActive: Boolean,
        hasLocation: Boolean,
        batteryLevel: Int?,
        pointCount: Int
    ) {
        if (!_isTelemetryEnabled.value) return
        val props = mutableMapOf<String, Any>(
            "session_id" to sessionId,
            "sessionId" to sessionId,
            "poll_latency_ms" to pollLatencyMs,
            "pollLatencyMs" to pollLatencyMs,
            "status_code" to statusCode,
            "statusCode" to statusCode,
            "is_active" to isActive,
            "isActive" to isActive,
            "has_location" to hasLocation,
            "hasLocation" to hasLocation,
            "point_count" to pointCount,
            "pointCount" to pointCount,
            "platform" to "android"
        )
        if (batteryLevel != null) {
            props["battery_level"] = batteryLevel
            props["batteryLevel"] = batteryLevel
        }
        PostHog.capture("live_share_viewer_health_sampled", properties = props)
    }

    fun trackLiveShareViewerErrorLogged(
        sessionId: String,
        errorCode: String,
        statusCode: Int
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_viewer_error_logged",
            properties = mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "error_code" to errorCode,
                "errorCode" to errorCode,
                "status_code" to statusCode,
                "statusCode" to statusCode,
                "platform" to "android"
            )
        )
    }

    fun trackTrustedWatcherAdded() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "trusted_watcher_added",
            properties = mapOf("platform" to "android")
        )
    }

    fun trackTrustedWatcherRemoved() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "trusted_watcher_removed",
            properties = mapOf("platform" to "android")
        )
    }

    fun trackWatcherPushOpened() {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "watcher_push_opened",
            properties = mapOf("platform" to "android")
        )
    }

    fun trackLiveShareZeroViewerHibernation(
        sessionId: String,
        isHibernating: Boolean,
        idleSeconds: Long,
        intervalSeconds: Long,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_share_zero_viewer_hibernation",
            properties = `in`.shvms.trackme.data.remote.LiveShareManager.buildZeroViewerHibernationTelemetryPayload(
                sessionId = sessionId,
                isHibernating = isHibernating,
                idleDurationMs = idleSeconds * 1000L,
                intervalMs = intervalSeconds * 1000L,
                platform = "android",
            )
        )
    }

    // TASK-371..373 (v1.9.4) / TASK-383 (v1.9.5): Privacy-safe Hands-Free funnel & session-deduped offer impressions
    internal val handsFreeOfferSessionGate = `in`.shvms.trackme.domain.tracking.HandsFreeOfferSessionGate()

    private fun captureHandsFree(event: `in`.shvms.trackme.domain.tracking.HandsFreeTelemetryEvent) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(event.name, properties = event.properties)
    }

    fun trackHandsFreeOfferShown(surface: String) {
        if (!handsFreeOfferSessionGate.shouldEmit(surface, _isTelemetryEnabled.value)) return
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.offerShown(surface))
    }

    fun trackHandsFreeEnabled(surface: String, dwellMinutes: Int) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.enabled(surface, dwellMinutes))
    }

    fun trackHandsFreeDisabled(surface: String) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.disabled(surface))
    }

    fun trackHandsFreeStandbyArmed(trigger: String, timeoutMinutes: Int = 120) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.standbyArmed(trigger, timeoutMinutes))
    }

    fun trackHandsFreeRideAutoStarted(standbyWaitSeconds: Int, activityType: String) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.rideAutoStarted(standbyWaitSeconds, activityType))
    }

    fun trackHandsFreeRideAutoEnded(dwellMinutes: Int, croppedPoints: Int, wasGpsThrottled: Boolean) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.rideAutoEnded(dwellMinutes, croppedPoints, wasGpsThrottled))
    }

    fun trackHandsFreeFalseStartAborted(elapsedSeconds: Int, distanceMeters: Int) {
        captureHandsFree(`in`.shvms.trackme.domain.tracking.HandsFreeTelemetryContract.falseStartAborted(elapsedSeconds, distanceMeters))
    }

    // TASK-468 / SCOPE_1.9.8 §14: Live ride enum-only telemetry (no locations, no PII).
    fun trackLiveRideStarted(source: `in`.shvms.trackme.domain.live.LiveRideStartSource) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_ride_started",
            properties = mapOf(
                "platform" to "android",
                "source" to source.wireValue,
            ),
        )
    }

    fun trackLiveRideLinkShared(
        target: `in`.shvms.trackme.domain.live.LiveRideLinkShareTarget,
        ridersCount: Int? = null,
        watchersCount: Int? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_ride_link_shared",
            properties = mapOf(
                "platform" to "android",
                "target" to target.wireValue,
                "riders_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(ridersCount),
                "watchers_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(watchersCount),
            ),
        )
    }

    fun trackLiveRideOpened(
        platform: `in`.shvms.trackme.domain.live.LiveRideOpenPlatform = `in`.shvms.trackme.domain.live.LiveRideOpenPlatform.APP,
        hasInvite: Boolean = false,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_ride_opened",
            properties = mapOf(
                "platform" to platform.wireValue,
                "has_invite" to hasInvite,
            ),
        )
    }

    fun trackLiveRideJoined(
        activity: `in`.shvms.trackme.domain.live.LiveRideActivity,
        ridersCount: Int? = null,
        watchersCount: Int? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_ride_joined",
            properties = mapOf(
                "platform" to "android",
                "activity" to activity.wireValue,
                "riders_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(ridersCount),
                "watchers_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(watchersCount),
            ),
        )
    }

    fun trackLiveRideLeft(
        reason: `in`.shvms.trackme.domain.live.LiveRideLeaveReason,
        ridersCount: Int? = null,
        watchersCount: Int? = null,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_ride_left",
            properties = mapOf(
                "platform" to "android",
                "reason" to reason.wireValue,
                "riders_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(ridersCount),
                "watchers_bucket" to `in`.shvms.trackme.domain.live.LiveRideCopy.countBucket(watchersCount),
            ),
        )
    }

    /**
     * TASK-474 (SCOPE_1.9.8 §14.1): tap on the watch view GPS button.
     * Records the view shown (a/b/c) and OS permission result only — never coordinates or session ID.
     */
    fun trackLiveWatchLocate(
        view: `in`.shvms.trackme.domain.live.LiveWatchView,
        access: `in`.shvms.trackme.domain.live.LiveWatchLocationAccess,
    ) {
        if (!_isTelemetryEnabled.value) return
        PostHog.capture(
            "live_watch_locate",
            properties = mapOf(
                "view" to view.telemetryValue,
                "permission" to access.telemetryValue,
            ),
        )
    }
}

enum class RideStartAbortMethod(val analyticsValue: String) {
    PRE_COMMIT("pre_commit"),
    POST_COMMIT_UNDO("post_commit_undo"),
    SHORT_INDOOR_TEST("short_indoor_test"),
}

enum class ActivityStartMethod(val analyticsValue: String) {
    PRIMARY("primary"),
    PERSONA_PICKER("persona_picker"),
    // TASK-357: one-tap start surfaces outside the app.
    SHORTCUT("shortcut"),
    TILE("tile"),
    LIVE_INVITE("live_invite"),
}

/**
 * Why a join attempt failed, as a closed vocabulary.
 *
 * The relay's codes are reused verbatim rather than remapped, so a spike here can be read straight
 * against the server's own logs without a translation table in between.
 */
enum class GroupJoinFailure(val analyticsValue: String) {
    /** Failed [in.shvms.trackme.domain.group.GroupCrypto.normalizeJoinCode] — never reached the relay. */
    MALFORMED_CODE("malformed_code"),

    /** Resolved, but the relay held no token for it: expired, or already ended. */
    EXPIRED("expired"),

    GROUP_FULL("group_full"),
    GROUP_NOT_FOUND("group_not_found"),
    JOIN_RATE_LIMITED("join_rate_limited"),

    /** Signed out, so the roster could not be sealed. Distinct from a relay refusal. */
    SIGNED_OUT("signed_out"),

    /** Never reached the relay — no connectivity, DNS, or timeout. */
    NETWORK("network"),

    UNKNOWN("unknown"),
}

/**
 * Pure consent contract used by [AnalyticsManager] and its JVM tests.
 *
 * TASK-250 added the third term. It has **no default on purpose**: a default would let a future
 * call site silently opt back into delivery from a debug build, which is exactly the shape of the
 * TASK-246 defect — a parameter that reads as harmless and is wrong on the paths that omit it.
 */
internal data class TelemetryConsentState(
    val localConsent: Boolean,
    val remoteAllowed: Boolean,
    val environmentAllowsDelivery: Boolean,
) {
    val isEnabled: Boolean get() = localConsent && remoteAllowed && environmentAllowsDelivery
}


/** Which preview the export came from. */
enum class ExportSurface(val value: String) {
    RIDE_DETAIL("ride_detail"),
    MULTI_RIDE_COMPARE("multi_ride_compare"),
}

/** What was produced. The two artifacts have different costs and very different share rates. */
enum class ExportArtifactKind(val value: String) {
    IMAGE("image"),
    VIDEO("video"),
    /** SCOPE_1.8.9 §6.2 — a transparent layer for someone's own photo; a different share, counted apart. */
    STICKER("sticker"),
}

/**
 * Which control was adjusted — the control's identity, never its value.
 *
 * Recording the value would make the event a description of the user's export, which the
 * guardrail forbids; recording the identity answers the question that matters, which is whether
 * the controls are worth their place in the rail.
 */
enum class ExportStyleControl(val value: String) {
    RATIO("ratio"),
    MAP_TYPE("map_type"),
    MAP_LABELS("map_labels"),
    PRIVACY_TRIM("privacy_trim"),
    MARKERS("markers"),
    STATS_OVERLAY("stats_overlay"),
    THEME("theme"),
    FIGURES("figures"),
    LEGEND("legend"),
    /** SCOPE_1.8.9 §9 — the Templates / Custom tab. */
    MODE("mode"),
    PLACE("place"),
    MAP_BACKGROUND("map_background"),
    LIGHT("light"),
}

internal fun groupAlertEventName(event: String): String = "group_status_alert_$event"

internal fun normalizeScreenName(raw: String): String = raw.substringBefore('/')
