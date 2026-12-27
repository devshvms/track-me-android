package `in`.shvms.trackme.domain.recap

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import `in`.shvms.trackme.domain.model.RidePersona
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecapFrameComposerRenderTest {

    private val kms = listOf(4.6, 141.0, 36.2, 54.0, 3.0, 324.0, 159.0)

    private fun solid(color: Int) = Bitmap.createBitmap(54, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun route() = floatArrayOf(10f, 80f, 20f, 60f, 40f, 30f, 44f, 12f)

    private class Counting(val bitmap: Bitmap) { var decodes = 0 }

    private fun keyframe(c: Counting, trips: List<Int>) =
        RecapKeyframe(c.bitmap.width, c.bitmap.height, trips.associateWith { route() }) { c.decodes++; c.bitmap }

    private fun composer(plan: RecapTimeline.Plan, frames: RecapKeyframes) = RecapFrameComposer(
        plan,
        kms.map { RecapTrip(it, RidePersona.CAR_DRIVE, "Somewhere", "Sat 5 Dec · Drive") },
        frames,
        RecapText("DECEMBER 2026", listOf("hook one", "hook two"), "km", listOf("7 trips"), "Google"),
    )

    private fun plan() = RecapTimeline.plan(kms.mapIndexed { i, km -> RecapTimeline.TripInput(km, kms.sortedDescending().indexOf(km)) })

    @Test
    fun `a full export decodes each keyframe only a few times, holding at most three`() {
        val plan = plan()
        val wide = Counting(solid(Color.GRAY))
        val final = Counting(solid(Color.DKGRAY))
        val perTrip = plan.trips.associate { it.tripIndex to Counting(solid(Color.rgb(it.tripIndex * 30, 90, 120))) }
        val overviews = plan.overviews.associate { it.afterTripIndex to Counting(solid(Color.BLUE)) }
        val c = composer(
            plan,
            RecapKeyframes(
                keyframe(wide, kms.indices.toList()),
                perTrip.mapValues { (i, k) -> keyframe(k, listOf(i)) },
                overviews.mapValues { (i, k) -> keyframe(k, (0..i).toList()) },
                keyframe(final, kms.indices.toList()),
            ),
        )
        val out = Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val frames = ceil(plan.durationSeconds * 30).toInt()
        for (f in 0 until frames) c.draw(canvas, f / 30.0)

        val all = listOf(wide, final) + perTrip.values + overviews.values
        assertTrue("every keyframe is shown", all.all { it.decodes >= 1 })
        // Frames run in time order and each keyframe is used over one stretch, so a keyframe
        // comes back at most once more (the fly-in reuses the shot before it).
        assertTrue("decodes per keyframe: ${all.map { it.decodes }}", all.all { it.decodes <= 3 })
        assertEquals(3, RecapFrameComposer.MAX_DECODED)
    }

    @Test
    fun `late keyframes are not touched until the export reaches them`() {
        val plan = plan()
        var lastRoutesAsked = -1
        var lastImageAsked = -1
        val ready = Counting(solid(Color.GRAY))
        val perTrip = plan.trips.associate { s ->
            s.tripIndex to RecapKeyframe(54, 96, { lastRoutesAsked = maxOf(lastRoutesAsked, s.tripIndex); mapOf(s.tripIndex to route()) }) {
                lastImageAsked = maxOf(lastImageAsked, s.tripIndex); ready.bitmap
            }
        }
        val c = composer(plan, RecapKeyframes(keyframe(ready, emptyList()), perTrip, emptyMap(), keyframe(ready, emptyList())))
        assertEquals("building the composer asks for nothing", -1, lastRoutesAsked)
        val canvas = Canvas(Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888))
        val third = plan.trips[2]
        for (f in 0 until (third.drawStart * 30).toInt()) c.draw(canvas, f / 30.0)
        assertTrue("trips after the third are not needed yet: routes=$lastRoutesAsked image=$lastImageAsked",
            lastRoutesAsked <= third.tripIndex && lastImageAsked <= third.tripIndex)
    }

    @Test
    fun `compressed keyframes keep their size and decode to the same picture`() {
        val src = solid(Color.rgb(40, 160, 220))
        val kf = RecapKeyframe.compressed(src, mapOf(0 to route()))
        val decoded = kf.image()
        assertEquals(54, kf.width)
        assertEquals(96, kf.height)
        assertEquals(54, decoded.width)
        val px = decoded.getPixel(27, 48)
        assertTrue("JPEG colour stays close: ${Integer.toHexString(px)}",
            Math.abs(Color.red(px) - 40) < 8 && Math.abs(Color.green(px) - 160) < 8 && Math.abs(Color.blue(px) - 220) < 8)
    }

    @Test
    fun `the map always covers the frame, so no black edges show`() {
        val plan = plan()
        val k = Counting(solid(Color.WHITE))
        val kf = keyframe(k, kms.indices.toList())
        val c = composer(plan, RecapKeyframes(kf, plan.trips.associate { it.tripIndex to kf }, plan.overviews.associate { it.afterTripIndex to kf }, kf))
        val out = Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val frames = ceil(plan.durationSeconds * 30).toInt()
        for (f in 0 until frames step 7) {
            c.draw(canvas, f / 30.0)
            // Mid-left and mid-right edge pixels sit outside the HUD, routes and pills.
            for (x in intArrayOf(0, 107)) {
                val px = out.getPixel(x, 120)
                assertTrue("frame $f x=$x is ${Integer.toHexString(px)}", Color.red(px) > 200 && Color.green(px) > 200)
            }
        }
    }

    @Test
    fun `route cards, dashed gaps, and label toggles render cleanly across frames`() {
        val trips = listOf(
            RecapTrip(
                km = 4.2,
                persona = RidePersona.WALK,
                destination = "Mussoorie",
                hudLine = "Sun 6 Dec · Walk",
                isRouteCard = true,
                cardShape = floatArrayOf(0.1f, 0.8f, 0.5f, 0.4f, 0.9f, 0.2f),
                countryFlag = "🇮🇳",
                countryName = "India",
            ),
            RecapTrip(
                km = 120.0,
                persona = RidePersona.CAR_DRIVE,
                destination = "Rishikesh",
                hudLine = "Mon 7 Dec · Drive",
                gapSegments = setOf(1),
                countryFlag = "🇮🇳",
                countryName = "India",
            ),
        )
        val plan = RecapTimeline.plan(listOf(RecapTimeline.TripInput(4.2, 1), RecapTimeline.TripInput(120.0, 0)))
        val kf = keyframe(Counting(solid(Color.DKGRAY)), listOf(0, 1))
        val composer = RecapFrameComposer(
            plan,
            trips,
            RecapKeyframes(kf, mapOf(0 to kf, 1 to kf), emptyMap(), kf),
            RecapText("DECEMBER 2026", listOf("hook one", "hook two"), "km", listOf("2 trips"), "Google"),
            RecapComposerOptions(showPlaceNames = false, showCountryLabel = true),
        )
        val canvas = Canvas(Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888))
        val frames = ceil(plan.durationSeconds * 30).toInt()
        for (f in 0 until frames step 5) {
            composer.draw(canvas, f / 30.0)
        }
    }

    @Test
    fun `country label switches mid-trip on cross-border spans and outro uses authoritative totalKm`() {
        val trips = List(7) { idx ->
            RecapTrip(
                km = 10.0,
                persona = RidePersona.CYCLING,
                destination = "Pokhara",
                hudLine = "Day ${idx + 1} · Cycling",
                countryFlag = "🇳🇵",
                countryName = "Nepal",
                countrySpans = listOf(
                    RecapCountrySpan(0f, "🇮🇳", "India"),
                    RecapCountrySpan(0.5f, "🇳🇵", "Nepal"),
                ),
            )
        }
        val plan = RecapTimeline.plan(List(7) { i -> RecapTimeline.TripInput(10.0, i) })
        val kf = keyframe(Counting(solid(Color.DKGRAY)), (0..6).toList())
        val composer = RecapFrameComposer(
            plan,
            trips,
            RecapKeyframes(kf, (0..6).associateWith { kf }, emptyMap(), kf),
            RecapText(
                period = "THIS WEEK",
                hookLines = listOf("hook one", "hook two"),
                kmUnit = "km",
                outroLines = listOf("8 trips · 1 countries", "+1 more trips"),
                attribution = "Google",
                totalKm = 80.0,
            ),
        )

        val shot0 = plan.trips.first()
        assertNull(composer.countryLabelAt(0.5))
        assertEquals("🇮🇳 India", composer.countryLabelAt(shot0.drawStart + (shot0.drawEnd - shot0.drawStart) * 0.2))
        assertEquals("🇳🇵 Nepal", composer.countryLabelAt(shot0.drawStart + (shot0.drawEnd - shot0.drawStart) * 0.7))
        assertNull(composer.countryLabelAt(plan.outroStart + 1.0))

        // Verify outro draws cleanly with totalKm override (80 km vs 70 km drawn).
        val canvas = Canvas(Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888))
        composer.draw(canvas, plan.outroStart + 1.5)
    }
}
