package `in`.shvms.trackme.ui.history

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import `in`.shvms.trackme.R
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.analytics.ExportArtifactKind
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.domain.export.card.PostcardLayout
import `in`.shvms.trackme.domain.export.card.ShareCardChoices
import `in`.shvms.trackme.domain.export.card.ShareCardComposition
import `in`.shvms.trackme.domain.export.card.ShareCardContent
import `in`.shvms.trackme.domain.export.card.ShareCardFacts
import `in`.shvms.trackme.domain.export.card.ShareCardField
import `in`.shvms.trackme.domain.export.card.ShareCardRenderer
import `in`.shvms.trackme.domain.export.card.ShareCardSize
import `in`.shvms.trackme.domain.export.card.StickerArrangement
import `in`.shvms.trackme.domain.export.card.StickerKind
import `in`.shvms.trackme.domain.export.card.StickerPlacement
import `in`.shvms.trackme.domain.export.card.StickerTreatment
import `in`.shvms.trackme.domain.export.card.renderStickers
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.PixelPoint
import `in`.shvms.trackme.domain.export.template.PlaceReference
import `in`.shvms.trackme.domain.export.trimGpsPointsWithOutcome
import `in`.shvms.trackme.ui.achievements.earnedAwardsFor
import `in`.shvms.trackme.ui.components.rememberMessenger
import `in`.shvms.trackme.ui.localization.AppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Everything a card is drawn from. The photo and the sticker arrangement live outside
 * [ShareCardContent], so the preview is matched on the whole request: a changed photo, position or
 * style makes the preview stale until it is redrawn, and Save/Share wait for that.
 * The photo compares by identity: each pick decodes a new bitmap.
 */
internal data class ShareCardRequest(
    val content: ShareCardContent,
    val photo: Bitmap?,
    val arrangement: StickerArrangement,
) {
    companion object {
        /** Only photo stickers draw the photo and the arrangement; other cards ignore both. */
        fun of(content: ShareCardContent, photo: Bitmap?, arrangement: StickerArrangement): ShareCardRequest =
            if (content.composition == ShareCardComposition.PHOTO_STICKERS) {
                ShareCardRequest(content, photo, arrangement)
            } else {
                ShareCardRequest(content, null, StickerArrangement(emptyMap()))
            }
    }
}

/** A rendered card and the request it was drawn from: what is saved is what was previewed. */
internal class ShareCardRender(
    val bitmap: Bitmap,
    val request: ShareCardRequest,
    /** Photo stickers only: where each landed, in design units, for drags. */
    val boxes: Map<StickerKind, PixelBox> = emptyMap(),
) {
    val content: ShareCardContent get() = request.content
}

/**
 * Draws [content] at [widthPx]. The preview and the export call this with the same content and differ
 * only in width (EXPORT_SHARE_CONTRACTS §6). The postcard's basemap is captured for its own route box from
 * a map that holds no route; the renderer draws the trimmed line at the SDK's projected points. A basemap
 * that can't be captured degrades to the plain ground, never to a line over a map it wasn't projected onto.
 */
/**
 * TASK-447: the width the Share Studio preview is drawn at. A postcard is drawn at its export width
 * and scaled down on screen, so the preview is the saved image. Its map snapshot carries Google's
 * logo at a fixed size in screen pixels, and the brand chip is placed after it. Drawn at the smaller
 * preview width, the logo took a bigger share of the card and pushed the chip to the right, over the
 * route's end, while the saved image centred it. Receipts and stickers scale evenly, and stickers
 * redraw on every drag frame, so they stay at the on-screen width.
 */
internal fun shareCardPreviewRenderWidth(content: ShareCardContent, displayWidthPx: Int): Int =
    if (content.composition == ShareCardComposition.POSTCARD) content.size.canvas.widthPx else displayWidthPx

internal suspend fun renderShareCard(
    context: Context,
    request: ShareCardRequest,
    widthPx: Int,
    conditionNote: String,
): ShareCardRender? = withContext(Dispatchers.Default) {
    val content = request.content
    val typeface = TemplateTypeface.get(context)
    val mark = ContextCompat.getDrawable(context, R.drawable.ic_trackme_logo_transparent)
    when (content.composition) {
        ShareCardComposition.POSTCARD -> {
            val layout = PostcardLayout.of(content)
            val route = content.route
            val box = layout.routeBox
            val u = widthPx / ShareCardRenderer.DESIGN_WIDTH
            val backdrop = if (route != null && box != null) {
                runCatching {
                    captureRouteBackdrop(context, route.runs, route.joins, box, widthPx, (layout.mapArea.height * u).toInt())
                }.getOrNull()
            } else {
                null
            }
            ShareCardRender(ShareCardRenderer.renderPostcard(content, typeface, widthPx, backdrop, mark, conditionNote), request)
        }
        ShareCardComposition.RECEIPT ->
            ShareCardRender(ShareCardRenderer.renderReceipt(content, typeface, widthPx, mark, conditionNote).bitmap, request)
        ShareCardComposition.PHOTO_STICKERS -> request.photo?.let {
            val plan = ShareCardRenderer.renderStickers(content, typeface, it, request.arrangement, widthPx, mark)
            ShareCardRender(plan.bitmap, request, plan.boxes)
        }
    }
}

