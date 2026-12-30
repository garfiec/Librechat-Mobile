package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest

/**
 * Granular ACL surface for sharing agents (and other resources) with users,
 * groups, roles, and the public.
 */
interface PermissionsRepository {
    suspend fun getResourcePermissions(
        resourceType: String,
        resourceId: String,
    ): Result<ResourcePermissions>

    suspend fun updateResourcePermissions(
        resourceType: String,
        resourceId: String,
        body: UpdateResourcePermissionsRequest,
    ): Result<ResourcePermissions>

    suspend fun getResourceRoles(resourceType: String): Result<List<AccessRole>>

    /** [types]: the principal types to search, or null for every type the role may look up. */
    suspend fun searchPrincipals(query: String, types: List<String>? = null): Result<List<Principal>>

    /**
     * The caller's [com.garfiec.librechat.core.model.PermissionBits] on one resource (for a shared
     * link, its lookup `_id`). Zero grants nothing.
     */
    suspend fun getEffectivePermissions(resourceType: String, resourceId: String): Result<Int>

    /** The caller's permission bits per resource id, for every [resourceType] resource they can reach. */
    suspend fun getAllEffectivePermissions(resourceType: String): Result<Map<String, Int>>
}
