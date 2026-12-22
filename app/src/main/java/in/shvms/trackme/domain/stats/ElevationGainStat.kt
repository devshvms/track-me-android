package `in`.shvms.trackme.domain.stats

/**
 * TASK-444: Ride Details shows elevation gain as "—", not "0 m", when the ride has no altitude
 * data. "No altitude data" is the test that hides the chart's elevation line: every altitude is
 * 0 m, which is what a fix without altitude records (TrackingService stores 0.0 for those).
 * iOS: `ElevationGainStat`.
 */
object ElevationGainStat {
    const val UNAVAILABLE_TEXT = "—"

    fun hasAltitudeData(altitudes: Sequence<Double>): Boolean = altitudes.any { it != 0.0 }

    /** Until the points are read (null) the figure shows, as it did before this change. */
    fun showsFigure(hasAltitudeData: Boolean?): Boolean = hasAltitudeData ?: true
}
