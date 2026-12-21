package `in`.shvms.trackme.domain.export.card

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import `in`.shvms.trackme.domain.export.template.MapBackdrop
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.PixelPoint
import `in`.shvms.trackme.domain.export.template.RouteProjection
import `in`.shvms.trackme.domain.export.template.decimate
import `in`.shvms.trackme.domain.achievements.AchievementType
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** `BRAND_SYSTEM.md` tokens for the share cards (SCOPE_1.9.6 §11.0). Gold appears only on the earned badge. */
internal object ShareCardColors {
    const val NAVY_900 = 0xFF12161C.toInt()
    const val NAVY_700 = 0xFF23272F.toInt()
    const val TEXT = 0xFFF8FAFC.toInt()
    const val MUTED = 0xFF94A3B8.toInt()
    const val GOLD = 0xFFE9B44C.toInt()
    const val CYAN = 0xFF29B6F6.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    /** NAVY_900 at 90%, the badge and brand-chip fill. */
    const val NAVY_900_90 = 0xE612161C.toInt()
}

/**
 * Where everything on the route postcard goes, in 1080-wide design units (SCOPE_1.9.6 §11.1).
 * Separate from drawing so the geometry, and which figure goes where, can be tested without pixels.
 */
internal data class PostcardLayout(
    val story: Boolean,
    val mapArea: PixelBox,
    /** Null when the route is off: there's nothing to fit. */
    val routeBox: PixelBox?,
    val footer: PixelBox,
    /** Route off: the first figure, drawn large in the map area and dropped from the footer. */
    val hero: ShareCardFigure?,
    val footerFigures: List<ShareCardFigure>,
    val badgeOrigin: PixelPoint?,
    /** The first footer row's baseline. Text above it may not cross into the story safe zone. */
    val titleBaseline: Float,
    val titleLineHeight: Float,
    val figureLabelBaseline: Float,
    val figureValueBaseline: Float,
    val sizes: Sizes,
) {
    data class Sizes(
        val title: Float,
        val value: Float,
        val label: Float,
        val meta: Float,
        val hero: Float,
        val badgeHeight: Float,
        val badgeText: Float,
        val stroke: Float,
    )

    companion object {
        const val MARGIN = 64f
        const val STORY_SAFE = 250f
        const val MAX_FIGURES = 3

        fun of(content: ShareCardContent): PostcardLayout {
            val story = content.size == ShareCardSize.STORY
            val sizes = if (story) {
                Sizes(title = 52f, value = 88f, label = 30f, meta = 30f, hero = 200f, badgeHeight = 64f, badgeText = 30f, stroke = 12f)
            } else {
                Sizes(title = 44f, value = 72f, label = 26f, meta = 26f, hero = 160f, badgeHeight = 56f, badgeText = 26f, stroke = 10f)
            }
            val mapBottom = if (story) 1240f else 720f
            val footerBottom = if (story) 1920f - STORY_SAFE else 1080f
            val topPadding = if (story) 48f else 40f
            val figures = content.figures.take(MAX_FIGURES)
            val routeOn = content.route != null
            val badge = content.badge != null
            val routeBox = when {
                !routeOn -> null
                story -> PixelBox(MARGIN, STORY_SAFE, 1080f - MARGIN, 1176f)
                else -> PixelBox(MARGIN, if (badge) 140f else MARGIN, 1080f - MARGIN, 656f)
            }
            // Figures sit on the footer's floor; the title and meta line hang from its top.
            val labelBaseline = footerBottom - (if (story) 40f else MARGIN)
            val valueBaseline = labelBaseline - sizes.label - 14f
            return PostcardLayout(
                story = story,
                mapArea = PixelBox(0f, 0f, 1080f, mapBottom),
                routeBox = routeBox,
                footer = PixelBox(0f, mapBottom, 1080f, if (story) 1920f else 1080f),
                hero = figures.firstOrNull()?.takeIf { !routeOn },
                footerFigures = if (routeOn) figures else figures.drop(1),
                badgeOrigin = if (!badge) null else if (story) PixelPoint(MARGIN, STORY_SAFE + 20f) else PixelPoint(48f, 48f),
                titleBaseline = mapBottom + topPadding + sizes.title,
                titleLineHeight = sizes.title * 1.2f,
                figureLabelBaseline = labelBaseline,
                figureValueBaseline = valueBaseline,
                sizes = sizes,
            )
        }
    }
}

