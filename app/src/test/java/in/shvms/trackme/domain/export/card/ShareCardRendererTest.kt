package `in`.shvms.trackme.domain.export.card

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.R
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class ShareCardRendererTest {

    private val typeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(ApplicationProvider.getApplicationContext(), R.font.inter_variable) }
            .getOrNull() ?: Typeface.DEFAULT
    }

    private val loop = List(240) { i ->
        val t = (0.06 + i / 239.0 * 0.88) * 2 * PI
        RouteCoordinate(12.97 + 0.0125 * sin(t) + 0.0045 * sin(3 * t), 77.59 + 0.017 * cos(t) - 0.004 * cos(2 * t))
    }

    private val runFigures = listOf(
        ShareCardFigure("Distance", "8.2 km"),
        ShareCardFigure("Moving time", "49:46"),
        ShareCardFigure("Pace", "6:04 /km"),
    )
    private val bikeFigures = listOf(
        ShareCardFigure("Distance", "42.7 km"),
        ShareCardFigure("Moving time", "1:45:12"),
        ShareCardFigure("Speed", "24.3 km/h"),
    )
    private val badge = ShareCardBadge("longest_walk", "Longest walk", "8.2 km · prev 7.6 km")

    private fun content(
        size: ShareCardSize = ShareCardSize.SQUARE,
        route: Boolean = true,
        withBadge: Boolean = true,
        figures: List<ShareCardFigure> = runFigures,
        title: String = "Evening run by the lake",
        condition: String? = "Rainy",
    ) = ShareCardContent(
        composition = ShareCardComposition.POSTCARD,
        size = size,
        title = title,
        figures = figures,
        route = if (route) ShareCardRoute(runs = listOf(loop), joins = emptyList(), endsTrimmed = true) else null,
        placeLine = null,
        dateLine = "Sun 20 Dec",
        badge = if (withBadge) badge else null,
        conditionLine = condition,
        elevation = null,
        splits = emptyList(),
        link = shareCardLink(null),
    )

    private fun render(c: ShareCardContent): Bitmap =
        ShareCardRenderer.renderPostcard(c, typeface, conditionNote = "%1\$s (your note)")

    private fun near(pixel: Int, color: Int, tolerance: Int = 24) =
        abs(Color.red(pixel) - Color.red(color)) <= tolerance &&
            abs(Color.green(pixel) - Color.green(color)) <= tolerance &&
            abs(Color.blue(pixel) - Color.blue(color)) <= tolerance

    private fun count(bitmap: Bitmap, color: Int, tolerance: Int = 24): Int {
        var n = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (near(bitmap.getPixel(x, y), color, tolerance)) n++
        return n
    }

    private fun rowsAll(bitmap: Bitmap, rows: IntRange, color: Int): Boolean =
        rows.all { y -> (0 until bitmap.width).all { x -> bitmap.getPixel(x, y) == color } }

    @Test
    fun `route off puts the first figure in the map area and drops it from the footer`() {
        val layout = PostcardLayout.of(content(route = false))
        assertEquals(runFigures[0], layout.hero)
        assertEquals(runFigures.drop(1), layout.footerFigures)
        assertNull(layout.routeBox)
    }

    @Test
    fun `route on keeps every figure in the footer and fits the route box from section 11_1`() {
        val square = PostcardLayout.of(content())
        assertNull(square.hero)
        assertEquals(runFigures, square.footerFigures)
        assertEquals(140f, square.routeBox!!.top) // a badge moves the box down
        assertEquals(64f, PostcardLayout.of(content(withBadge = false)).routeBox!!.top)
        val story = PostcardLayout.of(content(size = ShareCardSize.STORY))
        assertEquals(250f, story.routeBox!!.top)
        assertEquals(1176f, story.routeBox!!.bottom)
        assertEquals(1240f, story.footer.top)
    }

    @Test
    fun `at most three figures reach the postcard`() {
        val four = runFigures + ShareCardFigure("Elevation gain", "84 m")
        assertEquals(3, PostcardLayout.of(content(figures = four)).footerFigures.size)
    }

    @Test
    fun `story keeps the top and bottom 250 px free of text, badge and brand`() {
        for (route in listOf(true, false)) {
            val bitmap = render(content(size = ShareCardSize.STORY, route = route))
            assertEquals(1920, bitmap.height)
            // Map area with no basemap is navy/700; a route may run under the top zone, but its box starts at 250.
            assertTrue("route=$route top", rowsAll(bitmap, 0 until 250, ShareCardColors.NAVY_700))
            assertTrue("route=$route bottom", rowsAll(bitmap, 1670 until 1920, ShareCardColors.NAVY_900))
        }
    }

    @Test
    fun `route off leaves no route on the card`() {
        assertEquals(0, count(render(content(route = false)), ShareCardColors.CYAN, tolerance = 12))
        assertTrue(count(render(content(route = true)), ShareCardColors.CYAN, tolerance = 12) > 2_000)
    }

    @Test
    fun `gold appears only with a badge`() {
        assertEquals(0, count(render(content(withBadge = false)), ShareCardColors.GOLD, tolerance = 12))
        assertTrue(count(render(content(withBadge = true)), ShareCardColors.GOLD, tolerance = 12) > 200)
    }

    @Test
    fun `preview and export are one picture at two resolutions`() {
        val c = content()
        val export = render(c)
        val preview = ShareCardRenderer.renderPostcard(c, typeface, widthPx = 540, conditionNote = "%1\$s (your note)")
        assertEquals(1080, export.width)
        assertEquals(540, preview.width)
        assertEquals(540, preview.height)
    }

    @Test
    fun `figure values split into number and unit`() {
        assertEquals("6:04" to "/km", splitFigureValue("6:04 /km"))
        assertEquals("24.3" to "km/h", splitFigureValue("24.3 km/h"))
        assertEquals("49:46" to null, splitFigureValue("49:46"))
    }

    @Test
    fun `meta line marks the condition as the rider's note and skips what is hidden`() {
        val note = { s: String -> String.format("%1\$s (your note)", s) }
        assertEquals("Sun 20 Dec · Rainy (your note)", postcardMetaLine(content(), note))
        assertEquals("Sun 20 Dec", postcardMetaLine(content(condition = null), note))
        assertNull(postcardMetaLine(content(condition = null).copy(dateLine = null), note))
    }

    @Test
    fun `condition note is translated in all 7 languages`() {
        val en = getAppStrings("en").shareCardConditionNote
        for (lang in listOf("en", "es", "fr", "de", "hi", "ja", "zh")) {
            val s = getAppStrings(lang).shareCardConditionNote
            assertTrue(lang, s.contains("%1\$s"))
            if (lang != "en") assertTrue("$lang not translated", s != en)
        }
    }

    /** A contact sheet for review; written to build/, never asserted on. */
    @Test
    fun `writes a postcard contact sheet`() {
        val mark = ResourcesCompat.getDrawable(
            ApplicationProvider.getApplicationContext<Application>().resources, R.drawable.ic_trackme_logo_transparent, null,
        )
        val de = getAppStrings("de")
        val cells = mutableListOf<Bitmap>()
        for (figures in listOf(runFigures, bikeFigures)) for (size in ShareCardSize.entries) for (route in listOf(true, false)) for (b in listOf(true, false)) {
            cells += ShareCardRenderer.renderPostcard(content(size, route, b, figures), typeface, widthPx = 360, mark = mark, conditionNote = "%1\$s (your note)")
        }
        val deFigures = listOf(
            ShareCardFigure("Distanz", "8,2 km"),
            ShareCardFigure("Bewegungszeit", "49:46"),
            ShareCardFigure("Durchschnittstempo", "6:04 /km"),
        )
        for (size in ShareCardSize.entries) for (route in listOf(true, false)) {
            cells += ShareCardRenderer.renderPostcard(
                content(size, route, true, deFigures, title = "Abendlauf am See mit einem sehr langen Titel, der umbricht"),
                typeface, widthPx = 360, mark = mark, conditionNote = de.shareCardConditionNote,
            )
        }
        val columns = 8
        val cellH = 640
        val rows = (cells.size + columns - 1) / columns
        val sheet = Bitmap.createBitmap(columns * 370, rows * (cellH + 10), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(Color.rgb(60, 64, 72)) }
        cells.forEachIndexed { i, cell ->
            canvas.drawBitmap(cell, (i % columns) * 370f + 5f, (i / columns) * (cellH + 10f) + 5f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        File("build/share-card-renders").mkdirs()
        FileOutputStream(File("build/share-card-renders", "task-421-postcard-sheet-android.png")).use {
            sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
