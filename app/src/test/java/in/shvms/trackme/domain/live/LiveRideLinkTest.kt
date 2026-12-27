package `in`.shvms.trackme.domain.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRideLinkTest {

    private val validToken = "AbCdEfGhIjKlMnOpQrStUv"

    @Test
    fun `parses coupled https live link with invite token in fragment`() {
        val parsed = LiveRideLink.parse("https://trackme.shvms.in/live/sess_1234#$validToken")
        assertEquals(
            LiveRideDeepLink(
                sessionId = "sess_1234",
                inviteToken = validToken,
                joinCode = null,
                isLegacyGroupLink = false,
            ),
            parsed,
        )
        assertTrue(parsed!!.canWatch)
        assertTrue(parsed.canJoin)
    }

    @Test
    fun `malformed fragment leaves Watch intact and disables Join`() {
        val parsed = LiveRideLink.parse("https://trackme.shvms.in/live/sess_1234#bad_token")
        assertEquals("sess_1234", parsed?.sessionId)
        assertNull(parsed?.inviteToken)
        assertTrue(parsed!!.canWatch)
        assertFalse(parsed.canJoin)
    }

    @Test
    fun `parses custom scheme live link with extraToken`() {
        val parsed = LiveRideLink.parse(
            uriString = "trackme://live/sess_5678",
            extraToken = validToken,
        )
        assertEquals("sess_5678", parsed?.sessionId)
        assertEquals(validToken, parsed?.inviteToken)
        assertTrue(parsed!!.canWatch)
        assertTrue(parsed.canJoin)
    }

    @Test
    fun `parses legacy slash-g link into LiveRideDeepLink`() {
        val parsed = LiveRideLink.parse("https://trackme.shvms.in/g#$validToken")
        assertEquals(
            LiveRideDeepLink(
                sessionId = null,
                inviteToken = validToken,
                joinCode = null,
                isLegacyGroupLink = true,
            ),
            parsed,
        )
        assertFalse(parsed!!.canWatch)
        assertTrue(parsed.canJoin)
    }

    @Test
    fun `parses trusted watcher push without token as watch-only`() {
        val parsed = LiveRideLink.parse(
            uriString = null,
            extraSessionId = "push_sess_99",
            extraType = "live_share_started",
        )
        assertEquals("push_sess_99", parsed?.sessionId)
        assertNull(parsed?.inviteToken)
        assertTrue(parsed!!.canWatch)
        assertFalse(parsed.canJoin)
    }

    @Test
    fun `buildShareUrl embeds valid invite token only in fragment`() {
        assertEquals(
            "https://trackme.shvms.in/live/sess_1#$validToken",
            LiveRideLink.buildShareUrl("sess_1", validToken),
        )
        assertEquals(
            "https://trackme.shvms.in/live/sess_1",
            LiveRideLink.buildShareUrl("sess_1", "invalid"),
        )
    }

    @Test
    fun `carriesJoinToken accepts only live session links with valid fragment token`() {
        assertTrue(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/sess_1#$validToken"))
        assertTrue(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/sess_1?ref=wa#$validToken"))
        assertFalse(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/sess_1"))
        assertFalse(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/sess_1?foo=bar"))
        assertFalse(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/#$validToken"))
        assertFalse(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/g#$validToken"))
        assertFalse(LiveRideLink.carriesJoinToken("https://trackme.shvms.in/live/sess_1#short"))
        assertFalse(LiveRideLink.carriesJoinToken(""))
        assertFalse(LiveRideLink.carriesJoinToken(null))
    }
}