/**
 * A picked photo, upright and at most [maxEdge] px on its long side. Decoded pixels only: the card is
 * re-encoded as PNG, so the photo's EXIF (location included) never reaches the export. Software
 * memory, because the card is drawn on a software canvas.
 */
// The platform ExifInterface is read only on API 24–27, where its InputStream constructor exists
// (minSdk 24); API 28+ never reaches it. Not worth a new dependency for an orientation tag.
@android.annotation.SuppressLint("ExifInterface")
internal fun decodeStickerPhoto(context: Context, uri: Uri, maxEdge: Int = 1920): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // ImageDecoder applies the EXIF orientation itself.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > maxEdge) {
                val scale = maxEdge.toFloat() / long
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null
        val degrees = context.contentResolver.openInputStream(uri)?.use {
            when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (degrees == 0f) decoded
        else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees) }, true)
    }
}.getOrNull()

/** Writes a card as PNG in the export cache, the file the share sheet and gallery receive. */
internal fun writeShareCardPng(context: Context, bitmap: Bitmap, rideId: Long, composition: ShareCardComposition): File {
    val dir = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME).apply { mkdirs() }
    val file = File(dir, "${AppConfig.IMAGE_FILE_PREFIX}${rideId}_${composition.analyticsValue}.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}

/**
 * TASK-421 Slice 2d-2: the Share Studio tab (SCOPE_1.9.6 §2, §4, §11). Shown only while
 * `rx_share_studio` is on; photo stickers additionally need `rx_photo_stickers`.
 *
 * The route toggle is on the first screen. Edit details holds the rest, and keeps to the §11 figure
 * limits. The preview is the export drawn smaller. Save and share render the same content at full size.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShareStudioPanel(
    ride: RideWithPoints,
    strings: AppStrings,
    imperial: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val flagsManager = (context.applicationContext as? TrackMeApp)?.featureFlagsManager
    val flags by flagsManager?.flags?.collectAsState() ?: remember { mutableStateOf(emptyMap()) }
    val stickersEnabled = flags[FeatureFlag.RX_PHOTO_STICKERS] == true
    val achievementsEnabled = flags[FeatureFlag.RX_ACHIEVEMENTS] == true
    val fastestSplitsEnabled = flags[FeatureFlag.RX_FASTEST_SPLITS] == true

    val facts: ShareCardFacts = remember(ride, imperial, strings, achievementsEnabled, fastestSplitsEnabled) {
        val locale = Locale.getDefault()
        val dateFormat = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
        ShareCardFactsBuilder.build(
            ride = ride,
            awards = earnedAwardsFor(ride.ride, ride.points, achievementsEnabled, fastestSplitsEnabled),
            strings = strings,
            imperial = imperial,
            formatDate = { dateFormat.format(Date(it)) },
            locale = locale,
        )
    }
    val routeTooShort = remember(ride) { trimGpsPointsWithOutcome(ride.points, AppConfig.PRIVACY_TRIM_METERS).hiddenTooShortToTrim }
    val routeAvailable = facts.route?.endsTrimmed == true
    val supported = facts.figures.keys

    var choices by remember(facts) { mutableStateOf(ShareCardChoices()) }
    LaunchedEffect(stickersEnabled) {
        if (!stickersEnabled && choices.composition == ShareCardComposition.PHOTO_STICKERS) {
            choices = choices.withComposition(ShareCardComposition.POSTCARD, supported)
        }
    }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var arrangement by remember { mutableStateOf(StickerArrangement(emptyMap())) }
    var preview by remember { mutableStateOf<ShareCardRender?>(null) }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Pair<File, ShareCardContent>?>(null) }

    val content = ShareCardContent.of(facts, choices)

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val decoded = withContext(Dispatchers.IO) { decodeStickerPhoto(context, uri) }
            if (decoded == null) failed = true else {
                photo = decoded
                arrangement = StickerArrangement(emptyMap())
            }
        }
    }
    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val pending = pendingSave
        pendingSave = null
        if (uri == null || pending == null) {
            busy = false
        } else {
            scope.launch {
                val saved = withContext(Dispatchers.IO) { saveImageToDocument(context, pending.first, uri) }
                AnalyticsManager.trackExportSavedToGallery(ExportArtifactKind.IMAGE, saved, pending.second.telemetryProperties)
                busy = false
                if (saved) messenger.show(strings.imageSaved) else failed = true
            }
        }
    }

    /** Renders [request] (the one on screen) at full size, then hands the file to the share sheet or the gallery. */
    fun export(request: ShareCardRequest, share: Boolean) {
        val exported = request.content
        if (busy) return
        busy = true
        failed = false
        val startedAt = SystemClock.elapsedRealtime()
        scope.launch {
            val file = runCatching {
                val render = renderShareCard(context, request, exported.size.canvas.widthPx, strings.shareCardConditionNote)
                    ?: error("share card render returned nothing")
                withContext(Dispatchers.IO) { writeShareCardPng(context, render.bitmap, ride.ride.id, exported.composition) }
            }.getOrNull()
            AnalyticsManager.trackExportRendered(
                kind = ExportArtifactKind.IMAGE,
                success = file != null,
                durationMillis = SystemClock.elapsedRealtime() - startedAt,
                failureReason = if (file == null) "share_card_render" else null,
                template = exported.composition.analyticsValue,
            )
            if (file == null) {
                busy = false
                failed = true
                return@launch
            }
            when {
                share -> {
                    busy = false
                    runCatching {
                        shareExportedArtifact(context, file, ExportArtifactKind.IMAGE, strings.shareImage, exported.link, exported.telemetryProperties)
                    }.onSuccess { onDone() }.onFailure { failed = true }
                }
                shouldUseGalleryDocumentPicker() -> {
                    pendingSave = file to exported
                    if (!tryLaunchGalleryDocument { saveDocument.launch(galleryImageDisplayName(ride.ride.id.toString())) }) {
                        pendingSave = null
                        busy = false
                        failed = true
                    }
                }
                else -> {
                    val saved = withContext(Dispatchers.IO) { saveImageToGallery(context, file, ride.ride.id.toString()) }
                    AnalyticsManager.trackExportSavedToGallery(ExportArtifactKind.IMAGE, saved, exported.telemetryProperties)
                    busy = false
                    if (saved) messenger.show(strings.imageSaved) else failed = true
                }
            }
        }
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val compositions = buildList {
                add(ShareCardComposition.POSTCARD to strings.shareCardPostcard)
                add(ShareCardComposition.RECEIPT to strings.shareCardReceipt)
                if (stickersEnabled) add(ShareCardComposition.PHOTO_STICKERS to strings.shareCardStickers)
            }
            compositions.forEach { (composition, label) ->
                FilterChip(
                    selected = choices.composition == composition,
                    onClick = { choices = choices.withComposition(composition, supported) },
                    label = { Text(label) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ShareCardSize.SQUARE to "1:1", ShareCardSize.STORY to "9:16").forEach { (size, label) ->
                FilterChip(selected = choices.size == size, onClick = { choices = choices.copy(size = size) }, label = { Text(label) })
            }
        }
        // The route toggle is on the first screen (§4). A route too short to trim is never shown: the
        // toggle reads off and says why (TASK-431).
        SwitchRow(strings.shareCardShowRoute, checked = routeAvailable && choices.showRoute, enabled = routeAvailable) {
            choices = choices.copy(showRoute = it)
        }
        if (routeTooShort) {
            Text(strings.routeHiddenTooShortToTrim, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (choices.composition == ShareCardComposition.PHOTO_STICKERS) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(strings.shareCardChoosePhoto)
                }
                if (photo != null) {
                    TextButton(onClick = { arrangement = arrangement.copy(placements = emptyMap()) }) { Text(strings.shareCardResetPositions) }
                }
            }
            if (photo != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to strings.templateLightAuto, StickerTreatment.LIGHT to strings.themeLight, StickerTreatment.DARK to strings.themeDark)
                        .forEach { (treatment, label) ->
                            FilterChip(
                                selected = arrangement.override == treatment,
                                onClick = { arrangement = arrangement.copy(override = treatment) },
                                label = { Text(label) },
                            )
                        }
                }
            }
        }

        ShareCardStage(
            content = content,
            preview = preview,
            photo = photo,
            arrangement = arrangement,
            conditionNote = strings.shareCardConditionNote,
            onRendered = { preview = it },
            onMove = { kind, center ->
                val current = arrangement.placements[kind] ?: StickerPlacement(center)
                arrangement = arrangement.copy(placements = arrangement.placements + (kind to current.copy(center = center)))
            },
        )

        TextButton(onClick = { editing = !editing }) { Text(strings.shareCardEditDetails) }
        if (editing) {
            SwitchRow(strings.shareCardShowDate, checked = choices.showDate) { choices = choices.copy(showDate = it) }
            if (facts.placeStart != null || facts.placeFinish != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        PlaceReference.OFF to strings.templatePlaceOff,
                        PlaceReference.START_AND_FINISH to strings.templatePlaceBoth,
                        PlaceReference.FINISH_ONLY to strings.templatePlaceFinish,
                    ).forEach { (place, label) ->
                        FilterChip(selected = choices.place == place, onClick = { choices = choices.copy(place = place) }, label = { Text(label) })
                    }
                }
            }
            if (facts.badges.isNotEmpty()) {
                SwitchRow(strings.shareCardShowBadge, checked = choices.showBadge) { choices = choices.copy(showBadge = it) }
                if (choices.showBadge && facts.badges.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        facts.badges.forEachIndexed { index, badge ->
                            val selected = choices.badgeKey == badge.key || (choices.badgeKey == null && index == 0)
                            FilterChip(selected = selected, onClick = { choices = choices.copy(badgeKey = badge.key) }, label = { Text(badge.headline) })
                        }
                    }
                }
            }
            ShareCardField.entries.forEach { field ->
                facts.figures[field]?.let { figure ->
                    SwitchRow(
                        label = figure.label,
                        checked = field in choices.fields,
                        enabled = choices.canAdd(field, supported),
                    ) { on -> choices = choices.withField(field, on, supported) }
                }
            }
        }

        if (failed) {
            Text(strings.shareCardRenderFailed, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()
        val request = ShareCardRequest.of(content, photo, arrangement)
        val shown = preview?.request
        val ready = shown != null && shown == request && !busy
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { shown?.let { export(it, share = false) } }, enabled = ready, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(strings.save)
            }
            Button(onClick = { shown?.let { export(it, share = true) } }, enabled = ready, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(strings.share)
            }
        }
    }
}

