package `in`.shvms.trackme.ui.world

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import android.view.View
import android.webkit.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import `in`.shvms.trackme.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.BitmapFactory
import java.io.File
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

private const val PAGE = "file:///android_asset/world/world.html"

// Month is zero-based, as in Calendar and the renderer. No location permission.
internal fun fallbackFrame(data: JSONObject, country: String, month: Int, hour: Double): String? =
    runCatching {
        require(data.getInt("version") == 1 && month in 0..11 && hour >= 0 && hour < 24)
        val countries = data.getJSONObject("countries")
        val months = countries.optJSONArray(country.uppercase(Locale.ROOT))
            ?: countries.getJSONArray(data.getString("defaultCountry"))
        val season = months.getString(month)
        val bounds = data.getJSONObject("dayBounds")
        val daylight = (if (season.startsWith("winter")) bounds.optJSONObject("winter") else null)
            ?: bounds.getJSONObject("default")
        val day = hour >= daylight.getDouble("sunriseHour") && hour < daylight.getDouble("sunsetHour")
        data.getJSONObject("frames").getJSONObject(season).getString(if (day) "day" else "night")
    }.getOrNull()

internal fun worldCountry() =
    android.content.res.Resources.getSystem().configuration.locales.get(0)?.country.orEmpty()

internal fun loadFallbackFrameBitmap(context: Context, assets: WorldAssets): android.graphics.Bitmap? =
    runCatching {
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0
        val name = assets.fallbackManifest?.let {
            fallbackFrame(it, worldCountry(), now.get(Calendar.MONTH), hour)
        } ?: return@runCatching null
        context.assets.open("world/fallback/$name").use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

internal class WorldAssets(context: Context, language: String) {
    private fun read(context: Context, name: String) = context.assets.open("world/$name.json")
        .bufferedReader().use { JSONObject(it.readText()) }
    val fallbackManifest = runCatching { read(context, "fallback/fallback-manifest") }.getOrNull()
    val data = read(context, "checkpoints")
    val trail = WorldTrail(data)
    val lang = language.take(2).lowercase().takeIf { it in setOf("hi","de","fr","ja","es","zh") } ?: "en"
    val strings = JSONObject().apply {
        val source = read(context, "strings").getJSONObject("strings")
        for (key in source.keys()) put(key, source.getJSONObject(key).getString(lang))
    }
    fun text(key: String, vararg args: Any): String = strings.getString(key).let {
        if (args.isEmpty()) it else String.format(Locale.getDefault(), it, *args)
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun localPage(context: Context, bridge: WorldBridge, loaded: () -> Unit, failed: () -> Unit): WebView {
    return WebView(context).apply {
        // A wrap-content WebView can resolve the canvas's 100% height to zero.
        val match = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        layoutParams = android.view.ViewGroup.LayoutParams(match, match)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        settings.apply {
            allowFileAccess = false // android_asset remains available
            allowContentAccess = false
            blockNetworkLoads = true
            javaScriptEnabled = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) {
                if (url == PAGE) loaded() else failed()
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                failed()
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failed()
                return true
            }
        }
        bridge.attach(this)
        loadUrl(PAGE)
    }
}

@Composable
internal fun WorldSurface(
    assets: WorldAssets, progress: WorldProgress, bridge: WorldBridge, motion: Boolean, resolved: Boolean,
    onTap: (String) -> Unit, onTier: (String) -> Unit,
    postcardTargets: List<String> = emptyList(),
    onPostcardSnapshot: (id: String, url: String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var battery by remember { mutableStateOf(context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var rendered by remember { mutableStateOf(false) }
    var hostFrame by remember { mutableStateOf(false) }
    var lost by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    val fallback = when {
        !motion -> "reduce_motion"
        battery -> "battery"
        else -> failure
    }
    // Emergency cover while decoding or if the bundled frame cannot be read.
    val art = when (progress.level) {
        1 -> R.drawable.progress_trail_starter_town
        2 -> R.drawable.progress_trail_moving_river_bridge
        3 -> R.drawable.progress_trail_regular_hills
        4 -> R.drawable.progress_trail_explorer_mountains
        5 -> R.drawable.progress_trail_enduring_desert
        else -> R.drawable.progress_trail_pathfinder_harbour
    }
    val cache = remember(assets) { File(context.cacheDir, "world-${assets.lang}.png") }
    val frame by produceState<android.graphics.Bitmap?>(null, cache, fallback, running) {
        if (!running) return@produceState
        value = withContext(Dispatchers.IO) {
            val cached = if (fallback == null && cache.isFile) {
                runCatching { BitmapFactory.decodeFile(cache.path) }.getOrNull()
            } else null
            cached ?: loadFallbackFrameBitmap(context, assets)
        }
    }
    @Composable fun cover(opacity: Float = 1f) {
        val modifier = Modifier.fillMaxSize().alpha(opacity).background(Color(0xFF10293D))
        val cached = frame
        if (cached != null) Image(cached.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
        else Image(painterResource(art), null, modifier, contentScale = ContentScale.Crop)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && hostFrame && rendered && !lost) {
                bridge.snapshot(540, 960)
            }
            if (event == Lifecycle.Event.ON_STOP) running = false
            if (event == Lifecycle.Event.ON_START) {
                battery = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                running = true
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (fallback != null) {
        cover()
        LaunchedEffect(fallback) {
            onTier("fallback")
            worldEvent("world_fallback_shown", "reason" to fallback)
        }
        return
    }
    val latestTap by rememberUpdatedState(onTap)
    val latestTier by rememberUpdatedState(onTier)
    val latestPostcardSnapshot by rememberUpdatedState(onPostcardSnapshot)
    var inFlightPostcard by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }
    val attemptedPostcards = remember(bridge) { mutableSetOf<String>() }
    LaunchedEffect(bridge) {
        var tier = "medium"
        bridge.events.collect { event ->
            when (event) {
                is WorldEvent.Ready -> {
                    tier = event.tier
                    if (hostFrame) latestTier(tier)
                    rendered = true
                }
                is WorldEvent.Tier -> {
                    if (tier != event.tier && event.reason == "low_fps") {
                        worldEvent("world_quality_changed", "from" to tier, "to" to event.tier, "reason" to "low_fps")
                    }
                    tier = event.tier
                    if (hostFrame) latestTier(tier)
                }
                WorldEvent.HostFrame -> {
                    hostFrame = true
                    if (rendered) latestTier(tier)
                }
                is WorldEvent.Tap -> latestTap(event.id)
                WorldEvent.Failed -> failure = "no_webgl"
                WorldEvent.Lost -> lost = true
                WorldEvent.Restored -> lost = false
                is WorldEvent.SnapshotFailed -> {
                    val pending = inFlightPostcard
                    if (pending != null && (event.checkpoint == null || event.checkpoint == pending.first)) {
                        pending.second.complete(false)
                    }
                }
                is WorldEvent.Snapshot -> {
                    val cp = event.checkpoint
                    if (cp != null) {
                        latestPostcardSnapshot(cp, event.url)
                        val pending = inFlightPostcard
                        if (pending != null && pending.first == cp) {
                            pending.second.complete(true)
                        }
                    } else {
                        launch(Dispatchers.IO) {
                            runCatching {
                                val png = android.util.Base64.decode(event.url.substringAfter(','), android.util.Base64.DEFAULT)
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
                                if (bounds.outWidth == 540 && bounds.outHeight == 960) {
                                    val temp = File.createTempFile("world-", ".tmp", cache.parentFile)
                                    try { temp.writeBytes(png); temp.renameTo(cache) } finally { temp.delete() }
                                }
                            }
                            Unit
                        }
                    }
                }
                else -> Unit
            }
        }
    }
    LaunchedEffect(loaded, rendered, resolved, hostFrame, lost, running, postcardTargets) {
        if (!loaded || !rendered || !resolved || !hostFrame || lost || !running || postcardTargets.isEmpty()) {
            return@LaunchedEffect
        }
        val targets = postcardTargets.filterNot { it in attemptedPostcards }
        if (targets.isEmpty()) return@LaunchedEffect
        // Let the live world settle before capturing postcard thumbnails sequentially.
        delay(600L)
        for (id in targets) {
            if (!running || lost) break
            attemptedPostcards.add(id)
            val done = CompletableDeferred<Boolean>()
            inFlightPostcard = id to done
            bridge.snapshot(POSTCARD_SNAPSHOT_WIDTH, POSTCARD_SNAPSHOT_HEIGHT, id)
            withTimeoutOrNull(4_000L) { done.await() }
            if (inFlightPostcard?.second === done) inFlightPostcard = null
        }
    }
    val web = remember(bridge) {
        runCatching { localPage(context, bridge, {
            bridge.init(context.resources.displayMetrics.density, assets.lang, assets.strings, assets.data)
            loaded = true
        }, { failure = "no_webgl" }) }.getOrNull()
    }
    if (web == null) {
        cover()
        LaunchedEffect(Unit) { failure = "no_webgl" }
        return
    }
    DisposableEffect(web) {
        onDispose {
            bridge.detach()
            web.stopLoading()
            web.destroy()
            rendered = false
            loaded = false
            hostFrame = false
            lost = false
        }
    }
    LaunchedEffect(loaded, running, resolved, progress.minutes) {
        if (loaded) {
            if (!running) {
                bridge.pause()
                web.onPause()
            } else {
                web.onResume()
                val now = Calendar.getInstance()
                val country = worldCountry()
                bridge.setSeason(country.takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "ZZ", now.get(Calendar.MONTH))
                bridge.setTime(now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0)
                bridge.setProgress(progress.minutes)
                bridge.resume()
                if (resolved && !hostFrame) bridge.confirmFrame()
            }
        }
    }
    LaunchedEffect(running, loaded, rendered, lost, resolved, hostFrame) {
        if (running && (lost || !loaded || !rendered || (resolved && !hostFrame))) {
            delay(if (lost) 2000 else 5000)
            failure = if (lost) "context_lost" else "no_webgl"
        }
    }
    val alpha by animateFloatAsState(if (loaded && rendered && resolved && hostFrame && !lost) 0f else 1f, label = "World")
    AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
    if (alpha > 0f) cover(alpha)
}
