package `in`.shvms.trackme.ui.history

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.maps.android.compose.MapType
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.theme.LocalTrackMeMotion
import `in`.shvms.trackme.theme.LocalTrackMeSpacing
import androidx.compose.runtime.LaunchedEffect
import `in`.shvms.trackme.analytics.ExportStyleControl
import `in`.shvms.trackme.domain.export.template.ExportTemplateId
import `in`.shvms.trackme.domain.export.template.ExportTemplates
import `in`.shvms.trackme.domain.export.template.PlaceReference
import `in`.shvms.trackme.domain.export.template.TemplateCanvas
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings

internal data class BoundedPreviewSize(val width: Float, val height: Float)

/** Computes a ratio-preserving preview size that never exceeds either bound. */
internal fun boundedPreviewSize(maxWidth: Float, maxHeight: Float, ratio: Float): BoundedPreviewSize {
    require(maxWidth > 0f && maxHeight > 0f && ratio > 0f)
    val width = minOf(maxWidth, maxHeight * ratio)
    return BoundedPreviewSize(width = width, height = width / ratio)
}

/**
 * Pixel dimensions of the exported image for a given aspect ratio.
 *
 * The export used to be a screenshot of the on-screen preview, so its resolution was whatever that
 * view happened to measure — which varied with screen density and a layout constant, and was always
 * below the intended size. This is the size the export is actually rendered at, independent of the
 * device it is rendered on.
 *
 * Short edge is [AppConfig.HQ_IMAGE_WIDTH]; the long edge is capped at [AppConfig.HQ_IMAGE_RATIO_9_16]
 * so a very wide or very tall selection cannot ask for an unbounded bitmap. 1:1 → 1080×1080,
 * 4:3 → 1440×1080, 16:9 → 1920×1080, 9:16 → 1080×1920.
 */
internal fun exportPixelSize(ratio: Float): Pair<Int, Int> {
    if (!ratio.isFinite() || ratio <= 0f) {
        return AppConfig.HQ_IMAGE_WIDTH to AppConfig.HQ_IMAGE_WIDTH
    }
    val shortEdge = AppConfig.HQ_IMAGE_WIDTH.toFloat()
    val longEdgeCap = AppConfig.HQ_IMAGE_RATIO_9_16.toFloat()

    var width = if (ratio >= 1f) shortEdge * ratio else shortEdge
    var height = if (ratio >= 1f) shortEdge else shortEdge / ratio

    val longEdge = maxOf(width, height)
    if (longEdge > longEdgeCap) {
        val scale = longEdgeCap / longEdge
        width *= scale
        height *= scale
    }
    return width.toInt().coerceAtLeast(1) to height.toInt().coerceAtLeast(1)
}

/**
 * Route stroke and marker sizes, expressed as a fraction of the rendered width.
 *
 * These were absolute pixel values — a 10px polyline and a 64px marker — used identically by the
 * on-screen preview and, via the screenshot export, by the output file. Absolute pixels mean the
 * route reads as a hairline on a high-density preview and as a thick band on a low-density one,
 * and the exported file inherits whichever the device happened to produce. As fractions, the
 * preview and the export render the same picture at different resolutions, which is what a preview
 * is for.
 *
 * The constants are the previous values divided by a ~1080px render, so an export at the default
 * size looks like the previous one; every other size now scales with it instead of not scaling.
 */
internal object ExportRenderScale {
    private const val ROUTE_STROKE_FRACTION = 0.012f
    private const val MARKER_FRACTION = 0.060f

    fun routeStroke(widthPx: Int): Float = (widthPx * ROUTE_STROKE_FRACTION).coerceAtLeast(4f)
    fun markerSize(widthPx: Int): Int = (widthPx * MARKER_FRACTION).toInt().coerceAtLeast(16)

    /**
     * Camera padding when fitting a route, as a fraction of the shorter edge rather than a fixed
     * pixel count. Fixed padding is a different proportion of a 9:16 frame than of a 16:9 one, so
     * the same route sat noticeably tighter in one ratio than another.
     */
    fun fitPadding(widthPx: Int, heightPx: Int): Int =
        (minOf(widthPx, heightPx) * 0.08f).toInt().coerceAtLeast(8)
}

