package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.acl.PermissionUpdateFailure
import com.garfiec.librechat.core.network.api.PermissionsApi
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PermissionsRepositoryImpl(
    private val api: PermissionsApi,
    private val configRepository: ConfigRepository,
) : PermissionsRepository {

    override suspend fun getResourcePermissions(
        resourceType: String,
        resourceId: String,
    ): Result<ResourcePermissions> = safeApiCall {
        api.getResourcePermissions(resourceType, resourceId)
    }

    override suspend fun updateResourcePermissions(
        resourceType: String,
        resourceId: String,
        body: UpdateResourcePermissionsRequest,
    ): Result<ResourcePermissions> = apiCallCatching(
        {
            val reply = sendKeepingPublicAccess(resourceType, resourceId, body)
            // The server skips a person or group it can't find and still answers 200.
            if (body.updated.isNotEmpty() && reply.results?.principals?.all(::isPublicGrant) == true) {
                Result.Error(PermissionUpdateRefusedException(PermissionUpdateFailure.NOT_GRANTED), kind = FailureKind.Server)
            } else {
                Result.Success(reply)
            }
        },
    ) { e ->
        // The audited update fails closed with a retryable code (v0.8.9-rc1); a 5xx would otherwise
        // read as a generic server error.
        permissionFailureOf(e)?.let { failure ->
            Result.Error(PermissionUpdateRefusedException(failure, e), kind = FailureKind.Server)
        } ?: e.toSafeError()
    }

    /**
     * Before v0.8.7-rc1 a change that leaves `public` out turns public access off, so there it
     * carries the state the server holds now. A role that may not share publicly is refused instead.
     * A server that doesn't say what it is may be older or hiding its build, so there that refusal
     * sends the change as it was: a newer server takes it.
     */
    private suspend fun sendKeepingPublicAccess(
        resourceType: String,
        resourceId: String,
        body: UpdateResourcePermissionsRequest,
    ): ResourcePermissions {
        val detected = configRepository.detectedBackend.value
        val kept = BackendVersion.supportsFeature(detected, OMITTED_PUBLIC_KEPT_MIN_VERSION, OMITTED_PUBLIC_KEPT_LANDED)
        val current = if (body.public == null && !kept) api.getResourcePermissions(resourceType, resourceId) else null
        if (current?.public != true) return api.updateResourcePermissions(resourceType, resourceId, body)
        val asPublic = body.copy(public = true, publicAccessRoleId = current.publicAccessRoleId)
        return try {
            api.updateResourcePermissions(resourceType, resourceId, asPublic)
        } catch (e: ApiException) {
            if (detected != null || e.statusCode != HTTP_FORBIDDEN) throw e
            api.updateResourcePermissions(resourceType, resourceId, body)
        }
    }

    private fun isPublicGrant(principal: JsonElement): Boolean =
        ((principal as? JsonObject)?.get("type") as? JsonPrimitive)?.content == PrincipalType.PUBLIC

    override suspend fun getResourceRoles(resourceType: String): Result<List<AccessRole>> = safeApiCall {
        api.getResourceRoles(resourceType)
    }

    override suspend fun searchPrincipals(
        query: String,
        types: List<String>?,
    ): Result<List<Principal>> = safeApiCall {
        api.searchPrincipals(query, types)
    }

    override suspend fun getEffectivePermissions(resourceType: String, resourceId: String): Result<Int> =
        safeApiCall { api.getEffectivePermissions(resourceType, resourceId).permissionBits }

    override suspend fun getAllEffectivePermissions(resourceType: String): Result<Map<String, Int>> = safeApiCall {
        api.getAllEffectivePermissions(resourceType)
    }
}

/** First release where leaving `public` out of a change keeps public access (`landingCommit` 86fe79c37d14). */
private const val OMITTED_PUBLIC_KEPT_MIN_VERSION = "0.8.7-rc1"
private const val OMITTED_PUBLIC_KEPT_LANDED = "2026-06-04"

private const val HTTP_FORBIDDEN = 403
