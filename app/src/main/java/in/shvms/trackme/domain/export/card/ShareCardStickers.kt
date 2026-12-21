package `in`.shvms.trackme.domain.export.card

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.PixelPoint
import `in`.shvms.trackme.domain.export.template.RouteProjection
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The three movable stickers of SCOPE_1.9.6 §11.3. The brand chip is fixed and is not one of them. */
internal enum class StickerKind { ROUTE, STATS, PLACE }

/** §11.3 light / dark treatments, chosen per sticker from the photo beneath unless the rider overrides. */
internal enum class StickerTreatment { LIGHT, DARK }

/**
 * Where a sticker sits, as its centre in 1080-wide design units, and its scale. Only the route sticker
 * scales (0.5–1.5×); the others stay at 1. Studio drags write these; the renderer clamps them.
 */
internal data class StickerPlacement(val center: PixelPoint, val scale: Float = 1f)

internal data class StickerArrangement(
    val placements: Map<StickerKind, StickerPlacement>,
    /** Null: each sticker picks from the photo beneath it. Otherwise all three use this. */
    val override: StickerTreatment? = null,
)

/** The stickers as drawn: where each landed (design units, for hit-testing drags) and its treatment. */
internal class StickerPlan(
    val bitmap: Bitmap,
    val boxes: Map<StickerKind, PixelBox>,
    val treatments: Map<StickerKind, StickerTreatment>,
    val brand: PixelBox,
)

internal object StickerColors {
    /** `navy/800` #181A20 at 90%. */
    const val DARK_PANEL = 0xE6181A20.toInt()
    const val DARK_TEXT = 0xFFFFFFFF.toInt()
    const val DARK_DOT = 0xFF94A3B8.toInt()

    /** White at 92%. */
    const val LIGHT_PANEL = 0xEBFFFFFF.toInt()
    const val LIGHT_TEXT = 0xFF1E293B.toInt()
    const val LIGHT_DOT = 0xFF64748B.toInt()

    /** `cyan/deep`, the light treatment's route. */
    const val CYAN_DEEP = 0xFF0277B6.toInt()
}

internal object StickerLayout {
    const val ROUTE_WIDTH_FRACTION = 0.45f
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 1.5f
    const val STRIP_RADIUS = 28f
    private const val GAP = 24f

    /**
     * Mean luminance (0–1) at or above which the photo counts as light. A light photo gets the light
     * treatment: the deep-cyan route and the dark text carry the contrast, and the sticker sits in the
     * photo's own tone rather than cutting a dark hole in a bright sky.
     */
    const val LIGHT_PHOTO_LUMINANCE = 0.5f

    fun stripHeight(story: Boolean) = if (story) 72f else 64f
    fun stampHeight(story: Boolean) = if (story) 56f else 48f
    fun routeSide(scale: Float) = 1080f * ROUTE_WIDTH_FRACTION * scale.coerceIn(MIN_SCALE, MAX_SCALE)

    /** The floor and ceiling a text sticker may occupy: the story safe zones, or the canvas margin. */
    fun textBand(story: Boolean): Pair<Float, Float> =
        if (story) PostcardLayout.STORY_SAFE to 1920f - PostcardLayout.STORY_SAFE else 0f to 1080f

