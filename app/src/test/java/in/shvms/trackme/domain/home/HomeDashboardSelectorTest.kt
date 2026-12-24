package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.data.local.dao.HomeDashboardRideProjection
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.toGamificationFacts

class HomeDashboardSelectorTest {
    private val utc = ZoneId.of("UTC")
    private val now = Instant.parse("2026-08-26T12:00:00Z").toEpochMilli()

    private fun ride(
        id: Long,
        at: String,
        persona: RidePersona = RidePersona.CYCLING,
        distance: Double = 1_000.0,
        duration: Long = 600_000L,
        startZoneId: String? = null,
        source: String = RideSource.RECORDED,
    ) = HomeDashboardRideProjection(
        localId = id,
        startedAtEpochMillis = Instant.parse(at).toEpochMilli(),
        startZoneId = startZoneId,
        personaRaw = persona.name,
        distanceMeters = distance,
        activeDurationMillis = duration,
        avgSpeedMps = if (duration > 0) distance / (duration / 1_000.0) else 0.0,
        hasRoute = true,
        sourceRaw = source,
    )

    private fun select(vararg rides: HomeDashboardRideProjection) =
        HomeDashboardSelector.select(rides.toList(), now, utc)

    @Test
    fun `empty history has no fabricated stats or insight`() {
        val summary = select()
        assertEquals("empty", summary.historyBucket)
        assertEquals(0, summary.lifetimeActivityCount)
        assertEquals(0, summary.currentWeek.activityCount)
        assertNull(summary.latestActivity)
        assertNull(summary.insight)
    }

    @Test
    fun `one and two activities surface early journey bridge instead of comparative insights`() {
        val one = ride(1, "2026-08-25T10:00:00Z", RidePersona.CYCLING, distance = 4_200.0)
        val summaryOne = select(one)
        assertEquals("early", summaryOne.historyBucket)
        val insightOne = summaryOne.insight as HomeInsight.EarlyJourney
        assertEquals(1, insightOne.rideCount)
        assertEquals(4_200.0, insightOne.totalDistanceMeters, 0.0)
        assertEquals(RidePersona.CYCLING, insightOne.latestPersona)
        assertEquals(1L, insightOne.latestLocalId)
        assertTrue(insightOne.latestHasRoute)
        assertEquals("early_journey_1", insightOne.analyticsValue)

        val two = ride(2, "2026-08-18T10:00:00Z", RidePersona.WALK, distance = 1_800.0)
        val summaryTwo = select(one, two)
        assertEquals("early", summaryTwo.historyBucket)
        val insightTwo = summaryTwo.insight as HomeInsight.EarlyJourney
        assertEquals(2, insightTwo.rideCount)
        assertEquals(6_000.0, insightTwo.totalDistanceMeters, 0.0)
        assertEquals("early_journey_2", insightTwo.analyticsValue)
    }

    @Test
    fun `latest personal best is never surfaced on Home`() {
        val summary = select(
            ride(3, "2026-08-25T10:00:00Z", distance = 2_000.0),
            ride(2, "2026-08-04T10:00:00Z", distance = 1_500.0),
            ride(1, "2026-07-28T10:00:00Z", distance = 1_200.0),
        )
        assertTrue(summary.insight is HomeInsight.Return)
        assertFalse(summary.insight?.analyticsValue == "personal_best")
    }

    @Test
    fun `return requires fourteen full days and stays positive`() {
        val summary = select(
            ride(3, "2026-08-25T10:00:00Z", RidePersona.RUN),
            ride(2, "2026-08-10T10:00:00Z", RidePersona.WALK),
            ride(1, "2026-08-03T10:00:00Z", RidePersona.AUTO),
        )
        val insight = summary.insight as HomeInsight.Return
        assertEquals(15L, insight.inactiveDays)
        assertEquals(RidePersona.RUN, insight.persona)
    }

