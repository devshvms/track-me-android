package `in`.shvms.trackme.ui.world

import android.content.Context
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.ui.home.DashboardRouteThumbnail
import `in`.shvms.trackme.ui.home.formatDashboardDuration
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.lifecycle.compose.LifecycleResumeEffect

private val paper = Color(0xFFFFFAEF)
private val blue = Color(0xFF046EB8)
private val ink = Color(0xFF10293D)
private val glow = Color(0xFF68EAF1)

@Composable
internal fun WorldHomeScreen(
    summary: HomeDashboardSummary, resolved: Boolean, language: String, motion: Boolean,
    mode: String, onStart: () -> Unit, onMode: () -> Unit,
    onHistory: () -> Unit, onSelectWorld: ((Boolean) -> Unit)?, imperial: Boolean,
    onSettings: () -> Unit, onProgress: () -> Unit,
    routePoints: List<HomeDashboardRoutePoint> = emptyList(),
    onRecap: (() -> Unit)? = null,
    onRecapClose: (() -> Unit)? = null,
    recapStats: `in`.shvms.trackme.domain.home.HomeRecapStats? = null,
    replayMinutes: Double? = null, onReplayConsumed: () -> Unit = {},
    watcherInboxInvite: `in`.shvms.trackme.data.remote.WatcherInboxInvite? = null,
    rxLiveRide: Boolean = false,
    onWatchLiveInvite: (`in`.shvms.trackme.data.remote.WatcherInboxInvite) -> Unit = {},
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val loaded by produceState<Result<WorldAssets>?>(null, language) {
        value = withContext(Dispatchers.IO) { runCatching { WorldAssets(context.applicationContext, language) } }
    }
    val assets = loaded?.getOrNull()
    if (assets == null) {
        Box(Modifier.fillMaxSize().background(ink).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            if (loaded == null) CircularProgressIndicator(color = glow)
            else {
                Button(onClick = onStart) { Text(strings.notifReadyForNextTripStartAction) }
                if (onSelectWorld != null) Box(Modifier.align(Alignment.TopCenter)) { ViewSwitch(true, onSelectWorld) }
            }
        }
        return
    }
    val compact = LocalConfiguration.current.screenHeightDp < 500
    val icons = IconButtonDefaults.filledIconButtonColors(containerColor = ink, contentColor = glow)
    val trail = assets.trail
    val bridge = remember(assets) { WorldBridge(trail.checkpoints.map { it.id }.toSet()) }
    val prefs = remember { context.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE) }
    val postcardStore = remember(context) { PostcardStore(context.applicationContext) }
    var postcardVersion by remember { mutableIntStateOf(0) }
    var selectedPostcard by remember { mutableStateOf<PostcardState?>(null) }
    val progress = trail.at(summary.gamificationActiveDurationMillis / 60000.0)
    val unlockedIds = remember(trail, progress.minutes) {
        trail.checkpoints.filter { it.at <= progress.minutes }.map { it.id }
    }
    LaunchedEffect(resolved, unlockedIds) {
        if (resolved && postcardStore.seedExistingUnlockedIfNeeded(unlockedIds)) {
            postcardVersion++
        }
    }
    val postcardStates = remember(trail, progress.minutes, postcardVersion) {
        Postcards.derive(
            trail = trail,
            progressMinutes = progress.minutes,
            seenIds = postcardStore.seenIds(),
            unlockDates = postcardStore.unlockDates(),
        )
    }
    val unseenPostcards = remember(postcardStates) { Postcards.unseenUnlocked(postcardStates) }
    val missingPostcardSnapshots = remember(postcardStates, postcardVersion) {
        // Bundled WebPs cover all checkpoints; capture only the newest unlocked card live to avoid a startup burst.
        postcardStates.filter { it.unlocked && !postcardStore.hasCachedImage(it.id) }.takeLast(1).map { it.id }
    }
    val scope = rememberCoroutineScope()
    var forceLive3D by remember { mutableStateOf(false) }
    var fallbackReason by remember { mutableStateOf<String?>(null) }
    var goal by remember { mutableIntStateOf(prefs.getInt("goal", 3).coerceIn(1, 7)) }
    val week = WeekRing(summary.currentWeek.activityCount, goal)
    val level = listOf(strings.gamificationLevel1, strings.gamificationLevel2, strings.gamificationLevel3,
        strings.gamificationLevel4, strings.gamificationLevel5, strings.gamificationLevel6)[progress.level - 1]
    val region = assets.text("world_region_" + progress.region)
    val place = assets.text("world_place_" + (progress.next?.id ?: "launch"))
    val remaining = ceil(progress.minutesToNext ?: 0.0).toInt()
    val spoken = if (progress.next != null) {
        assets.text("world_a11y_summary", level, region, place, remaining, week.trips, goal)
    } else "$level. $region. $place. " + assets.text("world_n_of_total", week.trips, goal)
    val badgeSpoken = if (unseenPostcards.isNotEmpty()) "$spoken. ${strings.postcardNew}" else spoken
    val state = when {
        summary.gamificationActivityCount == 0 -> "day0"
        summary.insight is `in`.shvms.trackme.domain.home.HomeInsight.Return -> "lapsed"
        else -> "returning"
    }
    var tier by remember { mutableStateOf<String?>(null) }
    var viewed by remember { mutableStateOf(false) }
    var showWeek by remember { mutableStateOf(false) }
    var checkpoint by remember { mutableStateOf<String?>(null) }
    val coach = resolved && state == "day0" && progress.minutes == 0.0
    LaunchedEffect(resolved, tier) {
        val quality = tier ?: return@LaunchedEffect
        if (resolved && !viewed) {
            worldEvent("home_world_viewed", "state" to state, "level" to progress.level,
                "checkpoint_index" to progress.done - 1, "tier" to quality)
            viewed = true
        }
    }
    var replayFrom by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(replayFrom) {
        val from = replayFrom ?: return@LaunchedEffect
        bridge.replayTrip(from, progress.minutes)
        kotlinx.coroutines.delay(2600)
        replayFrom = null
    }
    LaunchedEffect(replayMinutes, resolved, tier != null) {
        if (replayMinutes == null || !resolved || tier == null) return@LaunchedEffect
        val from = (progress.minutes - replayMinutes).coerceAtLeast(0.0)
        val crossings = trail.crossings(from, progress.minutes)
        if (crossings.isNotEmpty()) {
            val now = System.currentTimeMillis()
            crossings.forEach { point ->
                postcardStore.recordUnlockIfAbsent(point.id, now)
                worldEvent("checkpoint_reached", "checkpoint_index" to trail.checkpoints.indexOf(point),
                    "is_gate" to (point.gate != null))
            }
            postcardVersion++
        }
        if (motion && tier != "fallback" && from < progress.minutes) {
            replayFrom = from
        }
        onReplayConsumed()
    }
    fun open(dest: String, action: () -> Unit) {
        worldEvent("hub_destination_opened", "dest" to dest)
        action()
    }
    Box(Modifier.fillMaxSize().background(ink).semantics { isTraversalGroup = true }) {
        key(assets) {
            WorldSurface(
                assets = assets,
                progress = progress,
                bridge = bridge,
                motion = motion,
                resolved = resolved,
                onTap = { checkpoint = it },
                onTier = { tier = it },
                postcardTargets = missingPostcardSnapshots,
                onPostcardSnapshot = { id, url ->
                    scope.launch(Dispatchers.IO) {
                        if (postcardStore.saveSnapshotDataUrl(id, url)) {
                            withContext(Dispatchers.Main) { postcardVersion++ }
                        }
                    }
                },
                forceLive3D = forceLive3D,
                onFallbackReason = { fallbackReason = it },
            )
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 28.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    Surface(onClick = {
                        val newest = unseenPostcards.lastOrNull()
                        if (newest != null) selectedPostcard = newest else open("progress", onProgress)
                    }, color = ink, shape = CircleShape, modifier = Modifier.size(50.dp).semantics {
                        traversalIndex = -1f
                        contentDescription = badgeSpoken
                    }) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(progress = { progress.done.toFloat() / trail.checkpoints.size },
                                modifier = Modifier.size(44.dp), color = glow, trackColor = Color.DarkGray)
                            Text(progress.level.toString(), color = Color.White, fontWeight = FontWeight.Bold)
                            if (unseenPostcards.isNotEmpty()) {
                                Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(10.dp).background(glow, CircleShape))
                            }
                        }
                    }
                }
                if (onSelectWorld != null) ViewSwitch(true, onSelectWorld)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                FilledIconButton(colors = icons, onClick = { open("settings", onSettings) }) {
                    Icon(Icons.Default.Settings, strings.navSettings)
                }
                }
            }
            if (!forceLive3D && (fallbackReason == "battery" || fallbackReason == "reduce_motion")) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ink.copy(alpha = 0.88f),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (fallbackReason == "battery") strings.worldPausedBattery else strings.worldPausedMotion,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.92f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { forceLive3D = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = strings.worldShow3d,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = glow,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (rxLiveRide && watcherInboxInvite != null && replayFrom == null) {
                `in`.shvms.trackme.ui.live.LiveRideInviteCard(
                    invite = watcherInboxInvite,
                    strings = strings,
                    onWatch = { onWatchLiveInvite(watcherInboxInvite) },
                    darkSurface = true,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (onRecap != null && !compact && replayFrom == null) {
                Surface(onClick = onRecap, shape = RoundedCornerShape(16.dp), color = ink,
                    contentColor = Color.White, modifier = Modifier.padding(top = 6.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayCircle, null, tint = glow)
                        val title = recapStats?.period?.let {
                            `in`.shvms.trackme.domain.recap.RecapWindowSelector.latestReady(
                                it.toRecapPeriod(), System.currentTimeMillis()
                            )
                        }?.let {
                            `in`.shvms.trackme.domain.recap.RecapReminderSchedule.formatNotificationTitle(
                                it, strings, java.util.Locale.forLanguageTag(assets.lang)
                            )
                        } ?: strings.classicRecapReadyTitle
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            recapStats?.let { stats ->
                                val locale = java.util.Locale.forLanguageTag(assets.lang)
                                val facts = buildList {
                                    add(UnitFormatter.distance(stats.distanceKm * 1000, imperial, 1, locale))
                                    add(String.format(locale, strings.recapOutroTripsCount, stats.trips))
                                    stats.countries?.takeIf { it > 0 }?.let {
                                        add(if (it == 1) strings.recapOneCountry
                                            else String.format(locale, strings.recapOutroCountriesCount, it))
                                    }
                                }
                                Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = .86f))
                            }
                        }
                        Text(strings.liveRideWatchAction, color = glow, style = MaterialTheme.typography.labelLarge)
                        // Product 28 Dec: the card can be closed for this recap.
                        if (onRecapClose != null) {
                            IconButton(onClick = onRecapClose, modifier = Modifier.size(36.dp).testTag("world_recap_close")) {
                                Icon(Icons.Default.Close, contentDescription = strings.close,
                                    tint = Color.White.copy(alpha = .72f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Surface(Modifier.align(Alignment.TopStart).padding(top = 8.dp).widthIn(max = 235.dp),
                    shape = RoundedCornerShape(16.dp), color = Color.White, contentColor = ink, shadowElevation = 4.dp) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                        Text(assets.text(if (progress.launchReady) "world_launch_next" else "world_next_checkpoint"),
                            style = MaterialTheme.typography.labelSmall, color = blue)
                        Text(place, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (!progress.launchReady) {
                            Text(if (coach) assets.text("world_coach_first_walk", remaining, place)
                                else assets.text("world_min_to_go", remaining), style = MaterialTheme.typography.bodySmall)
                            progress.minutesToCairn?.let {
                                Text(assets.text("world_next_cairn", ceil(it).toInt()), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (replayFrom != null) {
                    Button(modifier = Modifier.align(Alignment.BottomEnd), onClick = {
                        replayFrom = null
                        bridge.setProgress(progress.minutes)
                    }) { Text(strings.obSkip) }
                }
            }
            if (replayFrom == null && !compact) {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(onClick = { open("history", onHistory) }, color = paper, contentColor = ink,
                        modifier = Modifier.weight(1f).rotate(-4f), shape = RoundedCornerShape(10.dp), shadowElevation = 5.dp) {
                        Column(Modifier.padding(8.dp).heightIn(min = 56.dp)) {
                            val last = summary.latestActivity
                            if (last == null) Text(strings.navHistory)
                            else {
                                val day = java.text.SimpleDateFormat("EEE", java.util.Locale.forLanguageTag(assets.lang))
                                    .format(java.util.Date(last.startedAtEpochMillis))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(strings.worldLastTrip.format(day), Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelSmall)
                                    Icon(Icons.Default.Flag, null, Modifier.size(16.dp), tint = blue)
                                }
                                DashboardRouteThumbnail(routePoints, Modifier.fillMaxWidth().height(40.dp))
                                val distance = UnitFormatter.rideDistance(last.distanceMeters, imperial)
                                Text("${strings.personaLabel(last.persona)} · $distance",
                                    style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    Surface(onClick = { showWeek = true }, color = paper, contentColor = ink,
                        modifier = Modifier.weight(1f).rotate(4f), shape = RoundedCornerShape(10.dp), shadowElevation = 5.dp) {
                        Row(Modifier.padding(8.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(progress = { week.fill }, modifier = Modifier.size(42.dp),
                                    color = blue, trackColor = Color(0xFFDBE3ED))
                                Text("${week.trips}/$goal", style = MaterialTheme.typography.labelSmall)
                            }
                            Column(Modifier.padding(start = 6.dp)) {
                                Text(strings.dashboardThisWeek, style = MaterialTheme.typography.labelMedium)
                                Text(UnitFormatter.rideDistance(summary.currentWeek.distanceMeters, imperial),
                                    style = MaterialTheme.typography.labelSmall)
                                Text(formatDashboardDuration(summary.currentWeek.activeDurationMillis, strings),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 14.dp), contentAlignment = Alignment.CenterEnd) {
                    Button(onClick = onMode, modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Text(mode, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.ArrowDropDown, null, tint = glow)
                    }
                }
                Surface(onClick = {
                    worldEvent("home_world_start_tapped", "state" to state, "coach_shown" to coach)
                    onStart()
                }, modifier = Modifier.size(if (compact) 56.dp else 84.dp), shape = CircleShape,
                    color = blue, shadowElevation = 6.dp) {
                    Icon(Icons.Default.PlayArrow, strings.notifReadyForNextTripStartAction,
                        Modifier.padding(if (compact) 10.dp else 18.dp), tint = Color.White)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    if (compact) {
                        FilledIconButton(colors = icons, onClick = { open("history", onHistory) }) { Icon(Icons.Default.History, strings.navHistory) }
                        FilledIconButton(colors = icons, onClick = { showWeek = true }) { Icon(Icons.Default.DateRange, strings.dashboardThisWeek) }
                    }
                }
            }
        }
    }
    if (showWeek) {
        `in`.shvms.trackme.ui.home.WeekSummarySheet(
            tripsDone = week.trips,
            goal = goal,
            distanceMeters = summary.currentWeek.distanceMeters,
            activeDurationMillis = summary.currentWeek.activeDurationMillis,
            imperial = imperial,
            strings = strings,
            darkSurface = true,
            onSelectGoal = { n ->
                goal = n
                prefs.edit().putInt("goal", n).apply()
                worldEvent("weekly_goal_set", "goal" to n)
            },
            onDismiss = { showWeek = false },
            locale = java.util.Locale.forLanguageTag(assets.lang),
        )
    }
    checkpoint?.let { id ->
        val point = trail.checkpoints.first { it.id == id }
        AlertDialog(onDismissRequest = { checkpoint = null }, title = { Text(assets.text("world_place_$id")) },
            text = { Text(assets.text("world_min_to_go", ceil(point.at - progress.minutes).toInt().coerceAtLeast(0))) },
            confirmButton = { TextButton(onClick = { checkpoint = null }) { Text(strings.done) } })
    }
    selectedPostcard?.let { card ->
        PostcardDetailDialog(
            state = card,
            total = postcardStates.size,
            strings = strings,
            store = postcardStore,
            passedPersona = summary.latestActivity?.persona,
            showPassedLine = true,
            onSeenMarked = { postcardVersion++ },
            onSeeAll = {
                selectedPostcard = null
                onProgress()
            },
            onDismiss = { selectedPostcard = null },
        )
    }
}

/** The Home toggle's two labels (shvm, 2 Jan 2027). Screen readers still say 2026 and 2027. */
internal const val CLASSIC_HOME_EMOJI = "📊"
internal const val WORLD_HOME_EMOJI = "🌍"

/** Emoji ignore the text colour, so the view that isn't showing is dimmed instead. */
@Composable
private fun HomeViewLabel(world: Boolean, active: Boolean) {
    Text(
        text = if (world) WORLD_HOME_EMOJI else CLASSIC_HOME_EMOJI,
        modifier = Modifier
            .alpha(if (active) 1f else 0.55f)
            .clearAndSetSemantics { contentDescription = if (world) "2027" else "2026" },
        style = MaterialTheme.typography.labelLarge,
        fontSize = 18.sp,
    )
}

@Composable
internal fun ViewSwitch(world: Boolean, select: (Boolean) -> Unit) {
    Row(Modifier.background(ink, RoundedCornerShape(24.dp)).selectableGroup()) {
        for (option in listOf(false, true)) {
            val active = world == option
            Box(Modifier.background(if (active) glow else ink, RoundedCornerShape(24.dp))
                .selectable(active, role = Role.RadioButton, onClick = { select(option) })
                .sizeIn(minWidth = 56.dp, minHeight = 48.dp), contentAlignment = Alignment.Center) {
                HomeViewLabel(world = option, active = active)
            }
        }
    }
}

@Composable
internal fun ClassicSwitch(language: String, hint: Boolean, dismiss: () -> Unit, select: (Boolean) -> Unit) {
    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    val track = if (isLight) Color(0xFFE5ECF2) else Color(0xFF1E293B)
    val activeBg = if (isLight) Color.White else Color(0xFF334155)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 0.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier
                .background(track, RoundedCornerShape(24.dp))
                .padding(3.dp)
                .selectableGroup(),
        ) {
            for (option in listOf(false, true)) {
                val active = !option
                Surface(
                    shape = RoundedCornerShape(21.dp),
                    color = if (active) activeBg else Color.Transparent,
                    shadowElevation = if (active) 2.dp else 0.dp,
                    modifier = Modifier
                        .selectable(active, role = Role.RadioButton, onClick = { select(option) })
                        .sizeIn(minWidth = 64.dp, minHeight = 40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        HomeViewLabel(world = option, active = active)
                    }
                }
            }
        }
        if (hint) {
            val hintText = `in`.shvms.trackme.ui.localization.getAppStrings(language).worldTryHome
            TextButton(onClick = { select(true) }) {
                Text("$WORLD_HOME_EMOJI $hintText", Modifier.semantics { contentDescription = hintText })
            }
            LaunchedEffect(language) { delay(6000); dismiss() }
        }
    }
}

@Composable
internal fun TrackHomeView(world: Boolean, onShown: (Boolean) -> Unit) {
    LifecycleResumeEffect(world) {
        val start = android.os.SystemClock.elapsedRealtime()
        val view = viewName(world)
        onShown(world)
        onPauseOrDispose {
            val seconds = (android.os.SystemClock.elapsedRealtime() - start) / 1000
            worldEvent("home_view_session", "view" to view, "seconds" to viewSessionBucket(seconds))
        }
    }
}

internal fun viewSessionBucket(seconds: Long) = when {
    seconds < 10 -> "lt10"
    seconds < 30 -> "10_30"
    seconds < 120 -> "30_120"
    else -> "gt120"
}