    /**
     * §11.3 defaults: the stat strip bottom-centre on the margin (story: just above y 1670), the route
     * sticker in the lower-left quarter above it, the place stamp top-left (story: just below y 250).
     * Positions are centres; the stamp's centre comes from its measured width.
     */
    fun defaults(content: ShareCardContent, stampWidth: Float, stripHeight: Float = stripHeight(content.size == ShareCardSize.STORY)): StickerArrangement {
        val story = content.size == ShareCardSize.STORY
        val height = if (story) 1920f else 1080f
        val margin = PostcardLayout.MARGIN
        // The brand chip is fixed on the floor, bottom-right, so the strip's default sits just above it.
        val floor = if (story) height - PostcardLayout.STORY_SAFE else height - margin
        val stripBottom = floor - BRAND_CHIP_HEIGHT - 16f
        val strip = stripBottom - stripHeight / 2f
        val side = routeSide(1f)
        val routeBottom = stripBottom - stripHeight - GAP
        val stampTop = if (story) PostcardLayout.STORY_SAFE + GAP else margin
        return StickerArrangement(
            buildMap {
                put(StickerKind.STATS, StickerPlacement(PixelPoint(540f, strip)))
                if (content.route != null) put(StickerKind.ROUTE, StickerPlacement(PixelPoint(margin + side / 2f, routeBottom - side / 2f)))
                if (content.placeLine != null) {
                    put(StickerKind.PLACE, StickerPlacement(PixelPoint(margin + stampWidth / 2f, stampTop + stampHeight(story) / 2f)))
                }
            },
        )
    }

    /**
     * Keeps a sticker of [width] × [height] on the canvas. Text stickers also stay out of the story
     * safe zones (§11.0); the route may run under them, like the photo.
     */
    fun clampCenter(center: PixelPoint, width: Float, height: Float, story: Boolean, text: Boolean): PixelPoint {
        val canvasHeight = if (story) 1920f else 1080f
        val (top, bottom) = if (text) textBand(story) else 0f to canvasHeight
        val halfW = min(width, 1080f) / 2f
        val halfH = min(height, bottom - top) / 2f
        return PixelPoint(center.x.coerceIn(halfW, 1080f - halfW), center.y.coerceIn(top + halfH, bottom - halfH))
    }

    fun treatmentFor(luminance: Float): StickerTreatment =
        if (luminance >= LIGHT_PHOTO_LUMINANCE) StickerTreatment.LIGHT else StickerTreatment.DARK
}

/** The photo, centre-cropped to fill the canvas (§11.3). Only pixels are drawn: nothing of its metadata. */
internal fun CardScope.drawPhoto(photo: Bitmap, height: Float) {
    val target = 1080f / height
    val source = photo.width.toFloat() / photo.height
    val src = if (source > target) {
        val w = (photo.height * target).roundToInt()
        val x = (photo.width - w) / 2
        Rect(x, 0, x + w, photo.height)
    } else {
        val h = (photo.width / target).roundToInt()
        val y = (photo.height - h) / 2
        Rect(0, y, photo.width, y + h)
    }
    canvas.drawBitmap(photo, src, RectF(0f, 0f, px(1080f), px(height)), Paint(Paint.FILTER_BITMAP_FLAG))
}

/** Mean luminance of the drawn canvas under [box] (design units), sampled on a coarse grid. */
internal fun meanLuminance(bitmap: Bitmap, box: PixelBox, u: Float): Float {
    val left = (box.left * u).toInt().coerceIn(0, bitmap.width - 1)
    val right = (box.right * u).toInt().coerceIn(left + 1, bitmap.width)
    val top = (box.top * u).toInt().coerceIn(0, bitmap.height - 1)
    val bottom = (box.bottom * u).toInt().coerceIn(top + 1, bitmap.height)
    val step = max(1, min(right - left, bottom - top) / 24)
    var sum = 0.0
    var n = 0
    for (y in top until bottom step step) for (x in left until right step step) {
        val c = bitmap[x, y]
        sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
        n++
    }
    return if (n == 0) 0f else (sum / n).toFloat()
}

/**
 * TASK-421 Slice 2c: photo stickers (SCOPE_1.9.6 §11.3). The photo fills the canvas; the route sticker
 * (route on), the stat strip (with the badge on its left end) and the place stamp (place on) sit where
 * [arrangement] says, clamped to the canvas; the brand chip is fixed bottom-right.
 */
