package com.garfiec.librechat.core.data.acl

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.permissionUpdateFailure
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.AccessRoleIds
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourcePermissions
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.acl.AclEntry
import com.garfiec.librechat.core.model.acl.AclError
import com.garfiec.librechat.core.model.acl.AclSearch
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.acl.PermissionUpdateFailure
import com.garfiec.librechat.core.model.isListed
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.ShareScopes
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.permissions.canSearchPeople
import com.garfiec.librechat.core.model.permissions.grantableSearchTypes
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.model.permissions.shareScopes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What an access editor works on: the resource type the `/api/permissions` routes take, the role
 * permission type that gates public sharing, and the roles with special meaning.
 *
 * @param ownerRoleId the creator's role: its grant is shown locked and never offered.
 * @param defaultRoleId the role a new grant and public access take.
 * @param coOwned any number of people may own it, and a grant's role can be changed in place. The
 *   server lets the last owner go, so the only owner's grant is the one shown locked.
 * @param choosesPublicRole the role everyone has can be picked while it is public.
 */
class AclPolicy(
    val resourceType: String,
    val permissionType: PermissionType,
    val ownerRoleId: String?,
    val defaultRoleId: String?,
    val coOwned: Boolean = false,
    val choosesPublicRole: Boolean = false,
) {
    companion object {
        /** A Chat Project (v0.9.0-rc1): its owner shares it as viewer or editor. */
        val Project = AclPolicy(
            resourceType = ResourceType.PROJECT,
            permissionType = PermissionType.PROJECTS,
            ownerRoleId = "${ResourceType.PROJECT}_owner",
            defaultRoleId = "${ResourceType.PROJECT}_viewer",
        )

        /** A shared link: viewers only; the owner can't be changed (upstream rejects it with a 400). */
        val SharedLink = AclPolicy(
            resourceType = ResourceType.SHARED_LINK,
            permissionType = PermissionType.SHARED_LINKS,
            ownerRoleId = AccessRoleIds.SHARED_LINK_OWNER,
            defaultRoleId = AccessRoleIds.SHARED_LINK_VIEWER,
        )

        /** An Artifact Library artifact (v0.9.0-rc1): viewers, editors and any number of owners. */
        val Artifact = AclPolicy(
            resourceType = ResourceType.ARTIFACT,
            permissionType = PermissionType.ARTIFACTS,
            ownerRoleId = "${ResourceType.ARTIFACT}_owner",
            defaultRoleId = "${ResourceType.ARTIFACT}_viewer",
            coOwned = true,
        )

        val Agent = AclPolicy(
            resourceType = ResourceType.AGENT,
            permissionType = PermissionType.AGENTS,
            ownerRoleId = "${ResourceType.AGENT}_owner",
            defaultRoleId = "${ResourceType.AGENT}_viewer",
            coOwned = true,
            choosesPublicRole = true,
        )

        val PromptGroup = AclPolicy(
            resourceType = ResourceType.PROMPT_GROUP,
            permissionType = PermissionType.PROMPTS,
            ownerRoleId = "${ResourceType.PROMPT_GROUP}_owner",
            defaultRoleId = "${ResourceType.PROMPT_GROUP}_viewer",
            coOwned = true,
            choosesPublicRole = true,
        )

        /** What event automations listen to. Its controller takes a `sharesPublicly` of its own. */
        val EventConnection = AclPolicy(
            resourceType = ResourceType.EVENT_CONNECTION,
            permissionType = PermissionType.AGENT_EVENTS,
            ownerRoleId = "${ResourceType.EVENT_CONNECTION}_owner",
            defaultRoleId = "${ResourceType.EVENT_CONNECTION}_viewer",
            coOwned = true,
            choosesPublicRole = true,
        )
    }
}

