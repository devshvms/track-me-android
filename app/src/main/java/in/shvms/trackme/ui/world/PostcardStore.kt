package `in`.shvms.trackme.ui.world

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Base64
import androidx.core.content.FileProvider
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil

internal const val POSTCARD_PREFS = "trackme_postcards"
internal const val POSTCARD_SHARE_LINK = "https://trackme.shvms.in/get?utm_campaign=postcard"
internal const val POSTCARD_SNAPSHOT_WIDTH = 720
internal const val POSTCARD_SNAPSHOT_HEIGHT = 900

/**
 * TASK-458 / SCOPE_1.9.8 §16: derived postcard state for a single TrackMe World checkpoint.
 * Unlocks are always computed from progress; only `seen`, optional local unlock date, and cached
 * PNG pictures live on disk.
 */
internal data class PostcardState(
    val index: Int,
    val id: String,
    val thresholdMinutes: Int,
    val unlocked: Boolean,
    val seen: Boolean,
    val unlockDateMillis: Long?,
    val isNext: Boolean,
    val minutesToGo: Int,
    val progressToNext: Float,
)

internal object Postcards {
    const val TOTAL_CHECKPOINTS = 23

    fun derive(
        trail: WorldTrail,
        progressMinutes: Double,
        seenIds: Set<String>,
        unlockDates: Map<String, Long> = emptyMap(),
    ): List<PostcardState> {
        val m = progressMinutes.takeIf { it.isFinite() && it > 0 } ?: 0.0
        val checkpoints = trail.checkpoints
        val nextIdx = checkpoints.indexOfFirst { it.at > m }
        val prevThreshold = if (nextIdx > 0) checkpoints[nextIdx - 1].at else 0

        return checkpoints.mapIndexed { idx, cp ->
            val unlocked = cp.at <= m
            val isNext = idx == nextIdx
            val span = (cp.at - prevThreshold).coerceAtLeast(1)
            val pct = if (unlocked) 1f else if (isNext) ((m - prevThreshold) / span).toFloat().coerceIn(0f, 1f) else 0f
            val toGo = if (unlocked) 0 else ceil(cp.at - m).toInt().coerceAtLeast(0)
            // Marina (index 0, 0 min) counts as unlocked from day 0 without raising a phantom "New postcard" dot.
            val seen = seenIds.contains(cp.id) || (idx == 0 && cp.at == 0)
            PostcardState(
                index = idx,
                id = cp.id,
                thresholdMinutes = cp.at,
                unlocked = unlocked,
                seen = seen,
                unlockDateMillis = if (unlocked) unlockDates[cp.id] else null,
                isNext = isNext,
                minutesToGo = toGo,
                progressToNext = pct,
            )
        }
    }

    fun unseenUnlocked(states: List<PostcardState>): List<PostcardState> =
        states.filter { it.unlocked && !it.seen }

    fun checkpointName(id: String, strings: AppStrings): String = when (id) {
        "marina" -> strings.checkpointMarina
        "lighthouse" -> strings.checkpointLighthouse
        "park" -> strings.checkpointPark
        "oldtown" -> strings.checkpointOldtown
        "gate" -> strings.checkpointGate
        "sunflower" -> strings.checkpointSunflower
        "windmill" -> strings.checkpointWindmill
        "orchard" -> strings.checkpointOrchard
        "bridge" -> strings.checkpointBridge
        "millpond" -> strings.checkpointMillpond
        "pines" -> strings.checkpointPines
        "waterfall" -> strings.checkpointWaterfall
        "fort" -> strings.checkpointFort
        "canyon" -> strings.checkpointCanyon
        "desertgate" -> strings.checkpointDesertgate
        "mesa" -> strings.checkpointMesa
        "dryfalls" -> strings.checkpointDryfalls
        "camp" -> strings.checkpointCamp
        "switchback" -> strings.checkpointSwitchback
        "eagle" -> strings.checkpointEagle
        "glacier" -> strings.checkpointGlacier
        "ridge" -> strings.checkpointRidge
        "summit" -> strings.checkpointSummit
        "launch" -> strings.checkpointLaunch
        else -> id
    }

    /** Short line shown under the place name on the open card and shared image (shvm 26 Dec 21:36). */
    fun postcardLine(id: String, strings: AppStrings): String = when (id) {
        "marina" -> strings.postcardLine_marina
        "lighthouse" -> strings.postcardLine_lighthouse
        "park" -> strings.postcardLine_park
        "oldtown" -> strings.postcardLine_oldtown
        "gate" -> strings.postcardLine_gate
        "sunflower" -> strings.postcardLine_sunflower
        "windmill" -> strings.postcardLine_windmill
        "orchard" -> strings.postcardLine_orchard
        "bridge" -> strings.postcardLine_bridge
        "millpond" -> strings.postcardLine_millpond
        "pines" -> strings.postcardLine_pines
        "waterfall" -> strings.postcardLine_waterfall
        "fort" -> strings.postcardLine_fort
        "canyon" -> strings.postcardLine_canyon
        "desertgate" -> strings.postcardLine_desertgate
        "mesa" -> strings.postcardLine_mesa
        "dryfalls" -> strings.postcardLine_dryfalls
        "camp" -> strings.postcardLine_camp
        "switchback" -> strings.postcardLine_switchback
        "eagle" -> strings.postcardLine_eagle
        "glacier" -> strings.postcardLine_glacier
        "ridge" -> strings.postcardLine_ridge
        "summit" -> strings.postcardLine_summit
        "launch" -> strings.postcardLine_launch
        else -> ""
    }