    @Test
    fun `partial current week compares only with eligible prior active week`() {
        val summary = select(
            ride(3, "2026-08-25T10:00:00Z", RidePersona.RUN, 1_050.0),
            ride(2, "2026-08-18T10:00:00Z", RidePersona.WALK, 1_000.0),
            // Same prior week but after Tuesday: excluded from Monday-through-Wednesday basis.
            ride(1, "2026-08-20T10:00:00Z", RidePersona.AUTO, 9_000.0),
        )
        val insight = summary.insight as HomeInsight.PeriodComparison
        assertEquals(InsightDirection.STABLE, insight.direction)
        assertEquals(1_000.0, insight.comparisonValue, 0.0)
    }

    @Test
    fun `ten percent deadband boundary is higher and negative is neutral lower`() {
        val higher = select(
            ride(3, "2026-08-25T10:00:00Z", RidePersona.RUN, 1_100.0),
            ride(2, "2026-08-18T10:00:00Z", RidePersona.WALK, 1_000.0),
            ride(1, "2026-08-11T10:00:00Z", RidePersona.AUTO, 500.0),
        ).insight as HomeInsight.PeriodComparison
        assertEquals(InsightDirection.HIGHER, higher.direction)

        val lower = select(
            ride(6, "2026-08-25T10:00:00Z", RidePersona.RUN, 800.0),
            ride(5, "2026-08-18T10:00:00Z", RidePersona.WALK, 1_000.0),
            ride(4, "2026-08-11T10:00:00Z", RidePersona.AUTO, 500.0),
        ).insight as HomeInsight.PeriodComparison
        assertEquals(InsightDirection.LOWER, lower.direction)
    }

    @Test
    fun `zero comparison denominator suppresses percentage fact`() {
        val summary = select(
            ride(3, "2026-08-25T10:00:00Z", RidePersona.RUN, 800.0),
            ride(2, "2026-08-18T10:00:00Z", RidePersona.WALK, 0.0),
            ride(1, "2026-08-11T10:00:00Z", RidePersona.AUTO, 0.0),
        )
        assertFalse(summary.insight is HomeInsight.PeriodComparison)
    }

    @Test
    fun `eight completed active weeks enable four-week average comparison`() {
        val rides = (1L..8L).mapIndexed { index, id ->
            ride(
                id,
                Instant.parse("2026-08-17T10:00:00Z").minusSeconds(index * 7L * 86_400L).toString(),
                RidePersona.entries[index % RidePersona.entries.size],
                distance = when {
                    index < 4 -> 2_000.0
                    index == 6 -> 2_500.0 // earlier AUTO prevents a latest-ride personal best
                    else -> 1_000.0
                },
            )
        }
        val insight = HomeDashboardSelector.select(rides, now, utc).insight as HomeInsight.PeriodComparison
        assertEquals(InsightDirection.HIGHER, insight.direction)
        assertEquals(2_000.0, insight.currentValue, 0.0)
        assertEquals(1_375.0, insight.comparisonValue, 0.0)
    }

    @Test
    fun `dominant persona requires a strict count leader`() {
        val summary = select(
            ride(3, "2026-08-25T10:00:00Z", RidePersona.CYCLING),
            ride(2, "2026-08-24T10:00:00Z", RidePersona.CYCLING),
            ride(1, "2026-08-23T10:00:00Z", RidePersona.WALK),
        )
        val insight = summary.insight as HomeInsight.DominantPersona
        assertEquals(RidePersona.CYCLING, insight.persona)
        assertEquals(2, insight.personaCount)
    }

    @Test
    fun `streak uses exact seven-day adjacency and can start last week`() {
        val summary = select(
            ride(4, "2026-08-18T10:00:00Z"),
            ride(3, "2026-08-11T10:00:00Z"),
            ride(2, "2026-08-04T10:00:00Z"),
            ride(1, "2026-07-21T10:00:00Z"),
        )
        assertEquals(3, summary.displayStreakWeeks)
    }

    @Test
    fun `a qualifying current week extends rather than resets the live streak`() {
        val summary = select(
            ride(4, "2026-08-25T10:00:00Z"),
            ride(3, "2026-08-18T10:00:00Z"),
            ride(2, "2026-08-11T10:00:00Z"),
            ride(1, "2026-08-04T10:00:00Z"),
        )
        assertEquals(4, summary.displayStreakWeeks)
    }

