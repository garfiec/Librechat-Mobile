package com.garfiec.librechat.core.model.permissions

import com.garfiec.librechat.core.model.PrincipalType
import kotlinx.serialization.Serializable

@Serializable
data class UserRolePermissions(
    val name: String,
    val description: String? = null,
    val permissions: Map<String, Map<String, Boolean>> = emptyMap(),
) {
    /**
     * Returns true if the permission is explicitly granted OR unknown.
     *
     * Permissive-default is intentional for forward compatibility: if a future server
     * adds a new PermissionType the client doesn't know about, or omits a field on an
     * older build, the client optimistically shows the UI. The server's middleware still
     * enforces via 403 — the client gate is for UX (hiding dead-end buttons), not security.
     *
     * This diverges from the PWA's `useHasAccess` (which returns false on unknown). The
     * rationale is mobile-specific: mobile apps are long-lived, so an old-client-on-new-server
     * scenario is more likely than on web. Permissive default avoids breaking existing users
     * when the server adds new permission types between releases.
     */
    fun hasAccess(type: PermissionType, permission: Permission): Boolean {
        val perms = permissions[type.serverKey] ?: return true
        val value = perms[permission.serverKey] ?: return true
        return value
    }

    /**
     * Fail-CLOSED variant: returns true ONLY when the permission is explicitly
     * granted. Unknown type/permission (or no permissions map) ⇒ false.
     *
     * Use this for MUTATION affordances (create/edit/delete/share) where showing
     * a button the server will 403 is worse UX than hiding it — the opposite of
     * [hasAccess]'s permissive default, which suits read/USE visibility. Skills
     * create/edit/delete gate on this (see scope-skills-builder.md §E gotcha 2).
     */
    fun hasAccessStrict(type: PermissionType, permission: Permission): Boolean {
        val perms = permissions[type.serverKey] ?: return false
        return perms[permission.serverKey] ?: false
    }
}

/**
 * Permissive-default variant of [UserRolePermissions.hasAccess] that treats a null role
 * (still loading, fetch failed, timed out) as permissive. Replaces the `role?.hasAccess(...) ?: true`
 * idiom so the permissive contract lives in one place instead of being open-coded at every
 * role-flag mapping site across the VMs.
 */
fun UserRolePermissions?.hasAccessOrPermissive(type: PermissionType, permission: Permission): Boolean =
    this?.hasAccess(type, permission) ?: true

/**
 * Fail-CLOSED variant for a nullable role: a null role (still loading / fetch
 * failed / timed out) is treated as DENIED. Pairs with
 * [UserRolePermissions.hasAccessStrict] for gating mutation affordances.
 */
fun UserRolePermissions?.hasAccessStrictOrDenied(type: PermissionType, permission: Permission): Boolean =
    this?.hasAccessStrict(type, permission) ?: false

/**
 * Share-conversation visibility gate (v0.8.7): the server feature flag AND the
 * SHARED_LINKS/CREATE permission. Permissive on unknown (via [hasAccessOrPermissive]) so older
 * backends that don't emit the permission keep showing Share; the server still enforces with 403.
 * Mirrors upstream ConvoOptions' `sharedLinksEnabled && canCreateSharedLinks`. Single source of
 * truth for every Share entry point, including the share sheet's Create / Update.
 */
fun UserRolePermissions?.canCreateSharedLinks(sharedLinksEnabled: Boolean): Boolean =
    sharedLinksEnabled && hasAccessOrPermissive(PermissionType.SHARED_LINKS, Permission.CREATE)

/**
 * Whether the role may see and work in Chat Projects (`PROJECTS` USE, which `/api/projects` checks on
 * every route). Permissive on an unknown role or key: upstream reads a missing entry as allowed, since
 * projects predate the permission.
 */
fun UserRolePermissions?.canUseProjects(): Boolean = hasAccessOrPermissive(PermissionType.PROJECTS, Permission.USE)

/** Whether the role may also create projects: `PROJECTS` CREATE, which needs USE too. Permissive like [canUseProjects]. */
fun UserRolePermissions?.canCreateProjects(): Boolean =
    canUseProjects() && hasAccessOrPermissive(PermissionType.PROJECTS, Permission.CREATE)

/** MARKETPLACE PUBLISH: may publish a listing. The web client reads it strictly; so does this. */
fun UserRolePermissions?.canPublishToMarketplace(): Boolean =
    hasAccessStrictOrDenied(PermissionType.MARKETPLACE, Permission.PUBLISH)

/**
 * Whether the role may share a chat with its project: `PROJECTS` SHARE_CHATS with USE. Unlike the
 * other project permissions a missing field means no, and so does a role not loaded yet.
 */
fun UserRolePermissions?.canShareProjectChats(): Boolean =
    this != null && canUseProjects() && hasAccessStrict(PermissionType.PROJECTS, Permission.SHARE_CHATS)

/**
 * Whether saved memories may be listed: MEMORIES USE and READ, the pair the list route
 * (`GET /api/memories`) checks. Permissive on an unknown role or key (via [hasAccessOrPermissive]).
 * Gates the Memories page's list and a chat memory card's Manage.
 */
fun UserRolePermissions?.canOpenMemories(): Boolean =
    hasAccessOrPermissive(PermissionType.MEMORIES, Permission.USE) &&
        hasAccessOrPermissive(PermissionType.MEMORIES, Permission.READ)

/**
 * Whether the Memories page has anything for this role: the list ([canOpenMemories]), or the
 * opt-out switch alone, which `PATCH /api/memories/preferences` allows on USE and OPT_OUT without
 * READ (web's Data controls toggle needs no READ either). Gates the Workspace tray's Memories row.
 * Permissive like [canOpenMemories].
 */