/** All controls shared by single-ride and aggregate export previews. */
data class ExportPreviewSettings(
    val ratio: Pair<Int, Int>,
    val mapType: MapType,
    val privacyTrim: Boolean,
    val mapLabels: MapLabelStyle,
    val markerStyle: ExportMarkerStyle,
    val statsOverlay: StatsOverlayStyle,
    val darkTheme: Boolean,
    val showDate: Boolean,
    val showDuration: Boolean,
    val showDistance: Boolean,
    val showLegend: Boolean,
    val showSequence: Boolean,
    /** SCOPE_1.8.9 §9 — which tab produced this export. Defaults keep every existing caller unchanged. */
    val mode: ExportPreviewMode = ExportPreviewMode.Custom,
    val template: ExportTemplateChoice = ExportTemplateChoice(),
) {
    /**
     * The canvas the chosen template renders at: the global ratio when the template was designed for
     * it, the template's own default otherwise (§9.2 as refined in `ExportTemplates.canvasFor`).
     */
    val templateCanvas: TemplateCanvas
        get() = ExportTemplates.canvasFor(
            template.id,
            TemplateCanvas.entries.firstOrNull { it != TemplateCanvas.CARD && kotlin.math.abs(it.aspect - ratioFloat) < 0.01f },
        )

    val ratioFloat: Float
        get() = ratio.first.toFloat() / ratio.second.toFloat()

    /** Pixel size the export renders at. See [exportPixelSize]. */
    val exportSize: Pair<Int, Int>
        get() = exportPixelSize(ratioFloat)

    /**
     * The basemap style: night rules and label rules composed, honouring the SDK's
     * normal-map-type-only restriction. Needs a Context to read the shared night style.
     */
    fun mapStyle(context: android.content.Context): com.google.android.gms.maps.model.MapStyleOptions? =
        MapLabelStyle.exportStyle(context, mapType, mapLabels, darkTheme)
}

/**
 * The six control groups, in rail order.
 *
 * One group per thing a person adjusts, rather than one row per boolean. The previous layout put
 * up to eighteen controls in a vertical stack that shared its scroll container with the preview,
 * so reaching a control below the fold scrolled the preview out of sight — you could not see what
 * you were changing.
 */
internal enum class ExportControlCategory(val icon: ImageVector) {
    Ratio(Icons.Default.AspectRatio),
    MapStyle(Icons.Default.Layers),
    Privacy(Icons.Default.Shield),
    Markers(Icons.Default.Place),
    Stats(Icons.Default.BarChart),
    Legend(Icons.AutoMirrored.Filled.FormatListBulleted);

    fun label(strings: AppStrings): String = when (this) {
        Ratio -> strings.exportCategoryRatio
        MapStyle -> strings.exportCategoryMap
        Privacy -> strings.exportCategoryPrivacy
        Markers -> strings.exportCategoryMarkers
        Stats -> strings.exportCategoryStats
        Legend -> strings.exportCategoryLegend
    }
}

/** Legend/sequence are aggregate-only concepts, so the rail hides that group entirely elsewhere. */
internal fun exportCategoriesFor(showAggregateControls: Boolean): List<ExportControlCategory> =
    ExportControlCategory.entries.filter {
        it != ExportControlCategory.Legend || showAggregateControls
    }

