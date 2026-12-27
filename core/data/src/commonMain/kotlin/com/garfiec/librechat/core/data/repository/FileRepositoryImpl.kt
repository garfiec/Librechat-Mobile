package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.FeatureSupport
import com.garfiec.librechat.core.common.di.ioDispatcher
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.data.pdf.PDF_DECRYPTION_UNAVAILABLE_MESSAGE
import com.garfiec.librechat.core.data.pdf.PDF_INCORRECT_PASSWORD_MESSAGE
import com.garfiec.librechat.core.data.pdf.PDF_PASSWORD_PROTECTED_MESSAGE
import com.garfiec.librechat.core.data.pdf.PdfDecryptionUnavailableException
import com.garfiec.librechat.core.data.pdf.PdfNormalizeResult
import com.garfiec.librechat.core.data.pdf.PdfNormalizer
import com.garfiec.librechat.core.data.pdf.PdfPasswordProtectedException
import com.garfiec.librechat.core.data.pdf.hasEncryptKey
import com.garfiec.librechat.core.data.pdf.isPdfUpload
import com.garfiec.librechat.core.logging.redact.LogRedactor
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.files.codeDownloadUrl
import com.garfiec.librechat.core.model.files.isCodeDownloadFallback
import com.garfiec.librechat.core.model.request.DeleteFileEntry
import com.garfiec.librechat.core.model.request.DeleteFilesRequest
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileCatalogView
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import com.garfiec.librechat.core.model.response.FileTrashResult
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.garfiec.librechat.core.model.response.TrashPage
import com.garfiec.librechat.core.network.api.FILES_USAGE_MAX_IDS
import com.garfiec.librechat.core.network.api.FilesApi
import com.garfiec.librechat.core.network.api.FilesExtApi
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class FileRepositoryImpl(
    private val filesApi: FilesApi,
    private val filesExtApi: FilesExtApi,
    private val configRepository: ConfigRepository,
    private val pdfNormalizer: PdfNormalizer,
    private val serverUrlProvider: ServerUrlProvider,
) : FileRepository {

    override suspend fun getFiles(): Result<List<FileObject>> =
        safeApiCall { filesApi.getFiles() }

    override suspend fun getFilesPage(
        cursor: String?,
        sortBy: FileListSortBy,
        descending: Boolean,
    ): Result<FileListPage> = safeApiCall { filesApi.getFilesPage(cursor, sortBy, descending) }

    override suspend fun getFileCatalog(search: String, view: FileCatalogView, cursor: String?): Result<FileListPage> =
        safeApiCall { filesApi.getFileCatalog(search, view, cursor) }

    override suspend fun getFileConfig(): Result<FileUploadConfig> =
        safeApiCall { filesApi.getFileConfig() }

    override suspend fun uploadFile(
        bytes: ByteArray,
        filename: String,
        type: String,
        onProgress: ((Float) -> Unit)?,
    ): Result<FileObject> =
        withUploadBytes(bytes, filename, type, pdfPassword = null) { uploadBytes ->
            filesApi.uploadFile(
                bytes = uploadBytes,
                filename = filename,
                type = type,
                // file_id and endpoint are required by the backend; provide defaults
                fileId = Uuid.random().toString(),
                endpoint = "agents",
                onProgress = onProgress,
            )
        }

    override suspend fun uploadFile(
        bytes: ByteArray,
        filename: String,
        type: String,
        fileId: String?,
        endpoint: String?,
        model: String?,
        agentId: String?,
        toolResource: String?,
        messageFile: Boolean?,
        width: Int?,
        height: Int?,
        onProgress: ((Float) -> Unit)?,
        pdfPassword: String?,
        conversationId: String?,
        isTemporary: Boolean,
        executeCode: Boolean,
    ): Result<FileObject> =
        withUploadBytes(bytes, filename, type, pdfPassword) { uploadBytes ->
            filesApi.uploadFile(
                bytes = uploadBytes,
                filename = filename,
                type = type,
                fileId = fileId ?: Uuid.random().toString(),
                endpoint = endpoint,
                model = model,
                agentId = agentId,
                toolResource = toolResource,
                messageFile = messageFile,
                width = width,
                height = height,
                onProgress = onProgress,
                conversationId = conversationId,
                isTemporary = isTemporary,
                executeCode = executeCode,
            )
        }

    /**
     * Uploads what the server will accept: an encrypted PDF goes up without its encryption layer,
     * because the server refuses any encrypted PDF for Anthropic at send time.
     *
     * A copy-protected PDF (empty user password) is decrypted silently, and fails open — a broken
     * normalizer must never block an upload that would otherwise work. A PDF that needs a password
     * is refused with [PdfPasswordProtectedException] until the caller supplies [pdfPassword];
     * with one, a failure is reported rather than uploading a file nobody can read.
     */
    private suspend fun withUploadBytes(
        bytes: ByteArray,
        filename: String,
        type: String,
        pdfPassword: String?,
        upload: suspend (ByteArray) -> FileObject,
    ): Result<FileObject> =
        when (val prepared = withContext(ioDispatcher) { preparePdf(bytes, filename, type, pdfPassword) }) {
            is PreparedUpload.Send -> safeApiCall { upload(prepared.bytes) }
            is PreparedUpload.Refuse -> prepared.error
        }

    private sealed interface PreparedUpload {
        class Send(val bytes: ByteArray) : PreparedUpload
        class Refuse(val error: Result.Error) : PreparedUpload
    }

    // Never log pdfPassword.
    @Suppress("TooGenericExceptionCaught")
    private fun preparePdf(bytes: ByteArray, filename: String, type: String, pdfPassword: String?): PreparedUpload {
        if (!isPdfUpload(type, filename, bytes) || !hasEncryptKey(bytes)) return PreparedUpload.Send(bytes)
        val result = try {
            pdfNormalizer.normalize(bytes, pdfPassword)
        } catch (e: Exception) {
            PdfNormalizeResult.Failed(e)
        }
        val decryptedBytes = (result as? PdfNormalizeResult.Decrypted)?.bytes?.takeUnless(::hasEncryptKey)
        val logName = LogRedactor.redactFileName(filename)
        return when {
            result == PdfNormalizeResult.Unchanged -> PreparedUpload.Send(bytes)
            decryptedBytes != null -> {
                Logger.i { "Removed PDF encryption from $logName (${bytes.size} -> ${decryptedBytes.size} bytes)" }
                PreparedUpload.Send(decryptedBytes)
            }
            result == PdfNormalizeResult.PasswordUnsupported -> {
                Logger.i { "PDF upload refused: $logName needs a password this device cannot decrypt with" }
                PreparedUpload.Refuse(
                    Result.Error(
                        exception = PdfDecryptionUnavailableException(cause = null),
                        message = PDF_DECRYPTION_UNAVAILABLE_MESSAGE,
                    ),
                )
            }
            result == PdfNormalizeResult.NeedsPassword -> {
                Logger.i { "PDF upload held: $logName needs a password (retry=${pdfPassword != null})" }
                val incorrect = pdfPassword != null
                PreparedUpload.Refuse(
                    Result.Error(
                        exception = PdfPasswordProtectedException(incorrectPassword = incorrect),
                        message = if (incorrect) PDF_INCORRECT_PASSWORD_MESSAGE else PDF_PASSWORD_PROTECTED_MESSAGE,
                    ),
                )
            }
            pdfPassword != null -> {
                val cause = (result as? PdfNormalizeResult.Failed)?.cause
                Logger.w { "PDF could not be decrypted with its password: $logName ($cause)" }
                PreparedUpload.Refuse(
                    Result.Error(
                        exception = PdfDecryptionUnavailableException(cause),
                        message = PDF_DECRYPTION_UNAVAILABLE_MESSAGE,
                    ),
                )
            }
            else -> {
                Logger.w { "PDF left encrypted for $logName (${(result as? PdfNormalizeResult.Failed)?.cause}); uploading original" }
                PreparedUpload.Send(bytes)
            }
        }
    }

    /**
     * Deletes [files], reporting every entry the route would silently discard as a FAILURE.
     *
     * `DELETE /api/files` drops each entry with a falsy `filepath` before it looks at anything
     * else, and answers 204 with no body when that leaves nothing — so an unnameable entry is
     * never listed in `failedFileIds` and a caller diffing "asked minus failed" reads it as
     * deleted. Enforced here rather than at each caller because the rule belongs to the route —
     * every caller that diffs its own request against `failedFileIds` needs it, and none of them
     * can see that the route dropped the entry.
     */
    override suspend fun deleteFiles(
        files: List<DeleteFileEntry>,
        agentId: String?,
        toolResource: String?,
    ): Result<DeleteFilesResponse> {
        val (deletable, unnameable) = files.partition { it.filepath.isNotBlank() }
        if (deletable.isEmpty()) {
            return Result.Success(
                DeleteFilesResponse(failedFileIds = unnameable.map { it.fileId }),
            )
        }
        val result = safeApiCall {
            filesApi.deleteFiles(
                DeleteFilesRequest(
                    files = deletable,
                    agentId = agentId,
                    toolResource = toolResource,
                ),
            )
        }
        if (unnameable.isEmpty()) return result
        return when (result) {
            is Result.Success -> Result.Success(
                result.data.copy(
                    failedFileIds = result.data.failedFileIds + unnameable.map { it.fileId },
                ),
            )
            else -> result
        }
    }

    override suspend fun getTrashPage(cursor: String?): Result<TrashPage> =
        safeApiCall { filesApi.getTrashPage(cursor) }

    override suspend fun moveFilesToTrash(fileIds: List<String>): Result<FileTrashResult> =
        changeTrash(fileIds, filesApi::moveToTrash)

    override suspend fun restoreFiles(fileIds: List<String>): Result<FileTrashResult> =
        changeTrash(fileIds, filesApi::restoreFromTrash)

    override suspend fun purgeFile(fileId: String): Result<Unit> =
        safeApiCall { filesApi.purgeTrashedFile(fileId) }

    /**
     * Sends [fileIds] in one request; a 413 naming a smaller `maxFiles` (the server's
     * `fileTrashBatchSize`) is retried in batches of that size, a failed batch counting as failed.
     */
    private suspend fun changeTrash(
        fileIds: List<String>,
        call: suspend (List<String>) -> FileTrashResult,
    ): Result<FileTrashResult> {
        val ids = fileIds.distinct()
        if (ids.isEmpty()) return Result.Success(FileTrashResult())
        val whole = safeApiCall { call(ids) }
        val limit = (whole as? Result.Error)?.let { trashBatchLimit(it) }?.takeIf { it in 1 until ids.size }
            ?: return whole
        val changed = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (batch in ids.chunked(limit)) {
            when (val result = safeApiCall { call(batch) }) {
                is Result.Success -> {
                    changed += result.data.changed
                    failed += result.data.failed
                }
                else -> failed += batch
            }
        }
        return Result.Success(FileTrashResult(changed, failed))
    }

    private fun trashBatchLimit(error: Result.Error): Int? {
        val api = error.exception as? ApiException ?: return null
        if (api.statusCode != HTTP_PAYLOAD_TOO_LARGE) return null
        val body = api.body ?: return null
        return runCatching {
            (Json.parseToJsonElement(body) as? JsonObject)?.get("maxFiles")?.jsonPrimitive?.intOrNull
        }.getOrNull()
    }

    /**
     * Prefers the direct/presigned download URL (v0.8.6 — S3/CloudFront) so the
     * bytes come straight from the CDN instead of proxying through LibreChat.
     * Falls back to the `/download` proxy whenever the URL path is unavailable:
     * the endpoint 501s for sources with no direct-URL strategy (local storage),
     * 400s for OpenAI-storage files missing a model, and any transport error on
     * the CDN fetch should still yield a working download via the proxy. Only
     * the final proxy result surfaces through [safeApiCall] error mapping; the
     * URL attempt's failures are swallowed (they're expected on non-CDN servers).
     */
    override suspend fun downloadFile(userId: String, fileId: String): Result<ByteArray> {
        val direct = if (directDownloadUnsupported) null else directDownload(userId, fileId)
        val result = direct ?: safeApiCall { filesApi.downloadFile(userId, fileId) }
        return if (result is Result.Error && result.isArchivedFileUnavailable()) {
            val slots = configRepository.startupConfig.value?.archiveFileKeys.orEmpty().map { it.name }
            result.copy(exception = ArchivedFileUnavailableException(slots))
        } else {
            result
        }
    }

    private fun Result.Error.isArchivedFileUnavailable(): Boolean {
        val api = exception as? ApiException ?: return false
        return api.statusCode == HTTP_SERVICE_UNAVAILABLE &&
            api.body?.trim() == ArchivedFileUnavailableException.ARCHIVED_FILE_UNAVAILABLE
    }

    /** The presigned-URL leg of [downloadFile]; null means "use the proxy". */
    private suspend fun directDownload(userId: String, fileId: String): Result<ByteArray>? {
        val gen = generation
        // Not safeApiCall: it would log every one of these expected failures at error level.
        val url = apiCallCatching<String?>({ filesApi.getDownloadUrl(userId, fileId).url }) { e ->
            if (generation == gen && (e as? ApiException)?.statusCode in DIRECT_DOWNLOAD_UNSUPPORTED_STATUSES) {
                directDownloadUnsupported = true
            }
            null
        } ?: return null
        // A CDN failure says nothing about the route, so it falls back without latching.
        return apiCallCatching<Result<ByteArray>?>({ Result.Success(filesApi.downloadFromUrl(url)) }) { null }
    }

    /**
     * Set once `download-url` answers 501 (this server's storage has no direct-URL strategy, e.g.
     * local) or 405, so later downloads on the same server go straight to the proxy instead of
     * paying a round trip that cannot succeed. A 400 is per file (OpenAI storage without a model)
     * and a 404 can be a missing file, so neither latches. In memory only; reset by [clear].
     */
    @Volatile
    private var directDownloadUnsupported = false

    @Volatile
    private var generation = 0L

    override suspend fun downloadAttachment(attachment: Attachment, userId: String?): Result<ByteArray> {
        val filepath = attachment.filepath
        if (filepath != null && attachment.isCodeDownloadFallback) {
            val url = codeDownloadUrl(filepath, serverUrlProvider.awaitBaseUrl())
                ?: return Result.Error(IllegalStateException("No server to download $filepath from"))
            return safeApiCall { filesApi.downloadFromUrl(url) }
        }
        val fileId = attachment.fileId
            ?: return Result.Error(IllegalStateException("Attachment has no file id or download route"))
        if (userId.isNullOrBlank()) return Result.Error(IllegalStateException("No user to download $fileId as"))
        return downloadFile(userId, fileId)
    }

    override suspend fun getAgentFiles(agentId: String): Result<List<FileObject>> =
        safeApiCall { filesExtApi.getAgentFiles(agentId) }

    /**
     * Polls the preview endpoint until terminal, until [POLL_MAX_CONSECUTIVE_ERRORS] requests in a
     * row fail, or until [POLL_MAX_ATTEMPTS] requests are spent. The interval and the error cap are
     * upstream's (`previewRefetchInterval`); the budget (~75 s) is ours and brackets the server's
     * 60 s extraction timeout, after which its lazy sweep reports a stuck record as `failed`.
     *
     * One failed request does not end the loop: the poll runs after the stream has closed, often
     * while the app is changing networks. A run of failures returns the last [Result.Error]; a
     * budget spent while still pending returns that `pending` record. The caller decides how to
     * show both.
     */
    override suspend fun pollFilePreview(fileId: String): Result<FilePreviewResponse> {
        var consecutiveErrors = 0
        var last: Result<FilePreviewResponse> = Result.Error(IllegalStateException("No preview poll ran"))
        repeat(POLL_MAX_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(POLL_INTERVAL_MS)
            val result = safeApiCall { filesApi.getFilePreview(fileId) }
            last = result
            when (result) {
                is Result.Success -> {
                    if (result.data.isTerminal) return result
                    consecutiveErrors = 0
                }
                is Result.Error -> if (++consecutiveErrors >= POLL_MAX_CONSECUTIVE_ERRORS) return result
                is Result.Loading -> { /* safeApiCall never emits Loading */ }
            }
        }
        return last
    }

    /**
     * What a single 404 from `POST /api/files/usage` taught us, on a server the version gate could
     * not place. `null` until the first such touch settles; false latches the route off for the
     * rest of this server session, true confirms it. Reset by [clear] on account/server switch.
     */
    @Volatile
    private var usageHoldProbeVerdict: Boolean? = null

    /**
     * True only when the route is KNOWN to be missing — a build commit that resolved to a tag
     * below v0.8.8-rc1, or a probe that already 404'd. An unplaceable server is not ruled out.
     *
     * Both directions cost something, which is why proof and doubt are separated. Calling a
     * server that lacks the route is not a free 404: pre-0.8.8 servers apply `fileUploadIpLimiter`
     * + `fileUploadUserLimiter` to every POST under `/api/files` except `/speech` (the `/usage`
     * exemption arrived with the route), so it spends real upload quota and a violation score. But
     * NOT calling a server that has it lets the upload-window reaper collect an attachment out
     * from under a queued message, and the send then references a file the server has deleted.
     *
     * So: rule the route out on proof, probe on doubt. A server the gate cannot place gets exactly
     * one touch, and its 404 latches the suppression.
     */
    private fun usageHoldRuledOut(): Boolean =
        usageHoldProbeVerdict == false || usageHoldSupport().isRuledOut

    private fun usageHoldSupport(): FeatureSupport = BackendVersion.featureSupport(
        configRepository.detectedBackend.value,
        minVersion = "0.8.8-rc1",
    )

    override fun supportsUsageHold(): Boolean = !usageHoldRuledOut()

    override suspend fun markFilesUsed(fileIds: List<String>): Result<Unit> {
        val gen = generation
        if (usageHoldRuledOut()) {
            return Result.Success(Unit)
        }
        val ids = fileIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return Result.Success(Unit)
        // Whether THIS call is the one discovering the answer. A server the version gate already
        // placed as PRESENT is not probing: a 404 from it is a proxy or a deployment oddity, not
        // evidence about the release, and must not permanently disable the hold.
        val probing = usageHoldProbeVerdict == null && !usageHoldSupport().isPresent
        // The route caps a call at FILES_USAGE_MAX_IDS and 400s the whole batch past it, so
        // chunk rather than let one over-long queue item silently forfeit every touch in it.
        for (chunk in ids.chunked(FILES_USAGE_MAX_IDS)) {
            val result = safeApiCall { filesApi.markFilesUsed(chunk) }
            if (result is Result.Error) {
                if (probing && (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND) {
                    if (generation == gen) usageHoldProbeVerdict = false
                    // Best-effort by contract (see [markFilesUsed]): a missing route is not a
                    // failure to report upward.
                    return Result.Success(Unit)
                }
                return result
            }
        }
        if (probing && generation == gen) usageHoldProbeVerdict = true
        return Result.Success(Unit)
    }

    override fun clear() {
        generation++
        usageHoldProbeVerdict = null
        directDownloadUnsupported = false
    }

    private companion object {
        const val POLL_INTERVAL_MS = 2_500L
        const val POLL_MAX_ATTEMPTS = 30
        const val POLL_MAX_CONSECUTIVE_ERRORS = 5
        const val HTTP_NOT_FOUND = 404
        const val HTTP_PAYLOAD_TOO_LARGE = 413
        const val HTTP_SERVICE_UNAVAILABLE = 503
        val DIRECT_DOWNLOAD_UNSUPPORTED_STATUSES = setOf(501, 405)
    }
}
