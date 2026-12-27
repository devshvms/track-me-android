package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import java.util.Locale

/**
 * SCOPE_1.9.8 §14 & TASK-467 — activity enum carried with a Live ride session.
 *
 * Walk -> walking / "Join and walk" / "live walk"
 * Run -> running / "Join and run" / "live run"
 * Cycle & Bike -> riding / "Join and ride" / "live ride"
 * Car -> driving / "Join and drive" / "live drive"
 */
enum class LiveRideActivity(val wireValue: String) {
    WALK("walk"),
    RUN("run"),
    CYCLE("cycle"),
    BIKE("bike"),
    CAR("car");

    enum class WordingFamily {
        WALK,
        RUN,
        RIDE,
        DRIVE,
    }

    val wordingFamily: WordingFamily
        get() = when (this) {
            WALK -> WordingFamily.WALK
            RUN -> WordingFamily.RUN
            CYCLE, BIKE -> WordingFamily.RIDE
            CAR -> WordingFamily.DRIVE
        }

    fun toRidePersona(): RidePersona = when (this) {
        WALK -> RidePersona.WALK
        RUN -> RidePersona.RUN
        CYCLE -> RidePersona.CYCLING
        BIKE -> RidePersona.BIKE_DRIVE
        CAR -> RidePersona.CAR_DRIVE
    }

    companion object {
        fun fromPersona(persona: RidePersona): LiveRideActivity = when (persona) {
            RidePersona.WALK -> WALK
            RidePersona.RUN -> RUN
            RidePersona.CYCLING -> CYCLE
            RidePersona.BIKE_DRIVE -> BIKE
            RidePersona.CAR_DRIVE -> CAR
            RidePersona.AUTO -> CYCLE
        }

        fun fromWire(raw: String?): LiveRideActivity {
            val clean = raw?.trim()?.lowercase(Locale.ROOT) ?: return CYCLE
            return entries.firstOrNull { it.wireValue == clean } ?: when (clean) {
                "cycling" -> CYCLE
                "motorbike", "bike_drive", "ride" -> BIKE
                "car_drive", "drive" -> CAR
                else -> CYCLE
            }
        }
    }
}

/**
 * Aggregate counts published for a Live ride session.
 * Unknown counts are null and hidden from the UI (never rendered as "null" or fake zeroes).
 */
data class LiveRideCounts(
    val riders: Int?,
    val watchers: Int?,
)

data class LiveRideMetadata(
    val activity: LiveRideActivity,
    val counts: LiveRideCounts,
)

enum class LiveRideStartSource(val wireValue: String) {
    START_SHEET("start_sheet"),
    RIDE_SCREEN("ride_screen"),
    HOME_CARD("home_card"),
}

enum class LiveRideLinkShareTarget(val wireValue: String) {
    SYSTEM_SHEET("system_sheet"),
    COPY("copy"),
    TRUSTED_WATCHERS("trusted_watchers"),
}

enum class LiveRideLeaveReason(val wireValue: String) {
    RIDER_STOPPED("rider_stopped"),
    HOST_ENDED("host_ended"),
    EXPIRED("expired"),
    REMOVED("removed"),
}

enum class LiveRideOpenPlatform(val wireValue: String) {
    APP("app"),
    WEB("web"),
}

object LiveRideCopy {
    const val MAX_COUPLED_DURATION_MINUTES = 240

    fun liveNoun(activity: LiveRideActivity, strings: AppStrings): String = when (activity.wordingFamily) {
        LiveRideActivity.WordingFamily.WALK -> strings.liveRideNounWalk
        LiveRideActivity.WordingFamily.RUN -> strings.liveRideNounRun
        LiveRideActivity.WordingFamily.RIDE -> strings.liveRideNounRide
        LiveRideActivity.WordingFamily.DRIVE -> strings.liveRideNounDrive
    }

    fun joinAction(activity: LiveRideActivity, strings: AppStrings): String = when (activity.wordingFamily) {
        LiveRideActivity.WordingFamily.WALK -> strings.liveRideJoinWalk
        LiveRideActivity.WordingFamily.RUN -> strings.liveRideJoinRun
        LiveRideActivity.WordingFamily.RIDE -> strings.liveRideJoinRide
        LiveRideActivity.WordingFamily.DRIVE -> strings.liveRideJoinDrive
    }

    fun activeSegmentTemplate(activity: LiveRideActivity, strings: AppStrings): String = when (activity.wordingFamily) {
        LiveRideActivity.WordingFamily.WALK -> strings.liveRideWalkingSegment
        LiveRideActivity.WordingFamily.RUN -> strings.liveRideRunningSegment
        LiveRideActivity.WordingFamily.RIDE -> strings.liveRideRidingSegment
        LiveRideActivity.WordingFamily.DRIVE -> strings.liveRideDrivingSegment
    }

    /**
     * Formats `"2 walking · 3 watching"` when both counts are known, or the known half alone
     * when only one is present. Returns null when neither count is known.
     */
    fun formatCounts(
        activity: LiveRideActivity,
        riders: Int?,
        watchers: Int?,
        strings: AppStrings,
        locale: Locale = Locale.getDefault(),
    ): String? {
        val safeRiders = riders?.coerceAtLeast(0)
        val safeWatchers = watchers?.coerceAtLeast(0)
        val ridersPart = safeRiders?.let { count ->
            String.format(locale, activeSegmentTemplate(activity, strings), count)
        }
        val watchersPart = safeWatchers?.let { count ->
            String.format(locale, strings.liveRideWatchingSegment, count)
        }
        return when {
            ridersPart != null && watchersPart != null -> "$ridersPart · $watchersPart"
            ridersPart != null -> ridersPart
            watchersPart != null -> watchersPart
            else -> null
        }
    }

    fun countBucket(count: Int?): String = when {
        count == null || count < 0 -> "unknown"
        count == 0 -> "0"
        count == 1 -> "1"
        count <= 3 -> "2_3"
        count <= 5 -> "4_5"
        else -> "6_plus"
    }
}