/**
 * Single source of truth for export-preview layout and controls.
 *
 * ### Layout contract
 *
 * The preview is a **fixed stage**: it takes all space the app bar, control tiers and action row
 * leave, and nothing scrolls it. That is not only a visual preference — the preview hosts a live
 * `GoogleMap`, and a map inside a `verticalScroll` fights the scroll container for every vertical
 * drag, so panning the map sometimes scrolled the page instead. Taking the scroll container out of
 * the map's ancestry removes the conflict by construction rather than arbitrating it.
 *
 * Controls sit below in two tiers: a rail of category icons, and above it the values for whichever
 * category is selected.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportPreviewDialog(
    title: String,
    initialRatio: Pair<Int, Int>,
    initialMapType: MapType = MapType.NORMAL,
    initialPrivacyTrim: Boolean = true,
    initialMarkerStyle: ExportMarkerStyle = ExportMarkerStyle.StartFinish,
    initialShowLegend: Boolean = false,
    initialShowSequence: Boolean = false,
    showAggregateControls: Boolean = false,
    /** TASK-305: which preview this is, for the export funnel. */
    surface: `in`.shvms.trackme.analytics.ExportSurface =
        `in`.shvms.trackme.analytics.ExportSurface.RIDE_DETAIL,
    canExport: Boolean = true,
    routeHiddenWhenTrimmed: Boolean = false,
    blockCustomExportWhenHidden: Boolean = routeHiddenWhenTrimmed,
    isExporting: Boolean = false,
    errorMessage: String? = null,
    shareLabel: String? = null,
    onDismiss: () -> Unit,
    onShare: (ExportPreviewSettings) -> Unit,
    onSave: ((ExportPreviewSettings) -> Unit)? = null,
    onRetry: ((ExportPreviewSettings) -> Unit)? = null,
    /** SCOPE_1.8.9 §9: the Templates tab. Null keeps this dialog exactly as it was — no tab bar. */
    templates: ExportTemplatesSupport? = null,
    /**
     * TASK-421: the Share Studio tab, first and the default when given. It brings its own preview,
     * controls and save/share. Null (`rx_share_studio` off) leaves the dialog as it was.
     */
    studio: (@Composable (Modifier) -> Unit)? = null,
    videoAction: (@Composable (ExportPreviewSettings) -> Unit)? = null,
    preview: @Composable (Modifier, ExportPreviewSettings) -> Unit
) {
    val strings = LocalAppStrings.current
    var ratio by remember(initialRatio) { mutableStateOf(initialRatio) }
    var mapType by remember(initialMapType) { mutableStateOf(initialMapType) }
    var privacyTrim by remember(initialPrivacyTrim) { mutableStateOf(initialPrivacyTrim) }
    var mapLabels by remember { mutableStateOf(MapLabelStyle.All) }
    var markerStyle by remember(initialMarkerStyle) { mutableStateOf(initialMarkerStyle) }
    var statsOverlay by remember { mutableStateOf(StatsOverlayStyle.BottomBar) }
    var darkTheme by remember { mutableStateOf(true) }
    var showDate by remember { mutableStateOf(true) }
    var showDuration by remember { mutableStateOf(true) }
    var showDistance by remember { mutableStateOf(true) }
    var showLegend by remember(initialShowLegend) { mutableStateOf(initialShowLegend) }
    var showSequence by remember(initialShowSequence) { mutableStateOf(initialShowSequence) }
    var category by remember { mutableStateOf(ExportControlCategory.Ratio) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // §9.1: Templates is the default tab wherever templates exist; Custom is one obvious tap away.
    var mode by remember(templates != null, studio != null) {
        mutableStateOf(
            when {
                studio != null && templates != null -> ExportPreviewMode.Studio
                templates != null -> ExportPreviewMode.Templates
                else -> ExportPreviewMode.Custom
            }
        )
    }
    // The switch can turn off while the dialog is open: fall back to Templates, never to a blank tab.
    if (mode == ExportPreviewMode.Studio && studio == null) mode = ExportPreviewMode.Templates
    val tabs = ExportPreviewMode.entries.filter { it != ExportPreviewMode.Studio || studio != null }
    var templateChoice by remember(templates?.available) {
        mutableStateOf(ExportTemplateChoice(id = templates?.let { TemplateMemory.recall(context, it.available) } ?: ExportTemplateId.TRACE))
    }

    // Choosing the Itinerary *is* the request for place names: it draws nothing else, and with
    // names off it is a rail of dots and distances that asserts no journey at all — seen on the
    // simulator, not reasoned about. §7's rule is that a lookup happens only because the rider
    // asked, and this is them asking, whether they tapped the card now or chose it last time; the
    // chip beside it still turns names back off. Keyed on the id rather than written at the tap
    // site because the remembered choice arrives without a tap.
    LaunchedEffect(templateChoice.id, templates) {
        if (templateChoice.id == ExportTemplateId.ITINERARY && templateChoice.place == PlaceReference.OFF) {
            templateChoice = templateChoice.copy(place = PlaceReference.START_AND_FINISH)
            templates?.onPlaceReferenceEnabled()
        }
    }

    // TASK-305: the top of the export funnel. Fired once per presentation, not per recomposition —
    // a rail tap or a preview redraw is not a new export attempt, and counting it as one would make
    // every downstream ratio look worse than it is.
    LaunchedEffect(Unit) {
        `in`.shvms.trackme.analytics.AnalyticsManager.trackExportPreviewOpened(surface)
    }

    // One helper rather than a call in each lambda below: sixteen separate analytics lines is
    // sixteen chances to record the value alongside the control, and the value is the user's
    // export, which the task's own guardrail says we do not collect.
    fun styleChanged(control: `in`.shvms.trackme.analytics.ExportStyleControl) {
        `in`.shvms.trackme.analytics.AnalyticsManager.trackExportStyleChanged(control)
    }

    val settings = ExportPreviewSettings(
        ratio = ratio,
        mapType = mapType,
        privacyTrim = privacyTrim,
        mapLabels = mapLabels,
        markerStyle = markerStyle,
        statsOverlay = statsOverlay,
        darkTheme = darkTheme,
        showDate = showDate,
        showDuration = showDuration,
        showDistance = showDistance,
        showLegend = showLegend,
        showSequence = showSequence,
        mode = mode,
        template = templateChoice,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                        }
                    }
                )

                if (templates != null) {
                    androidx.compose.material3.PrimaryTabRow(selectedTabIndex = tabs.indexOf(mode).coerceAtLeast(0)) {
                        tabs.forEach { entry ->
                            androidx.compose.material3.Tab(
                                selected = mode == entry,
                                onClick = {
                                    if (mode != entry) {
                                        mode = entry
                                        styleChanged(ExportStyleControl.MODE)
                                    }
                                },
                                text = {
                                    Text(
                                        when (entry) {
                                            ExportPreviewMode.Studio -> strings.shareStudioTab
                                            ExportPreviewMode.Templates -> strings.exportTabTemplates
                                            ExportPreviewMode.Custom -> strings.exportTabCustom
                                        }
                                    )
                                },
                            )
                        }
                    }
                }

                if (studio != null && mode == ExportPreviewMode.Studio) {
                    studio(Modifier.fillMaxWidth().weight(1f))
                } else {
                // The stage. `weight(1f)` hands it everything the chrome does not need, so the
                // preview is sized by the space that actually exists rather than by a constant.
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // `weight(1f)` can resolve to zero height: the chrome above and below is
                    // fixed-height, and on a short screen at a large font scale — with the error
                    // row showing and the video action present — it can consume the column. The
                    // old layout could not hit this because the preview lived inside a scroller.
                    // `boundedPreviewSize` requires positive bounds and throws otherwise, which
                    // during composition is a crash, so the empty case is handled here rather than
                    // by loosening a precondition that is correct.
                    if (maxWidth > 0.dp && maxHeight > 0.dp) {
                        val stageTemplates = templates?.takeIf { mode == ExportPreviewMode.Templates }
                        val previewSize = boundedPreviewSize(
                            maxWidth = maxWidth.value,
                            maxHeight = maxHeight.value,
                            ratio = if (stageTemplates != null) settings.templateCanvas.aspect else settings.ratioFloat
                        )
                        Box(
                            modifier = Modifier
                                .width(previewSize.width.dp)
                                .height(previewSize.height.dp)
                        ) {
                            // The stage swaps between a live map (Custom) and a rendered bitmap
                            // (Templates) here, inside the dialog, so no host special-cases it (§9.2).
                            if (stageTemplates != null) {
                                TemplatePreviewStage(stageTemplates, templateChoice, settings.templateCanvas, privacyTrim, Modifier.fillMaxSize())
                            } else {
                                preview(Modifier.fillMaxSize(), settings)
                            }
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            errorMessage,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        if (onRetry != null) {
                            androidx.compose.material3.TextButton(onClick = { onRetry(settings) }) {
                                Text(strings.retry)
                            }
                        }
                    }
                }

                HorizontalDivider()

                if (templates != null && mode == ExportPreviewMode.Templates) {
                    TemplateStrip(templates, templateChoice.id, privacyTrim, templateChoice, strings) { id ->
                        if (id != templateChoice.id) {
                            templateChoice = templateChoice.copy(id = id)
                            TemplateMemory.remember(context, id)
                            `in`.shvms.trackme.analytics.AnalyticsManager.trackExportTemplateSelected(id)
                        }
                    }
                    TemplateOptionsRow(
                        choice = templateChoice,
                        canvas = settings.templateCanvas,
                        privacyTrim = privacyTrim,
                        supportsPlace = true,
                        strings = strings,
                        onCanvas = { ratio = it.widthPx to it.heightPx; styleChanged(ExportStyleControl.RATIO) },
                        onPrivacyTrim = { privacyTrim = it; styleChanged(ExportStyleControl.PRIVACY_TRIM) },
                        onPlace = { place ->
                            templateChoice = templateChoice.copy(place = place)
                            if (place != PlaceReference.OFF) templates.onPlaceReferenceEnabled()
                            styleChanged(ExportStyleControl.PLACE)
                        },
                        onMapBackground = { templateChoice = templateChoice.copy(mapBackground = it); styleChanged(ExportStyleControl.MAP_BACKGROUND) },
                        onLight = { templateChoice = templateChoice.copy(lightOverride = it); styleChanged(ExportStyleControl.LIGHT) },
                    )
                    if (privacyTrim && routeHiddenWhenTrimmed) {
                        Text(
                            text = strings.routeHiddenTooShortToTrim,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                } else {
                ValuesTier(
                    category = category,
                    settings = settings,
                    showAggregateControls = showAggregateControls,
                    strings = strings,
                    onRatio = { ratio = it; styleChanged(ExportStyleControl.RATIO) },
                    onMapType = { mapType = it; styleChanged(ExportStyleControl.MAP_TYPE) },
                    onPrivacyTrim = { privacyTrim = it; styleChanged(ExportStyleControl.PRIVACY_TRIM) },
                    onMapLabels = { mapLabels = it; styleChanged(ExportStyleControl.MAP_LABELS) },
                    onMarkerStyle = { markerStyle = it; styleChanged(ExportStyleControl.MARKERS) },
                    onStatsOverlay = { statsOverlay = it; styleChanged(ExportStyleControl.STATS_OVERLAY) },
                    onDarkTheme = { darkTheme = it; styleChanged(ExportStyleControl.THEME) },
                    onShowDistance = { showDistance = it; styleChanged(ExportStyleControl.FIGURES) },
                    onShowDuration = { showDuration = it; styleChanged(ExportStyleControl.FIGURES) },
                    onShowDate = { showDate = it; styleChanged(ExportStyleControl.FIGURES) },
                    onShowLegend = { showLegend = it; styleChanged(ExportStyleControl.LEGEND) },
                    onShowSequence = { showSequence = it; styleChanged(ExportStyleControl.LEGEND) },
                )

                CategoryRail(
                    categories = exportCategoriesFor(showAggregateControls),
                    selected = category,
                    strings = strings,
                    onSelect = { category = it }
                )
                }

                // Video export gets its own full-width row above the image actions. Aggregate
                // (multi-ride) previews never show it: replay video is a single-route,
                // single-persona concept with no defined multi-ride semantics, so it is absent
                // rather than visible-and-inert. Callers in aggregate mode simply pass null; the
                // `showAggregateControls` guard keeps that true even if a future caller forgets.
                if (videoAction != null && !showAggregateControls && mode == ExportPreviewMode.Custom) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                    ) {
                        videoAction(settings)
                    }
                }

                val exportActionEnabled = canExport && !isExporting &&
                    !(mode == ExportPreviewMode.Custom && privacyTrim && blockCustomExportWhenHidden)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { onShare(settings) },
                        modifier = Modifier.weight(1f),
                        enabled = exportActionEnabled
                    ) {
                        if (isExporting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Share, contentDescription = strings.share, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(shareLabel ?: strings.share)
                    }
                    if (onSave != null) {
                        Button(
                            onClick = { onSave(settings) },
                            modifier = Modifier.weight(1f),
                            enabled = exportActionEnabled
                        ) {
                            Icon(Icons.Default.Download, contentDescription = strings.save, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.save)
                        }
                    }
                }
                }
            }
        }
    }
}

