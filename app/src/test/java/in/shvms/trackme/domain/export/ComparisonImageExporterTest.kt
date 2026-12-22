package `in`.shvms.trackme.domain.export

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import com.google.maps.android.compose.MapType
import `in`.shvms.trackme.theme.BrandThemeConfig
import `in`.shvms.trackme.ui.components.MapAttribution
import `in`.shvms.trackme.ui.components.isLightExportBasemap
import `in`.shvms.trackme.ui.history.ComparisonRoute
import `in`.shvms.trackme.ui.history.ExportRenderScale
import `in`.shvms.trackme.ui.history.StatsOverlayStyle
import `in`.shvms.trackme.ui.history.TemplateTypeface
import `in`.shvms.trackme.ui.history.comparisonExportZoom
import `in`.shvms.trackme.ui.history.comparisonLabel
import `in`.shvms.trackme.ui.history.comparisonOverlayPlan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil

/**
 * TASK-430: the saved multi-ride image is the picture the preview showed.
 *
 * The map is a plain stand-in: its grey ground makes every pixel the exporter adds visible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComparisonImageExporterTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val square = 1080 to 1080
    private val story = 1080 to 1920
    private val titles = listOf("Bengaluru to Hampi", "Hampi to Goa", "Goa to Mangaluru along the coast road", "", "Evening loop\nhome")

    private fun routes(count: Int = titles.size) = (0 until count).map { index ->
        val ride = RideEntity(id = index + 1L, startTime = index.toLong(), endTime = index + 1L, title = titles[index % titles.size])
        ComparisonRoute(RideWithPoints(ride, emptyList()), comparisonLabel(index), listOf(point))
    }

    private val point = GPSPointEntity(
        rideId = 1, latitude = 0.0, longitude = 0.0, altitude = 0.0, accuracy = 5f, speed = 0f, timestamp = 0, isPaused = false,
    )

    private fun plan(
        placement: StatsOverlayStyle, legend: Boolean, size: Pair<Int, Int>, routes: List<ComparisonRoute> = routes(),
    ) = comparisonOverlayPlan(placement, legend, routes, "Ride", size.first, size.second)

    @Test
    fun `no panel means no panel, with the legend on or off`() {
        for (size in listOf(square, story)) for (legend in listOf(true, false)) {
            val plan = plan(StatsOverlayStyle.None, legend, size)
            assertNull(plan.panel)
            assertEquals(0, plan.mapPaddingTop)
            assertEquals(0, plan.mapPaddingBottom)
        }
        assertNull(plan(StatsOverlayStyle.BottomBar, true, square, emptyList()).panel)
    }

    @Test
    fun `the panel sits where it was put and lists rides only when the legend is on`() {
        for (size in listOf(square, story)) for (placement in StatsOverlayStyle.entries - StatsOverlayStyle.None) {
            val bare = plan(placement, false, size).panel!!
            val full = plan(placement, true, size).panel!!
            assertEquals(listOf("A • B • C • D • E"), bare.lines)
            assertEquals(
                bare.lines + listOf(
                    "A  Bengaluru to Hampi", "B  Hampi to Goa", "C  Goa to Mangaluru along the coast road", "D  Ride", "E  Evening loop home",
                ),
                full.lines,
            )
            assertTrue(full.height > bare.height)
            for (panel in listOf(bare, full)) {
                val (width, height) = size
                assertTrue(panel.left >= 0 && panel.top >= 0 && panel.right <= width && panel.bottom <= height)
                when (placement) {
                    StatsOverlayStyle.TopLeft -> assertTrue(panel.right < width / 2f && panel.bottom < height / 2f)
                    StatsOverlayStyle.TopRight -> assertTrue(panel.left > width / 2f && panel.bottom < height / 2f)
                    else -> {
                        assertEquals(width.toFloat(), panel.width, 0f)
                        assertEquals(height.toFloat(), panel.bottom, 0f)
                    }
                }
            }
        }
    }

    @Test
    fun `routes and whole markers stay clear of the panel and the edges`() {
        for (size in listOf(square, story, 1440 to 1080, 1920 to 1080)) for (placement in StatsOverlayStyle.entries) {
            val (width, height) = size
            val plan = plan(placement, true, size, routes(8))
            val marker = ExportRenderScale.markerSize(width)
            assertTrue(plan.routePadding >= 0.06f * maxOf(width, height) - 1)
            // A marker stands on its point, so it reaches a full marker above the highest route point.
            val highest = plan.mapPaddingTop + plan.routePadding - marker
            val lowest = height - plan.mapPaddingBottom - plan.routePadding
            assertTrue("$size $placement", highest >= 0)
            assertTrue("$size $placement leaves room for routes", lowest - highest > height / 4)
            plan.panel?.let { panel ->
                if (placement.isCard) assertTrue(highest >= panel.bottom) else assertTrue(lowest <= panel.top)
            }
        }
    }

    @Test
    fun `a preview a third of the size is the same picture`() {
        for (size in listOf(square, story)) for (placement in StatsOverlayStyle.entries) for (legend in listOf(true, false)) {
            val export = plan(placement, legend, size)
            val preview = plan(placement, legend, size.first / 3 to size.second / 3)
            assertEquals(export.mapPaddingTop / 3f, preview.mapPaddingTop.toFloat(), 1f)
            assertEquals(export.mapPaddingBottom / 3f, preview.mapPaddingBottom.toFloat(), 1f)
            assertEquals(export.routePadding / 3f, preview.routePadding.toFloat(), 1f)
            assertEquals(export.panel?.lines, preview.panel?.lines)
            fun ComparisonOverlayPanel.sizes() =
                listOf(left, top, right, bottom, cornerRadius, textSize, lineHeight, horizontalPadding, verticalPadding)
            export.panel?.sizes()?.zip(preview.panel!!.sizes())?.forEach { (large, small) -> assertEquals(large / 3f, small, 0.01f) }
        }
    }

    @Test
    fun `the export camera shows the ground the preview showed`() {
        assertEquals(12f, comparisonExportZoom(12f, 1080, 1080), 0f)
        assertEquals(13f, comparisonExportZoom(12f, 540, 1080), 1e-4f)
        assertEquals(11f, comparisonExportZoom(12f, 2160, 1080), 1e-4f)
    }

    @Test
    fun `the saved image adds only the panel and the TrackMe mark, and never covers the Google logo`() = runBlocking {
        val density = context.resources.displayMetrics.density
        for ((name, size) in mapOf("1x1" to square, "9x16" to story)) {
            for (placement in StatsOverlayStyle.entries) for (dark in listOf(true, false)) {
                val plan = plan(placement, true, size)
                val snapshot = standInMap(plan)
                val file = ComparisonImageExporter(plan, dark, TemplateTypeface.get(context)).export(snapshot, context)
                val saved = BitmapFactory.decodeFile(file.path)
                file.delete()
                assertNotNull(saved)
                assertEquals(size, saved.width to saved.height)

                val changed = changedRows(snapshot, saved)
                val logo = googleLogo(plan, density)
                assertTrue("$name $placement covers the logo", changed.none { (x, y) -> logo.contains(x, y) })
                assertTrue("$name $placement has no TrackMe mark", changed.any { (x, y) -> x > logo.right && y in logo.top..logo.bottom })
                val panel = plan.panel?.let { Rect(it.left.toInt(), it.top.toInt(), ceil(it.right).toInt(), ceil(it.bottom).toInt()) }
                val mark = Rect(logo.right, logo.top - 12, logo.right + (90 * density).toInt(), logo.bottom + 12)
                assertTrue(
                    "$name $placement draws outside the panel and the mark",
                    changed.all { (x, y) -> panel?.contains(x, y) == true || mark.contains(x, y) },
                )
                save(saved, "$name-${placement.name}-${if (dark) "dark" else "light"}")
            }
        }
    }

    @Test
    fun `a basemap is light unless it is imagery or under the night rules`() {
        assertTrue(isLightExportBasemap(MapType.NORMAL, darkTheme = false))
        assertFalse(isLightExportBasemap(MapType.NORMAL, darkTheme = true))
        // Terrain can't be styled, so Dark theme leaves it light.
        assertTrue(isLightExportBasemap(MapType.TERRAIN, darkTheme = false))
        assertTrue(isLightExportBasemap(MapType.TERRAIN, darkTheme = true))
        for (dark in listOf(true, false)) {
            assertFalse(isLightExportBasemap(MapType.SATELLITE, dark))
            assertFalse(isLightExportBasemap(MapType.HYBRID, dark))
        }
    }

    @Test
    fun `the TrackMe mark takes navy ink on a light map and stays white on a dark one`() = runBlocking {
        // TASK-430 / SCOPE_1.9.6 §4, with no panel: the case where Dark theme now stays enabled.
        val density = context.resources.displayMetrics.density
        val plan = plan(StatsOverlayStyle.entries.first { !it.isVisible }, false, square)
        val navy = BrandThemeConfig.navy900.let { Triple((it.red * 255).toInt(), (it.green * 255).toInt(), (it.blue * 255).toInt()) }
        for (light in listOf(true, false)) {
            val snapshot = standInMap(plan)
            val file = ComparisonImageExporter(plan, darkTheme = !light, typeface = TemplateTypeface.get(context), onLightMap = light)
                .export(snapshot, context)
            val saved = BitmapFactory.decodeFile(file.path)
            file.delete()
            val logo = googleLogo(plan, density)
            val mark = Rect(logo.right, logo.top - 12, logo.right + (90 * density).toInt(), logo.bottom + 12)
            var navyInk = 0
            var whiteInk = 0
            for (y in mark.top until mark.bottom) for (x in mark.left until mark.right) {
                val c = saved.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                if (abs(r - navy.first) <= 12 && abs(g - navy.second) <= 12 && abs(b - navy.third) <= 12) navyInk++
                if (r > 240 && g > 240 && b > 240) whiteInk++
            }
            if (light) {
                assertTrue("light map: no navy ink", navyInk > 20)
                assertEquals("light map: white ink", 0, whiteInk)
            } else {
                assertTrue("dark map: no white ink", whiteInk > 20)
                assertEquals("dark map: navy ink", 0, navyInk)
            }
            save(saved, "mark-${if (light) "light" else "dark"}-map")
        }
    }

    /** Where the SDK draws its logo: bottom-left, inside the map's padding. */
    private fun googleLogo(plan: ComparisonOverlayPlan, density: Float): Rect {
        val bottom = plan.frameHeight - plan.mapPaddingBottom - MapAttribution.MARK_MARGIN_DP * density
        val left = MapAttribution.MARK_MARGIN_DP * density
        return Rect(
            left.toInt(), (bottom - MapAttribution.GOOGLE_MARK_HEIGHT_DP * density).toInt(),
            (left + MapAttribution.GOOGLE_MARK_WIDTH_DP * density).toInt(), bottom.toInt(),
        )
    }

    /** Grey ground, the logo's box, and a route whose ends touch the limits the plan allows. */
    private fun standInMap(plan: ComparisonOverlayPlan): Bitmap {
        val bitmap = Bitmap.createBitmap(plan.frameWidth, plan.frameHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.rgb(96, 110, 120)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 230, 230) }
        canvas.drawRect(googleLogo(plan, context.resources.displayMetrics.density), paint)
        paint.color = Color.rgb(255, 122, 0)
        paint.strokeWidth = ExportRenderScale.routeStroke(plan.frameWidth)
        val inset = plan.routePadding.toFloat()
        val top = plan.mapPaddingTop + inset
        val bottom = plan.frameHeight - plan.mapPaddingBottom - inset
        canvas.drawLine(inset, top, plan.frameWidth - inset, bottom, paint)
        val marker = ExportRenderScale.markerSize(plan.frameWidth) / 2f
        canvas.drawCircle(inset, top - marker, marker, paint)
        canvas.drawCircle(plan.frameWidth - inset, bottom - marker, marker, paint)
        return bitmap
    }

    private fun changedRows(before: Bitmap, after: Bitmap): List<Pair<Int, Int>> {
        val a = IntArray(before.width); val b = IntArray(before.width)
        return (0 until before.height).flatMap { y ->
            before.getPixels(a, 0, before.width, 0, y, before.width, 1)
            after.getPixels(b, 0, before.width, 0, y, before.width, 1)
            a.indices.filter { a[it] != b[it] }.map { it to y }
        }
    }

    private fun save(bitmap: Bitmap, name: String) {
        val dir = File("build/template-renders/task-430").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
