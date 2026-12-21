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
            .drawPostcard(content, PostcardLayout.of(content), backdrop, mark) { note -> String.format(conditionNote, note) }
        return bitmap
    }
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

private class CardScope(val canvas: Canvas, val u: Float, val typeface: Typeface) {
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
        drawBrandRow(layout, mark, googleMarkWidth)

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
    private fun drawValue(value: String, left: Float, baseline: Float, size: Float, maxWidth: Float, align: Paint.Align = Paint.Align.LEFT) {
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

    private fun drawBadge(badge: ShareCardBadge, origin: PixelPoint, sizes: PostcardLayout.Sizes) {
        val height = sizes.badgeHeight
        val padding = 20f
        val glyph = height * 0.42f
        val headlinePaint = paint(sizes.badgeText, ShareCardColors.GOLD, weight = 600)
        val sublinePaint = paint(sizes.badgeText, ShareCardColors.MUTED, weight = 500)
        val maxWidth = 1080f - origin.x - PostcardLayout.MARGIN
        val textLeft = origin.x + padding + glyph + 14f
        val headline = ellipsize(badge.headline, headlinePaint, maxWidth - (textLeft - origin.x) - padding)
        val headlineWidth = headlinePaint.measureText(headline) / u
        val room = maxWidth - (textLeft - origin.x) - headlineWidth - 14f - padding
        val subline = badge.subline?.takeIf { room > 80f }?.let { ellipsize(it, sublinePaint, room) }
        val sublineWidth = subline?.let { 14f + sublinePaint.measureText(it) / u } ?: 0f
        val right = textLeft + headlineWidth + sublineWidth + padding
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

    /** "Google | TrackMe": the TrackMe chip sits right of Google's logo, bottom of the map area, 16 px in. */
    private fun drawBrandRow(layout: PostcardLayout, mark: Drawable?, googleMarkWidthPx: Float) {
        val chipHeight = 56f
        val inset = 16f
        val left = inset + (if (googleMarkWidthPx > 0f) googleMarkWidthPx / u + 12f else 0f)
        val bottom = layout.mapArea.bottom - inset
        val top = bottom - chipHeight
        val markSize = 40f
        val domainPaint = paint(24f, ShareCardColors.TEXT, weight = 500)
        val domain = "trackme.shvms.in"
        val markWidth = if (mark != null) markSize + 10f else 0f
        val right = left + 12f + markWidth + domainPaint.measureText(domain) / u + 14f
        val chip = RectF(px(left), px(top), px(right), px(bottom))
        canvas.drawRoundRect(chip, px(chipHeight / 2f), px(chipHeight / 2f), fill(ShareCardColors.NAVY_900_90))
        mark?.let {
            val markTop = top + (chipHeight - markSize) / 2f
            it.setBounds(px(left + 12f).toInt(), px(markTop).toInt(), px(left + 12f + markSize).toInt(), px(markTop + markSize).toInt())
            it.draw(canvas)
        }
        canvas.drawText(domain, px(left + 12f + markWidth), px(top + chipHeight / 2f + 24f * 0.36f), domainPaint)
    }

    /** §11.0: cyan line with a navy casing and round joins; cyan start dot ringed white, white finish dot ringed navy. */
    private fun drawRoute(runs: List<List<PixelPoint>>, joins: List<List<PixelPoint>>, strokeDesign: Float) {
        val stroke = px(strokeDesign)
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke + px(6f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = ShareCardColors.NAVY_900
        }
        val line = Paint(casing).apply {
            strokeWidth = stroke
            color = ShareCardColors.CYAN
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
        canvas.drawCircle(start.x, start.y, radius, fill(ShareCardColors.CYAN))
    }

    private fun pathOf(points: List<PixelPoint>, stroke: Float): Path {
        val kept = decimate(points, max(1f, min(stroke * 0.35f, 4f)))
        return Path().apply {
            moveTo(points[kept[0]].x, points[kept[0]].y)
            for (k in 1 until kept.size) lineTo(points[kept[k]].x, points[kept[k]].y)
        }
    }
}
