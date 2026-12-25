package `in`.shvms.trackme.domain.home

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.data.remote.FeatureFlagsManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ClassicRecapAvailabilityTest {
    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var flags: FeatureFlagsManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("test_recap_flags", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        flags = FeatureFlagsManager(prefs)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `production room and feature flag gate ready, disabled, and ineligible recap card`() = runBlocking {
        val mondayNov16Utc = LocalDate.of(2026, 11, 16).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val prevWeekMon = LocalDate.of(2026, 11, 9).atTime(8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val prevWeekWed = LocalDate.of(2026, 11, 11).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        // Seed 2 completed recorded trips in last completed week totaling 6.2 km.
        db.rideDao().insertRide(
            RideEntity(
                startTime = prevWeekMon,
                endTime = prevWeekMon + 1_200_000L,
                persona = "CYCLING",
                postRideCalculation = PostRideCalculation(maxSpeed = 6f, distance = 3_200.0, avgSpeed = 4f, pauseDuration = 0L),
            ),
        )
        db.rideDao().insertRide(
            RideEntity(
                startTime = prevWeekWed,
                endTime = prevWeekWed + 1_200_000L,
                persona = "WALK",
                postRideCalculation = PostRideCalculation(maxSpeed = 2f, distance = 3_000.0, avgSpeed = 1.5f, pauseDuration = 0L),
            ),
        )
        val eligibleSummaries = db.rideDao().getAllCompletedRideSummaries().first()
        assertEquals(2, eligibleSummaries.size)

        // 1. Disabled (`rx_recap = false`) -> never ready, no open action.
        var openedPeriod: ClassicRecapPeriod? = null
        val (disabledReady, disabledAction) = ClassicRecapAvailability.resolveOpenAction(
            rxRecapEnabled = flags.isEnabled(FeatureFlag.RX_RECAP),
            summaries = eligibleSummaries,
            onNavigateToRecap = { openedPeriod = it },
            nowMillis = mondayNov16Utc,
            zoneId = ZoneOffset.UTC,
        )
        assertFalse(disabledReady)
        assertNull(disabledAction)

        // 2. Ready (`rx_recap = true` + eligible completed rides) -> ready + invokes callback.
        flags.applyRemoteDocument(mapOf(FeatureFlag.RX_RECAP.key to true))
        val (ready, action) = ClassicRecapAvailability.resolveOpenAction(
            rxRecapEnabled = flags.isEnabled(FeatureFlag.RX_RECAP),
            summaries = eligibleSummaries,
            onNavigateToRecap = { openedPeriod = it },
            nowMillis = mondayNov16Utc,
            zoneId = ZoneOffset.UTC,
        )
        assertTrue(ready)
        assertNotNull(action)
        action!!.invoke()
        assertEquals(ClassicRecapPeriod.WEEK, openedPeriod)

        // 3. Ineligible (`< 5.0 km`, sample rides, or unfinished current week) -> not ready even when enabled.
        db.rideDao().deleteAllRides()
        val currentWeekTue = LocalDate.of(2026, 11, 17).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        db.rideDao().insertRide(
            RideEntity(
                startTime = prevWeekMon,
                endTime = prevWeekMon + 600_000L,
                persona = "WALK",
                postRideCalculation = PostRideCalculation(maxSpeed = 2f, distance = 1_500.0, avgSpeed = 1.5f, pauseDuration = 0L),
            ),
        )
        db.rideDao().insertRide(
            RideEntity(
                startTime = prevWeekWed,
                endTime = prevWeekWed + 600_000L,
                persona = "WALK",
                isSample = true,
                postRideCalculation = PostRideCalculation(maxSpeed = 2f, distance = 4_500.0, avgSpeed = 1.5f, pauseDuration = 0L),
            ),
        )
        db.rideDao().insertRide(
            RideEntity(
                startTime = currentWeekTue,
                endTime = currentWeekTue + 900_000L,
                persona = "CYCLING",
                postRideCalculation = PostRideCalculation(maxSpeed = 6f, distance = 8_000.0, avgSpeed = 5f, pauseDuration = 0L),
            ),
        )
        val ineligibleSummaries = db.rideDao().getAllCompletedRideSummaries().first()
        val (ineligibleReady, ineligibleAction) = ClassicRecapAvailability.resolveOpenAction(
            rxRecapEnabled = flags.isEnabled(FeatureFlag.RX_RECAP),
            summaries = ineligibleSummaries,
            onNavigateToRecap = { openedPeriod = it },
            nowMillis = mondayNov16Utc,
            zoneId = ZoneOffset.UTC,
        )
        assertFalse(ineligibleReady)
        assertNull(ineligibleAction)
    }

    @Test
    fun `prioritizes Year over Month over Week and respects Monday 09_00 threshold`() {
        val oct10Utc = LocalDate.of(2026, 10, 10).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val nov3Utc = LocalDate.of(2026, 11, 3).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val nov9Utc = LocalDate.of(2026, 11, 9).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val nov11Utc = LocalDate.of(2026, 11, 11).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val nov16Before9Utc = LocalDate.of(2026, 11, 16).atTime(8, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        val nov16At9Utc = LocalDate.of(2026, 11, 16).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dec14Utc = LocalDate.of(2026, 12, 14).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dec16Utc = LocalDate.of(2026, 12, 16).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dec21At9Utc = LocalDate.of(2026, 12, 21).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val yearMonthWeek = listOf(
            summary(1, nov3Utc, 4_000.0),
            summary(2, nov3Utc + 3_600_000L, 2_500.0),
            summary(3, dec14Utc, 3_000.0),
            summary(4, dec16Utc, 3_000.0),
        )
        // December 2026 has both Year (launch Dec) and Month (Nov) eligible -> Year wins first.
        assertEquals(
            ClassicRecapPeriod.YEAR,
            ClassicRecapAvailability.readyPeriod(true, yearMonthWeek, dec21At9Utc, ZoneOffset.UTC),
        )

        // Outside launch December, Month (Oct) beats Week (Nov 9-15).
        val monthAndWeek = listOf(
            summary(5, oct10Utc, 4_000.0),
            summary(6, oct10Utc + 3_600_000L, 2_000.0),
            summary(7, nov9Utc, 3_000.0),
            summary(8, nov11Utc, 3_000.0),
        )
        assertEquals(
            ClassicRecapPeriod.MONTH,
            ClassicRecapAvailability.readyPeriod(true, monthAndWeek, nov16At9Utc, ZoneOffset.UTC),
        )

        // Prior week rides only before Mon 09:00 vs at 09:00 -> unavailable before 09:00, WEEK ready at 09:00.
        val lastWeekOnly = listOf(summary(10, nov9Utc, 3_000.0), summary(11, nov11Utc, 3_000.0))
        assertNull(ClassicRecapAvailability.readyPeriod(true, lastWeekOnly, nov16Before9Utc, ZoneOffset.UTC))
        assertEquals(
            ClassicRecapPeriod.WEEK,
            ClassicRecapAvailability.readyPeriod(true, lastWeekOnly, nov16At9Utc, ZoneOffset.UTC),
        )
    }

    private fun summary(id: Long, startMs: Long, distanceMeters: Double) =
        `in`.shvms.trackme.data.local.dao.HistoryRideSummary(
            id = id,
            startTime = startMs,
            endTime = startMs + 900_000L,
            isSynced = false,
            firestoreId = null,
            title = null,
            persona = "CYCLING",
            isSample = false,
            pendingDelete = false,
            distance = distanceMeters,
            avgSpeed = 4.5f,
            dashboardActiveDurationMillis = 900_000L,
            dashboardMetadataVersion = 1,
            dashboardPointCount = 10,
            dashboardRoutePolyline = null,
            wasGroupRide = false,
            groupRiderCount = null,
        )
}
