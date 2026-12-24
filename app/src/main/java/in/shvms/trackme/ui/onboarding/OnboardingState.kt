package `in`.shvms.trackme.ui.onboarding

import android.content.Context
import `in`.shvms.trackme.domain.model.RidePersona
import kotlin.math.max

/**
 * Whether the first-run walkthrough should be shown, and — separately — whether the old Start Ride
 * hint pill should still appear.
 *
 * A single `onboarding_completed` boolean cannot express this. It conflates two different people:
 * someone who finished the tour, and someone upgrading from 1.7.0 who was never offered one. Both
 * would read as "don't show the tour", but only the first has been taught the press-and-hold
 * gesture — so suppressing the pill for both strands exactly the users who still need it.
 */
enum class OnboardingState(val stored: String) {
    /** Fresh install that has not seen the walkthrough yet. */
    PENDING("pending"),

    /** Walkthrough finished or skipped forward. The pill is redundant and stays hidden. */
    DONE("done"),

    /** Upgraded from a build with no walkthrough. Never show it; leave the pill exactly as it was. */
    LEGACY("legacy");

    companion object {
        fun fromStored(stored: String?): OnboardingState? = entries.firstOrNull { it.stored == stored }
    }
}

/**
 * Decides the state the first time 1.7.1 runs, from signals that are true before any of the app's
 * own initialisation has had a chance to write to preferences.
 *
 * @param stored the persisted value, if this has already been resolved once
 * @param hasExistingPreferences whether `trackme_prefs` already held anything
 * @param wasUpdated whether the package has ever been updated (`firstInstallTime != lastUpdateTime`)
 *
 * Both signals are checked because each has a hole on its own. An upgrader who never opened
 * Settings can have empty preferences; a fresh install that arrives as an update — Play restoring
 * an app to a new device — reports as updated. Requiring *both* to look fresh keeps the tour away
 * from anyone who might already know the app, which is the safer way to be wrong.
 */
fun resolveOnboardingState(
    stored: String?,
    hasExistingPreferences: Boolean,
    wasUpdated: Boolean,
): OnboardingState {
    OnboardingState.fromStored(stored)?.let { return it }
    return if (hasExistingPreferences || wasUpdated) OnboardingState.LEGACY else OnboardingState.PENDING
}

/**
 * Whether the legacy Start Ride hint pill should render.
 *
 * Only for [OnboardingState.LEGACY]: a fresh install learns the gesture from the walkthrough, and
 * showing both would say the same thing twice.
 */
fun shouldShowStartRideHint(state: OnboardingState, hintAlreadySeen: Boolean): Boolean =
    state == OnboardingState.LEGACY && !hintAlreadySeen

/**
 * Reads and persists the state, once.
 *
 * **[resolve] must be the first thing `TrackMeApp.onCreate` does.** Most of what follows in that
 * method writes a preference eventually — so anything checking "were there already preferences?"
 * afterwards sees a non-empty file on a brand-new install, classifies it [OnboardingState.LEGACY],
 * and the walkthrough is never shown to anyone. Resolving first is what makes the emptiness check
 * mean what it says. `OnboardingStateTest` asserts the ordering from source, because the symptom
 * of getting it wrong is a screen that silently never appears.
 */
object OnboardingGate {
    private const val PREFS = "trackme_prefs"
    private const val KEY = "onboarding_state"