internal fun CardScope.drawStickers(
    content: ShareCardContent,
    photo: Bitmap,
    target: Bitmap,
    arrangement: StickerArrangement,
    mark: Drawable?,
): Triple<Map<StickerKind, PixelBox>, Map<StickerKind, StickerTreatment>, PixelBox> {
    val story = content.size == ShareCardSize.STORY
    val height = if (story) 1920f else 1080f
    val sizes = PostcardLayout.of(content.copy(composition = ShareCardComposition.POSTCARD)).sizes
    drawPhoto(photo, height)
    // Geometry is measured once at the 1080 design scale, so a 540 px preview and the export place every
    // sticker identically (text measures a little differently at other scales). Drawing leaves slack for that.
    val measure = CardScope(Canvas(), 1f, typeface)
    val stampWidth = measure.placeStampWidth(content, story)
    val strip = measure.measureStrip(content, story, sizes)
    val defaults = StickerLayout.defaults(content, stampWidth, strip.height)
    fun placement(kind: StickerKind) = arrangement.placements[kind] ?: defaults.placements[kind]

    // Measure every sticker first, so treatments come from the photo alone, not from other stickers.
    val boxes = linkedMapOf<StickerKind, PixelBox>()
    if (content.route != null) placement(StickerKind.ROUTE)?.let { p ->
        val side = StickerLayout.routeSide(p.scale)
        val c = StickerLayout.clampCenter(p.center, side, side, story, text = false)
        boxes[StickerKind.ROUTE] = PixelBox(c.x - side / 2f, c.y - side / 2f, c.x + side / 2f, c.y + side / 2f)
    }
    placement(StickerKind.STATS)?.let { p ->
        val c = StickerLayout.clampCenter(p.center, strip.width, strip.height, story, text = true)
        boxes[StickerKind.STATS] = PixelBox(c.x - strip.width / 2f, c.y - strip.height / 2f, c.x + strip.width / 2f, c.y + strip.height / 2f)
    }
    if (content.placeLine != null) placement(StickerKind.PLACE)?.let { p ->
        val w = stampWidth
        val h = StickerLayout.stampHeight(story)
        val c = StickerLayout.clampCenter(p.center, w, h, story, text = true)
        boxes[StickerKind.PLACE] = PixelBox(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f)
    }
    val treatments = boxes.mapValues { (_, box) ->
        arrangement.override ?: StickerLayout.treatmentFor(meanLuminance(target, box, u))
    }

    boxes[StickerKind.ROUTE]?.let { drawRouteSticker(content, it, treatments.getValue(StickerKind.ROUTE), story) }
    boxes[StickerKind.STATS]?.let { drawStrip(content, it, strip, treatments.getValue(StickerKind.STATS), story, sizes) }
    boxes[StickerKind.PLACE]?.let { drawPlaceStamp(content.placeLine.orEmpty(), it, treatments.getValue(StickerKind.PLACE), story) }
    val floor = if (story) height - PostcardLayout.STORY_SAFE else height - PostcardLayout.MARGIN
    val brand = drawBrandRow(floor, mark, 0f, alignRight = 1080f - PostcardLayout.MARGIN)
    return Triple(boxes, treatments, brand)
}

private fun CardScope.drawRouteSticker(content: ShareCardContent, box: PixelBox, treatment: StickerTreatment, story: Boolean) {
    val route = content.route ?: return
    val scale = box.width / StickerLayout.routeSide(1f)
    val pad = 24f * scale
    val inner = PixelBox(px(box.left + pad), px(box.top + pad), px(box.right - pad), px(box.bottom - pad))
    val projection = RouteProjection.fit(route.runs.flatten() + route.joins.flatten(), inner) ?: return
    val light = treatment == StickerTreatment.LIGHT
    drawRoute(
        route.runs.map(projection::project),
        route.joins.map(projection::project),
        (if (story) 12f else 10f) * scale.coerceIn(0.75f, 1.25f),
        lineColor = if (light) StickerColors.CYAN_DEEP else ShareCardColors.CYAN,
        casingColor = if (light) ShareCardColors.WHITE else ShareCardColors.NAVY_900,
    )
}

