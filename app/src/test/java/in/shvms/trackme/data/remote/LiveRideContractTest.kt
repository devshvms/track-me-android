package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.data.crypto.GroupCrypto
import `in`.shvms.trackme.domain.live.LiveRideActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * TASK-467/468: the Live ride wire contract, pinned by `live-ride-contract-v1.json`. iOS's
 * `LiveRideContractTests` reads the same file, so the two apps build the same bodies and read the
 * same replies. iOS #64 drifted (a plain start and no `liveSessionId` on join) and neither app could
 * join the other's Live ride; this is what keeps them from drifting again.
 */
class LiveRideContractTest {
    private val fixture = JSONObject(File("src/test/resources/live-ride-contract-v1.json").readText())

    @Test
    fun tokenHashMatchesTheContract() {
        assertEquals(fixture.getString("tokenHash"), GroupCrypto.groupTokenHash(fixture.getString("token")))
    }

    @Test
    fun pairedStartBodyMatchesTheContract() {
        val start = fixture.getJSONObject("start")
        val input = start.getJSONObject("input")
        val body = LiveShareManager.buildStartRequestBody(
            durationMinutes = input.getInt("durationMinutes"),
            username = input.getString("username"),
            watcherUids = emptyList(),
            liveRide = PairedStartRequest(
                activity = LiveRideActivity.fromWire(input.getString("activity")),
                tokenHash = GroupCrypto.groupTokenHash(fixture.getString("token")),
                joinCode = input.getString("joinCode"),
                wrappedToken = input.getString("wrappedToken"),
                meta = input.getString("meta"),
                roster = input.getString("roster"),
            ),
        )
        assertEquals(asMap(start.getJSONObject("body")), asMap(body))
    }

    @Test
    fun plainStartHasNoLiveRide() {
        // Flag off stays 1.9.7: a share's start never carries `liveRide`.
        val body = LiveShareManager.buildStartRequestBody(durationMinutes = 60, username = "Rider A", watcherUids = emptyList())
        assertFalse(body.has("liveRide"))
    }

    @Test
    fun pairedStartReplyNamesTheGroup() {
        val parsed = LiveShareManager.parseStartResponse(fixture.getJSONObject("startResponse").toString())
        assertEquals(fixture.getString("linkSessionId"), parsed.sessionId)
        assertEquals(fixture.getJSONObject("resolveResponse").getString("groupId"), parsed.groupId)
        assertEquals(fixture.getJSONObject("start").getJSONObject("input").getString("joinCode"), parsed.joinCode)
    }

    @Test
    fun resolveReadsTheLiveSession() {
        val paired = GroupWire.parseResolve(fixture.getJSONObject("resolveResponse").toString())
        val plain = GroupWire.parseResolve(fixture.getJSONObject("plainResolveResponse").toString())
        assertEquals(fixture.getString("linkSessionId"), paired.liveSessionId)
        assertNull(plain.liveSessionId)
    }

    @Test
    fun joinBodiesMatchTheContract() {
        val hash = GroupCrypto.groupTokenHash(fixture.getString("token"))
        for (name in listOf("join", "plainJoin")) {
            val input = fixture.getJSONObject(name).getJSONObject("input")
            val body = GroupSessionManager.buildJoinBody(
                groupId = input.getString("groupId"),
                tokenHash = hash,
                roster = input.getString("roster"),
                viaCode = input.getBoolean("viaCode"),
                liveSessionId = if (input.isNull("liveSessionId")) null else input.getString("liveSessionId"),
            )
            assertEquals(name, asMap(fixture.getJSONObject(name).getJSONObject("body")), asMap(body))
        }
    }

    /** Compiles against android.jar's org.json, which has no `toMap()`. */
    private fun asMap(json: JSONObject): Map<String, Any?> =
        json.keys().asSequence().associateWith { key -> plain(json.get(key)) }

    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> asMap(value)
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        JSONObject.NULL -> null
        else -> value
    }
}
