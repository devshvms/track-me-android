package `in`.shvms.trackme.ui.history

import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.recap.RecapFrameComposer
import `in`.shvms.trackme.domain.recap.RecapKeyframes
import `in`.shvms.trackme.domain.recap.RecapPeriod
import `in`.shvms.trackme.domain.recap.RecapPlaceResolver
import `in`.shvms.trackme.ui.components.rememberMessenger
import `in`.shvms.trackme.ui.history.RecapVideoPipeline.findHostActivity
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecapVideoDialog(
    initialPeriod: RecapPeriod = RecapPeriod.MONTH,
    source: String = "history",
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as TrackMeApp
    val strings = LocalAppStrings.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    val language by app.preferencesManager.appLanguage.collectAsState()
    val unitSystem by app.preferencesManager.unitSystem.collectAsState()
    val imperial = unitSystem == "imperial"
    val reduceMotion = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }

    var selectedPeriod by remember { mutableStateOf(initialPeriod) }
    var prepared by remember { mutableStateOf<RecapPreparedPeriod?>(null) }
    var loading by remember { mutableStateOf(true) }
    var includedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showPlaceNames by remember { mutableStateOf(true) }
    var showCountryLabel by remember { mutableStateOf(true) }
    var mapKeyframes by remember { mutableStateOf<RecapKeyframes?>(null) }
    var playing by remember { mutableStateOf(true) }
    var playbackTime by remember { mutableDoubleStateOf(0.0) }
    var exporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    var pendingShareAfterSaf by remember { mutableStateOf<File?>(null) }

    val placeResolver = remember(context) { RecapPlaceResolver(context) }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        val file = pendingShareAfterSaf
        pendingShareAfterSaf = null
        if (uri != null && file != null) {
            val ok = RecapVideoPipeline.saveVideoToDocument(context, file, uri, selectedPeriod)
            if (ok) messenger.show(strings.recapSavedToMovies) else messenger.show(strings.recapExportFailed)
        }
        file?.delete()
    }

    LaunchedEffect(selectedPeriod, language) {
        loading = true
        mapKeyframes = null
        playbackTime = 0.0
        val loaded = RecapVideoPipeline.loadPeriod(
            rideDao = app.database.rideDao(),
            placeResolver = placeResolver,
            period = selectedPeriod,
            nowMillis = System.currentTimeMillis(),
            strings = strings,
            languageCode = language,
        )
        prepared = loaded
        includedIds = loaded?.items?.map { it.rideId }.orEmpty().toSet()
        loading = false
        if (loaded != null && loaded.selection.isEligible) {
            AnalyticsManager.trackRecapVideoOpened(selectedPeriod.key, source)
            val readyKey = loaded.window.periodKey
            if (app.recapPreferencesStore.lastReadyKey(selectedPeriod) != readyKey) {
                app.recapPreferencesStore.recordReady(selectedPeriod, readyKey)
                AnalyticsManager.trackRecapVideoReady(selectedPeriod.key)
            }
        }
    }

    val planAndTrips = remember(prepared, includedIds, strings, imperial) {
        val p = prepared ?: return@remember null
        RecapVideoPipeline.buildPlanAndTrips(p, includedIds, strings, imperial)
    }

    val activeItems = remember(prepared, includedIds) {
        prepared?.items?.filter { it.rideId in includedIds }.orEmpty()
    }

    // Capture 720x1280 map keyframes in the background once trips are known so preview matches export.
    LaunchedEffect(planAndTrips, selectedPeriod) {
        val (plan, _) = planAndTrips ?: return@LaunchedEffect
        val activity = context.findHostActivity() ?: return@LaunchedEffect
        val captured = RecapVideoPipeline.captureMapKeyframes(activity, activeItems, plan)
        if (captured != null) mapKeyframes = captured
    }

    val composer = remember(prepared, planAndTrips, mapKeyframes, showPlaceNames, showCountryLabel, language, imperial) {
        val p = prepared ?: return@remember null
        val (plan, trips) = planAndTrips ?: return@remember null
        val kf = mapKeyframes ?: RecapVideoPipeline.buildFallbackKeyframes(activeItems, plan)
        val text = RecapVideoPipeline.buildRecapText(p, activeItems, plan, strings, imperial, language)
        val opts = RecapFrameComposerOptionsWrapper(showPlaceNames, showCountryLabel).toComposerOptions()
        RecapFrameComposer(plan, trips, kf, text, opts)
    }

    // Live >= 30 fps preview loop when Reduce Motion is off.
    LaunchedEffect(composer, playing, reduceMotion, planAndTrips) {
        if (composer == null || !playing || reduceMotion) return@LaunchedEffect
        val dur = planAndTrips?.first?.durationSeconds ?: return@LaunchedEffect
        var lastNs = withFrameNanos { it }
        while (playing) {
            val nowNs = withFrameNanos { it }
            val dt = ((nowNs - lastNs) / 1_000_000_000.0).coerceIn(0.0, 0.05)
            lastNs = nowNs
            playbackTime = if (playbackTime + dt > dur + 0.8) 0.0 else (playbackTime + dt).coerceAtMost(dur)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            exportJob?.cancel()
            pendingShareAfterSaf?.delete()
        }
    }

    val yearWindow = remember {
        `in`.shvms.trackme.domain.recap.RecapWindowSelector.latestReady(
            RecapPeriod.YEAR,
            System.currentTimeMillis(),
        )
    }
    val currentYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val displayYear = yearWindow?.year ?: remember(currentYear) {
        if (Calendar.getInstance().get(Calendar.MONTH) == Calendar.JANUARY) currentYear - 1 else currentYear
    }

    fun startExport(shareInsteadOfSave: Boolean) {
        val p = prepared ?: return
        val (plan, trips) = planAndTrips ?: return
        if (exporting) {
            exportJob?.cancel()
            return
        }
        exporting = true
        exportProgress = 0f
        val text = RecapVideoPipeline.buildRecapText(p, activeItems, plan, strings, imperial, language)
        val startedAt = SystemClock.elapsedRealtime()
        exportJob = scope.launch {
            var file: File? = null
            try {
                file = RecapVideoPipeline.exportMp4(
                    context = context,
                    items = activeItems,
                    plan = plan,
                    trips = trips,
                    text = text,
                    options = RecapFrameComposerOptionsWrapper(showPlaceNames, showCountryLabel),
                    existingKeyframes = mapKeyframes,
                    onProgress = { exportProgress = it },
                )
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
                AnalyticsManager.trackRecapVideoExported(selectedPeriod.key, elapsedSec, "success")
                if (shareInsteadOfSave) {
                    RecapVideoPipeline.shareVideo(context, file, selectedPeriod, strings.appName)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ok = RecapVideoPipeline.saveVideoToMovies(context, file, selectedPeriod)
                    file.delete()
                    if (ok) messenger.show(strings.recapSavedToMovies) else messenger.show(strings.recapExportFailed)
                } else {
                    pendingShareAfterSaf = file
                    safLauncher.launch("TrackMe_Recap_${selectedPeriod.key}.mp4")
                }
            } catch (_: CancellationException) {
                file?.delete()
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
                AnalyticsManager.trackRecapVideoExported(selectedPeriod.key, elapsedSec, "cancelled")
            } catch (_: Throwable) {
                file?.delete()
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
                AnalyticsManager.trackRecapVideoExported(selectedPeriod.key, elapsedSec, "failed")
                messenger.show(strings.recapExportFailed)
            } finally {
                exporting = false
                exportJob = null
            }
        }
    }

    Dialog(
        onDismissRequest = {
            exportJob?.cancel()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .padding(vertical = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(strings.recapVideoTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = {
                        exportJob?.cancel()
                        onDismiss()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = strings.close)
                    }
                }

                // Period selector
                val periods = buildList {
                    add(RecapPeriod.WEEK to strings.recapPeriodWeek)
                    add(RecapPeriod.MONTH to strings.recapPeriodMonth)
                    if (yearWindow != null || initialPeriod == RecapPeriod.YEAR) {
                        add(RecapPeriod.YEAR to String.format(Locale.getDefault(), strings.recapPeriodYear, displayYear))
                    }
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    periods.forEachIndexed { index, (period, label) ->
                        SegmentedButton(
                            selected = selectedPeriod == period,
                            onClick = { if (!exporting) selectedPeriod = period },
                            shape = SegmentedButtonDefaults.itemShape(index, periods.size),
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }

                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (prepared?.selection?.isEligible != true || composer == null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    ) {
                        Text(
                            text = strings.recapEmptyGentle,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    val p = prepared!!
                    val totalDistText = UnitFormatter.rideDistance(p.selection.totalKm * 1000.0, imperial)
                    val summaryDesc = String.format(
                        Locale.getDefault(),
                        strings.recapSummaryAccessibility,
                        periods.first { it.first == selectedPeriod }.second,
                        totalDistText,
                        p.selection.totalTripCount,
                    )

                    if (reduceMotion) {
                        // §13: With Reduce Motion on, the preview shows a still summary card; exported video still animates.
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) { contentDescription = summaryDesc },
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFF0E1621),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = totalDistText,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                                Text(
                                    text = String.format(
                                        Locale.getDefault(),
                                        strings.recapOutroStats,
                                        p.selection.totalTripCount,
                                        p.totalCities,
                                        p.totalCountries,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .aspectRatio(9f / 16f)
                                .align(Alignment.CenterHorizontally)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.Black)
                                .semantics(mergeDescendants = true) { contentDescription = summaryDesc },
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawIntoCanvas { canvas ->
                                    composer.draw(canvas.nativeCanvas, playbackTime)
                                }
                            }
                            IconButton(
                                onClick = { playing = !playing },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp)
                                    .size(36.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(18.dp)),
                            ) {
                                Icon(
                                    imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playing) strings.recapPauseLabel else strings.recapPlayLabel,
                                    tint = Color.White,
                                )
                            }
                        }
                    }

                    // Preview toggles: place names, country label, and trip selection
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(strings.recapShowPlaceNames, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = showPlaceNames, onCheckedChange = { if (!exporting) showPlaceNames = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(strings.recapShowCountryLabel, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = showCountryLabel, onCheckedChange = { if (!exporting) showCountryLabel = it })
                    }

                    if (p.items.size > 1) {
                        Text(strings.recapTripsIncluded, style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            p.items.forEach { item ->
                                val checked = item.rideId in includedIds
                                FilterChip(
                                    selected = checked,
                                    enabled = !exporting && (!checked || includedIds.size > 1),
                                    onClick = {
                                        includedIds = if (checked) includedIds - item.rideId else includedIds + item.rideId
                                        playbackTime = 0.0
                                    },
                                    label = {
                                        Text("${item.destinationLabel} · ${UnitFormatter.rideDistance(item.distanceKm * 1000.0, imperial)}")
                                    },
                                )
                            }
                        }
                    }

                    if (exporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { exportProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    String.format(Locale.getDefault(), strings.recapExportingProgress, (exportProgress * 100).toInt()),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                OutlinedButton(onClick = { exportJob?.cancel() }) {
                                    Text(strings.cancel)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = { startExport(shareInsteadOfSave = false) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.recapSaveVideo, maxLines = 1)
                            }
                            Button(
                                onClick = { startExport(shareInsteadOfSave = true) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.recapShareVideo, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
