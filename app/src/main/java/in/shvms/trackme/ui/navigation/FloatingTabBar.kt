package `in`.shvms.trackme.ui.navigation

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * The height the Classic floating tab bar covers at the bottom of a screen, from the top of the
 * pill to the screen edge. Zero when nothing floats: the World view, the rail, and the old bar.
 *
 * Home, History and You draw behind the pill and keep this much clear at the end of their content.
 * Every other screen ends above it ([AboveTabBar]).
 */
val LocalTabBarSpace = compositionLocalOf { 0.dp }

/** A screen that is not a tab: it ends above the floating bar, as it ended above the old one. */
@Composable
fun AboveTabBar(content: @Composable () -> Unit) {
    val space = LocalTabBarSpace.current
    val above = PaddingValues(bottom = space)
    Box(
        // The space includes the system navigation area, so the screen must not add that again.
        modifier = if (space > 0.dp) Modifier.padding(above).consumeWindowInsets(above) else Modifier,
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalTabBarSpace provides 0.dp, content = content)
    }
}

/**
 * While the bar floats, content runs to the bottom edge of the screen: no scrim behind the system
 * buttons, and button colours that follow the app's theme, which may differ from the phone's.
 */
@Composable
fun TransparentSystemNavigation(active: Boolean, lightTheme: Boolean) {
    val window = LocalActivity.current?.window
    val view = LocalView.current
    DisposableEffect(window, view, active, lightTheme) {
        // Before Android 8 the system buttons are always white and need their scrim.
        if (!active || window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return@DisposableEffect onDispose {}
        val controller = WindowCompat.getInsetsController(window, view)
        val darkButtonsBefore = controller.isAppearanceLightNavigationBars
        @Suppress("DEPRECATION") val colorBefore = window.navigationBarColor
        val scrimBefore = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && window.isNavigationBarContrastEnforced
        controller.isAppearanceLightNavigationBars = lightTheme
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        onDispose {
            controller.isAppearanceLightNavigationBars = darkButtonsBefore
            @Suppress("DEPRECATION")
            window.navigationBarColor = colorBefore
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = scrimBefore
        }
    }
}

/** How wide the pill's tabs are, and how much their labels shrink. See [floatingTabWidths]. */
data class FloatingTabWidths(val tabs: List<Dp>, val labelScale: Float)

val FLOATING_TAB_WIDTH = 84.dp
val FLOATING_TAB_LABEL_MARGIN = 6.dp
private val MIN_TAB_WIDTH = 48.dp
private const val SMALLEST_LABEL_SCALE = 0.3f

/**
 * SCOPE 1.9.9 B1: equal tabs of [FLOATING_TAB_WIDTH], wider when large text needs it, until the
 * pill reaches [available]. Then long labels take room from short ones, and only when even that is
 * too narrow do the labels shrink. A label is never cut off or wrapped.
 */
fun floatingTabWidths(labels: List<Dp>, available: Dp): FloatingTabWidths {
    if (labels.isEmpty()) return FloatingTabWidths(emptyList(), 1f)
    val margins = FLOATING_TAB_LABEL_MARGIN * 2
    val needed = labels.map { maxOf(it + margins, MIN_TAB_WIDTH) }
    val share = available / labels.size
    val equal = minOf(maxOf(FLOATING_TAB_WIDTH, needed.maxOf { it }), share)
    if (needed.all { it <= equal }) return FloatingTabWidths(labels.map { equal }, 1f)
    val total = needed.fold(0.dp) { sum, width -> sum + width }
    if (total <= available) {
        val spare = (available - total) / labels.size
        return FloatingTabWidths(needed.map { it + spare }, 1f)
    }
    // Every tab keeps its smallest width; the labels shrink in small steps until they all fit.
    var scale = 1f
    while (scale > SMALLEST_LABEL_SCALE) {
        scale -= 0.02f
        val tabs = labels.map { maxOf(it * scale + margins, MIN_TAB_WIDTH) }
        if (tabs.fold(0.dp) { sum, width -> sum + width } <= available) return FloatingTabWidths(tabs, scale)
    }
    return FloatingTabWidths(labels.map { share }, SMALLEST_LABEL_SCALE)
}