/**
 * Drives an access editor for one resource at a time over `/api/permissions`: reads its grants
 * and the roles it offers on [open], searches people to add, and grants, revokes or flips public
 * access on request. [state] is what the `:core:ui` `AclSharingSection` renders.
 *
 * Gates follow the server, fail-closed: public access needs the role's [AclPolicy.permissionType]
 * SHARE_PUBLIC, and people search needs an ADMIN, or any of PEOPLE_PICKER VIEW_USERS, VIEW_GROUPS or
 * VIEW_ROLES: the server searches only the types the role may see and answers `search-principals`
 * with a 403 when it may see none. Servers up to v0.8.7 send that 403 to an ADMIN too, which ends the
 * search until the editor opens again. Who may open the editor at all is the host's call.
 *
 * Writes send `public` only when public access is what changes: the server checks SHARE_PUBLIC
 * whenever `public` is true, so echoing it on a grant would refuse anyone without SHARE_PUBLIC on
 * a link that is already public (the repository adds it for older servers that need it). After a write the grants are read again, since the PUT answers
 * with only what it granted.
 *
 * Results that land after the editor closed or moved to another resource are dropped.
 */
class AclController(
    private val policy: AclPolicy,
    private val permissionsRepository: PermissionsRepository,
    private val roleRepository: RoleRepository,
    private val scope: CoroutineScope,
    /** Who may share with everyone, for a type whose server goes by a system grant, not the role's SHARE_PUBLIC. */
    private val sharesPublicly: StateFlow<Boolean>? = null,
) {
    private val phase = MutableStateFlow<Phase>(Phase.Closed)
    private val search = MutableStateFlow(AclSearch())

    /** Counts opens and closes; an async step writes back only while it still matches. */
    private var generation = 0L
    private var resourceId: String? = null
    private var searchJob: Job? = null

    val state: StateFlow<AclState> = combine(
        phase,
        search,
        roleRepository.userPermissions,
        sharesPublicly ?: MutableStateFlow(false),
    ) { phase, search, role, _ ->
        render(phase, search, gates(role))
    }.stateIn(scope, SharingStarted.Eagerly, AclState.Closed)

    fun open(resourceId: String) {
        this.resourceId = resourceId
        val gen = ++generation
        resetSearch()
        phase.value = Phase.Loading
        scope.launch { load(gen, resourceId) }
    }

    fun retry() {
        val id = resourceId ?: return
        if (phase.value !is Phase.Failed) return
        val gen = ++generation
        phase.value = Phase.Loading
        scope.launch { load(gen, id) }
    }

    fun close() {
        generation++
        resourceId = null
        resetSearch()
        phase.value = Phase.Closed
    }

    fun setGrantRole(accessRoleId: String) {
        phase.update { current ->
            if (current is Phase.Ready && current.roles.any { it.accessRoleId == accessRoleId }) {
                current.copy(grantRoleId = accessRoleId)
            } else {
                current
            }
        }
    }

    /** See [revoke] for [onLanded]. */
    fun setPublic(enabled: Boolean, onLanded: () -> Unit = {}) {
        val current = phase.value as? Phase.Ready ?: return
        if (current.busy || enabled == current.isPublic || !canChangePublic(current, currentGates())) return
        if (!enabled && current.isPublicOnlyOwner()) return
        val body = if (enabled) {
            val roleId = current.publicRoleId ?: current.defaultGrantRole() ?: return
            UpdateResourcePermissionsRequest(public = true, publicAccessRoleId = roleId)
        } else {
            UpdateResourcePermissionsRequest(public = false)
        }
        write(current, body, onLanded)
    }

    /** Changes the role everyone has; only where the policy [AclPolicy.choosesPublicRole]. */
    fun setPublicRole(accessRoleId: String) {
        val current = phase.value as? Phase.Ready ?: return
        if (current.busy || accessRoleId == current.publicRoleId) return
        if (current.publicRoleChoices(currentGates()).none { it.accessRoleId == accessRoleId }) return
        write(current, UpdateResourcePermissionsRequest(public = true, publicAccessRoleId = accessRoleId))
    }

    fun grant(principal: Principal) {
        val current = phase.value as? Phase.Ready ?: return
        if (current.busy) return
        val roleId = current.grantRoleId ?: return
        if (current.principals.isListed(principal)) return
        write(
            current,
            UpdateResourcePermissionsRequest(updated = listOf(principal.copy(accessRoleId = roleId))),
            onSuccess = ::resetSearch,
        )
    }

    /** [onLanded] runs once the server has taken it, also when the editor closed meanwhile. */
    fun revoke(principal: Principal, onLanded: () -> Unit = {}) {
        val current = phase.value as? Phase.Ready ?: return
        val granted = current.principals.find { it.key == principal.key } ?: return
        if (current.busy || current.isLocked(granted)) return
        write(current, UpdateResourcePermissionsRequest(removed = listOf(principal)), onLanded)
    }

    /** Changes the role of someone who already has access; only where the policy is [AclPolicy.coOwned]. See [revoke]. */
    fun setRole(principal: Principal, accessRoleId: String, onLanded: () -> Unit = {}) {
        val current = phase.value as? Phase.Ready ?: return
        val granted = current.principals.find { it.key == principal.key } ?: return
        if (current.busy || accessRoleId == granted.accessRoleId) return
        if (current.roleChoices(granted, currentGates()).none { it.accessRoleId == accessRoleId }) return
        // Without viewInsights the server keeps what it has.
        val updated = granted.copy(accessRoleId = accessRoleId, viewInsights = null)
        write(current, UpdateResourcePermissionsRequest(updated = listOf(updated)), onLanded)
    }

    /** Lets someone with access read the agent's Insights, or stops it; only an administrator is told who may. */
    fun setInsights(principal: Principal, enabled: Boolean) {
        val current = phase.value as? Phase.Ready ?: return
        val granted = current.principals.find { it.key == principal.key } ?: return
        if (current.busy || granted.isAdmin == true || granted.viewInsights != !enabled) return
        write(current, UpdateResourcePermissionsRequest(updated = listOf(granted.copy(viewInsights = enabled))))
    }

    fun onSearchQueryChange(query: String) {
        searchJob?.cancel()
        // The server answers 400 to a too-short query, so one is never sent.
        if (search.value.refused) return
        if (!AclSearch.isSendable(query) || resourceId == null || !currentGates().canSearch) {
            search.value = AclSearch(query = query)
            return
        }
        // Searching from the first keystroke, so the debounce never reads as "no matches".
        search.value = search.value.copy(query = query, searching = true, failed = false)
        searchJob = scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val types = roleRepository.userPermissions.value.grantableSearchTypes(policy.permissionType)
            val result = permissionsRepository.searchPrincipals(query.trim(), types)
            if (search.value.query != query) return@launch
            search.value = when (result) {
                is Result.Success -> AclSearch(query = query, results = result.data)
                is Result.Error -> {
                    val refused = (result.exception as? ApiException)?.statusCode == HTTP_FORBIDDEN
                    if (refused) AclSearch(refused = true) else AclSearch(query = query, failed = true)
                }
                is Result.Loading -> return@launch
            }
        }
    }

    private fun resetSearch() {
        searchJob?.cancel()
        searchJob = null
        search.value = AclSearch()
    }

    private suspend fun load(gen: Long, id: String) {
        val roles = scope.async { permissionsRepository.getResourceRoles(policy.resourceType) }
        val grants = permissionsRepository.getResourcePermissions(policy.resourceType, id)
        val assignable = assignableRoles((roles.await() as? Result.Success)?.data.orEmpty())
        if (gen != generation) return
        phase.value = when (grants) {
            is Result.Success -> Phase.Ready(
                principals = grants.data.principals,
                isPublic = grants.data.public,
                publicRoleId = grants.data.publicAccessRoleId,
                roles = assignable,
                grantRoleId = assignable.firstOrNull { it.accessRoleId == policy.defaultRoleId }?.accessRoleId
                    ?: assignable.firstOrNull()?.accessRoleId,
            )
            is Result.Error -> Phase.Failed(grants.toAclError())
            is Result.Loading -> return
        }
    }

    /** The roles a grant may take: the owner's only where it is shared; the default alone when the list didn't load. */
    private fun assignableRoles(serverRoles: List<AccessRole>): List<AccessRole> {
        val offered = serverRoles.filter { policy.coOwned || it.accessRoleId != policy.ownerRoleId }
        if (offered.isNotEmpty()) return offered
        return listOfNotNull(policy.defaultRoleId?.let { AccessRole(accessRoleId = it) })
    }

    private fun write(
        current: Phase.Ready,
        body: UpdateResourcePermissionsRequest,
        onLanded: () -> Unit = {},
        onSuccess: () -> Unit = {},
    ) {
        val id = resourceId ?: return
        val gen = generation
        phase.value = current.copy(busy = true, error = null)
        scope.launch {
            val result = permissionsRepository.updateResourcePermissions(policy.resourceType, id, body)
            if (result is Result.Success) onLanded()
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> {
                    val fresh = permissionsRepository.getResourcePermissions(policy.resourceType, id)
                    if (gen != generation) return@launch
                    val base = phase.value as? Phase.Ready ?: return@launch
                    val next = (fresh as? Result.Success)?.let { base.withGrants(it.data) } ?: base.applied(body)
                    phase.value = next.copy(busy = false, error = null)
                    onSuccess()
                }
                is Result.Error -> {
                    val error = result.toAclError()
                    // The server answered this one with a 200, so the rest of the change may have landed.
                    val fresh = if (error == AclError.NOT_GRANTED) {
                        permissionsRepository.getResourcePermissions(policy.resourceType, id) as? Result.Success
                    } else {
                        null
                    }
                    if (gen != generation) return@launch
                    phase.update { now ->
                        val base = now as? Phase.Ready ?: return@update now
                        (fresh?.let { base.withGrants(it.data) } ?: base).copy(busy = false, error = error)
                    }
                }
                is Result.Loading -> Unit
            }
        }
    }

    private fun isOwner(principal: Principal): Boolean =
        policy.ownerRoleId != null && principal.accessRoleId == policy.ownerRoleId

    private fun Phase.Ready.isPublicOwner(): Boolean = isPublic && publicRoleId != null && publicRoleId == policy.ownerRoleId

    private fun Phase.Ready.isLocked(principal: Principal): Boolean =
        isOwner(principal) && (!policy.coOwned || (principals.count(::isOwner) == 1 && !isPublicOwner()))

    /** Closing it to everyone would leave it without an owner, which the server lets happen. */
    private fun Phase.Ready.isPublicOnlyOwner(): Boolean = policy.coOwned && isPublicOwner() && principals.none(::isOwner)

    /** What [principal]'s role can become: the server checks the scope of whoever is granted. */
    private fun Phase.Ready.roleChoices(principal: Principal, gates: Gates): List<AccessRole> =
        if (policy.coOwned && !isLocked(principal) && gates.scopes.allows(principal.type)) roles else emptyList()

    private fun Phase.Ready.publicRoleChoices(gates: Gates): List<AccessRole> =
        if (policy.choosesPublicRole && isPublic && gates.canSharePublic && !isPublicOnlyOwner()) roles else emptyList()

    /** Turning public access off needs no SHARE_PUBLIC. Links and projects keep their switch hidden without it. */
    private fun canChangePublic(current: Phase.Ready, gates: Gates): Boolean =
        gates.canSharePublic || (policy.coOwned && current.isPublic)

    private fun Phase.Ready.defaultGrantRole(): String? =
        roles.firstOrNull { it.accessRoleId == policy.defaultRoleId }?.accessRoleId ?: roles.firstOrNull()?.accessRoleId

    private fun currentGates(): Gates = gates(roleRepository.userPermissions.value)

    private fun gates(role: UserRolePermissions?) = Gates(
        canSharePublic = sharesPublicly?.value
            ?: role.hasAccessStrictOrDenied(policy.permissionType, Permission.SHARE_PUBLIC),
        canSearch = role.canSearchPeople(),
        scopes = role.shareScopes(policy.permissionType),
    )

    private fun render(phase: Phase, search: AclSearch, gates: Gates): AclState = when (phase) {
        Phase.Closed -> AclState.Closed
        Phase.Loading -> AclState.Loading
        is Phase.Failed -> AclState.Failed(phase.error)
        is Phase.Ready -> {
            AclState.Ready(
                entries = phase.principals
                    .sortedByDescending(::isOwner)
                    .map { AclEntry(principal = it, locked = phase.isLocked(it), roles = phase.roleChoices(it, gates)) },
                isPublic = phase.isPublic,
                publicRoleId = phase.publicRoleId,
                publicRoles = phase.publicRoleChoices(gates),
                publicLocked = phase.isPublicOnlyOwner(),
                canSharePublic = canChangePublic(phase, gates),
                canSearch = gates.canSearch && !search.refused,
                roles = phase.roles,
                grantRoleId = phase.grantRoleId,
                changesRoles = policy.coOwned,
                search = if (gates.canSearch) {
                    search.copy(results = search.results.filter { !phase.principals.isListed(it) && gates.scopes.allows(it.type) })
                } else {
                    AclSearch()
                },
                busy = phase.busy,
                error = phase.error,
            )
        }
    }

    /** [scopes] drops the people a role may not grant this type to (SHARE, SHARE_GROUPS). */
    private data class Gates(val canSharePublic: Boolean, val canSearch: Boolean, val scopes: ShareScopes)

    private sealed interface Phase {
        data object Closed : Phase
        data object Loading : Phase
        data class Failed(val error: AclError) : Phase
        data class Ready(
            val principals: List<Principal>,
            val isPublic: Boolean,
            val publicRoleId: String?,
            val roles: List<AccessRole>,
            val grantRoleId: String?,
            val busy: Boolean = false,
            val error: AclError? = null,
        ) : Phase {
            fun withGrants(grants: ResourcePermissions) = copy(
                principals = grants.principals,
                isPublic = grants.public,
                publicRoleId = grants.publicAccessRoleId,
            )

            /** What [body] did, for when the read-back after it failed: the write itself landed. */
            fun applied(body: UpdateResourcePermissionsRequest): Ready {
                val removed = body.removed.mapTo(HashSet()) { it.key }
                val before = principals.associateBy { it.key }
                val updated = body.updated.associate { it.key to it.copy(viewInsights = it.viewInsights ?: before[it.key]?.viewInsights) }
                val kept = principals.filterNot { it.key in removed || it.key in updated }
                return copy(
                    principals = kept + updated.values,
                    isPublic = body.public ?: isPublic,
                    publicRoleId = when (body.public) {
                        true -> body.publicAccessRoleId
                        false -> null
                        null -> publicRoleId
                    },
                )
            }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

/** A principal's identity across the grants list and search results (Entra hits may lack an id). */
internal val Principal.key: String get() = "$type:${id ?: idOnTheSource}"

/**
 * The 400 upstream answers any change touching a shared link's owner with
 * (`rejectSharedLinkOwnerPermissionChanges`). Mirrored by hand; see `scripts/mirrors.json`
 * `shared-link-owner-protection`.
 */
internal const val OWNER_PROTECTED_MESSAGE = "Shared link owner permissions cannot be changed"

@Serializable
private data class AclErrorBody(val message: String? = null)

private val errorJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal fun Result.Error.toAclError(): AclError {
    val api = exception as? ApiException
    val bodyMessage = api?.body?.let { text ->
        runCatching { errorJson.decodeFromString(AclErrorBody.serializer(), text) }.getOrNull()?.message
    }
    when (permissionUpdateFailure()) {
        PermissionUpdateFailure.BUSY -> return AclError.BUSY
        PermissionUpdateFailure.UNAVAILABLE -> return AclError.UNAVAILABLE
        PermissionUpdateFailure.AUDIT_UNAVAILABLE -> return AclError.AUDIT_UNAVAILABLE
        PermissionUpdateFailure.PRINCIPAL_PREPARATION_FAILED -> return AclError.PRINCIPAL_PREPARATION_FAILED
        PermissionUpdateFailure.DIRECTORY_VERIFICATION_UNAVAILABLE -> return AclError.DIRECTORY_VERIFICATION_UNAVAILABLE
        PermissionUpdateFailure.NOT_GRANTED -> return AclError.NOT_GRANTED
        null -> Unit
    }
    return when {
        api?.statusCode == HTTP_BAD_REQUEST && bodyMessage == OWNER_PROTECTED_MESSAGE -> AclError.OWNER_PROTECTED
        api?.statusCode == HTTP_FORBIDDEN -> AclError.FORBIDDEN
        api?.statusCode == HTTP_NOT_FOUND -> AclError.NOT_FOUND
        kind == FailureKind.Network || kind == FailureKind.Timeout -> AclError.NETWORK
        else -> AclError.GENERIC
    }
}

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
