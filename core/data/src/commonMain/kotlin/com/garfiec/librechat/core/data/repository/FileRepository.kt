package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.request.DeleteFileEntry
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileCatalogView
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.model.response.FilePreviewResponse
import com.garfiec.librechat.core.model.response.FileTrashResult
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.garfiec.librechat.core.model.response.TrashPage

interface FileRepository {
    suspend fun getFiles(): Result<List<FileObject>>

    /** One page of the user's files, `GET /api/files?paged=true` (v0.8.10-rc1). */
    suspend fun getFilesPage(cursor: String?, sortBy: FileListSortBy, descending: Boolean): Result<FileListPage>

    /** One page of the composer picker's catalog, `GET /api/files/catalog` (v0.8.10-rc1). */
    suspend fun getFileCatalog(search: String, view: FileCatalogView, cursor: String?): Result<FileListPage>

    /** Fetches the server's upload config (`GET /api/files/config`), including the
     *  per-endpoint `endpoints` map. Used to gate the chat attach controls. */
    suspend fun getFileConfig(): Result<FileUploadConfig>
    suspend fun uploadFile(
        bytes: ByteArray,
        filename: String,
        type: String,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<FileObject>
    suspend fun uploadFile(
        bytes: ByteArray,
        filename: String,
        type: String,
        fileId: String? = null,
        endpoint: String? = null,
        model: String? = null,
        agentId: String? = null,
        toolResource: String? = null,
        messageFile: Boolean? = null,
        width: Int? = null,
        height: Int? = null,
        onProgress: ((Float) -> Unit)? = null,
        /**
         * Password the user typed for a PDF that the previous attempt refused with
         * `PdfPasswordProtectedException`. The PDF is decrypted on-device with it; it is never sent.
         */
        pdfPassword: String? = null,
        conversationId: String? = null,
        isTemporary: Boolean = false,
        /** A chat upload with no route while the chat's ephemeral code interpreter is on (`execute_code`). */
        executeCode: Boolean = false,
    ): Result<FileObject>

    /**
     * Deletes [files]. Success carries the per-file outcome: a partial delete answers 200, so the
     * caller must evict what it asked for MINUS [DeleteFilesResponse.failedFileIds] rather than
     * treating success as "all gone". See [DeleteFilesResponse].
     */
    suspend fun deleteFiles(
        files: List<DeleteFileEntry>,
        agentId: String? = null,
        toolResource: String? = null,
    ): Result<DeleteFilesResponse>
    suspend fun downloadFile(userId: String, fileId: String): Result<ByteArray>

    /** One page of the Trash (v0.8.10-rc1); a null [cursor] is the first. */
    suspend fun getTrashPage(cursor: String?): Result<TrashPage>

    /**
     * Moves [fileIds] to the Trash. A partial move answers success: the caller reads
     * [FileTrashResult.failed]. A batch over the server's size is split as the server asks.
     */
    suspend fun moveFilesToTrash(fileIds: List<String>): Result<FileTrashResult>

    /** Brings [fileIds] back out of the Trash, with the same partial and batching rules. */
    suspend fun restoreFiles(fileIds: List<String>): Result<FileTrashResult>

    /** Deletes a trashed file for good. A 404 (no longer in the Trash) is an error the caller reads. */
    suspend fun purgeFile(fileId: String): Result<Unit>

    /**
     * Downloads a generated file's bytes. A code-output download fallback (no `file_id`, a
     * `/api/files/code/download/…` filepath) is fetched from the sandbox route it names; anything
     * else goes through [downloadFile], which needs [userId]. Doesn't check expiry: callers skip an
     * expired file rather than spend a request on a 404.
     */
    suspend fun downloadAttachment(attachment: Attachment, userId: String?): Result<ByteArray>
    suspend fun getAgentFiles(agentId: String): Result<List<FileObject>>

    /**
     * Polls `GET /api/files/:fileId/preview` until the status is terminal
     * (`ready`/`failed`), the attempt budget is exhausted, or several requests
     * in a row fail, then returns the last result. Used by the deferred-preview
     * flow for generated files.
     */
    suspend fun pollFilePreview(fileId: String): Result<FilePreviewResponse>

    /**
     * Pushes back the upload-window TTL on files that are attached to something not yet sent
     * (v0.8.8 line). Best-effort: a server without the route, or ids it does not recognize,
     * changes nothing — send-time marking is still the backstop.
     */
    suspend fun markFilesUsed(fileIds: List<String>): Result<Unit>

    /**
     * Whether the usage-hold route is worth calling. Callers that would otherwise schedule
     * recurring work ask first: [markFilesUsed] already no-ops when the route is absent, but a
     * heartbeat driving it would keep waking for the life of its owner to do nothing.
     *
     * False only when the route is KNOWN missing — a build commit that resolved to a tag below
     * v0.8.8-rc1, or a touch that already 404'd. A server the version gate cannot place answers
     * true and the first touch settles it, so a recurring caller must re-ask on each tick rather
     * than only before starting: the answer can flip from true to false once, when the probe
     * lands.
     */
    fun supportsUsageHold(): Boolean

    /**
     * Drops what this repository learned about the CURRENT server — today, the usage-hold probe
     * verdict. Call on account/server switch: the repository is an app-wide singleton, so without
     * this a "route missing" answer discovered on the outgoing server would suppress the hold on
     * the incoming one.
     */
    fun clear()
}
