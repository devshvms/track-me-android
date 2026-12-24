package `in`.shvms.trackme.ui.world

import android.content.Context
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import kotlin.math.ceil

private val ink = Color(0xFF10293D)
private val glow = Color(0xFF68EAF1)

@Composable
internal fun WorldHomeScreen(
    summary: HomeDashboardSummary, resolved: Boolean, language: String, motion: Boolean,
    mode: String, watchers: Int, onStart: () -> Unit, onMode: () -> Unit,
    onHistory: () -> Unit, onGroups: () -> Unit, onCommunity: () -> Unit, onLive: () -> Unit,
    onSettings: () -> Unit, onProgress: () -> Unit,
    replayMinutes: Double? = null, onReplayConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val assets = remember(language) { WorldAssets(context, language) }
    val trail = assets.trail
    val bridge = remember(assets) { WorldBridge(trail.checkpoints.map { it.id }.toSet()) }
    val prefs = remember { context.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE) }
    val progress = trail.at(summary.gamificationActiveDurationMillis / 60000.0)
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
    val state = when {
        summary.gamificationActivityCount == 0 -> "day0"
        summary.insight is `in`.shvms.trackme.domain.home.HomeInsight.Return -> "lapsed"
        else -> "returning"
    }
    var tier by remember { mutableStateOf<String?>(null) }
    var viewed by remember { mutableStateOf(false) }
    var showWeek by remember { mutableStateOf(false) }
    var checkpoint by remember { mutableStateOf<String?>(null) }
    var preset by remember { mutableStateOf(CameraPreset.HOME) }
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
        trail.crossings(from, progress.minutes).forEach { point ->
            worldEvent("checkpoint_reached", "checkpoint_index" to trail.checkpoints.indexOf(point),
                "is_gate" to (point.gate != null))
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
            WorldSurface(assets, progress, bridge, motion, resolved, { checkpoint = it }, { tier = it })
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(onClick = { open("progress", onProgress) }, color = ink, contentColor = Color.White,
                    shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f).semantics {
                        traversalIndex = -1f
                        contentDescription = spoken
                    }) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(level, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("$region · " + assets.text("world_n_of_total", progress.done, trail.checkpoints.size),
                            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Surface(onClick = { showWeek = true }, shape = RoundedCornerShape(20.dp), color = ink) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(progress = { week.fill }, modifier = Modifier.size(32.dp),
                            color = glow, trackColor = Color.White.copy(alpha = .22f))
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text("${week.trips}/$goal", color = Color.White)
                            Text(assets.text("world_this_week"), color = glow, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                FilledIconButton(onClick = { open("settings", onSettings) }) {
                    Icon(Icons.Default.Settings, strings.navSettings)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Surface(Modifier.align(Alignment.TopStart).padding(top = 8.dp).widthIn(max = 235.dp),
                    shape = RoundedCornerShape(16.dp), color = ink.copy(alpha = .92f), contentColor = Color.White) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                        Text(assets.text(if (progress.launchReady) "world_launch_next" else "world_next_checkpoint"),
                            style = MaterialTheme.typography.labelSmall, color = glow)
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
                if (tier != null && tier != "fallback") FilledIconButton(modifier = Modifier.align(Alignment.TopEnd), onClick = {
                    preset = CameraPreset.entries[(preset.ordinal + 1) % CameraPreset.entries.size]
                    bridge.camera(preset)
                    worldEvent("world_camera_used", "preset" to preset.name.lowercase())
                }) { Icon(Icons.Default.Explore, assets.text("world_map_view")) }
            }
            Surface(color = ink, contentColor = Color.White, shape = RoundedCornerShape(26.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Destination(Icons.Default.History, strings.navHistory) { open("history", onHistory) }
                    Destination(Icons.Default.Groups, assets.text("hub_groups")) { open("groups", onGroups) }
                    Column(Modifier.weight(1.35f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TextButton(onClick = onMode, contentPadding = PaddingValues(0.dp)) {
                            Text(mode, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, null, tint = glow)
                        }
                        Button(onClick = {
                            worldEvent("home_world_start_tapped", "state" to state, "coach_shown" to coach)
                            onStart()
                        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = glow, contentColor = ink),
                            contentPadding = PaddingValues(2.dp)) { Text(strings.notifReadyForNextTripStartAction) }
                    }
                    Destination(Icons.Default.ShareLocation, assets.text("hub_live_share"), watchers,
                        assets.text("world_auto_notify_badge_a11y", watchers)) { open("live_share", onLive) }
                    Destination(Icons.Default.Public, strings.navCommunity) { open("community", onCommunity) }
                }
            }
        }
    }
    if (showWeek) AlertDialog(onDismissRequest = { showWeek = false },
        title = { Text(assets.text("world_this_week")) }, text = {
            Column {
                Text(assets.text("world_week_resets"))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(maxItemsInEachRow = 4) {
                    for (n in 1..7) FilterChip(selected = n == goal, onClick = {
                        goal = n
                        prefs.edit().putInt("goal", n).apply()
                        worldEvent("weekly_goal_set", "goal" to n)
                    }, label = { Text(n.toString()) }, modifier = Modifier.padding(end = 4.dp))
                }
            }
        }, confirmButton = { TextButton(onClick = { showWeek = false }) { Text(strings.done) } })
    checkpoint?.let { id ->
        val point = trail.checkpoints.first { it.id == id }
        AlertDialog(onDismissRequest = { checkpoint = null }, title = { Text(assets.text("world_place_$id")) },
            text = { Text(assets.text("world_min_to_go", ceil(point.at - progress.minutes).toInt().coerceAtLeast(0))) },
            confirmButton = { TextButton(onClick = { checkpoint = null }) { Text(strings.done) } })
    }
}

@Composable
private fun RowScope.Destination(icon: ImageVector, label: String, count: Int = 0,
    description: String = "", action: () -> Unit) {
    Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = action)
        .heightIn(min = 54.dp).padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        BadgedBox(badge = { if (count > 0) Badge { Text(count.toString(), Modifier.clearAndSetSemantics {
            contentDescription = description
        }) } }) { Icon(icon, null, tint = glow) }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis)
    }
}
