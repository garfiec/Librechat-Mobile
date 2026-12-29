package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.SharedLink
import com.garfiec.librechat.core.model.exhibits.ArtifactPlace
import com.garfiec.librechat.core.model.exhibits.ChatArtifacts
import com.garfiec.librechat.core.model.exhibits.OpenArtifactPlaceRequest
import com.garfiec.librechat.core.model.exhibits.SharedArtifactAddress
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import com.garfiec.librechat.core.model.request.CreateShareRequest
import com.garfiec.librechat.core.model.request.ForkSharedConversationRequest
import com.garfiec.librechat.core.model.request.UpdateShareRequest
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import com.garfiec.librechat.core.model.response.ForkConversationResponse
import com.garfiec.librechat.core.model.response.ShareLinkLookup
import com.garfiec.librechat.core.model.response.SharedConversationSnapshot
import com.garfiec.librechat.core.model.response.SharedLinksResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.path

class ShareApi constructor(
    private val client: HttpClient,
) {
    /** GET /api/share — one page of the caller's links. A [search] past 256 characters is a 400. */
    suspend fun getSharedLinks(
        cursor: String? = null,
        sortBy: String? = null,
        sortDirection: String? = null,
        search: String? = null,
        isPublic: Boolean? = null,
    ): SharedLinksResponse =
        client.get {
            url { path("api/share") }
            parameter("cursor", cursor)
            parameter("pageSize", 25)
            parameter("sortBy", sortBy)
            parameter("sortDirection", sortDirection)
            parameter("search", search)
            // Older backends (< 0.8.7) filter the route on `isPublic`, defaulting to false when
            // absent — so the param must be sent explicitly there. Ktor omits null parameters.
            parameter("isPublic", isPublic)
        }.body()

    /**
     * The caller's live share link for a conversation, if any. Present on every supported backend
     * (0.8.4 onward); the web client reads it before offering to create one. Its `_id` is the
     * link's ACL resource id, which the list does not carry.
     */
    suspend fun getShareLink(conversationId: String): ShareLinkLookup =
        client.get {
            url { path("api/share/link/$conversationId") }
        }.body()

    /**
     * Mints a new link. 409 `SHARE_EXISTS` while a live one exists; see [getShareLink].
     *
     * [snapshotFiles] null is omitted, which the route reads as "include files". 400
     * `TARGET_MESSAGE_NOT_FOUND` when [targetMessageId] isn't saved yet, `NO_MESSAGES` when there
     * is nothing to share, and a content-filter 400 when the server's filter refuses the chat.
     */
    suspend fun createShareLink(
        conversationId: String,
        targetMessageId: String? = null,
        snapshotFiles: Boolean? = null,
        includeArtifacts: Boolean? = null,
    ): SharedLink =
        client.post {
            url { path("api/share/$conversationId") }
            setBody(CreateShareRequest(targetMessageId, snapshotFiles, includeArtifacts))
        }.body()

    /**
     * GET /api/share/link/:conversationId/artifacts (0.9.0-rc1): how many library artifacts the
     * chat shows up to [targetMessageId], and how many of them the caller may share with a link.
     */
    suspend fun getChatArtifacts(conversationId: String, targetMessageId: String?): ChatArtifacts =
        client.get {
            url { path("api/share/link/$conversationId/artifacts") }
            parameter("targetMessageId", targetMessageId)
        }.body()

    /**
     * PATCH /api/share/:shareId — re-publishes the link against the conversation's current state.
     *
     * **Not a visibility toggle, and not a refresh.** From v0.8.8-rc1 the `shareId` is stable
     * across a re-publish and the link keeps working; what changes is the content behind it.
     * Earlier servers mint a new id and orphan the URL already handed out.
     *
     * Requires the **SHARED_LINKS CREATE** permission — re-scoping a link re-publishes
     * conversation content, so revoking CREATE has to stop updates too. `DELETE` on this route
     * stays ungated, so a role that may no longer re-publish may still revoke. A role with
     * `SHARED_LINKS.USE` but not `CREATE` gets 403 here where it previously succeeded.
     *
     * [request] must carry the link's stored file choice (see [UpdateShareRequest]). A link that
     * is gone answers 404 with no body.
     */
    suspend fun updateShareLink(shareId: String, request: UpdateShareRequest): SharedLink =
        client.patch {
            url { path("api/share/$shareId") }
            setBody(request)
        }.body()

    /** Revokes a link. 404 when it is already gone. Never permission-gated. */
    suspend fun deleteShareLink(shareId: String) {
        client.delete {
            url { path("api/share/$shareId") }
        }
    }

    /**
     * GET /api/share/:shareId — the shared conversation as a viewer sees it. 404 with no body
     * when the link is gone, 429 past the share-view rate limit, and a content-filter 400 when
     * the server's filter now refuses the content.
     */
    suspend fun getSharedSnapshot(shareId: String, projectId: String? = null): SharedConversationSnapshot =
        client.get {
            url { path(sharedChatPath(shareId, projectId)) }
        }.body()

    /**
     * GET /api/share/:shareId/files/:fileId — one file of a shared conversation, as a viewer may
     * read it: only files the link snapshotted (404 otherwise, and when the link excludes files or
     * the original is gone). A file whose source is `text` comes back as its extracted text,
     * `text/plain`. The owner's `/api/files/download/...` route refuses a viewer; this one checks
     * the share's own ACL.
     */
    suspend fun downloadSharedFile(shareId: String, fileId: String, projectId: String? = null): ByteArray =
        client.get {
            url { path("${sharedChatPath(shareId, projectId)}/files/$fileId") }
        }.body()

    /**
     * GET /api/share/:shareId/files/:fileId/preview: [FilesApi.getFilePreview] for a file of a shared
     * conversation, read live, as its snapshot keeps the status the file had when it was shared.
     */
    suspend fun getSharedFilePreview(shareId: String, fileId: String, projectId: String? = null): FilePreviewResponse =
        client.get {
            url { path("${sharedChatPath(shareId, projectId)}/files/$fileId/preview") }
        }.body()

    /**
     * Copies a shared conversation into the caller's own account so they can continue it
     * (v0.8.8 line, #13714).
     *
     * Not the same route as `POST /api/convos/fork`, and not reachable through it: that one
     * forks a conversation the caller already owns, this one forks from a share link under the
     * share's own ACL (`canAccessSharedLink`), which is how a recipient who owns nothing gets a
     * copy. It requires a signed-in caller and is rate-limited per IP and per user (429).
     *
     * [targetMessageIndex] is the index, in the snapshot's `messages`, of the tip of the branch
     * to copy; the server copies the direct path to it. [shareRevision] is the snapshot's
     * `updatedAt`: the server refuses a link updated since with 409 `SHARE_REVISION_MISMATCH`,
     * and IGNORES the index without one, copying the whole share. The response is the same
     * `{conversation, messages}` pair the owner-side fork returns.
     */
    suspend fun forkSharedConversation(
        shareId: String,
        targetMessageIndex: Int? = null,
        shareRevision: String? = null,
        projectId: String? = null,
    ): ForkConversationResponse =
        client.post {
            url { path(if (projectId == null) "api/share/$shareId/fork" else "${sharedChatPath(shareId, projectId)}/continue") }
            withToolCallPreviews()
            setBody(ForkSharedConversationRequest(targetMessageIndex, shareRevision))
        }.body()

    /**
     * The signed address of an artifact read through a shared chat or a public link (0.9.0-rc1).
     * 404 for every reason it can't be read. A public link is opened without the session.
     */
    suspend fun getSharedArtifact(source: SharedArtifactSource): SharedArtifactAddress =
        client.get {
            url {
                when (source) {
                    is SharedArtifactSource.Chat ->
                        share(source.shareId, "artifacts", source.artifactId, "versions", source.version.toString())
                    is SharedArtifactSource.PublicLink -> share("artifact", source.linkId)
                }
            }
        }.body()

    /** What a reader of [source] may see in the place of its page that holds [ticket] (0.9.0-rc1). */
    suspend fun openSharedPlace(source: SharedArtifactSource, ticket: String): ArtifactPlace =
        client.post {
            url {
                when (source) {
                    is SharedArtifactSource.Chat -> share(source.shareId, "artifacts", "embeds")
                    is SharedArtifactSource.PublicLink -> share("artifact", source.linkId, "embeds")
                }
            }
            setBody(OpenArtifactPlaceRequest(ticket))
        }.body()

    private fun URLBuilder.share(vararg segments: String) {
        appendPathSegments(listOf("api", "share") + segments, encodeSlash = true)
    }

    /**
     * Where a shared chat is read: its link, or, with [projectId], the project it is shared with
     * (v0.9.0-rc1), whose routes answer the same snapshot, files and copy under the project's ACL.
     * A project chat's copy is `continue`, refused with 409 `changing` after an update.
     */
    private fun sharedChatPath(shareId: String, projectId: String?): String =
        if (projectId == null) "api/share/$shareId" else "api/projects/$projectId/chats/$shareId"
}