/**
 * TASK-421 Slice 2a: draws the route postcard (SCOPE_1.9.6 §11.1) from a [ShareCardContent], the only
 * thing it is given. The preview and the saved file call this with the same content and differ only in
 * [widthPx], so the preview is the export (`EXPORT_SHARE_CONTRACTS.md`).
 *
 * The receipt (§11.2) and photo stickers (§11.3) follow in Slices 2b and 2c.
 */
internal object ShareCardRenderer {
    const val DESIGN_WIDTH = 1080f

    fun renderPostcard(
        content: ShareCardContent,
        typeface: Typeface,
        widthPx: Int = content.size.canvas.widthPx,
        /** The captured basemap, with the route already projected by the map SDK. Only drawn when the route is on. */
        backdrop: MapBackdrop? = null,
        /** The TrackMe mark (`ic_trackme_logo_transparent`), drawn on the brand chip. */
        mark: Drawable? = null,
        /** `AppStrings.shareCardConditionNote`, a `%1\$s` template: the condition reads as the rider's note. */
        conditionNote: String,
    ): Bitmap {
        require(content.composition == ShareCardComposition.POSTCARD) { "renderPostcard got ${content.composition}" }
        val canvasSpec = content.size.canvas
        val width = widthPx.coerceAtLeast(1)
        val height = (width / canvasSpec.aspect).toInt().coerceAtLeast(1)
        val bitmap = createBitmap(width, height)
        CardScope(Canvas(bitmap), width / DESIGN_WIDTH, typeface)
            .drawPostcard(content, PostcardLayout.of(content), backdrop, mark) { note -> String.format(Locale.getDefault(), conditionNote, note) }
        return bitmap
    }

    fun renderReceipt(
        content: ShareCardContent,
        typeface: Typeface,
        widthPx: Int = content.size.canvas.widthPx,
        mark: Drawable? = null,
        /** `AppStrings.shareCardConditionNote`. */
        conditionNote: String,
    ): ReceiptPlan {
        require(content.composition == ShareCardComposition.RECEIPT) { "renderReceipt got ${content.composition}" }
        val canvasSpec = content.size.canvas
        val width = widthPx.coerceAtLeast(1)
        val height = (width / canvasSpec.aspect).toInt().coerceAtLeast(1)
        val bitmap = createBitmap(width, height)
        val sections = CardScope(Canvas(bitmap), width / DESIGN_WIDTH, typeface)
            .drawReceipt(content, mark) { note -> String.format(Locale.getDefault(), conditionNote, note) }
        return ReceiptPlan(bitmap, sections)
    }
}

internal const val BRAND_CHIP_HEIGHT = 56f
private const val MIN_CHART_HEIGHT = 160f

/** The receipt as drawn, with where each section landed in design units, so tests can check the stack. */
internal class ReceiptPlan(val bitmap: Bitmap, val sections: Map<ReceiptSection, PixelBox>)

internal enum class ReceiptSection { HEADER, ROUTE_INSET, BADGE, HERO, FIGURES, CHART, SPLITS_TABLE, BRAND }

/**
 * Which split rows fit the story table: at most [maxRows] entries, thinning to every 2nd, 5th or 10th
 * split for long activities (§11.2.6). Thinned rows are the round ones: km 5, 10, 15…
 */
internal fun receiptTableRows(count: Int, maxRows: Int): List<Int> {
    if (count <= 0 || maxRows <= 0) return emptyList()
    if (count <= maxRows) return (0 until count).toList()
    val step = listOf(2, 5, 10, 20, 50).firstOrNull { ceil(count / it.toDouble()) <= maxRows } ?: ceil(count / maxRows.toDouble()).toInt()
    return (step - 1 until count step step).toList().take(maxRows)
}

/** "6:04 /km" → ("6:04", "/km"); a value with no unit stays whole. */
internal fun splitFigureValue(value: String): Pair<String, String?> {
    val space = value.indexOf(' ')
    return if (space <= 0 || space == value.lastIndex) value to null else value.substring(0, space) to value.substring(space + 1)
}

/** The footer's single meta line: date · place · the rider's condition, marked as their note. */
internal fun postcardMetaLine(content: ShareCardContent, yourNote: (String) -> String): String? =
    listOfNotNull(content.dateLine, content.placeLine, content.conditionLine?.let(yourNote))
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .takeIf { it.isNotEmpty() }

