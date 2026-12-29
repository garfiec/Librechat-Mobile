package com.garfiec.librechat.core.common.identity

data class ParsedShareLink(
    /** The deployment the link lives on, subpath included: `https://host/librechat`. */
    val serverUrl: String,
    /** The chat's `shareId`, or the `linkId` of an artifact's public link. */
    val shareId: String,
    val isArtifact: Boolean = false,
)

data class ShareLinkAccount(val accountId: String, val serverUrl: String)

/** A link the in-app viewer can open: [shareId] on [accountId]'s server. */
data class ShareLinkTarget(val shareId: String, val accountId: String, val isArtifact: Boolean = false)

/**
 * Recognises a LibreChat shared-chat link, `<server>/share/<shareId>`, or an artifact's public link,
 * `<server>/share/artifact/<linkId>`, and finds the account it belongs to.
 *
 * The server half may carry a subpath (`https://host/librechat/share/<id>`): a deployment under a
 * subpath is a different server from the host root, so a link matches an account only when the two
 * normalize to the same deployment ([normalizeServerUrl] on both sides, after [cleanServerUrl] on
 * the stored one). The link format mirrors web's `buildShareLinkUrl` and its `share/:shareId` route
 * (scripts/mirrors.json `share-url-format`, `share-link-route`).
 */
object ShareLinkMatcher {

    /**
     * [url] as a shared link, or null when it is not one: not http(s), no host, or a path that does
     * not end in `/share/<id>` or `/share/artifact/<id>` (one segment, an optional trailing slash). Query and
     * fragment are ignored. Surrounding whitespace is trimmed, but anything else around the link
     * (a second word, a second link) makes it not one.
     */
    fun parse(url: String): ParsedShareLink? =
        parseWebIdLink(url, SHARE_SEGMENT)?.let { ParsedShareLink(serverUrl = it.serverUrl, shareId = it.id) }
            ?: parseWebIdLink(url, ARTIFACT_SEGMENT)
                ?.let { ParsedShareLink(serverUrl = it.serverUrl, shareId = it.id, isArtifact = true) }

    /**
     * The first of [accounts] whose server [url] is a shared link on, or null when [url] is
     * not a link or no account's server matches. [accounts] is in the caller's order of preference
     * (the active account first), since two accounts can sit on one server.
     */
    fun match(url: String, accounts: List<ShareLinkAccount>): ShareLinkTarget? {
        val link = parse(url) ?: return null
        val linkServer = normalizedOrNull(link.serverUrl) ?: return null
        val account = accounts.firstOrNull { normalizedOrNull(cleanServerUrl(it.serverUrl)) == linkServer }
            ?: return null
        return ShareLinkTarget(shareId = link.shareId, accountId = account.accountId, isArtifact = link.isArtifact)
    }

    private const val SHARE_SEGMENT = "/share/"
    private const val ARTIFACT_SEGMENT = "/share/artifact/"
}
