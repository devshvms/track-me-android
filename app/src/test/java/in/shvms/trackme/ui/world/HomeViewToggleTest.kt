package `in`.shvms.trackme.ui.world

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TASK-475: the Home toggle draws 📊 and 🌍 but still says "2026" and "2027". The emoji are left out
 * of the semantics, so "they show" is checked on the drawn pixels. Pictures go to
 * build/home-toggle-renders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeViewToggleTest {
    @get:Rule val rule = createRobolectricComposeRule()

    @Test fun emojiShowAndYearsAreSpoken() = checkBothToggles("default")

    @Test
    @Config(fontScale = 2f)
    fun emojiShowAndPillsKeepTheirHeightAtTheLargestFont() = checkBothToggles("largest")

    private fun checkBothToggles(font: String) {
        var world by mutableStateOf(false)
        var dark by mutableStateOf(false)
        rule.setContent {
            TrackMeTheme(themeMode = if (dark) 2 else 1) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    if (world) ViewSwitch(true) {} else ClassicSwitch("en", true, {}) {}
                }
            }
        }
        for (isDark in listOf(false, true)) for (isWorld in listOf(false, true)) {
            dark = isDark
            world = isWorld
            rule.waitForIdle()
            val name = "${if (isWorld) "world" else "classic"}_${if (isDark) "dark" else "light"}_$font"
            val picture = draw(name)
            for (year in listOf("2026", "2027")) {
                val pill = rule.onNodeWithContentDescription(year)
                if ((year == "2027") == isWorld) pill.assertIsSelected() else pill.assertIsNotSelected()
                val node = pill.fetchSemanticsNode()
                assertEquals(Role.RadioButton, node.config.getOrNull(SemanticsProperties.Role))
                assertEquals("$name $year height", if (isWorld) 48f else 40f, node.size.height / rule.density.density, 0.5f)
                assertEquals("$name $year width", if (isWorld) 56f else 64f, node.size.width / rule.density.density, 0.5f)
                val drawn = picture.colourfulPixels(node.boundsInRoot)
                assertTrue("$name: the $year pill draws its emoji ($drawn colourful pixels)", drawn > 300)
            }
        }
    }

    /** Pixels no pill, track or grey glyph has: only an emoji is this colourful. */
    private fun Bitmap.colourfulPixels(area: androidx.compose.ui.geometry.Rect): Int {
        // The middle of the pill, clear of its rounded corners and the cyan around the glyph.
        val centre = getPixel(area.left.toInt() + 24, area.center.y.toInt())
        var count = 0
        for (x in area.left.toInt() + 24 until area.right.toInt() - 24) for (y in area.top.toInt() until area.bottom.toInt()) {
            val p = getPixel(x, y)
            val channels = listOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)
            val pill = listOf(centre shr 16 and 0xFF, centre shr 8 and 0xFF, centre and 0xFF)
            val unlikePill = channels.zip(pill).sumOf { (a, b) -> kotlin.math.abs(a - b) } > 60
            if (unlikePill && channels.max() - channels.min() > 60) count++
        }
        return count
    }

    private fun draw(name: String): Bitmap {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.first()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        FileOutputStream(File(File("build/home-toggle-renders").apply { mkdirs() }, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return bitmap
    }
}