/** The strip's measured shape: the badge (if any) on its left end, then up to 3 figures with dots between. */
private class StripShape(
    val width: Float,
    val height: Float,
    val panelWidth: Float,
    val panelHeight: Float,
    val badgeWidth: Float,
    /** The badge and figures don't fit side by side: the badge sits above the strip's left end. */
    val stacked: Boolean,
    val figures: List<ShareCardFigure>,
    val valueSize: Float,
)

private const val STRIP_PAD = 28f
private const val STRIP_DOT_GAP = 36f
private const val BADGE_GAP = 12f

/** Room text may take beyond its measured width when drawn at a non-design scale. */
private const val SLACK = 24f

private fun CardScope.measureStrip(content: ShareCardContent, story: Boolean, sizes: PostcardLayout.Sizes): StripShape {
    val figures = content.figures.take(PostcardLayout.MAX_FIGURES)
    val valueSize = if (story) 36f else 32f
    val figuresWidth = figures.sumOf { figureWidth(it.value, valueSize).toDouble() }.toFloat() +
        STRIP_DOT_GAP * (figures.size - 1).coerceAtLeast(0)
    val panel = STRIP_PAD * 2 + figuresWidth
    val room = 1080f - 2 * PostcardLayout.MARGIN
    val stripHeight = StickerLayout.stripHeight(story)
    val badge = content.badge
        ?: return StripShape(min(room, panel), stripHeight, min(room, panel), stripHeight, 0f, false, figures, valueSize)
    val full = drawBadge(badge, PixelPoint(0f, 0f), sizes, maxWidth = room, draw = false)
    return if (panel + BADGE_GAP + full <= room) {
        StripShape(panel + BADGE_GAP + full, stripHeight, panel, stripHeight, full, false, figures, valueSize)
    } else {
        val panelWidth = min(room, panel)
        StripShape(max(panelWidth, full), sizes.badgeHeight + BADGE_GAP + stripHeight, panelWidth, stripHeight, full, true, figures, valueSize)
    }
}

private fun CardScope.figureWidth(value: String, size: Float): Float {
    val (number, unit) = splitFigureValue(value)
    val n = paint(size, Color.WHITE, weight = 700, tabular = true).measureText(number) / u
    val w = unit?.let { paint(size * 0.6f, Color.WHITE, weight = 500).measureText(" $it") / u } ?: 0f
    return n + w
}

private fun CardScope.drawStrip(
    content: ShareCardContent,
    box: PixelBox,
    shape: StripShape,
    treatment: StickerTreatment,
    story: Boolean,
    sizes: PostcardLayout.Sizes,
) {
    val light = treatment == StickerTreatment.LIGHT
    val text = if (light) StickerColors.LIGHT_TEXT else StickerColors.DARK_TEXT
    var left = box.left
    val stripTop = box.bottom - shape.panelHeight
    content.badge?.takeIf { shape.badgeWidth > 0f }?.let { badge ->
        if (shape.stacked) {
            drawBadge(badge, PixelPoint(left, box.top), sizes, maxWidth = shape.badgeWidth + SLACK)
        } else {
            drawBadge(badge, PixelPoint(left, stripTop + (shape.panelHeight - sizes.badgeHeight) / 2f), sizes, maxWidth = shape.badgeWidth + SLACK)
            left += shape.badgeWidth + BADGE_GAP
        }
    }
    val stripBox = PixelBox(left, stripTop, left + shape.panelWidth, box.bottom)
    val panel = RectF(px(stripBox.left), px(stripBox.top), px(stripBox.right), px(stripBox.bottom))
    val r = px(StickerLayout.STRIP_RADIUS)
    canvas.drawRoundRect(panel, r, r, fill(if (light) StickerColors.LIGHT_PANEL else StickerColors.DARK_PANEL))
    val baseline = stripBox.top + stripBox.height / 2f + shape.valueSize * 0.36f
    val dot = fill(if (light) StickerColors.LIGHT_DOT else StickerColors.DARK_DOT)
    var x = left + STRIP_PAD
    val right = stripBox.right - STRIP_PAD + SLACK
    shape.figures.forEachIndexed { i, figure ->
        if (i > 0) {
            canvas.drawCircle(px(x + STRIP_DOT_GAP / 2f - STRIP_DOT_GAP), px(stripBox.top + stripBox.height / 2f), px(3f), dot)
        }
        val (number, unit) = splitFigureValue(figure.value)
        val numberPaint = paint(shape.valueSize, text, weight = 700, tabular = true)
        val shown = ellipsize(number, numberPaint, (right - x).coerceAtLeast(0f))
        canvas.drawText(shown, px(x), px(baseline), numberPaint)
        x += numberPaint.measureText(shown) / u
        unit?.let {
            val unitPaint = paint(shape.valueSize * 0.6f, text, weight = 500)
            val u2 = ellipsize(" $it", unitPaint, (right - x).coerceAtLeast(0f))
            canvas.drawText(u2, px(x), px(baseline), unitPaint)
            x += unitPaint.measureText(u2) / u
        }
        x += STRIP_DOT_GAP
    }
}

