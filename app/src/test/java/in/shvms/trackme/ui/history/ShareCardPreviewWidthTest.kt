package `in`.shvms.trackme.ui.history

import android.app.Application
import `in`.shvms.trackme.domain.export.card.ShareCardComposition
import `in`.shvms.trackme.domain.export.card.ShareCardContent
import `in`.shvms.trackme.domain.export.card.ShareCardSize
import `in`.shvms.trackme.domain.export.card.shareCardLink
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TASK-447: the Share Studio preview showed the postcard's brand chip bottom-right, over the route's
 * end, while the saved image centred it. The map snapshot's Google logo has a fixed size in screen
 * pixels, so a postcard only lays out like the saved image when it is drawn at the export width.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ShareCardPreviewWidthTest {
    private fun content(composition: ShareCardComposition, size: ShareCardSize) = ShareCardContent(
        composition = composition,
        size = size,
        title = "Evening run",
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

    @Test
    fun `a postcard preview is drawn at the export width, whatever the screen offers`() {
        for (size in ShareCardSize.entries) {
            for (display in listOf(548, 720, 1440)) {
                assertEquals(
                    "$size at $display px",
                    size.canvas.widthPx,
                    shareCardPreviewRenderWidth(content(ShareCardComposition.POSTCARD, size), display),
                )
            }
        }
    }

    @Test
    fun `receipts and stickers keep the on-screen width`() {
        for (composition in listOf(ShareCardComposition.RECEIPT, ShareCardComposition.PHOTO_STICKERS)) {
            assertEquals(composition.name, 548, shareCardPreviewRenderWidth(content(composition, ShareCardSize.STORY), 548))
        }
    }
}