fun UserRolePermissions?.canReachMemoriesSettings(): Boolean =
    hasAccessOrPermissive(PermissionType.MEMORIES, Permission.USE) &&
        (
            hasAccessOrPermissive(PermissionType.MEMORIES, Permission.READ) ||
                hasAccessOrPermissive(PermissionType.MEMORIES, Permission.OPT_OUT)
            )

/**
 * Fail-CLOSED: whether the role may search people (`GET /api/permissions/search-principals`).
 * Mirrors upstream createPeoplePickerAccess: ADMIN passes, and otherwise a search that names no
 * type needs any one of PEOPLE_PICKER VIEW_USERS, VIEW_GROUPS or VIEW_ROLES (all false for USER
 * by default). Without it every search is refused with a 403, so the sharing UIs offer no search.
 */
fun UserRolePermissions?.canSearchPeople(): Boolean =
    this?.name == PEOPLE_PICKER_ADMIN_ROLE ||
        PEOPLE_PICKER_LOOKUPS.values.any { hasAccessStrictOrDenied(PermissionType.PEOPLE_PICKER, it) }

private const val PEOPLE_PICKER_ADMIN_ROLE = "ADMIN"

/** The people-picker lookup each principal type needs. */
private val PEOPLE_PICKER_LOOKUPS = mapOf(
    PrincipalType.USER to Permission.VIEW_USERS,
    PrincipalType.GROUP to Permission.VIEW_GROUPS,
    PrincipalType.ROLE to Permission.VIEW_ROLES,
)

/**
 * What a role can grant on one resource type: upstream `useShareScopes` over `getShareScopes`
 * (`packages/data-provider/src/sharing.ts`, mirrored). People need SHARE, groups and roles
 * SHARE_GROUPS (inherited from SHARE while absent), everyone SHARE_PUBLIC; each principal type also
 * needs its people-picker lookup. A type outside the scope model shares with anyone it can look up.
 * An ADMIN shares any agent with anyone, whatever the role's switches say (upstream
 * `checkShareAccessUnlessAgentAdmin`), but opening one to everyone still needs SHARE_PUBLIC.
 * A null role grants nothing.
 */
data class ShareScopes(
    val people: Boolean,
    val groups: Boolean,
    val everyone: Boolean,
    private val lookups: Set<String>,
) {
    /** Whether a grant to a principal of [principalType] (`user`, `group`, `role`) may be offered. */
    fun allows(principalType: String): Boolean = principalType in lookups && when (principalType) {
        PrincipalType.USER -> people
        PrincipalType.GROUP, PrincipalType.ROLE -> groups
        else -> false
    }

    /** The role can share this resource some way, so the share action is worth offering. */
    val canShare: Boolean get() = lookups.any(::allows) || everyone

    companion object {
        val NONE = ShareScopes(people = false, groups = false, everyone = false, lookups = emptySet())
    }
}

fun UserRolePermissions?.shareScopes(type: PermissionType): ShareScopes {
    val role = this ?: return ShareScopes.NONE
    val flags = role.permissions[type.serverKey]
    val admin = role.name == PEOPLE_PICKER_ADMIN_ROLE
    val lookups = buildSet {
        if (admin || role.hasAccessStrict(PermissionType.PEOPLE_PICKER, Permission.VIEW_USERS)) add(PrincipalType.USER)
        if (admin || role.hasAccessStrict(PermissionType.PEOPLE_PICKER, Permission.VIEW_GROUPS)) add(PrincipalType.GROUP)
        if (admin || role.hasAccessStrict(PermissionType.PEOPLE_PICKER, Permission.VIEW_ROLES)) add(PrincipalType.ROLE)
    }
    val everyone = flags?.get(Permission.SHARE_PUBLIC.serverKey) == true
    if (type !in SHARE_SCOPE_TYPES || (admin && type == PermissionType.AGENTS)) {
        return ShareScopes(people = true, groups = true, everyone = everyone, lookups = lookups)
    }
    val people = flags?.get(Permission.SHARE.serverKey) == true
    val groups = flags?.get(Permission.SHARE_GROUPS.serverKey) ?: people
    return ShareScopes(people = people, groups = groups, everyone = everyone, lookups = lookups)
}

/**
 * The principal types a people search for sharing [type] should name, so the server's result limit
 * isn't spent on people the role can't grant to. Null names none: when all three are allowed, when
 * none is (an empty list would search every type), and when an ADMIN's own lookups leave one out,
 * which servers up to v0.8.7 refuse with a 403.
 */
fun UserRolePermissions?.grantableSearchTypes(type: PermissionType): List<String>? {
    val allowed = PEOPLE_PICKER_LOOKUPS.filterKeys(shareScopes(type)::allows)
    val named = allowed.isNotEmpty() && allowed.size < PEOPLE_PICKER_LOOKUPS.size &&
        allowed.values.all { hasAccessStrictOrDenied(PermissionType.PEOPLE_PICKER, it) }
    return if (named) allowed.keys.toList() else null
}

/** Upstream `SHARE_SCOPE_TYPES`: the resource types whose role permissions carry the three scopes. */
private val SHARE_SCOPE_TYPES = setOf(
    PermissionType.AGENTS,
    PermissionType.PROMPTS,
    PermissionType.MCP_SERVERS,
    PermissionType.REMOTE_AGENTS,
    PermissionType.SKILLS,
    PermissionType.PROJECTS,
    PermissionType.ARTIFACTS,
)