internal class CardScope(val canvas: Canvas, val u: Float, val typeface: Typeface) {
    fun px(value: Float) = value * u

    fun rect(box: PixelBox) = RectF(px(box.left), px(box.top), px(box.right), px(box.bottom))

    fun paint(size: Float, color: Int, weight: Int, align: Paint.Align = Paint.Align.LEFT, tabular: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = px(size)
            this.color = color
            textAlign = align
            if (tabular) fontFeatureSettings = "tnum"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                typeface = this@CardScope.typeface
                fontVariationSettings = "'wght' $weight"
            } else {
                typeface = Typeface.create(this@CardScope.typeface, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
            }
        }

    fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    /** Shortens [value] with an ellipsis until it fits in [maxWidth] design units. */
    fun ellipsize(value: String, paint: Paint, maxWidth: Float): String {
        val limit = px(maxWidth)
        if (paint.measureText(value) <= limit) return value
        val ellipsis = "…"
        var end = value.length
        while (end > 1 && paint.measureText(value, 0, end) + paint.measureText(ellipsis) > limit) end--
        return value.substring(0, end).trimEnd() + ellipsis
    }

    /** Labels never wrap: they shrink to [floor], then ellipsize (§11.0). */
    fun shrinkThenEllipsize(value: String, size: Float, floor: Float, maxWidth: Float, make: (Float) -> Paint): Pair<String, Paint> {
        var s = size
        var paint = make(s)
        while (s > floor && paint.measureText(value) > px(maxWidth)) {
            s -= 1f
            paint = make(s)
        }
        return ellipsize(value, paint, maxWidth) to paint
    }

    /** Up to [maxLines] lines, breaking at spaces; the last line ellipsizes. */
    fun wrap(value: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val limit = px(maxWidth)
        val words = value.trim().split(Regex("\\s+"))
        val lines = mutableListOf<String>()
        var current = ""
        var index = 0
        while (index < words.size && lines.size < maxLines - 1) {
            val candidate = if (current.isEmpty()) words[index] else "$current ${words[index]}"
            if (paint.measureText(candidate) <= limit || current.isEmpty()) {
                current = candidate
                index++
            } else {
                lines += current
                current = ""
            }
        }
        val rest = (listOf(current) + words.drop(index)).filter { it.isNotEmpty() }.joinToString(" ")
        if (rest.isNotEmpty()) lines += ellipsize(rest, paint, maxWidth)
        return lines.map { if (paint.measureText(it) > limit) ellipsize(it, paint, maxWidth) else it }
    }

    fun drawPostcard(content: ShareCardContent, layout: PostcardLayout, backdrop: MapBackdrop?, mark: Drawable?, yourNote: (String) -> String) {
        val sizes = layout.sizes
        canvas.drawColor(ShareCardColors.NAVY_900)

        // Map area. A basemap only ever comes with the route: route off leaves no map cue (§11.0).
        val mapRect = rect(layout.mapArea)
        val route = content.route
        val routeBox = layout.routeBox
        var googleMarkWidth = 0f
        if (route != null && routeBox != null && backdrop != null) {
            canvas.withClip(mapRect) { drawBitmap(backdrop.bitmap, null, mapRect, Paint(Paint.FILTER_BITMAP_FLAG)) }
            val sx = mapRect.width() / backdrop.bitmap.width
            val sy = mapRect.height() / backdrop.bitmap.height
            fun scaled(lines: List<List<PixelPoint>>) = lines.map { line -> line.map { PixelPoint(mapRect.left + it.x * sx, mapRect.top + it.y * sy) } }
            drawRoute(scaled(backdrop.runs), scaled(backdrop.joins), sizes.stroke)
            googleMarkWidth = backdrop.attributionWidthPx * sx
        } else {
            canvas.drawRect(mapRect, fill(ShareCardColors.NAVY_700))
            if (route != null && routeBox != null) {
                val padded = PixelBox(routeBox.left + 48f, routeBox.top + 48f, routeBox.right - 48f, routeBox.bottom - 48f)
                val all = route.runs.flatten() + route.joins.flatten()
                RouteProjection.fit(all, PixelBox(px(padded.left), px(padded.top), px(padded.right), px(padded.bottom)))?.let { projection ->
                    drawRoute(route.runs.map(projection::project), route.joins.map(projection::project), sizes.stroke)
                }
            }
        }

        layout.hero?.let { hero -> drawHero(hero, layout) }
        content.badge?.let { badge -> layout.badgeOrigin?.let { drawBadge(badge, it, sizes) } }
        drawBrandRow(layout.mapArea.bottom - 16f, mark, googleMarkWidth)

        // Footer: title, meta, then figures on its floor.
        val textWidth = 1080f - 2 * PostcardLayout.MARGIN
        val titlePaint = paint(sizes.title, ShareCardColors.TEXT, weight = 600)
        val titleLines = wrap(content.title, titlePaint, textWidth, maxLines = 2)
        var baseline = layout.titleBaseline
        titleLines.forEachIndexed { i, line ->
            if (i > 0) baseline += layout.titleLineHeight
            canvas.drawText(line, px(PostcardLayout.MARGIN), px(baseline), titlePaint)
        }
        postcardMetaLine(content, yourNote)?.let { meta ->
            val metaPaint = paint(sizes.meta, ShareCardColors.MUTED, weight = 400)
            baseline += sizes.meta * 1.6f
            canvas.drawText(ellipsize(meta, metaPaint, textWidth), px(PostcardLayout.MARGIN), px(baseline), metaPaint)
        }
        drawFigureColumns(layout.footerFigures, layout, textWidth)
    }

