package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.ProjectChat
import com.garfiec.librechat.core.model.ProjectChatListResponse
import com.garfiec.librechat.core.model.ProjectChatStatus
import com.garfiec.librechat.core.model.ShareProjectChatRequest
import com.garfiec.librechat.core.network.api.ProjectsApi

/**
 * Chats shared read-only with their project (v0.8.10-rc1). Reading one goes through
 * [ShareRepository] with its project id, since it answers what a shared link does.
 */
interface ProjectChatShareRepository {
    suspend fun getStatus(conversationId: String, targetMessageId: String? = null): Result<ProjectChatStatus>

    suspend fun listChats(projectId: String, cursor: String? = null): Result<ProjectChatListResponse>

    suspend fun share(projectId: String, request: ShareProjectChatRequest): Result<ProjectChat>

    suspend fun stop(projectId: String, chatId: String): Result<Unit>
}

class ProjectChatShareRepositoryImpl(
    private val projectsApi: ProjectsApi,
) : ProjectChatShareRepository {
    override suspend fun getStatus(conversationId: String, targetMessageId: String?): Result<ProjectChatStatus> =
        safeApiCall { projectsApi.getProjectChatStatus(conversationId, targetMessageId) }

    override suspend fun listChats(projectId: String, cursor: String?): Result<ProjectChatListResponse> =
        safeApiCall { projectsApi.listProjectChats(projectId, cursor) }

    override suspend fun share(projectId: String, request: ShareProjectChatRequest): Result<ProjectChat> =
        safeApiCall { projectsApi.shareProjectChat(projectId, request) }

    override suspend fun stop(projectId: String, chatId: String): Result<Unit> =
        safeApiCall { projectsApi.stopProjectChat(projectId, chatId) }
}
