package `in`.shvms.trackme.ui.gamification

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.GamificationLedger
import `in`.shvms.trackme.domain.gamification.GamificationSnapshot
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.domain.UnitFormatter
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import `in`.shvms.trackme.theme.LocalTrackMeMotion
import `in`.shvms.trackme.theme.CyanBright
import `in`.shvms.trackme.theme.LocalTrackMeSemantics
import `in`.shvms.trackme.theme.TrackMeSemantics
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.ui.world.PostcardAlbumSection
import `in`.shvms.trackme.ui.world.PostcardDetailDialog
import `in`.shvms.trackme.ui.world.PostcardState
import `in`.shvms.trackme.ui.world.PostcardStore
import `in`.shvms.trackme.ui.world.Postcards
import `in`.shvms.trackme.ui.world.WorldAssets
import `in`.shvms.trackme.ui.world.loadFallbackFrameBitmap

/**
 * TASK-276: My Progress as a route rather than a dial.
 *
 * The radial version encoded progress twice -- an arc for progress *within* the level and a ring of
 * six nodes for progress *across* levels -- both circular, concentric, and left to the eye to
 * reconcile. A trail collapses that to one reading: where the marker sits is how far you are.
 *
 * Two rules shape everything below.
 *
 * **Nothing the rider needs is behind a gesture.** The block under the trail permanently states
 * where they are and exactly what the next level costs and gives. Tapping a waypoint is
 * *supplementary* detail about a level they did not ask about, which is what keeps this compatible
 * with `GAMIFICATION.md` §2.1's ban on gesture-only disclosure.
 *
 * **The page does not scroll.** Regions are proportional and the trail shrinks to fit, so landscape
 * and split-screen shorten the climb instead of pushing the milestones off the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamificationCollectionScreen(
    snapshot: GamificationSnapshot,
    achievements: List<GamificationLedger.LevelAchievement>,
    strings: AppStrings,
    imperial: Boolean = false,
    /** TASK-422: opens My Progress → Run / Walk. Null hides the way in: switch off, or nothing earned. */
    onOpenRunWalk: (() -> Unit)? = null,
    latestPersona: RidePersona? = null,
    progressMinutes: Double = snapshot.currentMinutes.toDouble(),
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val manager = (context.applicationContext as? TrackMeApp)?.featureFlagsManager
    val flags = manager?.flags?.collectAsState()?.value
    val illustratedTrail = flags?.get(FeatureFlag.RX_PROGRESS_TRAIL) == true
    val showPostcards = flags?.get(FeatureFlag.RX_HOME_WORLD) == true
    val postcardStore = remember(context, showPostcards) {
        if (showPostcards) PostcardStore(context.applicationContext) else null
    }
    var postcardVersion by remember { mutableIntStateOf(0) }
    var selectedPostcard by remember { mutableStateOf<PostcardState?>(null) }
    val worldAssets by produceState<WorldAssets?>(null, showPostcards) {
        if (!showPostcards) {
            value = null
            return@produceState
        }
        val lang = Locale.getDefault().language
        value = withContext(Dispatchers.IO) {
            runCatching { WorldAssets(context.applicationContext, lang) }.getOrNull()
        }
    }
    val fallbackBitmap by produceState<android.graphics.Bitmap?>(null, worldAssets) {
        val loaded = worldAssets ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            loadFallbackFrameBitmap(context.applicationContext, loaded)
        }
    }
    val postcardStates = remember(worldAssets, postcardStore, progressMinutes, postcardVersion) {
        val loaded = worldAssets
        val store = postcardStore
        if (loaded == null || store == null) emptyList()
        else Postcards.derive(loaded.trail, progressMinutes, store.seenIds(), store.unlockDates())
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.gamificationMyProgress) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            var selectedLevel by rememberSaveable { mutableIntStateOf(-1) }
            val landscape = maxWidth > maxHeight
            // Captured out here: inside the Column below the implicit receiver is ColumnScope, and
            // BoxWithConstraints' own maxHeight is no longer in scope.
            val availableHeight = maxHeight
            if (landscape) {
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                        TrailPanel(snapshot, achievements, strings, imperial, illustratedTrail, Modifier.fillMaxHeight()) {
                            selectedLevel = it
                        }
                    }
                    val rightPane = Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp)
                    val scrollRight = showPostcards || (illustratedTrail && LocalDensity.current.fontScale >= ACCESSIBILITY_FONT_SCALE)
                    Column(
                        if (scrollRight) rightPane.verticalScroll(rememberScrollState()) else rightPane,
                        verticalArrangement = if (showPostcards) Arrangement.Top else Arrangement.Center,
                    ) {
                        // Also in landscape: without it the waypoints are tappable and undiscoverable,
                        // which is a feature nobody finds.
                        Text(
                            if (selectedLevel < 0) strings.gamificationTapHint else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                        Readout(snapshot, strings)
                        Spacer(Modifier.height(12.dp))
                        MilestoneRail(snapshot, strings)
                        RunWalkLink(onOpenRunWalk, strings)
                        if (showPostcards && postcardStore != null && postcardStates.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            PostcardAlbumSection(
                                states = postcardStates,
                                strings = strings,
                                store = postcardStore,
                                fallbackBitmap = fallbackBitmap,
                                refreshVersion = postcardVersion,
                                formatMinutesToGo = { mins ->
                                    worldAssets?.text("world_min_to_go", mins) ?: "$mins min"
                                },
                                onSelect = { selectedPostcard = it },
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            } else {
                // TASK-282: §2.1 bans scrolling so the milestones cannot be pushed off the bottom
                // by a tall trail. At accessibility font scales the failure runs the other way --
                // the readout grows until the trail is a thumbnail and its own sentences truncate,
                // so the page keeps everything on screen by making all of it unreadable. Scrolling
                // is the lesser harm, and only here. Matches the iOS branch on `isAccessibilitySize`.
                val accessibilityText = LocalDensity.current.fontScale >= ACCESSIBILITY_FONT_SCALE
                val scrollPortrait = accessibilityText || showPostcards
                val columnModifier = if (scrollPortrait) {
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                } else {
                    Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)
                }
                Column(columnModifier) {
                    // A scrolling column has no bounded height to take a weight from, so the trail
                    // is given one directly rather than shrinking to nothing.
                    val trailModifier = if (scrollPortrait) {
                        Modifier.fillMaxWidth().height(maxOf(availableHeight * 0.45f, 260.dp))
                    } else {
                        Modifier.fillMaxWidth().weight(1f)
                    }
                    Box(trailModifier, Alignment.Center) {
                        TrailPanel(snapshot, achievements, strings, imperial, illustratedTrail, Modifier.fillMaxSize()) {
                            selectedLevel = it
                        }
                    }
                    // Hidden while a card is open: the level-1 card sits at the foot of the trail and
                    // landed straight on top of this line.
                    Text(
                        if (selectedLevel < 0) strings.gamificationTapHint else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    )
                    Readout(snapshot, strings)
                    Spacer(Modifier.height(12.dp))
                    MilestoneRail(snapshot, strings)
                    RunWalkLink(onOpenRunWalk, strings)
                    if (showPostcards && postcardStore != null && postcardStates.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        PostcardAlbumSection(
                            states = postcardStates,
                            strings = strings,
                            store = postcardStore,
                            fallbackBitmap = fallbackBitmap,
                            refreshVersion = postcardVersion,
                            formatMinutesToGo = { mins ->
                                worldAssets?.text("world_min_to_go", mins) ?: "$mins min"
                            },
                            onSelect = { selectedPostcard = it },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
    val openCard = selectedPostcard
    if (showPostcards && postcardStore != null && openCard != null) {
        PostcardDetailDialog(
            state = openCard,
            total = postcardStates.size,
            strings = strings,
            store = postcardStore,
            fallbackBitmap = fallbackBitmap,
            passedPersona = latestPersona,
            showPassedLine = !openCard.seen,
            onSeenMarked = { postcardVersion++ },
            onDismiss = { selectedPostcard = null },
        )
    }
}

@Composable
private fun RunWalkLink(onOpen: (() -> Unit)?, strings: AppStrings) {
    if (onOpen == null) return
    TextButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Text(`in`.shvms.trackme.ui.achievements.runWalkTitle(strings))
    }
}

/** The climb, its waypoints, the rider's marker, and the tap-anchored level card. */
@Composable
private fun TrailPanel(
    snapshot: GamificationSnapshot,
    achievements: List<GamificationLedger.LevelAchievement>,
    strings: AppStrings,
    imperial: Boolean,
    illustratedTrail: Boolean,
    modifier: Modifier = Modifier,
    onSelectionChanged: (Int) -> Unit = {},
) {
    val nodes = remember(snapshot) { GamificationTrail.nodes(snapshot) }
    val markerPos = remember(snapshot) { GamificationTrail.markerPosition(snapshot) }
    val markerFraction = remember(snapshot) { GamificationTrail.markerFraction(snapshot) }

    var selected by rememberSaveable { mutableIntStateOf(-1) }
    var cardBounds by remember(selected) { mutableStateOf<Rect?>(null) }
    LaunchedEffect(selected) { onSelectionChanged(selected) }

    // One entry sequence, played once, then still -- §2.1 bans *ambient* animation, not a response.
    // Reduce Motion is honoured by the animation system, which collapses the duration to zero.
    var entered by remember(snapshot) { mutableStateOf(false) }
    LaunchedEffect(snapshot) { entered = true }
    // Through the motion scheme, not a hand-picked duration: MotionTokenAdoptionTest polices that,
    // and a single property with nothing to stay in step with has no reason to be a tween.
    val motion = LocalTrackMeMotion.current
    val drawn by animateFloatAsState(
        targetValue = if (entered) markerFraction else 0f,
        animationSpec = motion.spatialSlow.spec(),
        label = "trailDraw",
    )

    // The card dismisses itself. A rider who taps a level to satisfy a passing curiosity should not
    // have to tidy up after it, and leaving it open would obscure the trail it describes.
    LaunchedEffect(selected) {
        if (selected >= 0) {
            kotlinx.coroutines.delay(4_200)
            selected = -1
        }
    }

    BoxWithConstraints(modifier) {
        val scale = minOf(
            maxWidth.value / GamificationTrail.WIDTH,
            maxHeight.value / GamificationTrail.HEIGHT,
        )
        val boardW = GamificationTrail.WIDTH * scale
        val boardH = GamificationTrail.HEIGHT * scale
        val darkTheme = if (illustratedTrail) {
            LocalTrackMeSemantics.current == TrackMeSemantics.Dark
        } else {
            androidx.compose.foundation.isSystemInDarkTheme()
        }
        val currentLevel = GamificationTrail.levelIndexOf(snapshot)
        val accent = if (illustratedTrail) CyanBright else GamificationPalette.accent(currentLevel, darkTheme)
        val ahead = if (illustratedTrail) Color(0xFF94A3B8) else MaterialTheme.colorScheme.outlineVariant
        val surface = MaterialTheme.colorScheme.surface

        Box(
            Modifier
                .width(boardW.dp)
                .height(boardH.dp)
                .align(Alignment.Center)
                .semantics { isTraversalGroup = true }
                .clickable(
                    // Tapping the empty scene dismisses the card early; it is not a control itself.
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                ) { selected = -1 }
        ) {
            if (illustratedTrail) {
                GamificationLandscape(currentLevel, selected, darkTheme, cardBounds, Modifier.fillMaxSize())
            }
            // Touch-aware bloom: a wash of the tapped level's colour spreading from the point that
            // was touched, then gone. One response, finite, no idle loop.
            //
            // An Animatable rather than animateFloatAsState, because this is a *pulse*, not a state
            // change. A target-driven animation settles at its end value and holds -- which is why
            // the first version read as a dim flash that never left rather than a wash that passes.
            val bloom = remember { Animatable(0f) }
            LaunchedEffect(selected) {
                if (selected >= 0 && !illustratedTrail) {
                    bloom.snapTo(0f)
                    bloom.animateTo(1f, tween(BLOOM_MILLIS, easing = BloomEasing))
                } else {
                    bloom.snapTo(0f)
                }
            }
            val bloomProgress = bloom.value
            // Rise fast, fall slow: the colour arrives with the touch and drains away after it.
            val bloomAlpha = if (bloomProgress <= BLOOM_PEAK) {
                BLOOM_MAX_ALPHA * (bloomProgress / BLOOM_PEAK)
            } else {
                BLOOM_MAX_ALPHA * (1f - (bloomProgress - BLOOM_PEAK) / (1f - BLOOM_PEAK))
            }
            Canvas(Modifier.fillMaxSize()) {
                // DrawScope is in pixels, not dp. Deriving the factor from the canvas's own width
                // keeps the drawn trail and the dp-positioned waypoints in the same coordinate
                // system -- the first version scaled by a dp number here and drew the path at 1/3
                // size on a density-3 screen while every node sat correctly.
                val pxScale = size.width / GamificationTrail.WIDTH
                if (bloomAlpha > 0.004f && selected >= 0) {
                    val origin = nodes[selected].position
                    val centre = Offset(origin.x * pxScale, origin.y * pxScale)
                    val reach = (BLOOM_START_RADIUS + BLOOM_GROWTH * bloomProgress) * pxScale
                    drawCircle(
                        brush = androidx.compose.ui.graphics.Brush.radialGradient(
                            // Solid core out to a third of the reach, then a long fade, so it reads
                            // as a wash spreading rather than a hard disc growing.
                            colorStops = arrayOf(
                                0.0f to GamificationPalette.accent(selected, darkTheme)
                                    .copy(alpha = bloomAlpha),
                                0.35f to GamificationPalette.accent(selected, darkTheme)
                                    .copy(alpha = bloomAlpha * 0.55f),
                                1.0f to Color.Transparent,
                            ),
                            center = centre,
                            radius = reach,
                        ),
                        radius = reach,
                        center = centre,
                    )
                }
                scale(pxScale, pxScale, pivot = Offset.Zero) {
                    drawPath(
                        path = trailPath(1f),
                        color = ahead,
                        style = Stroke(
                            width = 5f,
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 11f)),
                        ),
                    )
                    // TASK-276 / LEVEL-THEME-01: one accent today. The gradient through the palettes
                    // a rider has passed lands with the level palette, which is still with
                    // Product/CX -- shipping an invented ladder here would pre-empt that decision.
                    val progress = if (illustratedTrail) markerFraction else drawn
                    if (progress > 0f) {
                        drawPath(
                            path = trailPath(progress),
                            color = accent,
                            style = Stroke(width = 5f, cap = StrokeCap.Round),
                        )
                    }
                }
            }

            nodes.forEach { node ->
                LevelNode(
                    node = node,
                    scale = scale,
                    strings = strings,
                    darkTheme = darkTheme,
                    selected = selected == node.levelIndex,
                    onClick = { selected = node.levelIndex },
                )
            }

            RiderMarker(
                position = markerPos,
                scale = scale,
                accent = accent,
                pulseEnabled = illustratedTrail,
                description = "${strings.gamificationYouAreHere}, " +
                    "${strings.levelName(snapshot.currentLevelId)}, " +
                    String.format(Locale.getDefault(), strings.gamificationActiveMinutes, snapshot.currentMinutes.toString()),
                onClick = { selected = GamificationTrail.levelIndexOf(snapshot) },
            )

            if (selected >= 0) {
                LevelCard(
                    node = nodes[selected],
                    achievement = achievements.getOrNull(selected),
                    snapshot = snapshot,
                    strings = strings,
                    imperial = imperial,
                    scale = scale,
                    boardWidth = boardW,
                    onBounds = if (illustratedTrail) ({ cardBounds = it }) else null,
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.LevelNode(
    node: GamificationTrail.Node,
    scale: Float,
    strings: AppStrings,
    darkTheme: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val passed = node.state == GamificationTrail.NodeState.PASSED || node.state == GamificationTrail.NodeState.CURRENT
    val size = (26f * scale).coerceIn(20f, 34f)
    val numberSize = with(LocalDensity.current) { (size * 0.42f).dp.toSp() }
    val level = GamificationEngine.levels[node.levelIndex]
    val status = if (passed) strings.gamificationMilestoneUnlocked else strings.gamificationMilestoneLocked
    // Each reached level wears its own accent, so the ladder reads as a progression. Levels still
    // ahead stay neutral -- an unreached colour would advertise itself as already earned.
    val nodeAccent = GamificationPalette.accent(node.levelIndex, darkTheme)

    Surface(
        shape = CircleShape,
        color = if (passed) nodeAccent else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            if (selected) 2.dp else 1.5.dp,
            if (selected) nodeAccent else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .offset(
                x = (node.position.x * scale - size / 2f).dp,
                y = (node.position.y * scale - size / 2f).dp,
            )
            .size(size.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "${strings.levelName(level.id)}, " +
                    String.format(Locale.getDefault(), strings.gamificationUnlocksAt, level.thresholdMinutes.toString()) +
                    ", $status"
                this.selected = selected
                traversalIndex = (node.levelIndex + 1).toFloat()
            }
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                (node.levelIndex + 1).toString(),
                // Centred, so a circular surface cannot clip it the way BottomEnd clipped the
                // radial version's lock and check icons.
                //
                // TASK-282: dp converted through density rather than `.sp` on a dp figure. `size`
                // measures a circle that does not grow with the font setting, so an sp numeral
                // inside it doubled at accessibility scales and was clipped out of existence --
                // every waypoint went blank at 200%. iOS is right by accident here: `.system(size:)`
                // ignores Dynamic Type. A number bound to a fixed graphic is a graphic, not copy.
                fontSize = numberSize,
                lineHeight = numberSize,
                fontWeight = FontWeight.Bold,
                color = if (passed) GamificationPalette.onAccent(darkTheme)
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Where the rider is on the trail — drawn as a **location puck**, the way a map draws you.
 *
 * It used to be a disc carrying the current level's number, and that was the whole of shvm's
 * 2026-09-13 report: at level 2 a disc reading "2" slid away from waypoint 2 toward waypoint 3, so
 * the checkpoint itself looked like it was moving, and on reaching level 3 it snapped back and
 * started again. The geometry was always right — waypoints are fixed and only this interpolates —
 * but a numbered disc among numbered discs cannot say "this one is you, those are the stations".
 *
 * A halo around a solid dot can: nothing else on the trail is shaped like it, and everyone has seen
 * it mean "here" on a map. The level number is not lost — it is on the waypoint the rider has
 * passed, and in this marker's accessibility description.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.RiderMarker(
    position: GamificationTrail.Point,
    scale: Float,
    description: String,
    accent: Color,
    pulseEnabled: Boolean,
    onClick: () -> Unit,
) {
    // Bigger than a waypoint so the halo reads as a halo rather than as a fat ring.
    val size = (34f * scale).coerceIn(26f, 42f)
    val collar = MaterialTheme.colorScheme.surface
    val pulse by trailMotion(pulseEnabled, halfCycleMillis = 1_400, label = "trailMarkerPulse")
    Box(
        modifier = Modifier
            .offset(x = (position.x * scale - size / 2f).dp, y = (position.y * scale - size / 2f).dp)
            .size(size.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                selected = true
                traversalIndex = 0f
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val centre = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height / 2f)
            val radius = this.size.minDimension / 2f
            // The soft field, the crisp ring, the white collar, the core: a location puck reads as
            // one because of the layering, not because of any single circle.
            drawCircle(accent.copy(alpha = 0.20f - 0.08f * pulse), radius = radius, center = centre)
            drawCircle(accent.copy(alpha = 0.55f), radius = radius * 0.72f, center = centre, style = Stroke(width = radius * 0.10f))
            drawCircle(collar, radius = radius * 0.50f, center = centre)
            drawCircle(accent, radius = radius * 0.36f, center = centre)
        }
    }
}

/** Detail for a tapped level, anchored in the column the serpentine path leaves empty. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.LevelCard(
    node: GamificationTrail.Node,
    achievement: GamificationLedger.LevelAchievement?,
    snapshot: GamificationSnapshot,
    strings: AppStrings,
    imperial: Boolean,
    scale: Float,
    boardWidth: Float,
    onBounds: ((Rect) -> Unit)?,
) {
    val level = GamificationEngine.levels[node.levelIndex]
    val cardWidth = (boardWidth * 0.58f).coerceAtLeast(150f)
    val x = if (node.cardOnRight) node.position.x * scale + 18f
    else node.position.x * scale - 18f - cardWidth
    // TASK-283. Keyed on the default locale, not unkeyed. setAppLanguage() updates
    // Locale.getDefault() for the process immediately, and the strings recompose with it — but an
    // unkeyed remember kept the formatter built under the PREVIOUS locale for the rest of the
    // composition's life. That is what put an English "Sep 2, 2026" inside a French sentence, and
    // why it appeared to fix itself on the next cold start.
    val dateFormat = remember(Locale.getDefault()) { DateFormat.getDateInstance(DateFormat.MEDIUM) }

    val maxX = (boardWidth - cardWidth).coerceAtLeast(0f)
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .offset(
                x = x.coerceIn(0f, maxX).dp,
                y = (node.position.y * scale - 46f).coerceAtLeast(0f).dp,
            )
            .width(cardWidth.dp)
            .then(if (onBounds != null) Modifier.onGloballyPositioned { layout ->
                onBounds(Rect(layout.positionInParent(), Size(layout.size.width.toFloat(), layout.size.height.toFloat())))
            } else Modifier)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Text(
                strings.levelName(level.id),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            val at = achievement?.achievedAtEpochMillis
            val meta = when {
                node.levelIndex == 0 && at != null ->
                    String.format(Locale.getDefault(), strings.gamificationJoinedOn, dateFormat.format(Date(at)))
                at != null ->
                    String.format(Locale.getDefault(), strings.gamificationReachedOn, dateFormat.format(Date(at)))
                else -> String.format(
                    Locale.getDefault(),
                    strings.gamificationMinutesToGo,
                    level.thresholdMinutes.toString(),
                    (level.thresholdMinutes - snapshot.currentMinutes).coerceAtLeast(0L).toString(),
                )
            }
            Text(
                meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // How it was earned. Only for levels already behind the rider -- an unreached level has
            // no history to describe, and inventing a projection would be a forecast, not a fact.
            // Every persona that contributed, largest first. Two lines rather than one row: the
            // first version put the name and the figures in a SpaceBetween row inside a narrow card,
            // and they collided into "Motorbike93.4 km" with no separator at all.
            achievement?.takeIf { it.achievedAtEpochMillis != null }?.personaSplit?.forEach { part ->
                Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(
                        strings.personaLabel(personaOf(part.personaRaw)),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        "${UnitFormatter.rideDistance(part.distanceMeters, imperial)} · " +
                            formatActiveDuration(part.activeDurationMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Where the rider is, and what the next level costs. Permanent, never behind a gesture. */
@Composable
private fun Readout(snapshot: GamificationSnapshot, strings: AppStrings) {
    val index = GamificationTrail.levelIndexOf(snapshot)
    val darkTheme = androidx.compose.foundation.isSystemInDarkTheme()
    val next = GamificationEngine.levels.getOrNull(index + 1)
    Column(Modifier.fillMaxWidth()) {
        Text(
            strings.levelName(snapshot.currentLevelId),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            String.format(Locale.getDefault(), strings.gamificationActiveMinutes, snapshot.currentMinutes.toString()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (next != null) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Text(
                        "${strings.gamificationNextLabel} · ${strings.levelName(next.id)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // The number is tinted with the accent of the level being chased, so the figure
                    // and the colour it buys are the same fact. Located by searching for the
                    // substring that was substituted rather than by a fixed offset: every locale
                    // puts the number somewhere different, and Japanese puts it last.
                    val remaining = (next.thresholdMinutes - snapshot.currentMinutes)
                        .coerceAtLeast(0L).toString()
                    val sentence = String.format(
                        Locale.getDefault(), strings.gamificationToNextLevel, remaining,
                    )
                    val highlight = GamificationPalette.accent(index + 1, darkTheme)
                    Text(
                        buildAnnotatedString {
                            append(sentence)
                            val at = sentence.indexOf(remaining)
                            if (at >= 0) {
                                addStyle(
                                    SpanStyle(color = highlight, fontWeight = FontWeight.Bold),
                                    at,
                                    at + remaining.length,
                                )
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * Milestones count *activities*; the trail counts *minutes*. Two axes, so two instruments -- putting
 * both on one path would imply they advance together, and they do not.
 */
@Composable
private fun MilestoneRail(snapshot: GamificationSnapshot, strings: AppStrings) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            val heading: @Composable () -> Unit = {
                Text(
                    strings.gamificationActivities,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
            }
            val count: @Composable () -> Unit = {
                Text(
                    String.format(
                        Locale.getDefault(),
                        strings.gamificationActivitiesRecorded,
                        snapshot.currentActivityCount.toString(),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            // TASK-282: side by side while they fit, stacked once the text is large enough that
            // they would fight for the same line -- SwiftUI gets this from ViewThatFits, which
            // has no Compose equivalent that does not cost a subcomposition.
            if (LocalDensity.current.fontScale >= ACCESSIBILITY_FONT_SCALE) {
                Column(Modifier.fillMaxWidth().padding(bottom = 9.dp)) {
                    heading()
                    Spacer(Modifier.height(2.dp))
                    count()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    heading()
                    count()
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                GamificationEngine.milestones.forEach { milestone ->
                    val unlocked = snapshot.unlockedMilestoneIds.contains(milestone.id)
                    val isNext = !unlocked &&
                        GamificationEngine.milestones.firstOrNull { it.id !in snapshot.unlockedMilestoneIds }?.id == milestone.id
                    Column(
                        Modifier.weight(1f).semantics(mergeDescendants = true) {
                            contentDescription = strings.formatMilestone(milestone.id) + ", " +
                                if (unlocked) strings.gamificationMilestoneUnlocked else strings.gamificationMilestoneLocked
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .background(
                                    color = when {
                                        unlocked -> MaterialTheme.colorScheme.primary
                                        isNext -> MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = RoundedCornerShape(3.dp),
                                )
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            compactCount(milestone.activityCount),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            color = if (unlocked) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun compactCount(count: Int): String = if (count >= 1_000) "${count / 1_000}K" else count.toString()

private fun personaOf(raw: String): RidePersona =
    RidePersona.entries.firstOrNull { it.name == raw } ?: RidePersona.AUTO

/**
 * The trail as a drawable path, trimmed to [fraction] of its length. Built by walking the same
 * sampled table the geometry uses, so what is drawn and what is measured can never disagree.
 */
private fun trailPath(fraction: Float): Path {
    val path = Path()
    val steps = 220
    val end = fraction.coerceIn(0f, 1f)
    val start = GamificationTrail.pointAt(0f)
    path.moveTo(start.x, start.y)
    if (end <= 0f) return path
    for (step in 1..steps) {
        val point = GamificationTrail.pointAt(end * step / steps)
        path.lineTo(point.x, point.y)
    }
    return path
}

/**
 * "128m" beside "93.4 km" reads as 128 metres. It meant 128 minutes.
 *
 * Anything under an hour says "min" in full; past that it splits into hours and minutes, which is
 * how the rest of the app states a duration and how a rider would say it out loud.
 */
private fun formatActiveDuration(millis: Long): String {
    val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours <= 0L -> "$totalMinutes min"
        minutes == 0L -> "${hours}h"
        else -> "${hours}h ${minutes}m"
    }
}

/**
 * TASK-282: where the fixed-proportion column stops working.
 *
 * Android has no `isAccessibilitySize`, so the boundary is named rather than inherited. 1.5 is
 * where the system's own large-text presets stop being a nudge and start reflowing layouts; below
 * it the trail still has room to be a trail.
 */
private const val ACCESSIBILITY_FONT_SCALE = 1.5f

// ---- TASK-276: the tap bloom's envelope ----
//
// Held as constants rather than inline numbers because the three are one shape: change the duration
// without the peak and the colour arrives after the finger has gone.

/** Matches the ~1.5s wash in the design mockup. Slow enough to read as a spread, not a flash. */
private const val BLOOM_MILLIS = 1500

/** Where the wash is brightest, as a fraction of the envelope. Rises fast, drains slowly. */
private const val BLOOM_PEAK = 0.22f

/** Peak opacity at the centre. The radial fade takes it to nothing well before the edge. */
private const val BLOOM_MAX_ALPHA = 0.5f

private const val BLOOM_START_RADIUS = 70f
private const val BLOOM_GROWTH = 250f

private val BloomEasing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f)