    fun resolve(context: Context): OnboardingState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY, null)
        val hadPreferences = prefs.all.keys.any { it != KEY }
        val wasUpdated = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.firstInstallTime != info.lastUpdateTime
        }.getOrDefault(false)

        val storedState = OnboardingState.fromStored(stored)
        val resolved = storedState
            ?: resolveOnboardingState(stored, hadPreferences, wasUpdated)
        if (storedState == null) {
            // commit(), not apply(): the very next statements in onCreate write to this same file,
            // and a process death before an async flush would re-resolve against dirtied prefs.
            prefs.edit().putString(KEY, resolved.stored).commit()
        }
        OnboardingSampleRideSeeder.initialize(context, resolved, wasUpdated)
        return resolved
    }

    fun markDone(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY, OnboardingState.DONE.stored)
        if (!prefs.contains(KEY_COMPLETED_AT)) {
            editor.putLong(KEY_COMPLETED_AT, nowMillis)
        }
        editor.apply()
    }

    fun completedAtMillis(context: Context): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_COMPLETED_AT)) return null
        return prefs.getLong(KEY_COMPLETED_AT, 0L).takeIf { it > 0L }
    }

    /**
     * Counts how many times the walkthrough has been opened, and returns the running total.
     *
     * This is the only trace a tour leaves before it finishes. Someone who abandons mid-way is
     * still [OnboardingState.PENDING], so they see it again, and the second run reports
     * `attempts = 2` — which is how abandonment becomes visible without anything being transmitted
     * while consent is still unanswered. It is a local integer until the moment it is flushed with
     * the completion event, and it is discarded with everything else if consent is declined.
     */
    fun recordAttempt(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = prefs.getInt(KEY_ATTEMPTS, 0) + 1
        prefs.edit().putInt(KEY_ATTEMPTS, next).apply()
        return next
    }

    /**
     * TASK-445: Buffers onboarding step views locally until the user answers the consent toggle
     * on the final screen. Nothing leaves the device before consent is granted.
     */
    fun recordStepViewed(context: Context, stepIndex: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_PENDING_STEPS, "").orEmpty()
            .split(",")
            .filter { it.isNotEmpty() }
        val key = stepIndex.toString()
        if (key in existing) return
        prefs.edit().putString(KEY_PENDING_STEPS, (existing + key).joinToString(",")).apply()
    }

    fun recordLocationPermissionResult(
        context: Context,
        resultWire: String,
        surfaceWire: String,
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_PENDING_LOCATION_RESULTS, "").orEmpty()
            .split(";")
            .filter { it.isNotEmpty() }
        val entry = "$resultWire|$surfaceWire"
        prefs.edit()
            .putString(KEY_PENDING_LOCATION_RESULTS, (existing + entry).joinToString(";"))
            .apply()
    }

    data class PendingFunnelEvents(
        val stepIndices: List<Int>,
        val locationResults: List<Pair<String, String>>,
    )

    fun consumePendingFunnelEvents(context: Context): PendingFunnelEvents {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val steps = prefs.getString(KEY_PENDING_STEPS, "").orEmpty()
            .split(",")
            .mapNotNull { it.toIntOrNull() }
        val locationResults = prefs.getString(KEY_PENDING_LOCATION_RESULTS, "").orEmpty()
            .split(";")
            .mapNotNull { raw ->
                val parts = raw.split("|")
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) {
                    parts[0] to parts[1]
                } else null
            }
        prefs.edit()
            .remove(KEY_PENDING_STEPS)
            .remove(KEY_PENDING_LOCATION_RESULTS)
            .apply()
        return PendingFunnelEvents(stepIndices = steps, locationResults = locationResults)
    }

    private const val KEY_ATTEMPTS = "onboarding_attempts"
    private const val KEY_COMPLETED_AT = "onboarding_completed_at_millis"
    private const val KEY_PENDING_STEPS = "onboarding_pending_steps"
    private const val KEY_PENDING_LOCATION_RESULTS = "onboarding_pending_location_results"
}

/**
 * How a walkthrough ended. Counts and booleans only — nothing here identifies anyone.
 */
data class OnboardingOutcome(
    val attempts: Int,
    val furthestPage: Int,
    val usedSkip: Boolean,
    val seconds: Int,
    /** `-1` means the page was never visited; `0` means visited for less than one second. */
    val welcomeDwellSeconds: Int,
    val rideDwellSeconds: Int,
    val historyDwellSeconds: Int,
    val togetherDwellSeconds: Int,
    val permissionsDwellSeconds: Int,
    val readyDwellSeconds: Int,
    val analyticsEnabled: Boolean,
    val locationGranted: Boolean,
    val notificationsGranted: Boolean,
    /** Local handoff only. It is intentionally omitted from the analytics event. */
    val selectedPersona: RidePersona,
)

/**
 * In-memory, monotonic page timing. No intermediate value is persisted or transmitted.
 *
 * A visited bit is kept separately from elapsed milliseconds so an immediate visit remains `0`
 * while a page jumped over by Skip remains `-1` in the terminal outcome.
 */
internal class OnboardingDwellAccumulator(
    private val pageCount: Int,
    private val nowMillis: () -> Long,
    initiallyRunning: Boolean = true,
) {
    private val totalsMillis = LongArray(pageCount)
    private val visited = BooleanArray(pageCount)
    private var activePage: Int? = null
    private var segmentStartedAtMillis: Long? = null
    private var isRunning = initiallyRunning

    fun enter(page: Int) {
        require(page in 0 until pageCount)
        if (activePage == page && segmentStartedAtMillis != null) return
        val now = nowMillis()
        closeSegment(now)
        activePage = page
        visited[page] = true
        segmentStartedAtMillis = if (isRunning) now else null
    }

    fun pause() {
        closeSegment(nowMillis())
        segmentStartedAtMillis = null
        isRunning = false
    }

    fun resume(page: Int) {
        require(page in 0 until pageCount)
        val now = nowMillis()
        isRunning = true
        if (activePage != page) {
            closeSegment(now)
            activePage = page
            segmentStartedAtMillis = null
        }
        visited[page] = true
        if (segmentStartedAtMillis == null) segmentStartedAtMillis = now
    }

    fun snapshotSeconds(): List<Int> {
        val snapshot = totalsMillis.copyOf()
        val page = activePage
        val startedAt = segmentStartedAtMillis
        if (page != null && startedAt != null) {
            snapshot[page] += max(0L, nowMillis() - startedAt)
        }
        return snapshot.indices.map { index ->
            if (visited[index]) (snapshot[index] / 1_000L).toInt() else -1
        }
    }

    private fun closeSegment(now: Long) {
        val page = activePage ?: return
        val startedAt = segmentStartedAtMillis ?: return
        totalsMillis[page] += max(0L, now - startedAt)
    }
}
