package `in`.shvms.trackme.ui.components

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb
import com.google.maps.android.compose.MapType
import `in`.shvms.trackme.theme.BrandThemeConfig

/**
 * The size and position of Google's attribution mark, which everything here has to work around.
 *
 * The Maps SDK does not expose the logo's bounds, and it must never be covered — so these are
 * measured constants with headroom rather than guesses. They are in **dp**, because the logo is
 * drawn at a constant physical size regardless of the surface's pixel dimensions: the same map at
 * 1080px is a different fraction of the frame on a 2x device than on a 3x one.
 */
object MapAttribution {
    /** Width of the Google mark, with headroom. Anything drawn after this clears it. */
    const val GOOGLE_MARK_WIDTH_DP = 58f

    /** Height of the Google mark. The TrackMe mark matches it so the pair reads as one line. */
    const val GOOGLE_MARK_HEIGHT_DP = 20f

    /** The SDK's own inset from the bottom-left corner. */
    const val MARK_MARGIN_DP = 8f

    /** Gap either side of the separator. */
    const val SEPARATOR_GAP_DP = 4f

    /** Cap height of the wordmark, chosen to sit optically level with the Google mark. */
    const val WORDMARK_SIZE_SP = 13f
}

/**
 * "| TrackMe", set beside the map's own attribution.
 *
 * Placed to the **right** of Google's mark rather than anywhere else on the map, because the two
 * are the same kind of thing — who made the map, and who made the picture — and because every
 * other corner is either occupied by controls or, in an export, by the stats panel.
 *
 * Deliberately not a badge or a filled chip. It sits directly on the map with a text shadow, the
 * way Google's own mark does, so it reads on a light basemap and on a dark one without introducing
 * a surface that would compete with the map controls.
 *
 * Caller is responsible for aligning this to the bottom-start of the map; the left padding here
 * only clears Google's mark.
 */
/**
 * TASK-430 / SCOPE_1.9.6 §4: whether an export's basemap is light, so the mark takes navy ink the
 * way Google's own mark turns dark there. Terrain and an unstyled normal map are light. Satellite and
 * hybrid imagery are dark, and so is a normal map under Dark theme's night rules. Terrain can't be
 * styled, so it stays light under Dark theme.
 */
internal fun isLightExportBasemap(mapType: MapType, darkTheme: Boolean): Boolean = when (mapType) {
    MapType.SATELLITE, MapType.HYBRID -> false
    MapType.NORMAL -> !darkTheme
    MapType.TERRAIN, MapType.NONE -> true
}

/**
 * The mark's ink. White with a dark shadow on a dark map; `navy/900` with a light halo on a light
 * one, because a dark shadow under dark text reads as a heavier weight. Size and weight never change.
 */
internal object AttributionInk {
    fun text(onLightMap: Boolean): Color = if (onLightMap) BrandThemeConfig.navy900 else Color.White
    fun shadow(onLightMap: Boolean): Color =
        if (onLightMap) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.55f)
}

@Composable
fun TrackMeMapAttribution(
    modifier: Modifier = Modifier,
    /** True over a light basemap: see [isLightExportBasemap]. */
    onLightMap: Boolean = false,
    /**
     * The map's own `contentPadding` bottom, if it sets one.
     *
     * Google's mark is drawn **inside** the map's content padding, so a map that insets for a
     * navigation bar or for a control panel moves the mark up by exactly that much. Without the
     * same number here the wordmark stays pinned to the frame and the pair drifts apart -- which
     * is what happened on Home, whose map is full-bleed and pads for the nav bar.
     *
     * Pass the same value the map was given, not an estimate of it.
     */
    bottomOffset: Dp = 0.dp,
) {
    // A fixed-height row, bottom-aligned on the same inset the Google mark uses, with its content
    // centred inside. Padding the text alone lined up its *baseline* with the mark's *bottom edge*,
    // which reads as a wordmark sitting slightly low -- and drifted between screens, because the
    // text height varies with the font scale while the mark does not.
    Row(
        modifier = modifier
            .padding(
                start = (MapAttribution.MARK_MARGIN_DP + MapAttribution.GOOGLE_MARK_WIDTH_DP +
                    MapAttribution.SEPARATOR_GAP_DP).dp,
                bottom = MapAttribution.MARK_MARGIN_DP.dp + bottomOffset,
            )
            .height(MapAttribution.GOOGLE_MARK_HEIGHT_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A shadow rather than a plate: the mark has to survive both a pale basemap and satellite
        // imagery, and a plate large enough to guarantee that would read as a UI element.
        val tint = AttributionInk.text(onLightMap)
        val style = MaterialTheme.typography.labelMedium.copy(
            fontSize = MapAttribution.WORDMARK_SIZE_SP.sp,
            fontWeight = FontWeight.Bold,
            color = tint,
            shadow = Shadow(
                color = AttributionInk.shadow(onLightMap),
                offset = Offset(0f, 1f),
                blurRadius = 3f,
            ),
        )
        Text(text = "|", style = style.copy(color = tint.copy(alpha = 0.75f)))
        Text(text = " TrackMe", style = style)
    }
}

/**
 * [TrackMeMapAttribution] for an exported map snapshot, from the same constants.
 *
 * Sized by [metrics] rather than by the bitmap: the snapshot comes from a real map view, so Google's
 * mark is in it at its physical size and this has to sit level with that. [bottomOffset] is the
 * map's own bottom padding, in pixels.
 */
internal fun drawTrackMeMapAttribution(
    canvas: Canvas,
    frameHeight: Int,
    bottomOffset: Int,
    metrics: DisplayMetrics,
    typeface: Typeface,
    /** True over a light basemap: see [isLightExportBasemap]. */
    onLightMap: Boolean = false,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = AttributionInk.text(onLightMap).toArgb()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MapAttribution.WORDMARK_SIZE_SP, metrics)
        this.typeface = typeface
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) fontVariationSettings = "'wght' 700"
        setShadowLayer(3f, 0f, 1f, AttributionInk.shadow(onLightMap).toArgb())
    }
    val left = (MapAttribution.MARK_MARGIN_DP + MapAttribution.GOOGLE_MARK_WIDTH_DP + MapAttribution.SEPARATOR_GAP_DP) * metrics.density
    val centre = frameHeight - bottomOffset - (MapAttribution.MARK_MARGIN_DP + MapAttribution.GOOGLE_MARK_HEIGHT_DP / 2f) * metrics.density
    val baseline = centre - (paint.ascent() + paint.descent()) / 2f
    val separator = "|"
    paint.alpha = 191
    canvas.drawText(separator, left, baseline, paint)
    paint.alpha = 255
    canvas.drawText(" TrackMe", left + paint.measureText(separator), baseline, paint)
}