    /** Italic for Latin-script languages (en/es/fr/de); upright for hi/ja/zh (and any non-Latin line). */
    fun isItalicLine(line: String, locale: Locale = Locale.getDefault()): Boolean {
        if (line.any { it.code in 0x0900..0x097F || it.code in 0x3040..0x9FFF || it.code in 0xFF00..0xFFEF }) {
            return false
        }
        return locale.language.lowercase(Locale.ROOT) !in setOf("hi", "ja", "zh")
    }

    /** Exact activity wording from STRINGS_1.9.8_POSTCARDS.md (Walk/Run/Ride/Drive). */
    fun passedText(persona: RidePersona, checkpointName: String, strings: AppStrings, locale: Locale = Locale.getDefault()): String {
        val template = when (persona) {
            RidePersona.WALK -> strings.postcardPassedWalk
            RidePersona.RUN -> strings.postcardPassedRun
            RidePersona.CAR_DRIVE -> strings.postcardPassedDrive
            RidePersona.CYCLING, RidePersona.BIKE_DRIVE, RidePersona.AUTO -> strings.postcardPassedRide
        }
        return String.format(locale, template, checkpointName)
    }

    fun countLabel(state: PostcardState, total: Int, strings: AppStrings, locale: Locale = Locale.getDefault()): String =
        String.format(locale, strings.postcardCount, state.index + 1, total)

    fun lockedA11yLabel(state: PostcardState, strings: AppStrings, locale: Locale = Locale.getDefault()): String =
        String.format(locale, strings.postcardLockedA11y, state.index + 1)

    /**
     * Renders a framed postcard bitmap (white border, picture center-cropped, checkpoint name,
     * optional short line beneath it, "Postcard X of Y", locale-formatted unlock date, and
     * "TrackMe World" mark). Never draws rider name, coordinates, or real place names.
     */
    fun renderFramedBitmap(
        photo: Bitmap?,
        title: String,
        countText: String,
        unlockDateMillis: Long?,
        locale: Locale = Locale.getDefault(),
        width: Int = 1080,
        height: Int = 1350,
        line: String? = null,
        maxLineCount: Int = 2,
    ): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val pad = (width * 0.055f)
        val contentWidth = (width - pad * 2f).toInt().coerceAtLeast(1)
        val trimmedLine = line?.trim().orEmpty()
        val hasLine = trimmedLine.isNotEmpty()
        val bottomArea = height * if (hasLine) 0.255f else 0.18f

        // White postcard border.
        canvas.drawColor(Color.WHITE)

        // Inner picture frame.
        val imageRect = RectF(pad, pad, width - pad, height - bottomArea)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#10293D") }
        canvas.drawRect(imageRect, bgPaint)

        if (photo != null && photo.width > 0 && photo.height > 0) {
            val scale = maxOf(imageRect.width() / photo.width, imageRect.height() / photo.height)
            val srcW = imageRect.width() / scale
            val srcH = imageRect.height() / scale
            val srcLeft = ((photo.width - srcW) * 0.5f).toInt().coerceAtLeast(0)
            val srcTop = ((photo.height - srcH) * 0.5f).toInt().coerceAtLeast(0)
            val src = Rect(
                srcLeft,
                srcTop,
                (srcLeft + srcW).toInt().coerceAtMost(photo.width),
                (srcTop + srcH).toInt().coerceAtMost(photo.height),
            )
            canvas.drawBitmap(photo, src, imageRect, Paint(Paint.FILTER_BITMAP_FLAG))
        }

