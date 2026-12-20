package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.domain.model.RidePersona
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TASK-422: the same file drives iOS's `AchievementVectorsTests`. Change both copies together. */
class AchievementVectorsTest {
    private val all = AchievementType.evaluated(fastestSplits = true)
    private val vectors = JSONObject(File("src/test/resources/achievements-v1.json").readText())

    @Test
    fun `ledger matches the shared vectors`() {
        val cases = vectors.getJSONArray("ledger").objects()
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val name = case.getString("description")
            val rides = case.getJSONArray("rides").objects().map(::ride)
            val startedAt = rides.associate { it.rideKey to it.startedAtEpochMillis }
            val personas = rides.associate { it.rideKey to it.persona }
            val book = AchievementLedger.derive(rides, fastestSplits = true)

            val expected = case.getJSONObject("earned").let { earned ->
                earned.keys().asSequence().associateWith { key ->
                    earned.getJSONArray(key).objects().map { award(it, personas.getValue(key), startedAt.getValue(key)) }
                }
            }
            assertEquals(name, expected, book.earnedByRide)

            val holders = case.getJSONArray("holders").objects().map {
                AchievementHolder(
                    type = AchievementType.fromWireName(it.getString("type"))!!,
                    persona = RidePersona.valueOf(it.getString("persona")),
                    rideKey = it.getString("ride_key"),
                    value = it.getDouble("value"),
                    achievedAtEpochMillis = startedAt.getValue(it.getString("ride_key")),
                )
            }
            assertEquals(name, holders, book.currentHolders)
        }
    }

    @Test
    fun `switching fastest splits off and on again never loses a stored award`() {
        val cases = vectors.getJSONArray("switching").objects()
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val stored = mutableMapOf<String, String?>()
            case.getJSONArray("steps").objects().forEach { step ->
                val rides = step.getJSONArray("rides").objects().map(::ride)
                val book = AchievementLedger.derive(rides, step.getBoolean("fastest_splits"))
                for (ride in rides) {
                    stored[ride.rideKey] = book.storedJson(ride.rideKey, stored[ride.rideKey])
                    val expected = step.getJSONObject("stored").optJSONArray(ride.rideKey)?.objects().orEmpty()
                        .map { award(it, ride.persona, ride.startedAtEpochMillis) }
                    assertEquals("${step.getString("description")}: ${ride.rideKey}", expected, AchievementCodec.decode(stored[ride.rideKey]))
                }
            }
        }
    }

    @Test
    fun `fastest efforts match the shared vectors`() {
        val cases = vectors.getJSONArray("efforts").objects()
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val samples = case.getJSONArray("samples").let { rows ->
                (0 until rows.length()).map { rows.getJSONArray(it) }.map {
                    EffortSample(it.getLong(0), if (it.isNull(1)) null else it.getDouble(1), it.getBoolean(2))
                }
            }
            assertEquals(
                case.getString("description"),
                case.numberOrNull("expected_millis")?.toLong(),
                FastestEffort.fastestMillis(
                    samples,
                    case.getDouble("target_meters"),
                    RidePersona.valueOf(case.getString("persona")),
                ),
            )
        }
    }

    @Test
    fun `codec round trips the canonical payload and leaves other versions alone`() {
        val codec = vectors.getJSONObject("codec")
        val canonical = codec.getJSONObject("canonical")
        val awards = AchievementCodec.decode(canonical.toString())
        assertEquals(
            listOf(
                EarnedAchievement(AchievementType.FIRST_5K, RidePersona.WALK, 5200.5, null, 1766200000000L),
                EarnedAchievement(AchievementType.LONGEST_DISTANCE, RidePersona.WALK, 5200.5, 4100.25, 1766200000000L, true),
            ),
            awards,
        )
        assertEquals(plain(canonical), plain(JSONObject(AchievementCodec.encode(awards, all)!!)))

        // Unknown types and fields survive an edit by this build.
        val newerBuild = codec.getJSONObject("from_a_newer_build")
        val known = AchievementCodec.decode(newerBuild.toString())
        assertEquals(listOf(AchievementType.LONGEST_DISTANCE), known.map { it.type })
        assertEquals(plain(newerBuild), plain(JSONObject(AchievementCodec.encode(known, all, newerBuild.toString())!!)))

        // A newer schema is neither shown nor overwritten.
        val newerSchema = codec.getJSONObject("newer_schema").toString()
        assertEquals(emptyList<EarnedAchievement>(), AchievementCodec.decode(newerSchema))
        assertEquals(newerSchema, AchievementCodec.encode(awards, all, newerSchema))
    }

    private fun award(json: JSONObject, persona: RidePersona, earnedAt: Long) = EarnedAchievement(
        type = AchievementType.fromWireName(json.getString("type"))!!,
        persona = persona,
        value = json.getDouble("value"),
        previousBest = json.numberOrNull("previous_best"),
        earnedAtEpochMillis = earnedAt,
        isCurrentRecord = json.getBoolean("is_current_record"),
    )

    private fun ride(json: JSONObject) = AchievementRide(
        rideKey = json.getString("ride_key"),
        startedAtEpochMillis = json.getLong("started_at"),
        persona = RidePersona.valueOf(json.getString("persona")),
        source = json.getString("source"),
        distanceMeters = json.getDouble("distance_meters"),
        movingMillis = json.numberOrNull("moving_millis")?.toLong(),
        qualifiesForStats = json.optBoolean("qualifies_for_stats", true),
        isSample = json.optBoolean("is_sample", false),
        pendingDelete = json.optBoolean("pending_delete", false),
        fastest1kMillis = json.numberOrNull("fastest_1k_millis")?.toLong(),
        fastest5kMillis = json.numberOrNull("fastest_5k_millis")?.toLong(),
    )

    /** Key order and `1` versus `1.0` carry no meaning in the payload. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        is Number -> value.toDouble()
        else -> value
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.numberOrNull(key: String): Double? = if (isNull(key)) null else getDouble(key)
}
