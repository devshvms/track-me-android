package `in`.shvms.trackme.ui.history

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.analytics.ExportArtifactKind
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.export.ComparisonImageExporter
import `in`.shvms.trackme.domain.export.GPXExporterImpl
import `in`.shvms.trackme.domain.export.NativeSnapshotImageExporterImpl
import `in`.shvms.trackme.domain.export.template.ExportTemplateId
import `in`.shvms.trackme.domain.stats.WeeklyRecap
import `in`.shvms.trackme.ui.home.WeeklyRecapCardRenderer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportShareIntentsTest {

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Before
    @After
    fun resetFileProviderPathCache() {
        // Robolectric gives each @Test its own temp cacheDir while FileProvider statically caches
        // PathStrategy per authority across tests sharing a sandbox. Re-attaching clears sCache.
        FileProvider().attachInfo(
            context,
            android.content.pm.ProviderInfo().apply {
                authority = "${context.packageName}.provider"
                packageName = context.packageName
                grantUriPermissions = true
            },
        )
    }

    private fun sampleRide(): RideWithPoints {
        val now = 1_765_000_000_000L
        return RideWithPoints(
            ride = RideEntity(
                id = 42L,
                startTime = now,
                endTime = now + 120_000L,
                title = "Morning Ridge",
                persona = "BIKE_DRIVE",
            ),
            points = listOf(
                GPSPointEntity(
                    rideId = 42L,
                    latitude = 30.3165,
                    longitude = 78.0322,
                    altitude = 640.0,
                    accuracy = 4.0f,
                    speed = 11.0f,
                    timestamp = now,
                    isPaused = false,
                ),
                GPSPointEntity(
                    rideId = 42L,
                    latitude = 30.3205,
                    longitude = 78.0398,
                    altitude = 685.0,
                    accuracy = 4.0f,
                    speed = 12.5f,
                    timestamp = now + 60_000L,
                    isPaused = false,
                ),
            ),
        )
    }

    private fun assertChooserSharesFile(
        file: File,
        kind: ExportArtifactKind,
        expectedMimeType: String,
    ) {
        val exportsRoot = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME)
        assertEquals(exportsRoot.canonicalPath, file.parentFile?.canonicalPath)
        assertTrue(file.exists())

        val expectedUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        assertEquals("content", expectedUri.scheme)
        assertEquals("${context.packageName}.provider", expectedUri.authority)
        assertTrue("Expected /exports/ path, got ${expectedUri.path}", expectedUri.path?.startsWith("/exports/") == true)

        val chooser = buildExportShareChooserIntent(
            context = context,
            file = file,
            kind = kind,
            chooserTitle = "Share",
        )
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertTrue((chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        @Suppress("DEPRECATION")
        val target = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals(Intent.ACTION_SEND, target!!.action)
        assertEquals(expectedMimeType, target.type)
        assertTrue((target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        @Suppress("DEPRECATION")
        val streamUri = target.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
        assertEquals(expectedUri, streamUri)
        assertNotNull(target.clipData)
        assertEquals(1, target.clipData!!.itemCount)
        assertEquals(expectedUri, target.clipData!!.getItemAt(0).uri)
    }

    @Test
    fun allExportProducers_writeInsideProviderPathAndBuildValidChooser() = runBlocking {
        val ride = sampleRide()
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val createdFiles = mutableListOf<File>()
        try {
            val recapFile = WeeklyRecapCardRenderer.writePng(context, bitmap, "2026-W50")
            createdFiles += recapFile
            assertChooserSharesFile(recapFile, ExportArtifactKind.IMAGE, "image/png")

            val templateFile = writeTemplatePng(context, bitmap, ride.ride.id, ExportTemplateId.TRACE)
            createdFiles += templateFile
            assertChooserSharesFile(templateFile, ExportArtifactKind.IMAGE, "image/png")

            val stickerFile = writeTemplatePng(context, bitmap, ride.ride.id, ExportTemplateId.STICKER)
            createdFiles += stickerFile
            assertChooserSharesFile(stickerFile, ExportArtifactKind.STICKER, "image/png")

            val comparisonFile = ComparisonImageExporter(
                overlay = comparisonOverlayPlan(
                    StatsOverlayStyle.BottomBar, showLegend = true, prepareComparisonRoutes(listOf(ride)), "Ride", bitmap.width, bitmap.height,
                ),
                darkTheme = true,
                typeface = Typeface.DEFAULT,
            ).export(bitmap, context)
            createdFiles += comparisonFile
            assertChooserSharesFile(comparisonFile, ExportArtifactKind.IMAGE, "image/png")

            val nativeFile = NativeSnapshotImageExporterImpl().export(
                rideWithPoints = ride,
                ratioWidth = 1,
                ratioHeight = 1,
                context = context,
                mapSnapshot = bitmap,
            )
            createdFiles += nativeFile
            assertChooserSharesFile(nativeFile, ExportArtifactKind.IMAGE, "image/png")

            val gpxFile = GPXExporterImpl().export(ride, context)
            createdFiles += gpxFile
            val gpxUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", gpxFile)
            assertTrue(gpxUri.path?.startsWith("/exports/") == true)

            val replayDir = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME).apply { mkdirs() }
            val replayVideoFile = File(replayDir, "TrackMe_Replay_test.mp4").apply {
                writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18))
            }
            createdFiles += replayVideoFile
            assertChooserSharesFile(replayVideoFile, ExportArtifactKind.VIDEO, "video/mp4")
        } finally {
            bitmap.recycle()
            createdFiles.forEach { it.delete() }
        }
    }

    @Test
    fun weeklyRecapCardRenderer_shareRecapCard_usesProviderUriThroughWritePng() {
        val recap = WeeklyRecap(
            weekKey = "2026-W50",
            weekStartEpochDay = 20795L,
            rideCount = 3,
            distanceMeters = 18_500.0,
            streakWeeks = 2,
        )
        val bitmap = WeeklyRecapCardRenderer.render(
            context = context,
            recap = recap,
            strings = `in`.shvms.trackme.ui.localization.getAppStrings("en"),
            imperial = false,
            widthPx = 270,
        )
        val file = try {
            WeeklyRecapCardRenderer.writePng(context, bitmap, recap.weekKey)
        } finally {
            bitmap.recycle()
        }
        try {
            assertChooserSharesFile(file, ExportArtifactKind.IMAGE, "image/png")
        } finally {
            file.delete()
        }
    }
}
