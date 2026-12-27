package `in`.shvms.trackme.ui.world

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class WorldProgressTest {
    private fun asset(name: String) = JSONObject(File("src/main/assets/world/$name.json").readText())
    private val trail = WorldTrail(asset("checkpoints"))
    private val vectors = JSONObject(javaClass.getResource("/world/test-vectors.json")!!.readText())

    @Test fun allProgressCases() {
        val cases = vectors.getJSONArray("progress")
        repeat(cases.length()) { i ->
            val row = cases.getJSONObject(i)
            val result = trail.at(row.getDouble("minutes"))
            assertEquals(row.getInt("of"), trail.checkpoints.size)
            assertEquals(row.getInt("checkpointsDone"), result.done)
            assertEquals(row.getString("lastDone"), result.last.id)
            assertEquals(row.opt("next").takeUnless { row.isNull("next") }, result.next?.id)
            assertEquals(row.getInt("level"), result.level)
            assertEquals(row.getString("region"), result.region)
            assertEquals(row.getBoolean("launchReady"), result.launchReady)
            for ((key, value) in mapOf("minutesToNext" to result.minutesToNext,
                "minutesToCairn" to result.minutesToCairn, "nextCairnAt" to result.cairn?.toDouble())) {
                if (row.isNull(key)) assertNull(value) else assertEquals(row.getDouble(key), value!!, 0.000001)
            }
        }
    }

    @Test fun crossings() {
        val cases = vectors.getJSONArray("crossings")
        repeat(cases.length()) { i ->
            val row = cases.getJSONObject(i)
            val expected = row.getJSONArray("crossed")
            assertEquals(List(expected.length()) { expected.getString(it) },
                trail.crossings(row.getDouble("from"), row.getDouble("to")).map { it.id })
        }
    }

    @Test fun goalSaturatesAndInvalidTimeStartsAtMarina() {
        assertEquals(1f, WeekRing(9, 3).fill)
        assertEquals(0.5f, WeekRing(2, 4).fill)
        assertEquals("marina", trail.at(Double.NaN).last.id)
    }

    @Test fun allTranslationsPresent() {
        val strings = asset("strings").getJSONObject("strings")
        for (key in strings.keys()) for (lang in listOf("en", "es", "fr", "de", "hi", "ja", "zh")) {
            assertTrue(key, strings.getJSONObject(key).getString(lang).isNotBlank())
        }
        trail.checkpoints.forEach { assertTrue(strings.has("world_place_" + it.id)) }
    }
    @Test fun invalidTrailCannotReachProgressLookup() {
        val invalid = asset("checkpoints")
        invalid.getJSONArray("checkpoints").getJSONObject(0).put("minutes", 1)
        assertTrue(runCatching { WorldTrail(invalid) }.isFailure)
    }

    @Test fun viewEventsUseStableNamesAndBuckets() {
        assertEquals("classic", viewName(false))
        assertEquals("gamified", viewName(true))
        assertEquals(listOf("lt10", "10_30", "10_30", "30_120", "30_120", "gt120"),
            listOf(9L, 10L, 29L, 30L, 119L, 120L).map(::viewSessionBucket))
    }

    @Test fun bundledSeasonsAndDayBoundariesMatchRenderer() {
        val data = asset("fallback/fallback-manifest")
        assertEquals("winterSnow-night.webp", fallbackFrame(data, "unknown", 0, 6.79))
        assertEquals("winterSnow-day.webp", fallbackFrame(data, "ZZ", 0, 6.8))
        assertEquals("winterMild-night.webp", fallbackFrame(data, "in", 0, 17.6))
        assertEquals("monsoon-day.webp", fallbackFrame(data, "IN", 6, 5.8))
        assertEquals("autumnDry-night.webp", fallbackFrame(data, "IN", 10, 18.7))
        val files = mutableSetOf<String>()
        for (code in data.getJSONObject("countries").keys()) {
            for (month in 0..11) for (hour in listOf(0.0, 12.0)) {
                val name = requireNotNull(fallbackFrame(data, code, month, hour))
                files.add(name)
                assertTrue(name, File("src/main/assets/world/fallback", name).isFile)
            }
        }
        assertEquals(16, files.size)
        assertNull(fallbackFrame(data, "ZZ", 12, 10.0))
        assertNull(fallbackFrame(data.put("version", 2), "ZZ", 0, 10.0))
    }
}