private fun CardScope.placeStampWidth(content: ShareCardContent, story: Boolean): Float {
    val place = content.placeLine ?: return 0f
    val size = if (story) 30f else 26f
    val textWidth = paint(size, Color.WHITE, weight = 500).measureText(place) / u
    return min(textWidth + 2 * 20f, 1080f * 0.6f)
}

private fun CardScope.drawPlaceStamp(place: String, box: PixelBox, treatment: StickerTreatment, story: Boolean) {
    val light = treatment == StickerTreatment.LIGHT
    val size = if (story) 30f else 26f
    val r = px(box.height / 2f)
    canvas.drawRoundRect(rect(box), r, r, fill(if (light) StickerColors.LIGHT_PANEL else StickerColors.DARK_PANEL))
    val textPaint = paint(size, if (light) StickerColors.LIGHT_TEXT else StickerColors.DARK_TEXT, weight = 500)
    canvas.drawText(ellipsize(place, textPaint, box.width - 40f + SLACK), px(box.left + 20f), px(box.top + box.height / 2f + size * 0.36f), textPaint)
}

/** Entry point next to [ShareCardRenderer.renderPostcard] and [ShareCardRenderer.renderReceipt]. */
internal fun ShareCardRenderer.renderStickers(
    content: ShareCardContent,
    typeface: Typeface,
    photo: Bitmap,
    arrangement: StickerArrangement = StickerArrangement(emptyMap()),
    widthPx: Int = content.size.canvas.widthPx,
    mark: Drawable? = null,
): StickerPlan {
    require(content.composition == ShareCardComposition.PHOTO_STICKERS) { "renderStickers got ${content.composition}" }
    val width = widthPx.coerceAtLeast(1)
    val height = (width / content.size.canvas.aspect).toInt().coerceAtLeast(1)
    val bitmap = createBitmap(width, height)
    val (boxes, treatments, brand) = CardScope(Canvas(bitmap), width / ShareCardRenderer.DESIGN_WIDTH, typeface)
        .drawStickers(content, photo, bitmap, arrangement, mark)
    return StickerPlan(bitmap, boxes, treatments, brand)
}

/** The default arrangement for [content], measured with [typeface], for the studio's Reset positions. */
internal fun ShareCardRenderer.defaultStickers(content: ShareCardContent, typeface: Typeface): StickerArrangement {
    val scope = CardScope(Canvas(), 1f, typeface)
    val story = content.size == ShareCardSize.STORY
    val sizes = PostcardLayout.of(content.copy(composition = ShareCardComposition.POSTCARD)).sizes
    return StickerLayout.defaults(content, scope.placeStampWidth(content, story), scope.measureStrip(content, story, sizes).height)
}
