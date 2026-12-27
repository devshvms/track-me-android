package `in`.shvms.trackme.domain.recap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import `in`.shvms.trackme.domain.model.RidePersona
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A map snapshot taken at one camera keyframe, with every route that shows in it already projected
 * into the snapshot's pixels (x0, y0, x1, y1, …) by the map SDK's own projection, so a tilted
 * camera needs no maths here. [image] may decode on each call: the composer keeps the few it needs.
 *
 * Routes and image may also arrive late (both providers may block until the snapshot exists), so
 * the export can start while later snapshots are still being taken. Width and height are known
 * up front: they are the snapshot map's size.
 */
class RecapKeyframe(val width: Int, val height: Int, routes: () -> Map<Int, FloatArray>, val image: () -> Bitmap) {
    constructor(width: Int, height: Int, routes: Map<Int, FloatArray>, image: () -> Bitmap) : this(width, height, { routes }, image)

    val routes: Map<Int, FloatArray> by lazy(routes)

    companion object {
        fun of(bitmap: Bitmap, routes: Map<Int, FloatArray>) = RecapKeyframe(bitmap.width, bitmap.height, routes) { bitmap }

        /** A 1080×1920 snapshot is 8 MB decoded and ~0.4 MB as JPEG; a year has up to ~20 of them. */
        fun compressed(bitmap: Bitmap, routes: Map<Int, FloatArray>, quality: Int = 90): RecapKeyframe {
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            return RecapKeyframe(bitmap.width, bitmap.height, routes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        }
    }
}

/** Identity key for cached map keyframes so period or ride-list changes never reuse stale shots. */
data class RecapKeyframeCacheKey(
    val period: RecapPeriod,
    val rideIds: List<Long>,
)

class RecapKeyframes(
    val wide: RecapKeyframe,
    val perTrip: Map<Int, RecapKeyframe>,
    val overviews: Map<Int, RecapKeyframe>,
    val final: RecapKeyframe,
    val cacheKey: RecapKeyframeCacheKey? = null,
    val isComplete: Boolean = true,
)

/** Country label span along a trip (`startFraction` in `0f..1f` along drawn progress). */
data class RecapCountrySpan(
    val startFraction: Float,
    val countryFlag: String,
    val countryName: String,
)

/** One drawn trip. Text arrives localized and formatted; the composer never resolves strings. */
data class RecapTrip(
    val km: Double,
    val persona: RidePersona,
    val destination: String,
    val hudLine: String,
    val gapSegments: Set<Int> = emptySet(),
    val isRouteCard: Boolean = false,
    val cardShape: FloatArray? = null,
    val cardGapSegments: Set<Int> = emptySet(),
    val countryFlag: String = "",
    val countryName: String = "",
    val countrySpans: List<RecapCountrySpan> = emptyList(),
)

data class RecapComposerOptions(
    val showPlaceNames: Boolean = true,
    val showCountryLabel: Boolean = true,
)

data class RecapText(
    val period: String,
    val hookLines: List<String>,
    val kmUnit: String,
    val outroLines: List<String>,
    val attribution: String,
    val watermark: String = "TrackMe",
    /** Authoritative period total (including capped/omitted trips), or null to sum [trips]. */
    val totalKm: Double? = null,
)

/**
 * Draws frame by frame what the recap prototype draws (SCOPE_1.9.8 §13): cross-zoomed map
 * snapshots, the route drawing behind the persona with a km counter, the destination pill, an
 * overview after every third trip, and the end card. Used both for the in-app preview and for
 * the export, so the file matches what the rider saw.
 */
class RecapFrameComposer(
    private val plan: RecapTimeline.Plan,
    private val trips: List<RecapTrip>,
    private val keyframes: RecapKeyframes,
    private val text: RecapText,
    private val options: RecapComposerOptions = RecapComposerOptions(),
) {
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        color = Color.argb(110, 255, 255, 255)
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val gapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private var lastDashWidth = -1f
    private val gapPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        color = Color.rgb(20, 27, 36)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val path = Path()
    private val matrix = Matrix()
    private val point = FloatArray(2)
    private val cumulative = HashMap<FloatArray, FloatArray>()
    private val decoded = object : LinkedHashMap<RecapKeyframe, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RecapKeyframe, Bitmap>) = size > MAX_DECODED
    }
    private val scrimPaint = Paint()
    private var scrimHeight = -1f
    private val drawnAndCountedKm = plan.trips.sumOf { trips[it.tripIndex].km } +
        plan.countedOnly.sumOf { trips.getOrNull(it)?.km ?: 0.0 }
    private val totalKm = text.totalKm ?: drawnAndCountedKm

    fun draw(canvas: Canvas, t: Double) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        canvas.drawColor(Color.BLACK)
        when {
            t < RecapTimeline.INTRO_SECONDS -> drawIntro(canvas, t, w, h)
            t >= plan.outroStart -> drawOutro(canvas, t, w, h)
            else -> drawBody(canvas, t, w, h)
        }
        drawChrome(canvas, t, w, h)
    }

    private fun drawIntro(canvas: Canvas, t: Double, w: Float, h: Float) {
        val p = (t / RecapTimeline.INTRO_SECONDS).toFloat()
        drawKeyframe(canvas, keyframes.wide, zoom = 1f + 0.5f * p, alpha = 1f, w, h)
        val first = plan.trips.firstOrNull()?.tripIndex
        val firstFrame = first?.let { keyframes.perTrip[it] }
        if (firstFrame != null && p > 0.6f) drawKeyframe(canvas, firstFrame, zoom = 1.15f - 0.15f * p, alpha = (p - 0.6f) / 0.4f, w, h)
        textPaint.textSize = w * 0.042f
        textPaint.typeface = Typeface.DEFAULT_BOLD
        text.hookLines.forEachIndexed { i, line ->
            val shown = p > i * 0.25f
            if (shown) drawBubble(canvas, line, w / 2f, h * (0.42f + i * 0.07f), i == 1)
        }
    }

    private fun drawBody(canvas: Canvas, t: Double, w: Float, h: Float) {
        val overview = plan.overviews.firstOrNull { t >= it.start && t < it.end }
        if (overview != null) {
            val kf = keyframes.overviews[overview.afterTripIndex] ?: keyframes.final
            val prev = keyframes.perTrip[overview.afterTripIndex]
            val p = ((t - overview.start) / (overview.end - overview.start)).toFloat()
            if (prev != null && p < 0.3f) drawKeyframe(canvas, prev, zoom = 1f, alpha = 1f, w, h)
            drawKeyframe(canvas, kf, zoom = 1.04f - 0.04f * p, alpha = min(1f, p / 0.3f), w, h)
            drawRoutes(canvas, kf, upToTrip = overview.afterTripIndex, w, h, zoom = 1.04f - 0.04f * p)
            return
        }
        val shotIndex = plan.trips.indexOfLast { t >= it.flyStart }.coerceAtLeast(0)
        val shot = plan.trips[shotIndex]
        val kf = keyframes.perTrip[shot.tripIndex] ?: keyframes.wide
        when {
            t < shot.drawStart -> {
                val p = ((t - shot.flyStart) / (shot.drawStart - shot.flyStart)).toFloat()
                val from = previousFrame(shotIndex)
                drawKeyframe(canvas, from, zoom = 1f + 0.35f * p, alpha = 1f, w, h)
                drawKeyframe(canvas, kf, zoom = 1.15f - 0.15f * p, alpha = p, w, h)
            }
            t < shot.drawEnd -> {
                val f = ((t - shot.drawStart) / (shot.drawEnd - shot.drawStart)).toFloat()
                drawKeyframe(canvas, kf, zoom = 1f, alpha = 1f, w, h)
                val trip = trips[shot.tripIndex]
                val hasDrawableRoute = !trip.isRouteCard && (kf.routes[shot.tripIndex]?.size ?: 0) >= 4
                if (trip.isRouteCard || !hasDrawableRoute) {
                    drawRouteCard(canvas, trip, f, w, h)
                } else {
                    drawRoute(canvas, kf, shot.tripIndex, f, w, h, 1f, head = true)
                }
            }
            else -> {
                val p = ((t - shot.drawEnd) / (shot.holdEnd - shot.drawEnd)).toFloat()
                val zoom = 1f + 0.05f * p
                drawKeyframe(canvas, kf, zoom, alpha = 1f, w, h)
                val trip = trips[shot.tripIndex]
                val hasDrawableRoute = !trip.isRouteCard && (kf.routes[shot.tripIndex]?.size ?: 0) >= 4
                if (trip.isRouteCard || !hasDrawableRoute) {
                    drawRouteCard(canvas, trip, 1f, w, h)
                } else {
                    drawRoute(canvas, kf, shot.tripIndex, 1f, w, h, zoom, head = false)
                    if (options.showPlaceNames && trip.destination.isNotBlank()) {
                        routeEnd(kf, shot.tripIndex, w, h, zoom)?.let { (x, y) ->
                            textPaint.textSize = w * 0.034f
                            drawBubble(canvas, trip.destination, x, y - w * 0.07f, false)
                        }
                    }
                }
            }
        }
    }

    private fun drawOutro(canvas: Canvas, t: Double, w: Float, h: Float) {
        val p = ((t - plan.outroStart) / RecapTimeline.OUTRO_SECONDS).toFloat()
        drawKeyframe(canvas, keyframes.final, zoom = 1.06f - 0.06f * p, alpha = 1f, w, h)
        drawRoutes(canvas, keyframes.final, upToTrip = Int.MAX_VALUE, w, h, zoom = 1.06f - 0.06f * p)
        val a = min(1f, p / 0.3f)
        fillPaint.color = Color.argb((170 * a).toInt(), 8, 14, 22)
        val card = RectF(w * 0.08f, h * 0.62f, w * 0.92f, h * 0.9f)
        canvas.drawRoundRect(card, w * 0.04f, w * 0.04f, fillPaint)
        textPaint.alpha = (255 * a).toInt()
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = w * 0.09f
        canvas.drawText("%,.0f %s".format(totalKm, text.kmUnit), w / 2f, h * 0.71f, textPaint)
        textPaint.textSize = w * 0.036f
        text.outroLines.forEachIndexed { i, line -> canvas.drawText(line, w / 2f, h * (0.77f + i * 0.04f), textPaint) }
        textPaint.alpha = 255
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawChrome(canvas: Canvas, t: Double, w: Float, h: Float) {
        val m = w * 0.05f
        if (scrimHeight != h) {
            scrimHeight = h
            scrimPaint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Color.argb(150, 0, 0, 0), Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(90, 0, 0, 0)),
                floatArrayOf(0f, 0.16f, 0.93f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.textSize = w * 0.03f
        canvas.drawText(text.period, m, m + w * 0.03f, textPaint)
        textPaint.textSize = w * 0.05f
        canvas.drawText("%,.0f %s".format(kmSoFar(t), text.kmUnit), m, m + w * 0.09f, textPaint)
        currentTrip(t)?.let {
            textPaint.typeface = Typeface.DEFAULT
            textPaint.textSize = w * 0.028f
            canvas.drawText(trips[it].hudLine, m, m + w * 0.13f, textPaint)
        }
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.textSize = w * 0.03f
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(text.watermark, w - m, m + w * 0.03f, textPaint)
        countryLabelAt(t)?.let { label ->
            textPaint.typeface = Typeface.DEFAULT_BOLD
            textPaint.textSize = w * 0.044f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(w * 0.01f, 0f, 2f, Color.argb(180, 0, 0, 0))
            canvas.drawText(label, w / 2f, h * 0.80f, textPaint)
            textPaint.clearShadowLayer()
        }
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = w * 0.022f
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(text.attribution, m, h - m, textPaint)
    }

    internal fun countryLabelAt(t: Double): String? {
        if (!options.showCountryLabel || t < RecapTimeline.INTRO_SECONDS * 0.85 || t >= plan.outroStart) {
            return null
        }
        val shot = plan.trips.lastOrNull { t >= it.flyStart && t < plan.outroStart } ?: return null
        val trip = trips[shot.tripIndex]
        val fraction = when {
            t <= shot.drawStart -> 0f
            t >= shot.drawEnd -> 1f
            else -> ((t - shot.drawStart) / (shot.drawEnd - shot.drawStart)).toFloat().coerceIn(0f, 1f)
        }
        val span = trip.countrySpans.lastOrNull { it.startFraction <= fraction + 1e-4f }
            ?: trip.countrySpans.firstOrNull()
        val flag = span?.countryFlag ?: trip.countryFlag
        val name = span?.countryName ?: trip.countryName
        return listOf(flag, name)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifBlank { null }
    }

    private fun previousFrame(shotIndex: Int): RecapKeyframe {
        if (shotIndex == 0) return keyframes.wide
        val prevTrip = plan.trips[shotIndex - 1].tripIndex
        return plan.overviews.firstOrNull { it.afterTripIndex == prevTrip }?.let { keyframes.overviews[it.afterTripIndex] }
            ?: keyframes.perTrip[prevTrip] ?: keyframes.wide
    }

    private fun currentTrip(t: Double): Int? =
        plan.trips.lastOrNull { t >= it.flyStart && t < plan.outroStart }?.tripIndex

    private fun kmSoFar(t: Double): Double {
        var km = 0.0
        for (shot in plan.trips) {
            val tripKm = trips[shot.tripIndex].km
            km += when {
                t >= shot.drawEnd -> tripKm
                t > shot.drawStart -> tripKm * (t - shot.drawStart) / (shot.drawEnd - shot.drawStart)
                else -> 0.0
            }
        }
        return if (t >= plan.outroStart) totalKm else km
    }

    private fun coverMatrix(kf: RecapKeyframe, zoom: Float, w: Float, h: Float): Matrix {
        val s = max(w / kf.width, h / kf.height) * zoom
        matrix.reset()
        matrix.postTranslate(-kf.width / 2f, -kf.height / 2f)
        matrix.postScale(s, s)
        matrix.postTranslate(w / 2f, h / 2f)
        return matrix
    }

    private fun drawKeyframe(canvas: Canvas, kf: RecapKeyframe, zoom: Float, alpha: Float, w: Float, h: Float) {
        if (alpha <= 0f) return
        bitmapPaint.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        val bitmap = decoded.getOrPut(kf) { kf.image() }
        canvas.drawBitmap(bitmap, coverMatrix(kf, zoom, w, h), bitmapPaint)
    }

    private fun drawRoutes(canvas: Canvas, kf: RecapKeyframe, upToTrip: Int, w: Float, h: Float, zoom: Float) {
        for (shot in plan.trips) {
            if (shot.tripIndex > upToTrip) break
            drawRoute(canvas, kf, shot.tripIndex, 1f, w, h, zoom, head = false)
        }
    }

    private fun drawRoute(canvas: Canvas, kf: RecapKeyframe, trip: Int, fraction: Float, w: Float, h: Float, zoom: Float, head: Boolean) {
        val pts = kf.routes[trip] ?: return
        if (pts.size < 4) return
        val cum = cumulative.getOrPut(pts) { cumulativeLengths(pts) }
        val target = cum.last() * fraction.coerceIn(0f, 1f)
        val m = coverMatrix(kf, zoom, w, h)
        val gaps = trips[trip].gapSegments
        path.rewind()
        gapPath.rewind()
        var headX = 0f
        var headY = 0f
        var prevX = 0f
        var prevY = 0f
        for (i in 0 until pts.size / 2) {
            var x = pts[2 * i]
            var y = pts[2 * i + 1]
            if (i > 0 && cum[i] > target) {
                val seg = cum[i] - cum[i - 1]
                val k = if (seg > 0f) (target - cum[i - 1]) / seg else 0f
                x = pts[2 * i - 2] + (x - pts[2 * i - 2]) * k
                y = pts[2 * i - 1] + (y - pts[2 * i - 1]) * k
            }
            point[0] = x; point[1] = y
            m.mapPoints(point)
            if (i == 0) {
                path.moveTo(point[0], point[1])
            } else if ((i - 1) in gaps) {
                gapPath.moveTo(prevX, prevY)
                gapPath.lineTo(point[0], point[1])
                path.moveTo(point[0], point[1])
            } else {
                path.lineTo(point[0], point[1])
            }
            prevX = point[0]; prevY = point[1]
            headX = point[0]; headY = point[1]
            if (i > 0 && cum[i] > target) break
        }
        glowPaint.strokeWidth = w * 0.018f
        routePaint.strokeWidth = w * 0.009f
        val color = personaColor(trips[trip].persona)
        routePaint.color = color
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, routePaint)
        if (!gapPath.isEmpty) {
            if (lastDashWidth != w) {
                lastDashWidth = w
                gapPaint.pathEffect = DashPathEffect(floatArrayOf(w * 0.016f, w * 0.014f), 0f)
            }
            gapPaint.strokeWidth = w * 0.005f
            gapPaint.color = Color.argb(185, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawPath(gapPath, gapPaint)
        }
        if (head) {
            val radius = w * 0.026f
            fillPaint.color = Color.WHITE
            canvas.drawCircle(headX, headY, radius, fillPaint)
            fillPaint.color = color
            canvas.drawCircle(headX, headY, w * 0.021f, fillPaint)
            drawPersonaGlyph(canvas, trips[trip].persona, headX, headY, w * 0.014f)
            textPaint.textSize = w * 0.03f
            textPaint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText("+%.1f %s".format(trips[trip].km * fraction, text.kmUnit), headX + w * 0.04f, headY - w * 0.03f, textPaint)
        }
    }

    /**
     * Short trips (< 15 km) show a floating route card with the shape drawn with no map under it,
     * or a date-only card when privacy trimming hides the route shape.
     */
    private fun drawRouteCard(canvas: Canvas, trip: RecapTrip, fraction: Float, w: Float, h: Float) {
        val shape = trip.cardShape
        val hasShape = shape != null && shape.size >= 4
        val cardW = w * 0.44f
        val cardH = if (hasShape) w * 0.46f else w * 0.22f
        val left = (w - cardW) / 2f
        val top = if (hasShape) h * 0.34f else h * 0.41f
        val cardRect = RectF(left, top, left + cardW, top + cardH)
        fillPaint.color = Color.argb(228, 16, 20, 27)
        canvas.drawRoundRect(cardRect, w * 0.035f, w * 0.035f, fillPaint)

        val pad = w * 0.03f
        val color = personaColor(trip.persona)
        textPaint.textSize = w * 0.028f
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.textAlign = Paint.Align.LEFT
        val title = if (options.showPlaceNames && trip.destination.isNotBlank()) trip.destination else trip.hudLine
        canvas.drawText(title, left + pad, top + pad + w * 0.026f, textPaint)

        if (hasShape) {
            val shapeArr = shape!!
            val shapeBox = RectF(left + pad, top + w * 0.08f, left + cardW - pad, top + cardH - w * 0.11f)
            val cum = cumulative.getOrPut(shapeArr) { cumulativeLengths(shapeArr) }
            val target = cum.last() * fraction.coerceIn(0f, 1f)
            path.rewind()
            for (i in 0 until shapeArr.size / 2) {
                var nx = shapeArr[2 * i]
                var ny = shapeArr[2 * i + 1]
                if (i > 0 && cum[i] > target) {
                    val seg = cum[i] - cum[i - 1]
                    val k = if (seg > 0f) (target - cum[i - 1]) / seg else 0f
                    nx = shapeArr[2 * i - 2] + (nx - shapeArr[2 * i - 2]) * k
                    ny = shapeArr[2 * i - 1] + (ny - shapeArr[2 * i - 1]) * k
                }
                val px = shapeBox.left + nx * shapeBox.width()
                val py = shapeBox.top + ny * shapeBox.height()
                if (i == 0 || (i - 1) in trip.cardGapSegments) path.moveTo(px, py) else path.lineTo(px, py)
                if (i > 0 && cum[i] > target) break
            }
            glowPaint.strokeWidth = w * 0.015f
            routePaint.strokeWidth = w * 0.008f
            routePaint.color = color
            canvas.drawPath(path, glowPaint)
            canvas.drawPath(path, routePaint)
        }

        textPaint.textSize = w * 0.042f
        textPaint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText("+%.1f %s".format(trip.km * fraction, text.kmUnit), left + pad, top + cardH - pad, textPaint)
    }

    private fun drawPersonaGlyph(canvas: Canvas, persona: RidePersona, cx: Float, cy: Float, r: Float) {
        iconPaint.color = Color.WHITE
        iconPaint.strokeWidth = max(1.8f, r * 0.22f)
        when (persona) {
            RidePersona.WALK, RidePersona.RUN -> {
                canvas.drawCircle(cx, cy - r * 0.55f, r * 0.22f, iconPaint)
                canvas.drawLine(cx, cy - r * 0.3f, cx, cy + r * 0.25f, iconPaint)
                canvas.drawLine(cx, cy + r * 0.25f, cx - r * 0.35f, cy + r * 0.7f, iconPaint)
                canvas.drawLine(cx, cy + r * 0.25f, cx + r * 0.38f, cy + r * 0.68f, iconPaint)
            }
            RidePersona.CYCLING, RidePersona.BIKE_DRIVE -> {
                canvas.drawCircle(cx - r * 0.45f, cy + r * 0.25f, r * 0.28f, iconPaint)
                canvas.drawCircle(cx + r * 0.45f, cy + r * 0.25f, r * 0.28f, iconPaint)
                canvas.drawLine(cx - r * 0.45f, cy + r * 0.25f, cx, cy - r * 0.3f, iconPaint)
                canvas.drawLine(cx, cy - r * 0.3f, cx + r * 0.45f, cy + r * 0.25f, iconPaint)
            }
            RidePersona.CAR_DRIVE, RidePersona.AUTO -> {
                canvas.drawRoundRect(
                    RectF(cx - r * 0.65f, cy - r * 0.22f, cx + r * 0.65f, cy + r * 0.38f),
                    r * 0.18f,
                    r * 0.18f,
                    iconPaint,
                )
                canvas.drawLine(cx - r * 0.42f, cy - r * 0.22f, cx - r * 0.22f, cy - r * 0.58f, iconPaint)
                canvas.drawLine(cx - r * 0.22f, cy - r * 0.58f, cx + r * 0.22f, cy - r * 0.58f, iconPaint)
                canvas.drawLine(cx + r * 0.22f, cy - r * 0.58f, cx + r * 0.42f, cy - r * 0.22f, iconPaint)
            }
        }
    }

    private fun routeEnd(kf: RecapKeyframe, trip: Int, w: Float, h: Float, zoom: Float): Pair<Float, Float>? {
        val pts = kf.routes[trip] ?: return null
        if (pts.size < 2) return null
        point[0] = pts[pts.size - 2]; point[1] = pts[pts.size - 1]
        coverMatrix(kf, zoom, w, h).mapPoints(point)
        return point[0] to point[1]
    }

    private fun drawBubble(canvas: Canvas, label: String, cx: Float, cy: Float, accent: Boolean) {
        val tw = textPaint.measureText(label)
        val pad = textPaint.textSize * 0.6f
        val r = RectF(cx - tw / 2f - pad, cy - textPaint.textSize - pad * 0.5f, cx + tw / 2f + pad, cy + pad * 0.7f)
        fillPaint.color = if (accent) Color.rgb(255, 205, 64) else Color.argb(225, 255, 255, 255)
        canvas.drawRoundRect(r, r.height() / 2f, r.height() / 2f, fillPaint)
        val old = textPaint.color
        textPaint.color = Color.rgb(20, 24, 30)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, cx, cy, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = old
    }

    private fun personaColor(persona: RidePersona): Int = when (persona) {
        RidePersona.WALK -> Color.rgb(102, 214, 132)
        RidePersona.RUN -> Color.rgb(77, 182, 255)
        RidePersona.CYCLING -> Color.rgb(255, 176, 46)
        RidePersona.BIKE_DRIVE -> Color.rgb(164, 120, 255)
        RidePersona.CAR_DRIVE, RidePersona.AUTO -> Color.rgb(255, 92, 138)
    }

    companion object {
        /** Any frame shows at most two keyframes (a cross-zoom), plus one about to come in. */
        internal const val MAX_DECODED = 3

        internal fun cumulativeLengths(pts: FloatArray): FloatArray {
            val n = pts.size / 2
            val out = FloatArray(n)
            for (i in 1 until n) {
                out[i] = out[i - 1] + hypot(pts[2 * i] - pts[2 * i - 2], pts[2 * i + 1] - pts[2 * i - 1])
            }
            return out
        }
    }
}
