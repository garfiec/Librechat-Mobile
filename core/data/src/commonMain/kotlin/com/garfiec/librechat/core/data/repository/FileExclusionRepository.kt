package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.network.api.ConversationsApi

/**
 * The files a conversation leaves out of its later turns (0.8.10-rc1,
 * `/api/convos/:id/files/exclusion`). Network-direct, never cached: a turn reads the saved list.
 */
interface FileExclusionRepository {
    /** The file ids [conversationId] leaves out. */
    suspend fun get(conversationId: String): Result<Set<String>>

    /**
     * Leaves [fileIds] out of [conversationId]'s later turns, or takes them back in; answers the
     * whole list as the server holds it after the change. 409 `limit_exceeded` past its cap.
     */
    suspend fun set(conversationId: String, fileIds: List<String>, excluded: Boolean): Result<Set<String>>
}

class FileExclusionRepositoryImpl(private val api: ConversationsApi) : FileExclusionRepository {
    override suspend fun get(conversationId: String): Result<Set<String>> =
        safeApiCall { api.getFileExclusion(conversationId).excludedFiles.toSet() }

    override suspend fun set(conversationId: String, fileIds: List<String>, excluded: Boolean): Result<Set<String>> =
        safeApiCall { api.setFileExclusion(conversationId, fileIds, excluded).excludedFiles.toSet() }
}
