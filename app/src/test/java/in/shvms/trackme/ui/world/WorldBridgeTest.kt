package `in`.shvms.trackme.ui.world

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class WorldBridgeTest {
    private val bridge = WorldBridge(setOf("marina", "gate"))

    private fun receive(payload: String?): WorldEvent = runBlocking {
        bridge.postMessage(payload)
        withTimeout(1000) { bridge.events.first() }
    }

    @Test fun handlesBundledMessages() {
        assertEquals(WorldEvent.HostFrame, receive("""{"type":"hostFrame"}"""))
        assertEquals(WorldEvent.Ready("medium", 350), receive("""{"type":"ready","tier":"medium","firstFrameMs":350}"""))
        assertEquals(WorldEvent.Tier("low", 19.5, "low_fps"),
            receive("""{"type":"tier","tier":"low","fpsMedian":19.5,"reason":"low_fps"}"""))
        assertEquals(WorldEvent.Tap("gate"), receive("""{"type":"checkpointTap","id":"gate"}"""))
        assertEquals(WorldEvent.Crossed(listOf("gate")), receive("""{"type":"crossed","ids":["gate"]}"""))
        assertEquals(
            WorldEvent.Snapshot("data:image/png;base64,AAA=", checkpoint = null),
            receive("""{"type":"snapshotResult","url":"data:image/png;base64,AAA="}"""),
        )
        assertEquals(
            WorldEvent.Snapshot("data:image/png;base64,BBB=", checkpoint = "gate"),
            receive("""{"type":"snapshotResult","url":"data:image/png;base64,BBB=","checkpoint":"gate"}"""),
        )
        assertEquals(WorldEvent.SnapshotFailed(null), receive("""{"type":"snapshotFailed"}"""))
        assertEquals(WorldEvent.SnapshotFailed("gate"), receive("""{"type":"snapshotFailed","checkpoint":"gate"}"""))
        assertEquals(WorldEvent.Lost, receive("""{"type":"contextLost"}"""))
        assertEquals(WorldEvent.Restored, receive("""{"type":"contextRestored"}"""))
    }

    @Test fun invalidBridgeMessagesFailClosed() {
        for (payload in listOf(null, "bad", """{"type":"error","code":"webgl"}""",
            """{"type":"startRide"}""", """{"type":"checkpointTap","id":"unknown"}""",
            """{"type":"ready","tier":"arbitrary","firstFrameMs":1}""",
            """{"type":"snapshotResult","url":"https://invalid.example"}""",
            """{"type":"snapshotResult","url":"data:image/png;base64,BBB=","checkpoint":"unknown"}""",
            """{"type":"snapshotFailed","checkpoint":"unknown"}""")) {
            assertEquals(WorldEvent.Failed, receive(payload))
        }
    }

    @Test fun onlyFreshInstallsCanBeAssigned() {
        assertEquals("existing", chooseWorldArm(false, true))
        assertEquals("existing", chooseWorldArm(false, false))
        assertEquals("world", chooseWorldArm(true, true))
        assertEquals("control", chooseWorldArm(true, false))
    }
}
