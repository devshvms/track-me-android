package `in`.shvms.trackme.domain.qa

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.model.RidePersona
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * TASK-441 / SCOPE_1.9.6 §4: the synthetic 1 h and 8 h rides Ride Details is measured on
 * (p95 frame < 17 ms on both).
 *
 * Generated, never recorded: a 1 Hz cycling trace on an invented loop with speed and altitude
 * variation and an auto-pause every 20 minutes, so the chart, its pause strips and the map all
 * carry real load. The same length and start time always give the same ride.
 *
 * Imported only by the debug build's `QaFixtureImportReceiver`; release builds never reference this.
 * The ride is a `RideSource.QA_FIXTURE` sample: never synced, out of stats, awards and progress,
 * deletable from History in one tap.
 */
internal object QaFixtureRides {
    enum class Length(val hours: Int, val title: String) {
        ONE_HOUR(1, "QA fixture · 1 h"),
        EIGHT_HOURS(8, "QA fixture · 8 h"),
    }

    const val SOURCE_INFO = "TrackMe QA fixture"

    // An invented origin; no rider has been here on our record.
    private const val ORIGIN_LAT = 12.9000
    private const val ORIGIN_LON = 77.6500
    private const val METERS_PER_DEG_LAT = 111_320.0
    private const val PAUSE_EVERY_SECONDS = 20 * 60
    private const val PAUSE_SECONDS = 120

    fun build(length: Length, startTimeMillis: Long): RideWithPoints {
        val seconds = length.hours * 3_600
        val metersPerDegLon = METERS_PER_DEG_LAT * cos(ORIGIN_LAT * PI / 180.0)
        var seed = 0x2545F491L + length.hours
        fun noise(): Double { // Deterministic in [-1, 1).
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 11).toDouble() / (1L shl 53).toDouble()) * 2.0 - 1.0
        }

        var north = 0.0
        var east = 0.0
        var distance = 0.0
        var maxSpeed = 0f
        var pausedSeconds = 0
        val points = ArrayList<GPSPointEntity>(seconds + 1)
        for (t in 0..seconds) {
            // From minute 20, never at the very end: the ride starts and finishes moving.
            val paused = t >= PAUSE_EVERY_SECONDS && t < seconds && t % PAUSE_EVERY_SECONDS < PAUSE_SECONDS
            val speed = if (paused) 0.0 else max(1.5, 6.5 + 2.0 * sin(t / 300.0) + 0.6 * noise())
            if (t > 0) {
                if (paused) {
                    pausedSeconds++
                } else {
                    // A slow turn closes a loop roughly every 40 minutes.
                    val heading = 2 * PI * t / 2_400.0 + 0.3 * sin(t / 97.0)
                    north += speed * cos(heading)
                    east += speed * sin(heading)
                    distance += speed
                }
            }
            if (speed.toFloat() > maxSpeed) maxSpeed = speed.toFloat()
            points += GPSPointEntity(
                rideId = 0L,
                latitude = ORIGIN_LAT + north / METERS_PER_DEG_LAT,
                longitude = ORIGIN_LON + east / metersPerDegLon,
                altitude = 900.0 + 40.0 * sin(t / 900.0) + 6.0 * sin(t / 61.0),
                accuracy = (5.0 + 2.0 * noise()).toFloat(),
                speed = speed.toFloat(),
                timestamp = startTimeMillis + t * 1_000L,
                isPaused = paused,
                pauseOrigin = if (paused) PauseOrigin.AUTO else null,
            )
        }
        val movingSeconds = (seconds - pausedSeconds).coerceAtLeast(1)
        val ride = RideEntity(
            startTime = startTimeMillis,
            endTime = startTimeMillis + seconds * 1_000L,
            sourceInfo = SOURCE_INFO,
            title = length.title,
            persona = RidePersona.CYCLING.name,
            source = RideSource.QA_FIXTURE,
            isSample = true,
            postRideCalculation = PostRideCalculation(
                maxSpeed = maxSpeed,
                distance = distance,
                avgSpeed = (distance / movingSeconds).toFloat(),
                pauseDuration = pausedSeconds * 1_000L,
                rawPointCount = points.size,
            ),
        )
        return RideWithPoints(ride = ride, points = points)
    }
}
