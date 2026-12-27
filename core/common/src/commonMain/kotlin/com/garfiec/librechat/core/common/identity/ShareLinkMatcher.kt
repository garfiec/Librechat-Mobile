package com.garfiec.librechat.core.common.identity

data class ParsedShareLink(
    /** The deployment the link lives on, subpath included: `https://host/librechat`. */
    val serverUrl: String,
    val shareId: String,
)

data class ShareLinkAccount(val accountId: String, val serverUrl: String)

/** A link the in-app viewer can open: [shareId] on [accountId]'s server. */
data class ShareLinkTarget(val shareId: String, val accountId: String)

/**
 * Recognises a LibreChat shared-chat link, `<server>/share/<shareId>`, and finds the account it
 * belongs to.
 *
 * The server half may carry a subpath (`https://host/librechat/share/<id>`): a deployment under a
 * subpath is a different server from the host root, so a link matches an account only when the two
 * normalize to the same deployment ([normalizeServerUrl] on both sides, after [cleanServerUrl] on
 * the stored one). The link format mirrors web's `buildShareLinkUrl` and its `share/:shareId` route
 * (scripts/mirrors.json `share-url-format`, `share-link-route`).
 */
object ShareLinkMatcher {

    /**
     * [url] as a shared-chat link, or null when it is not one: not http(s), no host, or a path
     * that does not end in `/share/<id>` (one segment, an optional trailing slash). Query and
     * fragment are ignored. Surrounding whitespace is trimmed, but anything else around the link
     * (a second word, a second link) makes it not one.
     */
    fun parse(url: String): ParsedShareLink? =
        parseWebIdLink(url, SHARE_SEGMENT)?.let { ParsedShareLink(serverUrl = it.serverUrl, shareId = it.id) }

    /**
     * The first of [accounts] whose server [url] is a shared-chat link on, or null when [url] is
     * not a link or no account's server matches. [accounts] is in the caller's order of preference
     * (the active account first), since two accounts can sit on one server.
     */
    fun match(url: String, accounts: List<ShareLinkAccount>): ShareLinkTarget? {
        val link = parse(url) ?: return null
        val linkServer = normalizedOrNull(link.serverUrl) ?: return null
        val account = accounts.firstOrNull { normalizedOrNull(cleanServerUrl(it.serverUrl)) == linkServer }
            ?: return null
        return ShareLinkTarget(shareId = link.shareId, accountId = account.accountId)
    }

    private const val SHARE_SEGMENT = "/share/"
}
