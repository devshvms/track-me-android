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
import `in`.shvms.trackme.domain.export.template.ElevationProfile
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.SplitBar
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import `in`.shvms.trackme.ui.localization.getAppStrings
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
class ShareCardReceiptTest {

    private val typeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(ApplicationProvider.getApplicationContext(), R.font.inter_variable) }
            .getOrNull() ?: Typeface.DEFAULT
    }

    private val loop = List(240) { i ->
        val t = (0.06 + i / 239.0 * 0.88) * 2 * PI
        RouteCoordinate(12.97 + 0.0125 * sin(t) + 0.0045 * sin(3 * t), 77.59 + 0.017 * cos(t) - 0.004 * cos(2 * t))
    }

    /** [full] full kilometres (the 4th fastest) plus a 0.4 km partial. */
    private fun splits(full: Int): Pair<List<SplitBar>, List<ShareCardSplitRow>> {
        val bars = List(full) { i ->
            val f = ((i * 37) % 10) / 10f
            SplitBar(heightFraction = 0.3f + 0.7f * f, speedFraction = f, isFastest = i == 3, isPartial = false)
        }.map { if (it.isFastest) it.copy(heightFraction = 1f, speedFraction = 1f) else it } +
            SplitBar(heightFraction = 0.5f, speedFraction = 0.3f, isFastest = false, isPartial = true)
        val rows = List(full) { i -> ShareCardSplitRow("km ${i + 1}", "6:%02d".format((10 + i * 3) % 60)) } +
            ShareCardSplitRow("0.4 km", "2:31")
        return bars to rows
    }

    private val figures = listOf(
        ShareCardFigure("Distance", "8.4 km"),
        ShareCardFigure("Moving time", "49:46"),
        ShareCardFigure("Pace", "6:04 /km"),
        ShareCardFigure("Elevation gain", "84 m"),
    )
    private val fastestBadge = ShareCardBadge("fastest_1k", "Fastest 1 km · 5:12", "prev 5:20")
    private val longestBadge = ShareCardBadge("longest_distance", "Longest run · 8.4 km", "prev 7.6 km")

    private fun content(
        size: ShareCardSize = ShareCardSize.SQUARE,
        route: Boolean = true,
        badge: ShareCardBadge? = fastestBadge,
        fullSplits: Int = 8,
        elevation: ElevationProfile? = null,
        title: String = "Evening run by the lake",
        figs: List<ShareCardFigure> = figures,
    ): ShareCardContent {
        val (bars, rows) = if (fullSplits > 0) splits(fullSplits) else emptyList<SplitBar>() to emptyList()
        return ShareCardContent(
            composition = ShareCardComposition.RECEIPT,
            size = size,
            title = title,
            figures = figs,
            route = if (route) ShareCardRoute(listOf(loop), emptyList(), endsTrimmed = true) else null,
            placeLine = null,
            dateLine = "Sun 20 Dec",
            badge = badge,
            conditionLine = "Rainy",
            elevation = elevation,
            splits = bars,
            splitRows = rows,
            link = shareCardLink(null),
        )
    }

    private fun render(c: ShareCardContent, width: Int = c.size.canvas.widthPx) =
        ShareCardRenderer.renderReceipt(c, typeface, widthPx = width, conditionNote = "%1\$s (your note)")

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

    @Test
    fun `every section stacks in order, inside the margins, above the brand row`() {
        for (size in ShareCardSize.entries) for (route in listOf(true, false)) for (badge in listOf(fastestBadge, null)) {
            val plan = render(content(size, route, badge, title = "A long title that wraps onto a second line for sure, then more"))
            val s = plan.sections
            val top = if (size == ShareCardSize.STORY) 250f else 64f
            val floor = if (size == ShareCardSize.STORY) 1670f else 1016f
            val stack = listOf(ReceiptSection.HEADER, ReceiptSection.BADGE, ReceiptSection.HERO, ReceiptSection.FIGURES, ReceiptSection.CHART, ReceiptSection.SPLITS_TABLE)
                .mapNotNull { s[it] }
            val tag = "$size route=$route badge=${badge != null}"
            assertTrue("$tag starts at $top", stack.first().top >= top)
            stack.zipWithNext().forEach { (a, b) -> assertTrue("$tag overlap", a.bottom <= b.top) }
            assertTrue("$tag clears brand", stack.last().bottom <= s.getValue(ReceiptSection.BRAND).top)
            assertEquals("$tag brand on floor", floor, s.getValue(ReceiptSection.BRAND).bottom)
            assertTrue("$tag chart drawn", ReceiptSection.CHART in s)
            assertEquals("$tag badge", badge != null, ReceiptSection.BADGE in s)
            assertEquals("$tag inset", route, ReceiptSection.ROUTE_INSET in s)
        }
    }

    @Test
    fun `story leaves the top and bottom 250 px untouched`() {
        for (route in listOf(true, false)) {
            val bitmap = render(content(ShareCardSize.STORY, route)).bitmap
            for (y in (0 until 250) + (1670 until 1920)) for (x in 0 until 1080) {
                assertEquals("route=$route ($x,$y)", ShareCardColors.NAVY_900, bitmap.getPixel(x, y))
            }
        }
    }

    @Test
    fun `story without a badge has room for the splits table, thinned to fit`() {
        val plan = render(content(ShareCardSize.STORY, badge = null, fullSplits = 8))
        assertTrue(ReceiptSection.SPLITS_TABLE in plan.sections)
        assertFalse(ReceiptSection.SPLITS_TABLE in render(content(ShareCardSize.SQUARE, badge = null)).sections)
    }

    @Test
    fun `route off draws no inset`() {
        val c = content(route = false)
        val plan = render(c)
        assertFalse(ReceiptSection.ROUTE_INSET in plan.sections)
        // Where the inset would be, above the header's divider: no navy/700 panel and no route.
        val inset = PixelBox(816f, 64f, 1016f, plan.sections.getValue(ReceiptSection.HEADER).bottom)
        assertEquals(0, count(plan.bitmap, ShareCardColors.NAVY_700, inset))
        assertEquals(0, count(plan.bitmap, ShareCardColors.CYAN, inset))
    }

    @Test
    fun `the fastest bar is gold only when the badge is the fastest 1 km`() {
        val gold = render(content(badge = fastestBadge))
        val chart = gold.sections.getValue(ReceiptSection.CHART)
        assertTrue(count(gold.bitmap, ShareCardColors.GOLD, chart) > 500)
        val other = render(content(badge = longestBadge))
        assertEquals(0, count(other.bitmap, ShareCardColors.GOLD, other.sections.getValue(ReceiptSection.CHART)))
        val none = render(content(badge = null))
        assertEquals(0, count(none.bitmap, ShareCardColors.GOLD, PixelBox(0f, 0f, 1080f, 1080f)))
    }

    @Test
    fun `elevation is the chart when there are no usable splits`() {
        val profile = ElevationProfile(List(72) { 0.1f + 0.8f * ((it % 24) / 24f) }, gainMeters = 84.0)
        val plan = render(content(fullSplits = 0, elevation = profile))
        val chart = plan.sections.getValue(ReceiptSection.CHART)
        assertTrue(count(plan.bitmap, ShareCardColors.CYAN, chart) == 0) // 40 % cyan, not solid
        assertFalse(ReceiptSection.CHART in render(content(fullSplits = 0, elevation = null)).sections)
    }

    @Test
    fun `table rows thin to every 2nd, 5th or 10th split`() {
        assertEquals((0 until 8).toList(), receiptTableRows(8, 10))
        assertEquals(listOf(1, 3, 5, 7, 9, 11), receiptTableRows(12, 10))
        assertEquals(listOf(4, 9, 14, 19, 24, 29, 34, 39), receiptTableRows(42, 10))
        assertEquals(listOf(9, 19, 29, 39, 49, 59, 69, 79, 89, 99), receiptTableRows(100, 10))
        assertEquals(emptyList<Int>(), receiptTableRows(5, 0))
    }

    @Test
    fun `preview and export share one layout`() {
        val c = content(ShareCardSize.STORY)
        val export = render(c)
        val preview = render(c, width = 540)
        assertEquals(export.sections, preview.sections)
        assertEquals(960, preview.bitmap.height)
    }

    /** A contact sheet for review; written to build/, never asserted on. */
    @Test
    fun `writes a receipt contact sheet`() {
        val mark = ResourcesCompat.getDrawable(
            ApplicationProvider.getApplicationContext<Application>().resources, R.drawable.ic_trackme_logo_transparent, null,
        )
        val bike = listOf(
            ShareCardFigure("Distance", "42.7 km"),
            ShareCardFigure("Moving time", "1:45:12"),
            ShareCardFigure("Speed", "24.3 km/h"),
            ShareCardFigure("Elevation gain", "312 m"),
        )
        val de = listOf(
            ShareCardFigure("Distanz", "8,4 km"),
            ShareCardFigure("Bewegungszeit", "49:46"),
            ShareCardFigure("Durchschnittstempo", "6:04 /km"),
            ShareCardFigure("Höhenmeter", "84 m"),
        )
        val cells = mutableListOf<Bitmap>()
        for (figs in listOf(figures, bike)) for (size in ShareCardSize.entries) for (route in listOf(true, false)) for (b in listOf(fastestBadge, null)) {
            cells += ShareCardRenderer.renderReceipt(
                content(size, route, b, fullSplits = if (figs === bike) 42 else 8, figs = figs), typeface, widthPx = 360, mark = mark,
                conditionNote = "%1\$s (your note)",
            ).bitmap
        }
        for (size in ShareCardSize.entries) for (route in listOf(true, false)) {
            cells += ShareCardRenderer.renderReceipt(
                content(size, route, longestBadge, figs = de, title = "Abendlauf am See mit einem sehr langen Titel, der umbricht"),
                typeface, widthPx = 360, mark = mark, conditionNote = getAppStrings("de").shareCardConditionNote,
            ).bitmap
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
        FileOutputStream(File("build/share-card-renders", "task-421-receipt-sheet-android.png")).use {
            sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