/**
 * The preview: the card at the stage's own width. The previous frame stays up while the next renders.
 * On photo stickers, a drag on a sticker moves it live; the renderer clamps where it may go.
 */
@Composable
private fun ShareCardStage(
    content: ShareCardContent,
    preview: ShareCardRender?,
    photo: Bitmap?,
    arrangement: StickerArrangement,
    conditionNote: String,
    onRendered: (ShareCardRender?) -> Unit,
    onMove: (StickerKind, PixelPoint) -> Unit,
) {
    val context = LocalContext.current
    // Read through state so a new frame mid-drag neither restarts the gesture nor moves from a stale layout.
    val boxes = rememberUpdatedState(preview?.boxes.orEmpty())
    val move = rememberUpdatedState(onMove)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .aspectRatio(content.size.canvas.aspect, matchHeightConstraintsFirst = true),
        contentAlignment = Alignment.Center,
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        LaunchedEffect(content, photo, arrangement, widthPx) {
            if (widthPx <= 0) return@LaunchedEffect
            if (content.composition == ShareCardComposition.PHOTO_STICKERS && photo == null) {
                onRendered(null)
                return@LaunchedEffect
            }
            onRendered(
                renderShareCard(
                    context,
                    ShareCardRequest.of(content, photo, arrangement),
                    shareCardPreviewRenderWidth(content, widthPx),
                    conditionNote,
                ),
            )
        }
        val current = preview
        when {
            current != null && current.content.composition == content.composition && current.content.size == content.size -> {
                val scale = widthPx / ShareCardRenderer.DESIGN_WIDTH
                Image(
                    bitmap = current.bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = content.title }
                        .pointerInput(scale) {
                            if (scale <= 0f) return@pointerInput
                            var dragging: StickerKind? = null
                            var center = PixelPoint(0f, 0f)
                            detectDragGestures(
                                onDragStart = { at ->
                                    val design = PixelPoint(at.x / scale, at.y / scale)
                                    dragging = boxes.value.entries.lastOrNull { (_, box) ->
                                        design.x in box.left..box.right && design.y in box.top..box.bottom
                                    }?.key
                                    dragging?.let { kind ->
                                        val box = boxes.value.getValue(kind)
                                        center = PixelPoint((box.left + box.right) / 2f, (box.top + box.bottom) / 2f)
                                    }
                                },
                                onDragEnd = { dragging = null },
                                onDragCancel = { dragging = null },
                            ) { change, amount ->
                                val kind = dragging ?: return@detectDragGestures
                                change.consume()
                                center = PixelPoint(center.x + amount.x / scale, center.y + amount.y / scale)
                                move.value(kind, center)
                            }
                        },
                )
            }
            content.composition == ShareCardComposition.PHOTO_STICKERS && photo == null -> Unit
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
