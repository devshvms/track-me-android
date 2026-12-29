package `in`.shvms.trackme.ui.world

import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.json.JSONArray
import org.json.JSONObject

internal enum class CameraPreset { HOME, BIRD, WORLD, SUMMIT }

internal sealed interface WorldEvent {
    data class Ready(val tier: String, val ms: Long) : WorldEvent
    data class Tier(val tier: String, val fps: Double, val reason: String) : WorldEvent
    data class Tap(val id: String) : WorldEvent
    data class Crossed(val ids: List<String>) : WorldEvent
    data object HostFrame : WorldEvent
    data object Lost : WorldEvent
    data object Restored : WorldEvent
    data object Failed : WorldEvent
    data class Snapshot(val url: String, val checkpoint: String? = null) : WorldEvent
    data class SnapshotFailed(val checkpoint: String? = null) : WorldEvent
}

/** Only installed on the bundled page. The JS thread can enqueue events, never drive navigation. */
internal class WorldBridge(private val ids: Set<String>) {
    private val queue = Channel<WorldEvent>(32)
    val events = queue.receiveAsFlow()
    private var view: WebView? = null

    fun attach(web: WebView) {
        view = web
        web.addJavascriptInterface(this, "TrackMeHost")
    }

    fun detach(target: WebView? = null) {
        val toDetach = target ?: view ?: return
        toDetach.removeJavascriptInterface("TrackMeHost")
        if (view === toDetach) view = null
    }

    @JavascriptInterface
    fun postMessage(message: String?) {
        val event = runCatching {
            require(message != null && message.length <= 4_000_000)
            val data = JSONObject(message)
            val type = data.getString("type")
            require(type == "snapshotResult" || message.length <= 4096)
            fun tier() = data.getString("tier").also { require(it in setOf("low", "medium", "high")) }
            fun checkpoint(value: String) = value.also { require(it in ids) }
            when (type) {
                "hostFrame" -> WorldEvent.HostFrame
                "ready" -> WorldEvent.Ready(tier(), data.getLong("firstFrameMs"))
                "tier" -> WorldEvent.Tier(tier(), data.getDouble("fpsMedian"), data.optString("reason"))
                "checkpointTap" -> WorldEvent.Tap(checkpoint(data.getString("id")))
                "crossed" -> data.getJSONArray("ids").let { list ->
                    WorldEvent.Crossed(List(list.length()) { checkpoint(list.getString(it)) })
                }
                "contextLost" -> WorldEvent.Lost
                "contextRestored" -> WorldEvent.Restored
                "snapshotResult" -> WorldEvent.Snapshot(
                    url = data.getString("url").also {
                        require(it.startsWith("data:image/png;base64,"))
                    },
                    checkpoint = data.optString("checkpoint").takeIf { it.isNotEmpty() }?.let(::checkpoint),
                )
                "snapshotFailed" -> WorldEvent.SnapshotFailed(
                    checkpoint = data.optString("checkpoint").takeIf { it.isNotEmpty() }?.let(::checkpoint),
                )
                else -> WorldEvent.Failed
            }
        }.getOrDefault(WorldEvent.Failed)
        queue.trySend(event)
    }

    private fun call(method: String, args: Any = "") {
        view?.evaluateJavascript("window.TrackMeWorld.$method($args)", null)
    }

    fun init(dpr: Float, lang: String, strings: JSONObject, data: JSONObject) {
        call("init", JSONObject().put("dpr", dpr.toDouble()).put("quality", "auto")
            .put("reduceMotion", false).put("lang", lang).put("strings", strings).put("data", data))
        call("setPeers", JSONArray())
    }

    fun setProgress(minutes: Double, glowFrom: Double? = null) =
        call("setProgress", JSONObject().put("minutes", minutes).put("glowFromMinutes", glowFrom))
    fun setSeason(country: String, month: Int) =
        call("setSeason", JSONObject().put("country", country).put("month", month))
    fun setTime(hour: Double) = call("setTime", JSONObject().put("hour", hour))
    fun camera(preset: CameraPreset) = call("camera", JSONObject().put("preset", preset.name.lowercase()))
    // The bundle boots itself. Its ready event can precede the native init and progress calls.
    fun confirmFrame() {
        view?.evaluateJavascript(
            """requestAnimationFrame(()=>requestAnimationFrame(()=>TrackMeHost.postMessage('{"type":"hostFrame"}')))""",
            null
        )
    }
    fun pause() = call("pause")
    fun resume() = call("resume")
    fun replayTrip(from: Double, to: Double) =
        call("replayTrip", JSONObject().put("fromMinutes", from).put("toMinutes", to))

    fun snapshot(width: Int, height: Int, checkpoint: String? = null) {
        require(width in 1..1536 && height in 1..1536)
        val args = JSONObject().put("w", width).put("h", height)
        val cpJson = if (checkpoint != null) {
            require(checkpoint in ids)
            args.put("checkpoint", checkpoint)
            JSONObject.quote(checkpoint)
        } else {
            "null"
        }
        view?.evaluateJavascript(
            "window.TrackMeWorld.snapshot($args).then(url=>" +
                "TrackMeHost.postMessage(JSON.stringify({type:'snapshotResult',url,checkpoint:$cpJson})))" +
                ".catch(()=>TrackMeHost.postMessage(JSON.stringify({type:'snapshotFailed',checkpoint:$cpJson})))",
            null,
        )
    }
}
