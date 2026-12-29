package `in`.shvms.trackme.domain.live

/**
 * Share duration choices (shvm, 29 Dec 18:04: "share until ride stops", the default).
 *
 * A share tied to a ride already stops when the ride ends. "Until ride stops" sets no shorter
 * limit: it asks for the server's own maximum, which stays the backstop (240 min for a paired
 * Live ride, 1440 min for a plain share). The server refuses a Live ride above 240, so this
 * never asks for more.
 */
object LiveShareDurations {
    const val LIVE_RIDE_UNTIL_RIDE_STOPS_MINUTES = LiveRideCopy.MAX_COUPLED_DURATION_MINUTES
    const val PLAIN_SHARE_UNTIL_RIDE_STOPS_MINUTES = 1440
    const val PLAIN_SHARE_UNLINKED_DEFAULT_MINUTES = 30

    /** Live ride sheet: Until ride stops (default), 30 min, 1 hr, 2 hr. */
    val LIVE_RIDE_OPTIONS: List<Int> = listOf(LIVE_RIDE_UNTIL_RIDE_STOPS_MINUTES, 30, 60, 120)
    const val LIVE_RIDE_DEFAULT_MINUTES = LIVE_RIDE_UNTIL_RIDE_STOPS_MINUTES

    /** Plain share tied to a ride: Until ride stops (default), 30 min, 1 hr, 2 hr. Not tied: as before. */
    fun plainShareOptions(stopsWithRide: Boolean): List<Int> =
        if (stopsWithRide) listOf(PLAIN_SHARE_UNTIL_RIDE_STOPS_MINUTES, 30, 60, 120) else listOf(30, 60, 120, 1440)

    fun plainShareDefaultMinutes(stopsWithRide: Boolean): Int =
        if (stopsWithRide) PLAIN_SHARE_UNTIL_RIDE_STOPS_MINUTES else PLAIN_SHARE_UNLINKED_DEFAULT_MINUTES

    fun isLiveRideUntilRideStops(minutes: Int): Boolean = minutes == LIVE_RIDE_UNTIL_RIDE_STOPS_MINUTES

    fun isPlainShareUntilRideStops(minutes: Int, stopsWithRide: Boolean): Boolean =
        stopsWithRide && minutes == PLAIN_SHARE_UNTIL_RIDE_STOPS_MINUTES
}
