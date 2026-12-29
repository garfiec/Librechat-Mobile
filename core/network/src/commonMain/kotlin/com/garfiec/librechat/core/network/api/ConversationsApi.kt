package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.ConversationImportJob
import com.garfiec.librechat.core.model.ConversationImportJobResponse
import com.garfiec.librechat.core.model.ConversationImportSummary
import com.garfiec.librechat.core.model.ConversationListFilters
import com.garfiec.librechat.core.model.asFullDocument
import com.garfiec.librechat.core.model.background.BackgroundTaskCancelRequest
import com.garfiec.librechat.core.model.background.BackgroundTaskCancelResponse
import com.garfiec.librechat.core.model.background.BackgroundTaskIndex
import com.garfiec.librechat.core.model.code.CodeApprovalModeRequest
import com.garfiec.librechat.core.model.files.FileExclusionRequest
import com.garfiec.librechat.core.model.files.FileExclusionResponse
import com.garfiec.librechat.core.model.request.ArchiveConversationArg
import com.garfiec.librechat.core.model.request.ArchiveConversationRequest
import com.garfiec.librechat.core.model.request.ConvoClearArg
import com.garfiec.librechat.core.model.request.ConvoClearBody
import com.garfiec.librechat.core.model.request.ConvoDeleteArg
import com.garfiec.librechat.core.model.request.ConvoDeleteBody
import com.garfiec.librechat.core.model.request.ConvoDeleteResponse
import com.garfiec.librechat.core.model.request.ConvoPinArg
import com.garfiec.librechat.core.model.request.ConvoPinBody
import com.garfiec.librechat.core.model.request.ConvoSeenArg
import com.garfiec.librechat.core.model.request.ConvoSeenBody
import com.garfiec.librechat.core.model.request.ConvoUnreadArg
import com.garfiec.librechat.core.model.request.ConvoUnreadBody
import com.garfiec.librechat.core.model.request.ConvoUpdateArg
import com.garfiec.librechat.core.model.request.ConvoUpdateBody
import com.garfiec.librechat.core.model.request.DuplicateConversationRequest
import com.garfiec.librechat.core.model.request.ForkConversationRequest
import com.garfiec.librechat.core.model.response.ArchiveAllConversationsResponse
import com.garfiec.librechat.core.model.response.ConversationListResponse
import com.garfiec.librechat.core.model.response.ConvoSeenResponse
import com.garfiec.librechat.core.model.response.ConvoUnreadResponse
import com.garfiec.librechat.core.model.response.DuplicateConversationResponse
import com.garfiec.librechat.core.model.response.ForkConversationResponse
import com.garfiec.librechat.core.model.response.GenerateTitleResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLPathPart
import io.ktor.http.path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ConversationsApi constructor(
    private val client: HttpClient,
) {
    suspend fun getConversations(
        cursor: String? = null,
        limit: Int = 25,
        isArchived: Boolean = false,
        tags: List<String>? = null,
        search: String? = null,
        sortBy: String? = null,
        sortDirection: String? = null,
        projectId: String? = null,
        filters: ConversationListFilters = ConversationListFilters.None,
        pinned: Boolean = false,
    ): ConversationListResponse =
        client.get {
            url { path("api/convos") }
            parameter("cursor", cursor)
            parameter("limit", limit)
            parameter("isArchived", isArchived)
            // v0.8.7: filter by Chat Project. Accepts a project id or the literal "unassigned".
            projectId?.let { parameter("projectId", it) }
            // Upstream's route handler reads req.query.tags directly, so we send
            // repeated `tags=value` params rather than PHP-style `tags[]=value`.
            tags?.forEach { tag -> parameter("tags", tag) }
            search?.let { parameter("search", it) }
            sortBy?.let { parameter("sortBy", it) }
            sortDirection?.let { parameter("sortDirection", it) }
            appendFilters(filters)
            // v0.8.8-rc2: pinned chats only. An older server ignores the param and lists everything.
            if (pinned) parameter("pinned", true)
        }.body()

    /**
     * v0.8.9-rc1 list facets. Dates go as ISO 8601 instants; `endpoints` repeats like `tags`; the
     * two flags are sent only when on, since an explicit `false` filters nothing. Filter [tags]
     * join any caller-supplied ones.
     */
    private fun HttpRequestBuilder.appendFilters(filters: ConversationListFilters) {
        filters.updatedAfter?.let { parameter("updatedAfter", it.toString()) }
        filters.createdAfter?.let { parameter("createdAfter", it.toString()) }
        filters.endpoints.forEach { parameter("endpoints", it) }
        if (filters.hasFiles) parameter("hasFiles", "true")
        if (filters.sharedOnly) parameter("sharedOnly", "true")
        filters.tags.forEach { parameter("tags", it) }
    }

    /**
     * `POST /api/convos/seen` (v0.8.9-rc1): the user caught up with the reply stamped
     * [lastResponseAt]. Server-stamped and idempotent; it never touches `updatedAt`.
     */
    suspend fun markSeen(conversationId: String, lastResponseAt: String): ConvoSeenResponse =
        client.post {
            url { path("api/convos/seen") }
            setBody(ConvoSeenBody(arg = ConvoSeenArg(conversationId = conversationId, lastResponseAt = lastResponseAt)))
        }.body()

    /** `POST /api/convos/unread` (v0.8.9-rc1): flags the chat unread again for this user. */
    suspend fun markUnread(conversationId: String): ConvoUnreadResponse =
        client.post {
            url { path("api/convos/unread") }
            setBody(ConvoUnreadBody(arg = ConvoUnreadArg(conversationId = conversationId)))
        }.body()

    /**
     * The full conversation document. Stamped [asFullDocument], since only here does a missing code
     * field mean "none" rather than "not projected", and [Conversation.provisional] when the answer is
     * marked `no-store`.
     */
    suspend fun getConversation(conversationId: String): Conversation =
        checkNotNull(fetchConversation(conversationId, ifSaved = false))

    /**
     * [getConversation] with `?missing=empty` (0.9.0-rc1): a chat the server has not saved yet
     * (its first run starts before its record is written) answers 204, returned as null, not 404.
     */
    suspend fun getConversationIfSaved(conversationId: String): Conversation? =
        fetchConversation(conversationId, ifSaved = true)

    private suspend fun fetchConversation(conversationId: String, ifSaved: Boolean): Conversation? {
        val response = client.get {
            url { path("api/convos/$conversationId") }
            if (ifSaved) parameter("missing", "empty")
        }
        if (ifSaved && response.status == HttpStatusCode.NoContent) return null
        val conversation = response.body<Conversation>().asFullDocument()
        val noStore = response.headers.getAll(HttpHeaders.CacheControl).orEmpty()
            .flatMap { it.split(',') }
            .any { it.trim().equals("no-store", ignoreCase = true) }
        return if (noStore) conversation.copy(provisional = true) else conversation
    }

    suspend fun updateTitle(conversationId: String, title: String): Conversation =
        client.post {
            url { path("api/convos/update") }
            setBody(
                ConvoUpdateBody(
                    arg = ConvoUpdateArg(
                        conversationId = conversationId,
                        title = title,
                    ),
                ),
            )
        }.body()

    suspend fun archive(conversationId: String, isArchived: Boolean): Conversation =
        client.post {
            url { path("api/convos/archive") }
            setBody(
                ArchiveConversationRequest(
                    arg = ArchiveConversationArg(
                        conversationId = conversationId,
                        isArchived = isArchived,
                    ),
                ),
            )
        }.body()

    /**
     * `POST /api/convos/archive/all` (v0.8.8-rc2) — archives every conversation the caller can
     * currently see. Takes no body: unlike the other convo mutations it reads nothing off `arg`.
     */
    suspend fun archiveAll(): ArchiveAllConversationsResponse =
        client.post {
            url { path("api/convos/archive/all") }
        }.body()

    suspend fun pin(conversationId: String, pinned: Boolean): Conversation =
        client.post {
            url { path("api/convos/pin") }
            setBody(
                ConvoPinBody(
                    arg = ConvoPinArg(
                        conversationId = conversationId,
                        pinned = pinned,
                    ),
                ),
            )
        }.body()

    /** Whether files are still moving to Trash; always false without [trashFiles]. */
    suspend fun deleteConversation(conversationId: String, trashFiles: Boolean = false): Boolean {
        val response = client.delete {
            url { path("api/convos") }
            setBody(
                ConvoDeleteBody(
                    arg = ConvoDeleteArg(
                        conversationId = conversationId,
                        trashFiles = true.takeIf { trashFiles },
                    ),
                ),
            )
        }
        return trashFiles && response.body<ConvoDeleteResponse>().filesPending
    }

    /** Same answer as [deleteConversation]. */
    suspend fun deleteAllConversations(trashFiles: Boolean = false): Boolean {
        val response = client.delete {
            url { path("api/convos/all") }
            if (trashFiles) setBody(ConvoClearBody(ConvoClearArg(trashFiles = true)))
        }
        return trashFiles && response.body<ConvoDeleteResponse>().filesPending
    }

    /** The legacy import: written at once, answering how many were imported and how many failed. */
    suspend fun importConversations(
        fileBytes: ByteArray,
        filename: String,
        contentType: String = "application/json",
    ): ConversationImportSummary =
        client.submitFormWithBinaryData(formData = exportForm(fileBytes, filename, contentType)) {
            url { path("api/convos/import") }
        }.body()

    /**
     * `POST /api/convos/import/jobs` (0.9.0-rc1) → 202 with the job, which inspects the export in
     * the background. 409 `{error: "busy"}` while another import is active; 413 over the size limit.
     */
    suspend fun startImportJob(fileBytes: ByteArray, filename: String, contentType: String): ConversationImportJob =
        client.submitFormWithBinaryData(formData = exportForm(fileBytes, filename, contentType)) {
            url { path("api/convos/import/jobs") }
        }.body()

    /** `GET /api/convos/import/jobs`: the user's one job, or null. */
    suspend fun getImportJob(): ConversationImportJobResponse =
        client.get { url { path("api/convos/import/jobs") } }.body()

    /** `POST /api/convos/import/jobs/:id {action}` (not `arg`-wrapped); 409 `stale` for another job. */
    suspend fun updateImportJob(id: String, action: String): ConversationImportJobResponse =
        client.post {
            url { path("api/convos/import/jobs/${id.encodeURLPathPart()}") }
            setBody(buildJsonObject { put("action", action) })
        }.body()

    private fun exportForm(fileBytes: ByteArray, filename: String, contentType: String) = formData {
        append("file", fileBytes, Headers.build {
            append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
            append(HttpHeaders.ContentType, contentType)
        })
    }

    suspend fun generateTitle(conversationId: String): GenerateTitleResponse =
        client.get {
            url { path("api/convos/gen_title/$conversationId") }
        }.body()

    suspend fun forkConversation(request: ForkConversationRequest): ForkConversationResponse =
        client.post {
            url { path("api/convos/fork") }
            withToolCallPreviews()
            setBody(request)
        }.body()

    suspend fun duplicateConversation(conversationId: String, title: String?): Conversation =
        client.post {
            url { path("api/convos/duplicate") }
            withToolCallPreviews()
            setBody(DuplicateConversationRequest(conversationId = conversationId, title = title))
        }.body<DuplicateConversationResponse>().conversation

    /** GET /api/convos/:conversationId/background-tasks (v0.8.8). */
    suspend fun getBackgroundTasks(conversationId: String): BackgroundTaskIndex =
        client.get {
            url { path("api/convos/${conversationId.encodeURLPathPart()}/background-tasks") }
        }.body()

    /**
     * POST /api/convos/:conversationId/background-tasks/cancel (v0.8.8). A bare body, not
     * `arg`-wrapped. Null [taskIds] stops every running task. 403 unless the deployment enables
     * ordinary-tool cancellation.
     */
    suspend fun cancelBackgroundTasks(conversationId: String, taskIds: List<String>?): BackgroundTaskCancelResponse =
        client.post {
            url { path("api/convos/${conversationId.encodeURLPathPart()}/background-tasks/cancel") }
            setBody(BackgroundTaskCancelRequest(taskIds = taskIds))
        }.body()

    /**
     * POST /api/convos/:conversationId/code-approval-mode (0.9.0-rc1): stores the chat's mode, which
     * a running response reads before its next gated call. `404` while the chat is not saved yet.
     */
    suspend fun setCodeApprovalMode(conversationId: String, mode: String) {
        client.post {
            url { path("api/convos/${conversationId.encodeURLPathPart()}/code-approval-mode") }
            setBody(CodeApprovalModeRequest(mode))
        }
    }

    /**
     * The files [conversationId] leaves out of later turns (0.9.0-rc1). Another user's or a missing
     * conversation answers as one that leaves nothing out.
     */
    suspend fun getFileExclusion(conversationId: String): FileExclusionResponse =
        client.get { url { path("api/convos/${conversationId.encodeURLPathPart()}/files/exclusion") } }.body()

    /** Leaves [fileIds] out (or takes them back in); 409 `limit_exceeded` past the server's cap. */
    suspend fun setFileExclusion(conversationId: String, fileIds: List<String>, excluded: Boolean): FileExclusionResponse =
        client.post {
            url { path("api/convos/${conversationId.encodeURLPathPart()}/files/exclusion") }
            setBody(FileExclusionRequest(fileIds, excluded))
        }.body()
}
