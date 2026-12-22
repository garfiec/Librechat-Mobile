package com.garfiec.librechat.core.network.api

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.logging.redact.LogRedactor
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.request.DeleteFilesRequest
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileCatalogView
import com.garfiec.librechat.core.model.response.FileDownloadURLResponse
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import com.garfiec.librechat.core.model.response.FileTrashRequest
import com.garfiec.librechat.core.model.response.FileTrashResult
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.garfiec.librechat.core.model.response.TrashPage
import com.garfiec.librechat.core.model.response.uploadMimeType
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.onUpload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.appendPathSegments
import io.ktor.http.encodeURLParameter
import io.ktor.http.path
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Server cap per `POST /api/files/usage` call (`FILES_USAGE_MAX_IDS`). */
const val FILES_USAGE_MAX_IDS: Int = 10

@Serializable
private data class FilesUsageRequest(
    @SerialName("file_ids") val fileIds: List<String>,
)

class FilesApi constructor(
    private val client: HttpClient,
    private val json: Json,
) {
    suspend fun getFiles(): List<FileObject> =
        client.get {
            url { path("api/files") }
        }.body()

    /**
     * `GET /api/files?paged=true` (v0.8.10-rc1): one page in the server's [sortBy] order, sized by
     * the server's `fileListLimit`. A server that ignores `paged` answers the bare array, read as a
     * single last page.
     */
    suspend fun getFilesPage(
        cursor: String?,
        sortBy: FileListSortBy,
        descending: Boolean,
    ): FileListPage {
        val body: JsonElement = client.get {
            url { path("api/files") }
            parameter("paged", "true")
            parameter("sortBy", sortBy.wire)
            parameter("sortOrder", if (descending) "desc" else "asc")
            if (cursor != null) parameter("cursor", cursor)
        }.body()
        return if (body is JsonArray) {
            FileListPage(files = json.decodeFromJsonElement(body))
        } else {
            json.decodeFromJsonElement(body)
        }
    }

    /**
     * `GET /api/files/catalog` (v0.8.10-rc1): the composer picker's newest-first page of files whose
     * name contains [search] (case-insensitive), narrowed to [view], sized by `fileListLimit`.
     */
    suspend fun getFileCatalog(search: String, view: FileCatalogView, cursor: String?): FileListPage =
        client.get {
            url { path("api/files/catalog") }
            parameter("search", search)
            parameter("view", view.wire)
            if (cursor != null) parameter("cursor", cursor)
        }.body()

    suspend fun getFileConfig(): FileUploadConfig =
        client.get {
            url { path("api/files/config") }
        }.body()

    @Suppress("TooGenericExceptionCaught") // a throwing progress callback must not kill the upload
    @OptIn(ExperimentalUuidApi::class)
    suspend fun uploadFile(
        bytes: ByteArray,
        filename: String,
        type: String,
        fileId: String = Uuid.random().toString(),
        endpoint: String? = null,
        model: String? = null,
        agentId: String? = null,
        toolResource: String? = null,
        messageFile: Boolean? = null,
        width: Int? = null,
        height: Int? = null,
        onProgress: ((Float) -> Unit)? = null,
        conversationId: String? = null,
        isTemporary: Boolean = false,
        executeCode: Boolean = false,
    ): FileObject {
        // The one place the part's Content-Type is written, so the one place a platform spelling
        // the server has never heard of can be rewritten. Android reports `.sh` as `text/x-sh`,
        // which upstream lists nowhere and the upload gate answers 415 for; see `uploadMimeType`
        // for why this is NOT the mirrored alias table.
        val wireType = uploadMimeType(type) ?: type
        Logger.d("FilesApi") {
            val reported = if (wireType != type) " (platform reported $type)" else ""
            "uploadFile: filename=${LogRedactor.redactFileName(filename)}, type=$wireType$reported, " +
                "size=${bytes.size} bytes, fileId=$fileId, endpoint=$endpoint, model=$model, " +
                "agentId=$agentId, messageFile=$messageFile, width=$width, height=$height, isTemporary=$isTemporary"
        }

        val multipart = MultiPartFormDataContent(
            formData {
                append("file_id", fileId)
                if (endpoint != null) append("endpoint", endpoint)
                if (model != null) append("model", model)
                if (agentId != null) append("agent_id", agentId)
                if (toolResource != null) append("tool_resource", toolResource)
                if (messageFile != null) append("message_file", messageFile.toString())
                if (width != null) append("width", width.toString())
                if (height != null) append("height", height.toString())
                if (conversationId != null) append("conversationId", conversationId)
                if (isTemporary) append("isTemporary", "true")
                // From 0.8.10-rc1 a spreadsheet goes to the code environment; older servers ignore it.
                if (executeCode) append("execute_code", "true")
                // Last: the server's upload gate picks the file-type policy from the fields multer
                // has already parsed when it reaches the file part, so `endpoint` must come first.
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"${encodeFilename(filename)}\"")
                    append(HttpHeaders.ContentType, wireType)
                })
            },
        )

        val response: FileObject = client.post {
            url { path("api/files") }
            // Match the official web client, which sets no request timeout on uploads (axios
            // default 0 = unlimited); the only interruption there is the user's cancel. The
            // client-wide 30s requestTimeoutMillis bounds the *entire* request, which a large image
            // on a slow link can exceed mid-transfer — and POSTs are not retried. Disable the
            // whole-request cap for uploads; socketTimeoutMillis (120s) still aborts a genuinely
            // stalled connection where no bytes are moving, so this can't hang forever.
            timeout {
                requestTimeoutMillis = Long.MAX_VALUE
            }
            setBody(multipart)
            if (onProgress != null) {
                var lastPct = -1
                var lastSent = -1L
                onUpload { sent, total ->
                    if (total == null || total <= 0L) return@onUpload
                    // Detect HttpRequestRetry replays: byte counter resets to 0.
                    if (sent < lastSent) lastPct = -1
                    lastSent = sent
                    val pct = ((sent * 100L) / total).toInt().coerceIn(0, 100)
                    if (pct != lastPct) {
                        lastPct = pct
                        try {
                            onProgress(pct / 100f)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Logger.w("FilesApi", e) { "onProgress callback threw; suppressing to keep upload alive" }
                        }
                    }
                }
            }
        }.body()

        Logger.d("FilesApi") {
            "uploadFile success: fileId=${response.fileId}, filepath=${LogRedactor.redactFileName(response.filepath)}, " +
                "type=${response.type}, width=${response.width}, height=${response.height}"
        }
        return response
    }

    /**
     * DELETE /api/files.
     *
     * Two shapes, both already satisfied by the callers:
     * - Owner file manager: send `files` only (no `agent_id`/`tool_resource`) — deletes files the
     *   user owns.
     * - Agent-attached unlink: MUST carry `agent_id` and a valid `tool_resource` ∈
     *   {execute_code, file_search, image_edit, context, ocr}. On the 0.8.8 line (#14149) the route
     *   400s on a missing/invalid `tool_resource` and dropped the non-owner via-agent fallback.
     *   `AgentFilesDelegate` routes deletes with the file's origin resource (or the slot's wire
     *   value), all of which are in the allowed set, so this stays compliant.
     *
     * From v0.8.8-rc2 the response reports per-file outcomes and a PARTIAL delete still answers
     * 200 — see [DeleteFilesResponse].
     *
     * The body is read raw because one answer carries none: the route drops every entry with a
     * falsy `filepath` and, when that leaves nothing, replies `res.status(204).json(…)` — on which
     * Express strips the body AND the Content-Type, so ContentNegotiation never engages and
     * `.body()` throws instead of reporting "nothing was deleted". Same treatment as
     * [BannerApi.getBanner], for the same Express behaviour.
     */
    suspend fun deleteFiles(request: DeleteFilesRequest): DeleteFilesResponse {
        val text = client.delete {
            url { path("api/files") }
            setBody(request)
        }.bodyAsText().trim()
        if (text.isEmpty() || text == "null") return DeleteFilesResponse()
        return json.decodeFromString<DeleteFilesResponse>(text)
    }

    /**
     * `GET /api/files/trash?paged=true` (v0.8.10-rc1): one page of the Trash. `paged` asks for the
     * opaque cursor the server pages with.
     */
    suspend fun getTrashPage(cursor: String?): TrashPage =
        client.get {
            url { path("api/files/trash") }
            parameter("paged", "true")
            if (cursor != null) parameter("cursor", cursor)
        }.body()

    /** `POST /api/files/trash`: moves [fileIds] to the Trash. 413 `{ maxFiles }` past the batch size. */
    suspend fun moveToTrash(fileIds: List<String>): FileTrashResult =
        client.post {
            url { path("api/files/trash") }
            setBody(FileTrashRequest(fileIds))
        }.body()

    /** `POST /api/files/trash/actions/restore`: brings [fileIds] back. 413 `{ maxFiles }` as above. */
    suspend fun restoreFromTrash(fileIds: List<String>): FileTrashResult =
        client.post {
            url { path("api/files/trash/actions/restore") }
            setBody(FileTrashRequest(fileIds))
        }.body()

    /** `DELETE /api/files/trash/:fileId`: deletes a trashed file for good. 204; 404 when not in the Trash. */
    suspend fun purgeTrashedFile(fileId: String) {
        client.delete {
            url { appendPathSegments(listOf("api", "files", "trash", fileId), encodeSlash = true) }
        }
    }

    /**
     * Pushes back the upload-window TTL on [fileIds] (v0.8.8 line, #14220).
     *
     * An uploaded file is reaped if nothing claims it inside the upload window, and a message
     * sitting in the client's follow-up queue can easily outlive that window — a long run, a
     * human-review pause. Marking at queue time keeps the attachment alive until the drain
     * actually sends it; send-time marking stays the backstop.
     *
     * Owner-scoped and best-effort: ids that do not resolve to a file this user owns are not an
     * error. Server caps a single call at [FILES_USAGE_MAX_IDS]; longer lists 400 with
     * `TOO_MANY_FILES`.
     *
     * The upload rate limiters exempt this path only on the 0.8.8 line that introduced it — on
     * older servers every POST under `/api/files` except `/speech` is limited, so a call there
     * spends upload quota on a 404. Callers must therefore version-gate; `FileRepositoryImpl`
     * owns that gate.
     */
    suspend fun markFilesUsed(fileIds: List<String>) {
        if (fileIds.isEmpty()) return
        client.post {
            url { path("api/files/usage") }
            setBody(FilesUsageRequest(fileIds))
        }
    }

    suspend fun downloadFile(userId: String, fileId: String): ByteArray =
        client.get {
            url { path("api/files/download/$userId/$fileId") }
        }.body()

    /**
     * Requests a direct/presigned download URL (S3/CloudFront) for [fileId].
     * Throws on 501 (source has no direct-URL strategy, e.g. local storage) and
     * 400 (OpenAI-storage file missing a model) — the repository catches those
     * and falls back to the [downloadFile] proxy.
     */
    suspend fun getDownloadUrl(userId: String, fileId: String): FileDownloadURLResponse =
        client.get {
            url { path("api/files/download-url/$userId/$fileId") }
        }.body()

    /**
     * Fetches raw bytes from an absolute [url]: a presigned CDN URL from [getDownloadUrl] (no auth
     * needed, and none is sent off the server's host), or a code-output download route joined to
     * the server's origin, which the auth interceptor authenticates by host match.
     */
    suspend fun downloadFromUrl(url: String): ByteArray =
        client.get(url).body()

    /**
     * Fetches the deferred office-doc preview lifecycle for [fileId]. Poll while
     * `status == "pending"`; `ready`/`failed` are terminal.
     */
    suspend fun getFilePreview(fileId: String): FilePreviewResponse =
        client.get {
            url { path("api/files/$fileId/preview") }
        }.body()

    companion object {
        /**
         * The upload route `decodeURIComponent`s the name (busboy reads the raw bytes as latin1), so it
         * must be percent-encoded: a raw `%` is a 400 and non-ASCII arrives garbled. Skills routes read
         * raw UTF-8 instead and must not get this.
         */
        private fun encodeFilename(filename: String): String = filename.encodeURLParameter()
    }
}