    private fun drawFigureColumns(figures: List<ShareCardFigure>, layout: PostcardLayout, textWidth: Float) {
        if (figures.isEmpty()) return
        val sizes = layout.sizes
        // Hidden figures leave no gap: the ones present share the width equally (§11.0).
        val column = textWidth / figures.size
        val gutter = 24f
        figures.forEachIndexed { i, figure ->
            val left = PostcardLayout.MARGIN + i * column
            val maxWidth = column - gutter
            drawValue(figure.value, left, layout.figureValueBaseline, sizes.value, maxWidth)
            val (label, labelPaint) = shrinkThenEllipsize(figure.label, sizes.label, 22f, maxWidth) {
                paint(it, ShareCardColors.MUTED, weight = 500)
            }
            canvas.drawText(label, px(left), px(layout.figureLabelBaseline), labelPaint)
        }
    }

    /** A value with its unit at 60% (§11.0), shrunk as one until it fits [maxWidth]. */
    fun drawValue(value: String, left: Float, baseline: Float, size: Float, maxWidth: Float, align: Paint.Align = Paint.Align.LEFT) {
        val (number, unit) = splitFigureValue(value)
        var s = size
        fun spanWidth(numberPaint: Paint, unitPaint: Paint?) =
            numberPaint.measureText(number) + (unitPaint?.let { px(s * 0.12f) + it.measureText(unit) } ?: 0f)
        var numberPaint = paint(s, ShareCardColors.TEXT, weight = 700, tabular = true)
        var unitPaint = unit?.let { paint(s * 0.6f, ShareCardColors.TEXT, weight = 500) }
        while (s > size * 0.5f && spanWidth(numberPaint, unitPaint) > px(maxWidth)) {
            s -= 2f
            numberPaint = paint(s, ShareCardColors.TEXT, weight = 700, tabular = true)
            unitPaint = unit?.let { paint(s * 0.6f, ShareCardColors.TEXT, weight = 500) }
        }
        val span = spanWidth(numberPaint, unitPaint)
        val x = when (align) {
            Paint.Align.CENTER -> px(left) - span / 2f
            else -> px(left)
        }
        canvas.drawText(number, x, px(baseline), numberPaint)
        if (unit != null && unitPaint != null) {
            canvas.drawText(unit, x + numberPaint.measureText(number) + px(s * 0.12f), px(baseline), unitPaint)
        }
    }

    private fun drawHero(hero: ShareCardFigure, layout: PostcardLayout) {
        val sizes = layout.sizes
        val area = layout.mapArea
        // Centred in the map area, clear of the story's top safe zone and the badge.
        val top = if (layout.story) PostcardLayout.STORY_SAFE else 0f
        val centreY = (top + area.bottom) / 2f
        val baseline = centreY + sizes.hero * 0.35f
        drawValue(hero.value, 540f, baseline, sizes.hero, 1080f - 2 * PostcardLayout.MARGIN, Paint.Align.CENTER)
        val (label, labelPaint) = shrinkThenEllipsize(hero.label, sizes.label, 22f, 1080f - 2 * PostcardLayout.MARGIN) {
            paint(it, ShareCardColors.MUTED, weight = 500, align = Paint.Align.CENTER)
        }
        canvas.drawText(label, px(540f), px(baseline + sizes.label * 1.8f), labelPaint)
    }