/**
 * The upper tier: values for the selected category.
 *
 * Every group renders as the same horizontally scrollable row of chips, including the ones that
 * used to be switches. A switch in a scrolling row is a drag target inside a drag surface; a chip
 * is a tap target, which is the interaction this row actually wants.
 */
@Composable
private fun ValuesTier(
    category: ExportControlCategory,
    settings: ExportPreviewSettings,
    showAggregateControls: Boolean,
    strings: AppStrings,
    onRatio: (Pair<Int, Int>) -> Unit,
    onMapType: (MapType) -> Unit,
    onPrivacyTrim: (Boolean) -> Unit,
    onMapLabels: (MapLabelStyle) -> Unit,
    onMarkerStyle: (ExportMarkerStyle) -> Unit,
    onStatsOverlay: (StatsOverlayStyle) -> Unit,
    onDarkTheme: (Boolean) -> Unit,
    onShowDistance: (Boolean) -> Unit,
    onShowDuration: (Boolean) -> Unit,
    onShowDate: (Boolean) -> Unit,
    onShowLegend: (Boolean) -> Unit,
    onShowSequence: (Boolean) -> Unit,
) {
    val motion = LocalTrackMeMotion.current
    val spacing = LocalTrackMeSpacing.current
    AnimatedContent(
        targetState = category,
        transitionSpec = {
            // Effects tokens: this is a crossfade, and an alpha that overshoots past 1 clips.
            androidx.compose.animation.fadeIn(motion.effectsDefault.spec()) togetherWith
                androidx.compose.animation.fadeOut(motion.effectsFast.spec())
        },
        label = "exportValuesTier"
    ) { active ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenMargin, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.betweenCards),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (active) {
                ExportControlCategory.Ratio -> {
                    // The 9:16 entry carries the historical (1080, 1920) pair rather than (9, 16).
                    // Both normalise through `ratioFloat`, and the pair is what callers persist.
                    listOf(
                        "1:1" to Pair(1, 1),
                        // 4:5 is Instagram's feed ratio, and the Templates tab's portrait canvas —
                        // so the global ratio can round-trip between the tabs (§9.2).
                        "4:5" to Pair(4, 5),
                        "4:3" to Pair(4, 3),
                        "16:9" to Pair(16, 9),
                        "9:16" to Pair(AppConfig.HQ_IMAGE_WIDTH, AppConfig.HQ_IMAGE_RATIO_9_16)
                    ).forEach { (label, value) ->
                        ValueChip(
                            label = label,
                            selected = settings.ratioFloat == value.first.toFloat() / value.second.toFloat(),
                            onClick = { onRatio(value) }
                        )
                    }
                }

                ExportControlCategory.MapStyle -> listOf(
                    MapType.NORMAL to strings.mapNormal,
                    MapType.SATELLITE to strings.mapSatellite,
                    MapType.TERRAIN to strings.mapTerrain
                ).forEach { (type, label) ->
                    ValueChip(
                        label = label,
                        selected = settings.mapType == type,
                        onClick = { onMapType(type) }
                    )
                }

                ExportControlCategory.Privacy -> {
                    ValueChip(
                        label = strings.privacyTrim,
                        selected = settings.privacyTrim,
                        onClick = { onPrivacyTrim(!settings.privacyTrim) }
                    )
                    // Disabled rather than absent on satellite and terrain: the Maps SDK only
                    // applies styling to the normal basemap, so these would be silently inert.
                    val styleable = MapLabelStyle.isStyleable(settings.mapType)
                    MapLabelStyle.entries.forEach { style ->
                        ValueChip(
                            label = style.label(strings),
                            selected = settings.mapLabels == style,
                            enabled = styleable,
                            onClick = { onMapLabels(style) }
                        )
                    }
                }

                ExportControlCategory.Markers -> ExportMarkerStyle.entries.forEach { style ->
                    ValueChip(
                        label = style.label(strings),
                        selected = settings.markerStyle == style,
                        onClick = { onMarkerStyle(style) }
                    )
                }

                ExportControlCategory.Stats -> {
                    // Placement first, because "off" is one of the placements — a separate on/off
                    // chip plus a placement chip would have made two controls out of one decision.
                    StatsOverlayStyle.entries.forEach { style ->
                        ValueChip(
                            label = style.label(strings),
                            selected = settings.statsOverlay == style,
                            onClick = { onStatsOverlay(style) }
                        )
                    }
                    val panelShown = settings.statsOverlay.isVisible
                    // TASK-430 / SCOPE_1.9.6 §4: Dark theme also sets the basemap (night rules), so it
                    // stays enabled with no panel. Disabling it stranded riders on one map shade.
                    ValueChip(
                        label = strings.darkTheme,
                        selected = settings.darkTheme,
                        onClick = { onDarkTheme(!settings.darkTheme) }
                    )
                    if (!showAggregateControls) {
                        ValueChip(
                            label = strings.distanceShortLabel,
                            selected = settings.showDistance,
                            enabled = panelShown,
                            onClick = { onShowDistance(!settings.showDistance) }
                        )
                        ValueChip(
                            label = strings.durationShortLabel,
                            selected = settings.showDuration,
                            enabled = panelShown,
                            onClick = { onShowDuration(!settings.showDuration) }
                        )
                        ValueChip(
                            label = strings.dateShortLabel,
                            selected = settings.showDate,
                            enabled = panelShown,
                            onClick = { onShowDate(!settings.showDate) }
                        )
                    }
                }

                ExportControlCategory.Legend -> {
                    ValueChip(
                        label = strings.aggregatePreviewLegend,
                        selected = settings.showLegend,
                        // The legend is part of the panel, so without one there is nothing to switch.
                        enabled = settings.statsOverlay.isVisible,
                        onClick = { onShowLegend(!settings.showLegend) }
                    )
                    ValueChip(
                        label = strings.aggregatePreviewSequence,
                        selected = settings.showSequence,
                        onClick = { onShowSequence(!settings.showSequence) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ValueChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) }
    )
}

/**
 * The lower tier: which group the values row is showing.
 *
 * Scrollable for the same reason the values row is — six labels in a language with long words do
 * not fit a phone width, and a rail that wraps to two lines stops reading as a rail.
 */
@Composable
private fun CategoryRail(
    categories: List<ExportControlCategory>,
    selected: ExportControlCategory,
    strings: AppStrings,
    onSelect: (ExportControlCategory) -> Unit
) {
    val spacing = LocalTrackMeSpacing.current
    val motion = LocalTrackMeMotion.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = spacing.betweenCards, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            categories.forEach { entry ->
                val isSelected = entry == selected
                // Colour change only — effects token, since a tint that overshoots past its
                // endpoint is a visible flash on a control the eye is already resting on.
                val tint by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = motion.effectsDefault.spec(),
                    label = "railTint"
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .semanticsSelectable(isSelected) { onSelect(entry) }
                        // The design system's minimum touch target is stated as having no
                        // exceptions. A short label in one locale would otherwise shrink the
                        // target below it without anything failing.
                        .sizeIn(
                            minWidth = spacing.minTouchTarget,
                            minHeight = spacing.minTouchTarget
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = entry.label(strings),
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

/**
 * Tab semantics rather than a bare click: these select which values are shown, they do not perform
 * an action, and a screen reader that announces them as buttons gives no sense of the current one.
 */
private fun Modifier.semanticsSelectable(selected: Boolean, onClick: () -> Unit): Modifier =
    this.selectable(selected = selected, role = Role.Tab, onClick = onClick)