    @Test
    fun `legacy week bucketing honors caller timezone`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val sundayUtc = ride(1, "2026-08-23T20:00:00Z") // Monday 01:30 in Kolkata
        val summary = HomeDashboardSelector.select(listOf(sundayUtc), now, kolkata)
        assertEquals(1, summary.currentWeek.activityCount)
        assertTrue(summary.weeklyBuckets.last().activityCount == 1)
    }

    @Test
    fun `weekly persona distances are typed ordered and retain zero-distance activity`() {
        val summary = select(
            ride(1, "2026-08-25T10:00:00Z", RidePersona.WALK, distance = 0.0),
            ride(2, "2026-08-25T11:00:00Z", RidePersona.CYCLING, distance = 2_000.0),
        )
        assertEquals(
            listOf(
                PersonaDistance(RidePersona.WALK, 0.0),
                PersonaDistance(RidePersona.CYCLING, 2_000.0),
            ),
            summary.currentWeek.distanceByPersona,
        )
    }

    @Test
    fun `persisted ride timezone survives a different current device timezone`() {
        val sundayUtc = ride(
            1,
            "2026-08-23T20:00:00Z",
            startZoneId = "Asia/Kolkata",
        ) // Monday 01:30 at recording, still Sunday in the current UTC fallback.
        val summary = HomeDashboardSelector.select(listOf(sundayUtc), now, utc)
        assertEquals(1, summary.currentWeek.activityCount)
    }

    @Test
    fun `invalid persisted timezone safely keeps legacy fallback semantics`() {
        val sundayUtc = ride(1, "2026-08-23T20:00:00Z", startZoneId = "not-a-zone")
        val summary = HomeDashboardSelector.select(listOf(sundayUtc), now, utc)
        assertEquals(0, summary.currentWeek.activityCount)
    }

    @Test
    fun `shared Home vectors freeze typed weekly facts and exact comparison periods`() {
        val cases = vectors().getJSONArray("home_cases")
        for (index in 0 until cases.length()) {
            val vector = cases.getJSONObject(index)
            val description = vector.getString("description")
            val summary = HomeDashboardSelector.select(
                rides = vectorRides(vector.getJSONArray("activities")),
                nowEpochMillis = vector.getLong("now_epoch_millis"),
                zoneId = ZoneId.of(vector.getString("fallback_timezone")),
            )
            val expectedWeek = vector.getJSONObject("expected_current_week")
            assertEquals(description, expectedWeek.getLong("week_start_epoch_day"), summary.currentWeek.weekStartEpochDay)
            assertEquals(description, expectedWeek.getInt("activity_count"), summary.currentWeek.activityCount)
            assertEquals(description, expectedWeek.getLong("active_duration_millis"), summary.currentWeek.activeDurationMillis)
            val expectedPersonas = expectedWeek.getJSONArray("distance_by_persona").let { array ->
                (0 until array.length()).map { personaIndex ->
                    val item = array.getJSONObject(personaIndex)
                    PersonaDistance(
                        RidePersona.valueOf(item.getString("persona")),
                        item.getDouble("distance_meters"),
                    )
                }
            }
            assertEquals(description, expectedPersonas, summary.currentWeek.distanceByPersona)

            if (vector.isNull("expected_comparison")) {
                assertFalse(description, summary.insight is HomeInsight.PeriodComparison)
            } else {
                val expected = vector.getJSONObject("expected_comparison")
                val actual = summary.insight as HomeInsight.PeriodComparison
                assertEquals(description, expected.getString("metric").uppercase(), actual.metric.name)
                assertEquals(description, expected.getString("direction").uppercase(), actual.direction.name)
                assertEquals(description, expected.getLong("current_start_epoch_day"), actual.currentPeriod.startEpochDay)
                assertEquals(description, expected.getLong("current_end_epoch_day"), actual.currentPeriod.endEpochDay)
                assertEquals(description, expected.getLong("comparison_start_epoch_day"), actual.comparisonPeriod.startEpochDay)
                assertEquals(description, expected.getLong("comparison_end_epoch_day"), actual.comparisonPeriod.endEpochDay)
                assertEquals(description, expected.getDouble("current_value"), actual.currentValue, 0.0)
                assertEquals(description, expected.getDouble("comparison_value"), actual.comparisonValue, 0.0)
            }
        }
    }

    @Test
    fun `shared calendar vectors freeze Monday timezone and DST bucketing`() {
        val cases = vectors().getJSONArray("calendar_cases")
        for (index in 0 until cases.length()) {
            val vector = cases.getJSONObject(index)
            val description = vector.getString("description")
            val summary = HomeDashboardSelector.select(
                rides = vectorRides(vector.getJSONArray("activities")),
                nowEpochMillis = vector.getLong("now_epoch_millis"),
                zoneId = ZoneId.of(vector.getString("fallback_timezone")),
            )
            assertEquals(
                description,
                vector.getLong("expected_current_week_start_epoch_day"),
                summary.currentWeek.weekStartEpochDay,
            )
            assertEquals(
                description,
                vector.getInt("expected_current_week_activity_count"),
                summary.currentWeek.activityCount,
            )
        }
    }

    @Test
    fun `streak is omitted once the most recent active week is older than last week`() {
        val summary = select(
            ride(3, "2026-08-11T10:00:00Z"),
            ride(2, "2026-08-04T10:00:00Z"),
            ride(1, "2026-07-28T10:00:00Z"),
        )
        assertEquals(0, summary.displayStreakWeeks)
    }

    @Test
    fun `large history stays metadata-only and deterministic`() {
        val rides = (1L..750L).map { id ->
            ride(
                id = id,
                at = Instant.parse("2026-08-25T10:00:00Z").minusSeconds(id * 3_600L).toString(),
                persona = RidePersona.entries[(id % RidePersona.entries.size).toInt()],
                distance = 1_000.0 + id,
            )
        }
        val summary = HomeDashboardSelector.select(rides, now, utc)
        assertEquals(750, summary.lifetimeActivityCount)
        assertEquals(750_000.0 + (1L..750L).sum(), summary.lifetimeDistanceMeters, 0.0)
        assertEquals(1L, summary.latestActivity?.localId)
    }

    @Test
    fun `cloud lifetime progress aggregate preserves level on reinstall`() {
        val tenLocalRides = (1L..10L).map { id ->
            ride(
                id = id,
                at = Instant.parse("2026-08-25T10:00:00Z").minusSeconds(id * 3_600L).toString(),
                duration = 10 * 60_000L, // 10 min each = 100 min total (< 120 min, Level 1)
                distance = 1_000.0,
            )
        }
        val localOnly = HomeDashboardSelector.select(tenLocalRides, now, utc)
        assertEquals(10, localOnly.lifetimeActivityCount)
        assertEquals(100 * 60_000L, localOnly.lifetimeActiveDurationMillis)
        val localSnapshot = GamificationEngine.deriveSnapshot(localOnly.toGamificationFacts())
        assertEquals("level_1", localSnapshot.currentLevelId)

        val withCloud = HomeDashboardSelector.select(
            rides = tenLocalRides,
            nowEpochMillis = now,
            zoneId = utc,
            cloudLifetimeDurationMillis = 2_000L * 60_000L,
            cloudLifetimeDistanceMeters = 50_000.0,
            cloudLifetimeActivityCount = 50,
        )
        assertEquals(50, withCloud.lifetimeActivityCount)
        assertEquals(2_000L * 60_000L, withCloud.lifetimeActiveDurationMillis)
        assertEquals(50_000.0, withCloud.lifetimeDistanceMeters, 0.0)

        val cloudSnapshot = GamificationEngine.deriveSnapshot(withCloud.toGamificationFacts())
        assertEquals("level_4", cloudSnapshot.currentLevelId)
        assertEquals("Explorer", cloudSnapshot.currentLevelNameKey)
    }

    @Test
    fun `a join keeps the cloud progress floor on a phone holding part of the history`() {
        // TASK-442: the newest 10 rides are local (periodic sync); 50 rides and 2,000 min are in the cloud.
        val tenLocalRides = (1L..10L).map { id ->
            ride(
                id = id,
                at = Instant.parse("2026-08-25T10:00:00Z").minusSeconds(id * 3_600L).toString(),
                duration = 10 * 60_000L,
            )
        }
        // Rides 1 and 2 are joined: progress sees them as one activity.
        val joined = tenLocalRides.drop(2) + tenLocalRides[0].copy(
            distanceMeters = 2_000.0,
            activeDurationMillis = 20 * 60_000L,
        )
        fun summary(progress: List<HomeDashboardRideProjection>?) = HomeDashboardSelector.select(
            rides = tenLocalRides,
            progressRides = progress,
            nowEpochMillis = now,
            zoneId = utc,
            cloudLifetimeDurationMillis = 2_000L * 60_000L,
            cloudLifetimeDistanceMeters = 50_000.0,
            cloudLifetimeActivityCount = 49, // 50 cloud rides less the one duplicate leg.
        )
        val before = summary(progress = null)
        val after = summary(progress = joined)

        assertEquals(2_000L * 60_000L, after.gamificationActiveDurationMillis)
        assertEquals(49, after.gamificationActivityCount)
        assertEquals(
            GamificationEngine.deriveSnapshot(before.toGamificationFacts()).currentLevelId,
            GamificationEngine.deriveSnapshot(after.toGamificationFacts()).currentLevelId,
        )
        assertEquals("level_4", GamificationEngine.deriveSnapshot(after.toGamificationFacts()).currentLevelId)
    }

    @Test
    fun `a join with no cloud history still earns only recorded local rides`() {
        val recorded = ride(id = 1, at = "2026-08-25T10:00:00Z", duration = 30 * 60_000L)
        val imported = ride(id = 2, at = "2026-08-25T09:00:00Z", duration = 90 * 60_000L, source = RideSource.IMPORTED)
        val summary = HomeDashboardSelector.select(
            rides = listOf(recorded, imported),
            progressRides = listOf(recorded),
            nowEpochMillis = now,
            zoneId = utc,
        )
        assertEquals(1, summary.gamificationActivityCount)
        assertEquals(30 * 60_000L, summary.gamificationActiveDurationMillis)
    }

    private fun vectors(): JSONObject = JSONObject(
        File("src/test/resources/home-gamification-v1.json").readText()
    )

    private fun vectorRides(array: JSONArray): List<HomeDashboardRideProjection> =
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val duration = item.getLong("active_duration_millis")
            val distance = item.getDouble("distance_meters")
            HomeDashboardRideProjection(
                localId = item.getString("id").hashCode().toLong(),
                startedAtEpochMillis = item.getLong("started_at_epoch_millis"),
                startZoneId = item.getString("start_timezone"),
                personaRaw = item.getString("persona"),
                distanceMeters = distance,
                activeDurationMillis = duration,
                avgSpeedMps = if (duration > 0L) distance / (duration / 1_000.0) else 0.0,
                hasRoute = true,
                sourceRaw = RideSource.RECORDED,
            )
        }

    // ---- TASK-275: imported rides earn no progress, but stay in every other total ----

    @Test
    fun `imported rides count for the dashboard and not for gamification`() {
        val summary = select(
            ride(1, "2026-08-24T08:00:00Z", duration = 600_000L),
            ride(2, "2026-08-25T08:00:00Z", duration = 600_000L, source = RideSource.IMPORTED),
        )

        // The rider's own totals still show both — an imported ride is still their ride.
        assertEquals(2, summary.lifetimeActivityCount)
        assertEquals(1_200_000L, summary.lifetimeActiveDurationMillis)

        // Levels and milestones see only what this app recorded.
        assertEquals(1, summary.gamificationActivityCount)
        assertEquals(600_000L, summary.gamificationActiveDurationMillis)
    }

    @Test
    fun `a history of only imports earns nothing`() {
        val summary = select(
            ride(1, "2026-08-24T08:00:00Z", source = RideSource.IMPORTED),
            ride(2, "2026-08-25T08:00:00Z", source = RideSource.IMPORTED),
        )
        assertEquals(2, summary.lifetimeActivityCount)
        assertEquals(0, summary.gamificationActivityCount)
        assertEquals(0L, summary.gamificationActiveDurationMillis)
    }

    @Test
    fun `an unknown future source value earns nothing rather than crashing`() {
        val summary = select(ride(1, "2026-08-24T08:00:00Z", source = "SOMETHING_NEW"))
        assertEquals(1, summary.lifetimeActivityCount)
        assertEquals(0, summary.gamificationActivityCount)
    }
}
