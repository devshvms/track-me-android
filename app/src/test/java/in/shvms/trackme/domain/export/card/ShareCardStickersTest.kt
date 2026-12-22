package `in`.shvms.trackme.domain.export.card

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.R
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.PixelPoint
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareCardStickersTest {

    private val typeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(ApplicationProvider.getApplicationContext(), R.font.inter_variable) }
            .getOrNull() ?: Typeface.DEFAULT
    }

    private val loop = List(240) { i ->
        val t = (0.06 + i / 239.0 * 0.88) * 2 * PI
        RouteCoordinate(12.97 + 0.0125 * sin(t) + 0.0045 * sin(3 * t), 77.59 + 0.017 * cos(t) - 0.004 * cos(2 * t))
    }

    private val figures = listOf(
        ShareCardFigure("Distance", "8.4 km"),
        ShareCardFigure("Moving time", "49:46"),
        ShareCardFigure("Pace", "6:04 /km"),
    )
    private val badge = ShareCardBadge("longest_distance", "Longest run · 8.4 km", "prev 7.6 km")

    private fun content(
        size: ShareCardSize = ShareCardSize.SQUARE,
        route: Boolean = true,
        withBadge: Boolean = true,
        place: String? = "Ulsoor Lake",
    ) = ShareCardContent(
        composition = ShareCardComposition.PHOTO_STICKERS,
        size = size,
        title = "Evening run by the lake",
        figures = figures,
        route = if (route) ShareCardRoute(listOf(loop), emptyList(), endsTrimmed = true) else null,
        placeLine = place,
        dateLine = "Sun 20 Dec",
        badge = if (withBadge) badge else null,
        conditionLine = null,
        elevation = null,
        splits = emptyList(),
        link = shareCardLink(null),
    )

    private fun solid(color: Int, w: Int = 400, h: Int = 300) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** A synthetic photo: sky gradient over darker ground. No real photo or ride data. */
    private fun scene(w: Int, h: Int, sky: Int, ground: Int, horizon: Float = 0.6f): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawRect(0f, 0f, w.toFloat(), h * horizon, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h * horizon, sky, Color.WHITE, Shader.TileMode.CLAMP)
        })
        c.drawRect(0f, h * horizon, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, h * horizon, 0f, h.toFloat(), ground, Color.BLACK, Shader.TileMode.CLAMP)
        })
        return b
    }

    private fun render(c: ShareCardContent, photo: Bitmap = solid(Color.DKGRAY), arrangement: StickerArrangement = StickerArrangement(emptyMap()), width: Int = c.size.canvas.widthPx) =
        ShareCardRenderer.renderStickers(c, typeface, photo, arrangement, widthPx = width)

    private fun near(pixel: Int, color: Int, tolerance: Int = 12) =
        abs(Color.red(pixel) - Color.red(color)) <= tolerance &&
            abs(Color.green(pixel) - Color.green(color)) <= tolerance &&
            abs(Color.blue(pixel) - Color.blue(color)) <= tolerance

    private fun count(bitmap: Bitmap, color: Int, box: PixelBox): Int {
        var n = 0
        for (y in box.top.toInt() until box.bottom.toInt()) for (x in box.left.toInt() until box.right.toInt()) {
            if (near(bitmap.getPixel(x, y), color)) n++
        }
        return n
    }

    private fun inside(inner: PixelBox, outer: PixelBox) =
        inner.left >= outer.left - 0.5f && inner.top >= outer.top - 0.5f && inner.right <= outer.right + 0.5f && inner.bottom <= outer.bottom + 0.5f

    @Test
    fun `defaults follow 11_3 and stay inside the margins and safe zones`() {
        for (size in ShareCardSize.entries) {
            val story = size == ShareCardSize.STORY
            val h = if (story) 1920f else 1080f
            val plan = render(content(size))
            val strip = plan.boxes.getValue(StickerKind.STATS)
            val route = plan.boxes.getValue(StickerKind.ROUTE)
            val place = plan.boxes.getValue(StickerKind.PLACE)
            assertEquals("$size strip centred", 540f, (strip.left + strip.right) / 2f, 0.5f)
            val bare = render(content(size, withBadge = false)).boxes.getValue(StickerKind.STATS)
            assertEquals("$size strip height", if (story) 72f else 64f, bare.height, 0.01f)
            assertEquals("$size brand on the floor", if (story) 1670f else 1016f, plan.brand.bottom, 0.5f)
            assertEquals("$size strip just above the brand", plan.brand.top - 16f, strip.bottom, 0.5f)
            assertEquals("$size route 45%", 486f, route.width, 0.5f)
            assertTrue("$size route lower-left", route.left < 540f && route.top >= h / 2f - 200f && route.bottom <= strip.top)
            assertTrue("$size place top-left", place.left == 64f && place.top == if (story) 274f else 64f)
            val band = if (story) PixelBox(0f, 250f, 1080f, 1670f) else PixelBox(0f, 0f, 1080f, 1080f)
            listOf(strip, place, plan.brand).forEach { assertTrue("$size text in band $it", inside(it, band)) }
            assertEquals("$size brand right", 1016f, plan.brand.right, 0.5f)
        }
    }

    @Test
    fun `drags are clamped, text out of the story safe zones, route may run under them`() {
        val c = content(ShareCardSize.STORY)
        val plan = render(c, arrangement = StickerArrangement(mapOf(
            StickerKind.STATS to StickerPlacement(PixelPoint(-500f, 40f)),
            StickerKind.PLACE to StickerPlacement(PixelPoint(2000f, 1900f)),
            StickerKind.ROUTE to StickerPlacement(PixelPoint(540f, 1900f), scale = 9f),
        )))
        val strip = plan.boxes.getValue(StickerKind.STATS)
        val place = plan.boxes.getValue(StickerKind.PLACE)
        val route = plan.boxes.getValue(StickerKind.ROUTE)
        assertEquals(250f, strip.top, 0.5f)
        assertEquals(0f, strip.left.coerceAtMost(64f).let { if (strip.left <= 1f) 0f else it }, 1f)
        assertEquals(1670f, place.bottom, 0.5f)
        assertEquals(1080f, place.right, 0.5f)
        assertEquals("scale capped at 1.5", 729f, route.width, 0.5f)
        assertEquals("route runs to the canvas edge", 1920f, route.bottom, 0.5f)
    }

    @Test
    fun `a badge that does not fit beside the figures stacks above them`() {
        val long = ShareCardBadge("longest_distance", "Longest run of the whole year so far · 8.4 km", "prev 7.6 km")
        for (size in ShareCardSize.entries) {
            val bare = render(content(size, withBadge = false)).boxes.getValue(StickerKind.STATS)
            val stacked = render(content(size).copy(badge = long)).boxes.getValue(StickerKind.STATS)
            val short = render(content(size).copy(badge = ShareCardBadge("first_5k", "First 5K", null))).boxes.getValue(StickerKind.STATS)
            assertTrue("$size long badge stacks", stacked.height > bare.height + 40f)
            assertTrue("$size stacked figures keep their width", stacked.width >= bare.width - 0.5f)
            assertEquals("$size short badge sits inline", bare.height, short.height, 0.01f)
            assertTrue("$size inline strip is wider", short.width > bare.width + 100f)
        }
    }

    @Test
    fun `route off draws no route sticker and no route anywhere`() {
        val plan = render(content(route = false), photo = solid(Color.BLACK))
        assertFalse(StickerKind.ROUTE in plan.boxes)
        assertEquals(0, count(plan.bitmap, ShareCardColors.CYAN, PixelBox(0f, 0f, 1080f, 1080f)))
        assertEquals(0, count(plan.bitmap, StickerColors.CYAN_DEEP, PixelBox(0f, 0f, 1080f, 1080f)))
        assertTrue(count(render(content(route = true), photo = solid(Color.BLACK)).bitmap, ShareCardColors.CYAN, PixelBox(0f, 0f, 1080f, 1080f)) > 2000)
    }

    @Test
    fun `place off draws no stamp`() {
        assertFalse(StickerKind.PLACE in render(content(place = null)).boxes)
    }

    @Test
    fun `treatment follows the photo beneath each sticker, and the override wins`() {
        assertTrue(render(content(), photo = solid(Color.WHITE)).treatments.values.all { it == StickerTreatment.LIGHT })
        assertTrue(render(content(), photo = solid(Color.BLACK)).treatments.values.all { it == StickerTreatment.DARK })
        // Bright sky over dark ground: the top-left stamp goes light, the bottom strip dark.
        val split = render(content(), photo = scene(400, 400, Color.rgb(200, 225, 250), Color.rgb(30, 40, 30), horizon = 0.5f))
        assertEquals(StickerTreatment.LIGHT, split.treatments[StickerKind.PLACE])
        assertEquals(StickerTreatment.DARK, split.treatments[StickerKind.STATS])
        val forced = render(content(), photo = solid(Color.BLACK), arrangement = StickerArrangement(emptyMap(), override = StickerTreatment.LIGHT))
        assertTrue(forced.treatments.values.all { it == StickerTreatment.LIGHT })
        assertTrue(count(forced.bitmap, StickerColors.CYAN_DEEP, forced.boxes.getValue(StickerKind.ROUTE)) > 1000)
    }

    @Test
    fun `story with route off leaves the safe zones as the photo`() {
        val bitmap = render(content(ShareCardSize.STORY, route = false), photo = solid(Color.BLACK)).bitmap
        for (y in (0 until 250) + (1670 until 1920)) for (x in 0 until 1080) {
            assertEquals("($x,$y)", Color.BLACK, bitmap.getPixel(x, y))
        }
    }

    @Test
    fun `gold appears only with a badge`() {
        val whole = PixelBox(0f, 0f, 1080f, 1080f)
        assertTrue(count(render(content(withBadge = true)).bitmap, ShareCardColors.GOLD, whole) > 300)
        assertEquals(0, count(render(content(withBadge = false)).bitmap, ShareCardColors.GOLD, whole))
    }

    @Test
    fun `the photo is centre-cropped, not stretched`() {
        // A wide photo: red left third, green middle, blue right third. Square crop keeps only green.
        val wide = Bitmap.createBitmap(900, 300, Bitmap.Config.ARGB_8888)
        Canvas(wide).apply {
            drawRect(0f, 0f, 300f, 300f, Paint().apply { color = Color.RED })
            drawRect(300f, 0f, 600f, 300f, Paint().apply { color = Color.GREEN })
            drawRect(600f, 0f, 900f, 300f, Paint().apply { color = Color.BLUE })
        }
        val bitmap = render(content(route = false, withBadge = false, place = null), photo = wide).bitmap
        assertEquals(Color.GREEN, bitmap.getPixel(10, 10))
        assertEquals(Color.GREEN, bitmap.getPixel(1070, 10))
    }

    @Test
    fun `preview and export share one layout, and reset gives the defaults`() {
        val c = content(ShareCardSize.STORY)
        assertEquals(render(c).boxes, render(c, width = 540).boxes)
        val defaults = ShareCardRenderer.defaultStickers(c, typeface)
        assertEquals(render(c).boxes, render(c, arrangement = defaults).boxes)
    }

    /** A contact sheet for review; written to build/, never asserted on. */
    @Test
    fun `writes a sticker contact sheet`() {
        val mark = ResourcesCompat.getDrawable(
            ApplicationProvider.getApplicationContext<Application>().resources, R.drawable.ic_trackme_logo_transparent, null,
        )
        val photos = listOf(
            scene(1200, 1600, Color.rgb(120, 170, 230), Color.rgb(60, 90, 50)),
            scene(1600, 1200, Color.rgb(250, 200, 150), Color.rgb(200, 190, 170), horizon = 0.7f),
            scene(1200, 1600, Color.rgb(20, 30, 60), Color.rgb(10, 10, 20), horizon = 0.4f),
        )
        val cells = mutableListOf<Bitmap>()
        for (photo in photos) for (size in ShareCardSize.entries) for ((route, b) in listOf(true to true, false to false)) {
            cells += ShareCardRenderer.renderStickers(content(size, route, b), typeface, photo, widthPx = 360, mark = mark).bitmap
        }
        val de = content(ShareCardSize.STORY).copy(
            figures = listOf(ShareCardFigure("Distanz", "8,4 km"), ShareCardFigure("Bewegungszeit", "49:46"), ShareCardFigure("Tempo", "6:04 /km")),
            badge = ShareCardBadge("longest_distance", "Längster Lauf · 8,4 km", "vorher 7,6 km"),
            placeLine = "Ulsoor-See, Bengaluru",
        )
        cells += ShareCardRenderer.renderStickers(de, typeface, photos[0], widthPx = 360, mark = mark).bitmap
        cells += ShareCardRenderer.renderStickers(de, typeface, photos[0], StickerArrangement(emptyMap(), StickerTreatment.LIGHT), widthPx = 360, mark = mark).bitmap
        val columns = 7
        val cellH = 640
        val rows = (cells.size + columns - 1) / columns
        val sheet = Bitmap.createBitmap(columns * 370, rows * (cellH + 10), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(Color.rgb(60, 64, 72)) }
        cells.forEachIndexed { i, cell ->
            canvas.drawBitmap(cell, (i % columns) * 370f + 5f, (i / columns) * (cellH + 10f) + 5f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        File("build/share-card-renders").mkdirs()
        FileOutputStream(File("build/share-card-renders", "task-421-sticker-sheet-android.png")).use {
            sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
