package com.garfiec.librechat.core.model.request

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Request body for `PUT /api/roles/:roleName/skills` (upstream partial
 * `skillPermissionsSchema`) — the role's SKILLS permission booleans. All fields
 * optional; the server merges this partial onto the role's existing SKILLS
 * permissions, so a null field is left as it is. No `arg`-wrap. Admin-only (manageRoles).
 */
@Serializable
data class UpdateRoleSkillsRequest(
    @SerialName("USE") val use: Boolean? = null,
    @SerialName("CREATE") val create: Boolean? = null,
    /** Sent without [shareGroups], a server that has both scopes sets groups to this value too. */
    @SerialName("SHARE") val share: Boolean? = null,
    @SerialName("SHARE_GROUPS") val shareGroups: Boolean? = null,
    @SerialName("SHARE_PUBLIC") val sharePublic: Boolean? = null,
)