    /** Draws the badge pill at [origin] and returns its width in design units; [draw] false only measures. */
    fun drawBadge(
        badge: ShareCardBadge,
        origin: PixelPoint,
        sizes: PostcardLayout.Sizes,
        maxWidth: Float = 1080f - origin.x - PostcardLayout.MARGIN,
        draw: Boolean = true,
    ): Float {
        val height = sizes.badgeHeight
        val padding = 20f
        val glyph = height * 0.42f
        val headlinePaint = paint(sizes.badgeText, ShareCardColors.GOLD, weight = 600)
        val sublinePaint = paint(sizes.badgeText, ShareCardColors.MUTED, weight = 500)
        val textLeft = origin.x + padding + glyph + 14f
        val headline = ellipsize(badge.headline, headlinePaint, maxWidth - (textLeft - origin.x) - padding)
        val headlineWidth = headlinePaint.measureText(headline) / u
        val room = maxWidth - (textLeft - origin.x) - headlineWidth - 14f - padding
        val subline = badge.subline?.takeIf { room > 80f }?.let { ellipsize(it, sublinePaint, room) }
        val sublineWidth = subline?.let { 14f + sublinePaint.measureText(it) / u } ?: 0f
        val right = textLeft + headlineWidth + sublineWidth + padding
        if (!draw) return right - origin.x
        val pill = RectF(px(origin.x), px(origin.y), px(right), px(origin.y + height))
        val radius = px(height / 2f)
        canvas.drawRoundRect(pill, radius, radius, fill(ShareCardColors.NAVY_900_90))
        canvas.drawRoundRect(pill, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = px(2f)
            color = ShareCardColors.GOLD
        })
        drawMedal(origin.x + padding + glyph / 2f, origin.y + height / 2f, glyph)
        val baseline = origin.y + height / 2f + sizes.badgeText * 0.36f
        canvas.drawText(headline, px(textLeft), px(baseline), headlinePaint)
        subline?.let { canvas.drawText(it, px(textLeft + headlineWidth + 14f), px(baseline), sublinePaint) }
        return right - origin.x
    }

    /** A vector medal: a disc hanging from a two-tailed ribbon. No emoji (§11.0). */
    private fun drawMedal(cx: Float, cy: Float, size: Float) {
        val gold = fill(ShareCardColors.GOLD)
        val r = size * 0.32f
        val discY = cy + size * 0.16f
        val ribbon = Path().apply {
            moveTo(px(cx - r), px(cy - size / 2f))
            lineTo(px(cx - r * 0.25f), px(discY - r))
            lineTo(px(cx + r * 0.25f), px(discY - r))
            lineTo(px(cx + r), px(cy - size / 2f))
            lineTo(px(cx + r * 0.45f), px(cy - size / 2f))
            lineTo(px(cx), px(discY - r * 1.4f))
            lineTo(px(cx - r * 0.45f), px(cy - size / 2f))
            close()
        }
        canvas.drawPath(ribbon, gold)
        canvas.drawCircle(px(cx), px(discY), px(r), gold)
        canvas.drawCircle(px(cx), px(discY), px(r * 0.5f), fill(ShareCardColors.NAVY_900))
    }

    /**
     * TASK-421 Slice 2b: the training receipt (SCOPE_1.9.6 §11.2). A stack on `navy/900`, sections cut by
     * 2 px dashed `navy/700` rules: header (with a route-only inset when the route is on), badge, hero,
     * up to 3 more figures, the splits or elevation chart, the story's splits table, and the brand row.
     */
    fun drawReceipt(content: ShareCardContent, mark: Drawable?, yourNote: (String) -> String): Map<ReceiptSection, PixelBox> {
        val story = content.size == ShareCardSize.STORY
        val sections = linkedMapOf<ReceiptSection, PixelBox>()
        val margin = PostcardLayout.MARGIN
        val right = 1080f - margin
        val gap = 16f
        val top = if (story) PostcardLayout.STORY_SAFE else margin
        // Content must end above the brand row, which sits on the bottom margin (square) or the safe zone (story).
        val floor = if (story) 1920f - PostcardLayout.STORY_SAFE else 1080f - margin
        val brandTop = floor - BRAND_CHIP_HEIGHT
        val sizes = PostcardLayout.of(content.copy(composition = ShareCardComposition.POSTCARD)).sizes
        val heroSize = if (story) 200f else 160f
        canvas.drawColor(ShareCardColors.NAVY_900)

        // 1. Header, with the route inset top-right when the route is on.
        val insetSize = if (story) 280f else 200f
        val route = content.route
        var headerRight = right
        var headerBottom = top
        if (route != null) {
            val inset = PixelBox(right - insetSize, top, right, top + insetSize)
            canvas.drawRoundRect(rect(inset), px(24f), px(24f), fill(ShareCardColors.NAVY_700))
            val pad = 28f
            val box = PixelBox(px(inset.left + pad), px(inset.top + pad), px(inset.right - pad), px(inset.bottom - pad))
            RouteProjection.fit(route.runs.flatten() + route.joins.flatten(), box)?.let { projection ->
                drawRoute(route.runs.map(projection::project), route.joins.map(projection::project), if (story) 8f else 6f)
            }
            sections[ReceiptSection.ROUTE_INSET] = inset
            headerRight = inset.left - 24f
            headerBottom = inset.bottom
        }
        val textWidth = headerRight - margin
        val titlePaint = paint(sizes.title, ShareCardColors.TEXT, weight = 600)
        var baseline = top + sizes.title
        wrap(content.title, titlePaint, textWidth, maxLines = 2).forEachIndexed { i, line ->
            if (i > 0) baseline += sizes.title * 1.2f
            canvas.drawText(line, px(margin), px(baseline), titlePaint)
        }
        postcardMetaLine(content, yourNote)?.let { meta ->
            val metaPaint = paint(sizes.meta, ShareCardColors.MUTED, weight = 400)
            // The meta line may run under the inset's width only below it.
            val metaWidth = if (baseline + sizes.meta * 1.6f > headerBottom) right - margin else textWidth
            baseline += sizes.meta * 1.6f
            canvas.drawText(ellipsize(meta, metaPaint, metaWidth), px(margin), px(baseline), metaPaint)
        }
        headerBottom = max(headerBottom, baseline + 12f)
        sections[ReceiptSection.HEADER] = PixelBox(margin, top, right, headerBottom)
        var y = headerBottom + gap
        dashedRule(y)
        y += gap

        // 2. Badge.
        content.badge?.let { badge ->
            drawBadge(badge, PixelPoint(margin, y), sizes)
            sections[ReceiptSection.BADGE] = PixelBox(margin, y, right, y + sizes.badgeHeight)
            y += sizes.badgeHeight + gap
        }

        // 3. Hero, then 4. up to 3 more figures.
        val figures = content.figures.take(4)
        figures.firstOrNull()?.let { hero ->
            val heroTop = y
            val heroBaseline = y + heroSize * 0.74f
            drawValue(hero.value, margin, heroBaseline, heroSize, right - margin)
            val (label, labelPaint) = shrinkThenEllipsize(hero.label, sizes.label, 22f, right - margin) {
                paint(it, ShareCardColors.MUTED, weight = 500)
            }
            canvas.drawText(label, px(margin), px(heroBaseline + sizes.label * 1.4f), labelPaint)
            y = heroBaseline + sizes.label * 1.4f + 8f
            sections[ReceiptSection.HERO] = PixelBox(margin, heroTop, right, y)
        }
        val secondary = figures.drop(1)
        if (secondary.isNotEmpty()) {
            y += gap
            dashedRule(y)
            y += gap
            val figuresTop = y
            val column = (right - margin) / secondary.size
            val valueBaseline = y + sizes.value * 0.74f
            secondary.forEachIndexed { i, figure ->
                val left = margin + i * column
                drawValue(figure.value, left, valueBaseline, sizes.value, column - 24f)
                val (label, labelPaint) = shrinkThenEllipsize(figure.label, sizes.label, 22f, column - 24f) {
                    paint(it, ShareCardColors.MUTED, weight = 500)
                }
                canvas.drawText(label, px(left), px(valueBaseline + sizes.label * 1.4f), labelPaint)
            }
            y = valueBaseline + sizes.label * 1.4f + 8f
            sections[ReceiptSection.FIGURES] = PixelBox(margin, figuresTop, right, y)
        }

        // 5. Chart: splits when usable, otherwise the elevation profile.
        // §11.2 asks for 240 / 420 px. A badge plus a two-line title can leave less on the square, so the
        // chart gives up height before it gives up its place, down to a floor where bars still read.
        val room = brandTop - gap - (y + 2 * gap)
        val chartHeight = min(if (story) 420f else 240f, room)
        val hasChart = content.splits.isNotEmpty() || content.elevation != null
        if (hasChart && chartHeight >= MIN_CHART_HEIGHT) {
            y += gap
            dashedRule(y)
            y += gap
            val chart = PixelBox(margin, y, right, y + chartHeight)
            if (content.splits.isNotEmpty()) splitsChart(content, chart, sizes) else content.elevation?.let { elevationChart(it.heights, chart) }
            sections[ReceiptSection.CHART] = chart
            y = chart.bottom
        }

        // 6. Story only: the splits table in whatever room is left above the brand row.
        if (story && content.splitRows.isNotEmpty()) {
            val rowHeight = 44f
            // Four columns: "km 10 · 6:22" and "0.4 km · 2:31" must not ellipsize at 30 px.
            val columns = 4
            val tableTop = y + gap
            val rowsThatFit = ((brandTop - gap - tableTop) / rowHeight).toInt()
            val indices = receiptTableRows(content.splitRows.size, min(10, rowsThatFit * columns))
            if (indices.isNotEmpty()) {
                val columnWidth = (right - margin) / columns
                val rowPaint = paint(sizes.label, ShareCardColors.MUTED, weight = 500, tabular = true)
                val rows = ceil(indices.size / columns.toDouble()).toInt()
                indices.forEachIndexed { n, index ->
                    val row = content.splitRows[index]
                    val x = margin + (n % columns) * columnWidth
                    val rowBaseline = tableTop + (n / columns) * rowHeight + sizes.label
                    canvas.drawText(ellipsize("${row.label} · ${row.value}", rowPaint, columnWidth - 12f), px(x), px(rowBaseline), rowPaint)
                }
                y = tableTop + rows * rowHeight
                sections[ReceiptSection.SPLITS_TABLE] = PixelBox(margin, tableTop, right, y)
            }
        }

        // 7. Brand row, left-aligned on the floor. No basemap, so no Google logo beside it.
        drawBrandRow(floor, mark, 0f, inset = margin)
        sections[ReceiptSection.BRAND] = PixelBox(margin, brandTop, right, floor)
        return sections
    }

    private fun dashedRule(y: Float) {
        canvas.drawLine(px(PostcardLayout.MARGIN), px(y), px(1080f - PostcardLayout.MARGIN), px(y), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = px(2f)
            color = ShareCardColors.NAVY_700
            pathEffect = DashPathEffect(floatArrayOf(px(12f), px(8f)), 0f)
        })
    }

    /** Taller is faster. The fastest full split is gold only when the card's badge is the fastest 1 km. */
    private fun splitsChart(content: ShareCardContent, area: PixelBox, sizes: PostcardLayout.Sizes) {
        val bars = content.splits
        val goldFastest = content.badge?.key == AchievementType.FASTEST_1K.wireName
        val labelRoom = sizes.label + 8f
        val plotTop = area.top + labelRoom
        val slot = area.width / bars.size
        val barGap = min(8f, slot * 0.2f)
        bars.forEachIndexed { i, bar ->
            val left = area.left + i * slot + barGap / 2f
            val barTop = area.bottom - (area.bottom - plotTop) * bar.heightFraction
            val color = if (bar.isFastest && goldFastest && !bar.isPartial) ShareCardColors.GOLD else ShareCardColors.CYAN
            val paint = fill(color).apply { if (bar.isPartial) alpha = 128 }
            val r = px(min(6f, (slot - barGap) / 2f))
            canvas.drawRoundRect(RectF(px(left), px(barTop), px(left + slot - barGap), px(area.bottom)), r, r, paint)
            if (bar.isPartial) {
                content.splitRows.getOrNull(i)?.let { row ->
                    // Usually the last bar, so the label hangs left from the bar's right edge, never off the card.
                    val labelPaint = paint(22f, ShareCardColors.MUTED, weight = 500, align = Paint.Align.RIGHT)
                    canvas.drawText(row.label, px(left + slot - barGap), px(barTop - 8f), labelPaint)
                }
            }
        }
    }

    /** The elevation profile as a cyan area at 40%. */
    private fun elevationChart(heights: List<Float>, area: PixelBox) {
        if (heights.size < 2) return
        val path = Path().apply {
            moveTo(px(area.left), px(area.bottom))
            heights.forEachIndexed { i, h ->
                val x = area.left + area.width * i / (heights.size - 1)
                lineTo(px(x), px(area.bottom - area.height * h.coerceIn(0f, 1f)))
            }
            lineTo(px(area.right), px(area.bottom))
            close()
        }
        canvas.drawPath(path, fill(ShareCardColors.CYAN).apply { alpha = 102 })
    }

    /** "Google | TrackMe": the TrackMe chip sits right of Google's logo, bottom of the map area, 16 px in. */
    /** Draws the brand chip; with [alignRight] set, its right edge sits there instead. Returns its box. */
    fun drawBrandRow(bottom: Float, mark: Drawable?, googleMarkWidthPx: Float, inset: Float = 16f, alignRight: Float? = null): PixelBox {
        val chipHeight = BRAND_CHIP_HEIGHT
        val top = bottom - chipHeight
        val markSize = 40f
        val domainPaint = paint(24f, ShareCardColors.TEXT, weight = 500)
        val domain = "trackme.shvms.in"
        val markWidth = if (mark != null) markSize + 10f else 0f
        val width = 12f + markWidth + domainPaint.measureText(domain) / u + 14f
        val left = alignRight?.let { it - width } ?: (inset + (if (googleMarkWidthPx > 0f) googleMarkWidthPx / u + 12f else 0f))
        val right = left + width
        val chip = RectF(px(left), px(top), px(right), px(bottom))
        canvas.drawRoundRect(chip, px(chipHeight / 2f), px(chipHeight / 2f), fill(ShareCardColors.NAVY_900_90))
        mark?.let {
            val markTop = top + (chipHeight - markSize) / 2f
            it.setBounds(px(left + 12f).toInt(), px(markTop).toInt(), px(left + 12f + markSize).toInt(), px(markTop + markSize).toInt())
            it.draw(canvas)
        }
        canvas.drawText(domain, px(left + 12f + markWidth), px(top + chipHeight / 2f + 24f * 0.36f), domainPaint)
        return PixelBox(left, top, right, bottom)
    }

    /** §11.0: cyan line with a navy casing and round joins; cyan start dot ringed white, white finish dot ringed navy. */
    fun drawRoute(
        runs: List<List<PixelPoint>>,
        joins: List<List<PixelPoint>>,
        strokeDesign: Float,
        lineColor: Int = ShareCardColors.CYAN,
        casingColor: Int = ShareCardColors.NAVY_900,
    ) {
        val stroke = px(strokeDesign)
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke + px(6f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = casingColor
        }
        val line = Paint(casing).apply {
            strokeWidth = stroke
            color = lineColor
        }
        // A gap in the recording is drawn as dots, so it never reads as a road that was travelled.
        val dotted = Paint(line).apply {
            strokeWidth = stroke * 0.6f
            alpha = 150
            pathEffect = DashPathEffect(floatArrayOf(0.1f, stroke * 1.8f), 0f)
        }
        joins.filter { it.size >= 2 }.forEach { canvas.drawPath(pathOf(it, stroke), dotted) }
        val paths = runs.filter { it.size >= 2 }.map { pathOf(it, stroke) }
        paths.forEach { canvas.drawPath(it, casing) }
        paths.forEach { canvas.drawPath(it, line) }
        val start = runs.firstOrNull { it.isNotEmpty() }?.first() ?: return
        val finish = runs.lastOrNull { it.isNotEmpty() }?.last() ?: return
        val radius = px(9f)
        val ring = px(3f)
        canvas.drawCircle(finish.x, finish.y, radius + ring, fill(ShareCardColors.NAVY_900))
        canvas.drawCircle(finish.x, finish.y, radius, fill(ShareCardColors.WHITE))
        canvas.drawCircle(start.x, start.y, radius + ring, fill(ShareCardColors.WHITE))
        canvas.drawCircle(start.x, start.y, radius, fill(lineColor))
    }

    private fun pathOf(points: List<PixelPoint>, stroke: Float): Path {
        val kept = decimate(points, max(1f, min(stroke * 0.35f, 4f)))
        return Path().apply {
            moveTo(points[kept[0]].x, points[kept[0]].y)
            for (k in 1 until kept.size) lineTo(points[kept[k]].x, points[kept[k]].y)
        }
    }
}