        // Caption block below picture.
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#10293D")
            textSize = width * 0.062f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5B6B")
            textSize = width * 0.031f
        }
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0E7490")
            textSize = width * 0.03f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }

        val titleTop = imageRect.bottom + height * 0.058f
        val ellipsizedTitle = TextUtils.ellipsize(title, titlePaint, contentWidth.toFloat(), TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedTitle, pad, titleTop, titlePaint)

        val datePart = unlockDateMillis?.let { formatCardDate(it, locale) }
        val metaLine = if (datePart != null) "$countText · $datePart" else countText
        val metaBaseline: Float
        if (hasLine) {
            val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#475569")
                textSize = width * 0.0355f
                typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (isItalicLine(trimmedLine, locale)) Typeface.ITALIC else Typeface.NORMAL,
                )
            }
            val layout = StaticLayout.Builder.obtain(trimmedLine, 0, trimmedLine.length, linePaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.4f)
                .setIncludePad(false)
                .setMaxLines(maxLineCount.coerceIn(2, 3))
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            val lineTop = titleTop + height * 0.015f
            canvas.save()
            canvas.translate(pad, lineTop)
            layout.draw(canvas)
            canvas.restore()
            metaBaseline = (lineTop + layout.height + height * 0.036f).coerceAtMost(height - pad * 0.65f)
        } else {
            metaBaseline = titleTop + height * 0.045f
        }

        canvas.drawText(metaLine, pad, metaBaseline, metaPaint)
        canvas.drawText("TrackMe World", width - pad, metaBaseline, brandPaint)
        return out
    }

    /** Short day and month without year (e.g. "Dec 25" in en-US, "25 Dec" in en-GB), matching iOS `dMMM`. */
    fun formatCardDate(
        epochMillis: Long,
        locale: Locale,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val pattern = runCatching {
            android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM")
        }.getOrNull()?.takeIf { it.isNotBlank() && it != "dMMM" }
            ?: if (locale.country.equals("US", ignoreCase = true)) "MMM d" else "d MMM"
        return SimpleDateFormat(pattern, locale).apply {
            this.timeZone = timeZone
        }.format(Date(epochMillis))
    }
}

internal class PostcardStore(
    private val prefs: SharedPreferences,
    private val cacheDir: File,
) {
    constructor(context: Context) : this(
        prefs = context.getSharedPreferences(POSTCARD_PREFS, Context.MODE_PRIVATE),
        cacheDir = File(context.cacheDir, "postcards"),
    )

    fun seenIds(): Set<String> = prefs.getStringSet(KEY_SEEN, emptySet())?.toSet().orEmpty()

    fun markSeen(id: String) {
        val next = seenIds() + id
        prefs.edit().putStringSet(KEY_SEEN, next).apply()
    }

    fun unlockDates(): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        for ((key, value) in prefs.all) {
            if (key.startsWith(KEY_DATE_PREFIX) && value is Long && value > 0L) {
                result[key.removePrefix(KEY_DATE_PREFIX)] = value
            }
        }
        return result
    }

    fun recordUnlockIfAbsent(id: String, timestampMillis: Long) {
        val key = "$KEY_DATE_PREFIX$id"
        if (!prefs.contains(key) && timestampMillis > 0L) {
            prefs.edit().putLong(key, timestampMillis).apply()
        }
    }

    fun cachedImageFile(id: String): File = File(cacheDir, "$id.png")

    fun hasCachedImage(id: String): Boolean = cachedImageFile(id).isFile

    fun saveSnapshotDataUrl(id: String, dataUrl: String): Boolean {
        if (!dataUrl.startsWith("data:image/png;base64,")) return false
        return runCatching {
            val bytes = Base64.decode(dataUrl.substringAfter(','), Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            cacheDir.mkdirs()
            val target = cachedImageFile(id)
            val tmp = File.createTempFile("postcard-$id-", ".tmp", cacheDir)
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                }
            } finally {
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadCachedBitmap(id: String): Bitmap? {
        val file = cachedImageFile(id)
        if (!file.isFile) return null
        return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
    }

    /**
     * Loads the bundled pre-rendered picture for [id] from `world/fallback/checkpoints/<id>.webp`.
     * Never falls back to the starting-city frame for another place.
     */
    fun loadBundledCheckpointBitmap(context: Context, id: String): Bitmap? {
        if (id.isBlank() || id.contains('/') || id.contains("..")) return null
        return runCatching {
            context.assets.open("world/fallback/checkpoints/$id.webp").use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    /**
     * On the first launch with postcards, marks every already-unlocked checkpoint except the
     * newest one as seen so returning riders do not get a backlog of "New" tags.
     * Idempotent: returns `false` on subsequent calls once initialized.
     */
    fun seedExistingUnlockedIfNeeded(unlockedIds: List<String>): Boolean {
        if (prefs.getBoolean(KEY_SEEN_INITIALIZED, false)) return false
        val editor = prefs.edit().putBoolean(KEY_SEEN_INITIALIZED, true)
        val toMarkSeen = if (unlockedIds.size > 1) unlockedIds.dropLast(1) else emptyList()
        val current = seenIds()
        val next = current + toMarkSeen
        val changed = next.size != current.size
        if (changed) {
            editor.putStringSet(KEY_SEEN, next)
        }
        editor.apply()
        return changed
    }

    fun sharePostcardIntent(
        context: Context,
        state: PostcardState,
        framedBitmap: Bitmap,
        chooserTitle: String,
    ): Intent {
        val shareDir = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME).apply { mkdirs() }
        val file = File(shareDir, "postcard_${state.id}.png")
        FileOutputStream(file).use { out ->
            framedBitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, POSTCARD_SHARE_LINK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, chooserTitle)
    }

    companion object {
        private const val KEY_SEEN = "seen_ids"
        private const val KEY_SEEN_INITIALIZED = "seen_initialized"
        private const val KEY_DATE_PREFIX = "date_"
    }
}
