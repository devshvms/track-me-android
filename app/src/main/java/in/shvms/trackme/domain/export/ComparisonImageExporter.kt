package `in`.shvms.trackme.domain.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.theme.BrandThemeConfig
import `in`.shvms.trackme.ui.components.drawTrackMeMapAttribution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The panel on a multi-ride image: where it sits, its type scale and its finished lines, in pixels. */
internal data class ComparisonOverlayPanel(
    val lines: List<String>,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadius: Float,
    val textSize: Float,
    val lineHeight: Float,
    val horizontalPadding: Float,
    val verticalPadding: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * TASK-430: everything laid over a multi-ride map, decided once for a frame of a given size.
 *
 * The preview drew a panel only when a position was chosen, while the exporter drew its own bottom
 * bar regardless. They cannot disagree now: both ask for this plan at their own size, and both draw
 * it with [drawComparisonPanel].
 */
internal data class ComparisonOverlayPlan(
    val frameWidth: Int,
    val frameHeight: Int,
    /** Null when "No panel" is chosen. Nothing but the map and its attribution is drawn then. */
    val panel: ComparisonOverlayPanel?,
    /**
     * Padding for the map itself. It keeps the routes clear of the panel, and it also moves Google's
     * logo, which must never be covered, out from under a bottom bar.
     */
    val mapPaddingTop: Int,
    val mapPaddingBottom: Int,
    /** Clear space around the routes inside that area, wide enough for a whole marker at the edge. */
    val routePadding: Int,
)

/** The only code that draws the panel, on screen and in the file. */
internal fun drawComparisonPanel(canvas: Canvas, panel: ComparisonOverlayPanel, darkTheme: Boolean, typeface: Typeface) {
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (darkTheme) BrandThemeConfig.navy800.copy(alpha = 0.87f).toArgb() else Color.White.copy(alpha = 0.85f).toArgb()
    }
    canvas.drawRoundRect(panel.left, panel.top, panel.right, panel.bottom, panel.cornerRadius, panel.cornerRadius, background)

    val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = if (darkTheme) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        textSize = panel.textSize
        this.typeface = typeface
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) fontVariationSettings = "'wght' 500"
    }
    val innerWidth = (panel.width - panel.horizontalPadding * 2f).coerceAtLeast(1f)
    val firstBaseline = panel.top + panel.verticalPadding + (panel.lineHeight - text.ascent() - text.descent()) / 2f
    panel.lines.forEachIndexed { index, line ->
        canvas.drawText(ellipsise(line, text, innerWidth), panel.left + panel.horizontalPadding, firstBaseline + index * panel.lineHeight, text)
    }
}

/** Writes a rendered multi-ride map without adding ride titles or coordinates to metadata. */
internal class ComparisonImageExporter(
    /** Built for the size of the snapshot, from the same settings as the preview. */
    private val overlay: ComparisonOverlayPlan,
    private val darkTheme: Boolean,
    private val typeface: Typeface,
    /** TASK-430: the basemap is light, so the TrackMe mark takes navy ink, as in the preview. */
    private val onLightMap: Boolean = false,
) : ImageExporter {
    override suspend fun export(
        rideWithPoints: RideWithPoints,
        ratioWidth: Int,
        ratioHeight: Int,
        context: Context,
        mapSnapshot: Bitmap?,
        options: ExportOptions
    ): File {
        require(mapSnapshot != null) { "mapSnapshot cannot be null for comparison export" }
        return export(mapSnapshot, context)
    }

    suspend fun export(snapshot: Bitmap, context: Context): File = withContext(Dispatchers.IO) {
        require(!snapshot.isRecycled) { "snapshot cannot be recycled" }
        val exportsDir = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME)
        if (!exportsDir.exists()) exportsDir.mkdirs()
        val file = File(exportsDir, "TrackMe_Comparison_${UUID.randomUUID()}.png")
        val finalBitmap = snapshot.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(finalBitmap)
        drawTrackMeMapAttribution(
            canvas = canvas,
            frameHeight = finalBitmap.height,
            bottomOffset = overlay.mapPaddingBottom,
            metrics = context.resources.displayMetrics,
            typeface = typeface,
            onLightMap = onLightMap,
        )
        overlay.panel?.let { drawComparisonPanel(canvas, it, darkTheme, typeface) }
        FileOutputStream(file).use { output ->
            check(finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Unable to encode comparison image" }
        }
        finalBitmap.recycle()
        file
    }
}
