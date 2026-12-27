package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.domain.group.GroupInviteLink
import `in`.shvms.trackme.data.crypto.GroupCrypto

/**
 * SCOPE_1.9.8 §14 — unified Live ride deep-link parser & builder.
 *
 * Accepts:
 * - `https://trackme.shvms.in/live/<sessionId>#<inviteToken>` (Watch + Join)
 * - `https://trackme.shvms.in/live/<sessionId>` (Watch only)
 * - `trackme://live/<sessionId>#<inviteToken>` or `trackme://live?sessionId=<id>` (+ `EXTRA_TOKEN`)
 * - Legacy `https://trackme.shvms.in/g#<token>` or `trackme://group?...` (Join via `/g`)
 * - `live_share_started` FCM payload (`sessionId`, never carries invite token)
 *
 * Security invariant: invite tokens travel ONLY in `#fragment` or intent extras, never query/path.
 */
data class LiveRideDeepLink(
    val sessionId: String? = null,
    val inviteToken: String? = null,
    val joinCode: String? = null,
    val isLegacyGroupLink: Boolean = false,
) {
    val canWatch: Boolean get() = !sessionId.isNullOrBlank()
    val canJoin: Boolean get() = !inviteToken.isNullOrBlank() || !joinCode.isNullOrBlank()
}

object LiveRideLink {
    private val tokenPattern = Regex("^[A-Za-z0-9_-]{22}$")

    fun parse(
        uriString: String?,
        fragment: String? = null,
        queryCode: String? = null,
        extraToken: String? = null,
        extraCode: String? = null,
        extraSessionId: String? = null,
        extraType: String? = null,
        extraShareUrl: String? = null,
    ): LiveRideDeepLink? {
        // 1. Check for session-bearing `/live/...` link or push notification.
        val liveLink = LiveShareLink.parse(
            uriString = uriString,
            extraSessionId = extraSessionId,
            extraType = extraType,
            extraShareUrl = extraShareUrl,
        )
        if (liveLink is LiveShareDeepLink.Session) {
            // Preserve valid invite token from fragment or extra if present; malformed fragments are
            // ignored so Watch still works (live-ride-contract.md).
            val rawFragment = fragment?.takeIf { it.isNotBlank() }
                ?: uriString?.substringAfter('#', "")?.takeIf { it.isNotBlank() }
                ?: extraShareUrl?.substringAfter('#', "")?.takeIf { it.isNotBlank() }
            val validToken = listOf(extraToken, rawFragment)
                .mapNotNull { it?.trim() }
                .firstOrNull { tokenPattern.matches(it) }
            val validCode = GroupInviteLink.parse(
                uriString = uriString,
                fragment = null,
                queryCode = queryCode,
                extraToken = null,
                extraCode = extraCode,
            )?.code
            return LiveRideDeepLink(
                sessionId = liveLink.sessionId,
                inviteToken = validToken,
                joinCode = validCode,
                isLegacyGroupLink = false,
            )
        }

        // 2. Fallback to legacy `/g` or `trackme://group` invite.
        val groupInvite = GroupInviteLink.parse(
            uriString = uriString,
            fragment = fragment,
            queryCode = queryCode,
            extraToken = extraToken,
            extraCode = extraCode,
        )
        if (groupInvite != null) {
            return LiveRideDeepLink(
                sessionId = null,
                inviteToken = groupInvite.token,
                joinCode = groupInvite.code,
                isLegacyGroupLink = true,
            )
        }

        return null
    }

    fun buildShareUrl(
        sessionId: String,
        inviteToken: String? = null,
        baseUrl: String = AppConfig.LIVE_SHARE_BASE_URL,
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        val validToken = inviteToken?.trim()?.takeIf { tokenPattern.matches(it) }
        return if (validToken != null) {
            "$cleanBase/live/$sessionId#$validToken"
        } else {
            "$cleanBase/live/$sessionId"
        }
    }

    fun isValidToken(token: String?): Boolean =
        token != null && tokenPattern.matches(token.trim())

    /**
     * True only for a session link (`/live/<sessionId>#<token>`) carrying a valid join token.
     * Watch-only links (`/live/<sessionId>`, TASK-468 E1) and legacy `/g` links return false.
     */
    fun carriesJoinToken(link: String?): Boolean {
        val raw = link?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val withoutFragment = raw.substringBefore('#')
        val pathIndex = withoutFragment.indexOf("/live/")
        if (pathIndex < 0) return false
        val sessionId = withoutFragment.substring(pathIndex + "/live/".length).substringBefore('?').trim('/')
        if (sessionId.isEmpty()) return false
        if (!raw.contains('#')) return false
        val fragment = raw.substringAfter('#').trim()
        return tokenPattern.matches(fragment)
    }

    fun normalizeCodeOrNull(raw: String?): String? =
        raw?.let { GroupCrypto.normalizeJoinCode(it) }
}
