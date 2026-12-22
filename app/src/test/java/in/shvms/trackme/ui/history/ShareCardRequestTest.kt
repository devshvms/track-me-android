package `in`.shvms.trackme.ui.history

import android.app.Application
import android.graphics.Bitmap
import `in`.shvms.trackme.domain.export.card.ShareCardComposition
import `in`.shvms.trackme.domain.export.card.ShareCardContent
import `in`.shvms.trackme.domain.export.card.ShareCardSize
import `in`.shvms.trackme.domain.export.card.StickerArrangement
import `in`.shvms.trackme.domain.export.card.StickerKind
import `in`.shvms.trackme.domain.export.card.StickerPlacement
import `in`.shvms.trackme.domain.export.card.StickerTreatment
import `in`.shvms.trackme.domain.export.card.shareCardLink
import `in`.shvms.trackme.domain.export.template.PixelPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Save/Share are enabled only while the preview shows the current request (Codex review of #67): the
 * photo and the sticker arrangement live outside [ShareCardContent], so the content alone can't say
 * whether the preview on screen is the one that would be saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ShareCardRequestTest {
    private fun content(composition: ShareCardComposition) = ShareCardContent(
        composition = composition,
        size = ShareCardSize.SQUARE,
        title = "Morning walk",
        figures = emptyList(),
        route = null,
        placeLine = null,
        dateLine = null,
        badge = null,
        conditionLine = null,
        elevation = null,
        splits = emptyList(),
        link = shareCardLink(null),
    )

    private val none = StickerArrangement(emptyMap())
    private val moved = StickerArrangement(mapOf(StickerKind.STATS to StickerPlacement(PixelPoint(300f, 700f))))
    private fun photo() = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @Test
    fun `on stickers a moved sticker, a new style or a new photo makes the preview stale`() {
        val stickers = content(ShareCardComposition.PHOTO_STICKERS)
        val picked = photo()
        val shown = ShareCardRequest.of(stickers, picked, none)

        assertEquals(shown, ShareCardRequest.of(stickers, picked, none))
        assertNotEquals(shown, ShareCardRequest.of(stickers, picked, moved))
        assertNotEquals(shown, ShareCardRequest.of(stickers, picked, none.copy(override = StickerTreatment.DARK)))
        // A second pick decodes a new bitmap, even of the same image.
        assertNotEquals(shown, ShareCardRequest.of(stickers, photo(), none))
    }

    @Test
    fun `postcard and receipt ignore the photo and the arrangement, which they never draw`() {
        for (composition in listOf(ShareCardComposition.POSTCARD, ShareCardComposition.RECEIPT)) {
            val card = content(composition)
            assertEquals(
                ShareCardRequest.of(card, null, none),
                ShareCardRequest.of(card, photo(), moved),
            )
        }
    }
}
