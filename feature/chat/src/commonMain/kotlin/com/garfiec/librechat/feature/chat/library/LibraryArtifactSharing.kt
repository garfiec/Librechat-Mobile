package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.artifactError
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactKind
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlace
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.liveToolLabel
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.model.permissions.shareScopes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The share sheet of one library artifact: the people with access, whose grants [access] reads and
 * writes, and its public link. The caller opens it only for someone who holds SHARE on the artifact.
 *
 * Making or changing a link also needs the role's ARTIFACTS SHARE_PUBLIC. Without it, a link that is
 * there can still be copied and turned off, as the server allows. What lands after the sheet closed
 * is dropped.
 */
internal class LibraryArtifactSharing(
    private val repository: ArtifactsRepository,
    private val roleRepository: RoleRepository,
    val access: AclController,
    private val scope: CoroutineScope,
    private val selfId: suspend () -> String?,
    /** The user has changed what they may do with the artifact, and the sheet has closed. */
    private val onOwnAccessChange: () -> Unit,
    private val now: () -> Instant = { Clock.System.now() },
) {
    private data class Session(
        val artifact: LibraryArtifact,
        val shown: Int,
        val page: LibrarySharingPage = LibrarySharingPage.ROOT,
        val selfId: String? = null,
        val offersLinks: Boolean = false,
        val loading: Boolean = true,
        val loadFailed: Boolean = false,
        val link: LibraryArtifactLink? = null,
        /** [link] had ended when the server gave it out, so the server still holds it. */
        val heldPastEnd: Boolean = false,
        val hasEmbeds: Boolean = false,
        val draftVersion: Int? = shown,
        val draftEnd: LibraryLinkEnd? = null,
        val maxDays: Int? = null,
        val busy: Boolean = false,
        val error: LibraryLinkError? = null,
        val hidden: List<LibraryHiddenRow> = emptyList(),
        val hiddenFailed: Boolean = false,
        val reads: List<String> = emptyList(),
        val readsFailed: Boolean = false,
    ) {
        fun isEnded(now: Instant): Boolean = link?.isEnded(now) == true

        fun defaultEnd() = LibraryLinkEnd(minOf(DEFAULT_DAYS, maxDays ?: DEFAULT_DAYS))
    }

    private val session = MutableStateFlow<Session?>(null)

    /** Counts opens and closes; an async step writes back only while it still matches. */
    private var generation = 0
    private var hiddenJob: Job? = null

    /**
     * There is something to do on the sheet of [artifactId]: the role may share it with someone, or it
     * has a public link, which can be copied and turned off without that.
     */
    fun offered(artifactId: String): Flow<Boolean> =
        combine(repository.publicLinks, roleRepository.userPermissions) { links, role ->
            role.shareScopes(PermissionType.ARTIFACTS).canShare to links
        }.distinctUntilChanged().map { (canShare, links) -> canShare || (links && hasLink(artifactId)) }

    private suspend fun hasLink(artifactId: String): Boolean =
        (repository.link(artifactId) as? Result.Success)?.data?.link != null

    val ui: StateFlow<LibrarySharingUi?> =
        combine(session, access.state, roleRepository.userPermissions) { session, people, role ->
            session?.toUi(people, role)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Opens the sheet on [artifact], whose version [shown] is on screen. */
    fun open(artifact: LibraryArtifact, shown: Int) {
        val gen = ++generation
        session.value = Session(artifact, shown)
        if (artifact.resourceId.isNotEmpty()) access.open(artifact.resourceId)
        scope.launch {
            val id = selfId()
            val links = repository.publicLinks.first()
            change(gen) { it.copy(selfId = id, offersLinks = links) }
            if (links) {
                loadLink(gen)
                loadReads(gen)
            }
        }
    }

    fun close() {
        generation++
        hiddenJob?.cancel()
        access.close()
        session.value = null
    }

    fun setRole(principal: Principal, accessRoleId: String) = access.setRole(principal, accessRoleId, whenOwn(principal))

    fun revoke(principal: Principal) = access.revoke(principal, whenOwn(principal))

    private fun whenOwn(principal: Principal): () -> Unit {
        val isOwn = principal.type == PrincipalType.USER && principal.id != null && principal.id == session.value?.selfId
        return {
            if (isOwn) {
                close()
                onOwnAccessChange()
            }
        }
    }

    fun showPage(page: LibrarySharingPage) = change(generation) { it.copy(page = page, error = null) }

    fun retryLink() {
        val gen = generation
        change(gen) { it.copy(loading = true, loadFailed = false) }
        scope.launch { loadLink(gen) }
    }

    fun setDraftVersion(version: Int?) {
        change(generation) { it.copy(draftVersion = version, error = null) }
        loadHidden(generation)
    }

    fun setDraftEnd(end: LibraryLinkEnd?) = change(generation) { it.copy(draftEnd = end, error = null) }

    fun createLink() {
        val current = session.value ?: return
        if (current.isEnded(now())) createAgain(current) else save(current, current.draftVersion, current.draftEnd)
    }

    /**
     * The server lets go of a link at its end, and then only a new one can be made. It still holds
     * one that ended by the administrator's limit, which gets a new end and keeps its address.
     */
    private fun createAgain(current: Session) = whileBusy(current) { gen ->
        val held = when (val read = repository.link(current.artifact.artifactId)) {
            is Result.Success -> read.data.link
            is Result.Error -> return@whileBusy refused(gen, read)
            Result.Loading -> null
        }
        if (held != null && !held.isEnded(now())) {
            change(gen) { it.withLink(held).copy(busy = false, error = LibraryLinkError.CONFLICT) }
            return@whileBusy loadHidden(gen)
        }
        val end = current.draftEnd ?: current.defaultEnd()
        change(gen) { it.copy(link = held, draftEnd = end) }
        val result = repository.saveLink(current.artifact.artifactId, held, current.draftVersion, end)
        val limit = (result as? Result.Error)?.artifactError()?.maxDays
        // The end was this app's guess, not a choice, so the longest the server allows does as well.
        val guessedTooLong = current.draftEnd == null && limit != null
        saved(
            gen,
            if (guessedTooLong) {
                repository.saveLink(current.artifact.artifactId, held, current.draftVersion, LibraryLinkEnd(limit))
            } else {
                result
            },
        )
    }

    fun changeVersion(version: Int?) = changeLink { current, link ->
        if (version != link.version) save(current, version)
    }

    fun changeEnd(end: LibraryLinkEnd) = changeLink { current, link -> save(current, link.version, end) }

    fun replaceAddress() = changeLink { current, link -> save(current, link.version, replace = true) }

    private fun changeLink(block: (Session, LibraryArtifactLink) -> Unit) {
        val current = session.value ?: return
        block(current, current.link ?: return)
    }

    private fun save(current: Session, version: Int?, end: LibraryLinkEnd? = null, replace: Boolean = false) =
        whileBusy(current) { gen ->
            saved(gen, repository.saveLink(current.artifact.artifactId, current.link, version, end, replace))
        }

    private fun whileBusy(current: Session, block: suspend (gen: Int) -> Unit) {
        if (current.busy || !roleRepository.userPermissions.value.mayPublish()) return
        val gen = generation
        change(gen) { it.copy(busy = true, error = null) }
        scope.launch { block(gen) }
    }

    private suspend fun saved(gen: Int, result: Result<LibraryArtifactLink>) {
        when (result) {
            is Result.Success -> {
                change(gen) { it.withLink(result.data).copy(busy = false) }
                loadHidden(gen)
            }
            is Result.Error -> refused(gen, result)
            Result.Loading -> Unit
        }
    }

    fun turnOffLink() {
        val current = session.value ?: return
        if (current.busy || current.link == null) return
        val gen = generation
        change(gen) { it.copy(busy = true, error = null) }
        scope.launch {
            when (val result = repository.withdrawLink(current.artifact.artifactId)) {
                is Result.Success -> {
                    change(gen) { it.withLink(null).copy(busy = false, page = LibrarySharingPage.ROOT) }
                    loadHidden(gen)
                }
                is Result.Error -> refused(gen, result)
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun refused(gen: Int, result: Result.Error) {
        val refusal = result.artifactError()
        val hadEnded = session.value?.isEnded(now()) == true
        val error = when (refusal?.code) {
            "link_conflict" -> LibraryLinkError.CONFLICT
            "too_many_links" -> LibraryLinkError.TOO_MANY
            "links_disabled" -> LibraryLinkError.SWITCHED_OFF
            "forbidden" -> LibraryLinkError.FORBIDDEN
            "invalid_end" -> if (refusal.maxDays != null) LibraryLinkError.TOO_LONG else LibraryLinkError.FAILED
            else -> LibraryLinkError.FAILED
        }
        // Someone else changed the link, or it reached its end: what there is now is shown, with the reason.
        if (error == LibraryLinkError.CONFLICT) loadLink(gen)
        change(gen) {
            val maxDays = refusal?.maxDays ?: it.maxDays
            it.copy(
                busy = false,
                error = if (error == LibraryLinkError.CONFLICT && hadEnded && it.link == null) LibraryLinkError.ENDED else error,
                maxDays = maxDays,
                draftEnd = it.draftEnd?.takeIf { end -> maxDays == null || (end.days ?: Int.MAX_VALUE) <= maxDays },
            )
        }
    }

    private suspend fun loadLink(gen: Int) {
        val artifactId = session.value?.artifact?.artifactId ?: return
        when (val result = repository.link(artifactId)) {
            is Result.Success -> {
                change(gen) { it.withLink(result.data.link).copy(loading = false, loadFailed = false, hasEmbeds = result.data.hasEmbeds) }
                loadHidden(gen)
            }
            is Result.Error -> change(gen) { it.copy(loading = false, loadFailed = true) }
            Result.Loading -> Unit
        }
    }

    /** For the version the link shows, or the one a new link would. */
    private fun loadHidden(gen: Int) {
        hiddenJob?.cancel()
        val current = session.value ?: return
        if (gen != generation || !current.hasEmbeds) return
        val version = if (current.link != null && !current.isEnded(now())) current.link.version else current.draftVersion
        hiddenJob = scope.launch {
            val result = repository.hiddenPlaces(current.artifact.artifactId, version)
            change(gen) {
                when (result) {
                    is Result.Success -> it.copy(hidden = result.data.places.map(LibraryHiddenPlace::toRow), hiddenFailed = false)
                    is Result.Error -> it.copy(hidden = emptyList(), hiddenFailed = true)
                    Result.Loading -> it
                }
            }
        }
    }

    private suspend fun loadReads(gen: Int) {
        val artifact = session.value?.artifact?.takeIf { it.isLive } ?: return
        if (!repository.liveData.first()) return
        val result = repository.get(artifact.artifactId)
        change(gen) {
            when (result) {
                is Result.Success -> {
                    val calls = result.data.version?.live?.calls.orEmpty().values
                    it.copy(reads = calls.map { call -> liveToolLabel(server = call.server, tool = call.tool) }.distinct())
                }
                is Result.Error -> it.copy(readsFailed = true)
                Result.Loading -> it
            }
        }
    }

    private fun change(gen: Int, block: (Session) -> Session) {
        if (gen == generation) session.update { it?.let(block) }
    }

    /** What was chosen for a new link starts over with each link. */
    private fun Session.withLink(next: LibraryArtifactLink?) =
        copy(link = next, heldPastEnd = next?.isEnded(now()) == true, draftVersion = shown, draftEnd = null)

    private fun Session.toUi(people: AclState, role: UserRolePermissions?) = LibrarySharingUi(
        page = page,
        people = people.takeIf { artifact.resourceId.isNotEmpty() && role.shareScopes(PermissionType.ARTIFACTS).canShare },
        peopleSummary = (people as? AclState.Ready)?.summary(selfId),
        selfId = selfId,
        link = if (offersLinks) linkUi(role) else null,
    )

    private fun Session.linkUi(role: UserRolePermissions?): LibraryLinkUi {
        val ended = isEnded(now())
        return LibraryLinkUi(
            phase = when {
                loading -> LibraryLinkPhase.LOADING
                loadFailed -> LibraryLinkPhase.FAILED
                link == null -> LibraryLinkPhase.OFF
                ended -> LibraryLinkPhase.ENDED
                else -> LibraryLinkPhase.ON
            },
            url = link?.let { repository.publicLinkUrl(it.linkId) }.takeUnless { ended },
            version = link?.version,
            endsAt = link?.expiresAt,
            keepsAddress = heldPastEnd,
            canPublish = role.mayPublish(),
            shownVersion = shown,
            newestVersion = maxOf(artifact.currentVersion, shown),
            draftVersion = draftVersion,
            draftEnd = draftEnd ?: if (ended) defaultEnd() else null,
            ends = if (link == null) listOf(null) + endsWithin(maxDays) else endsWithin(maxDays),
            maxDays = maxDays,
            isBuilt = artifact.kind == LibraryArtifactKind.REACT,
            busy = busy,
            error = error,
            hidden = hidden,
            hiddenFailed = hiddenFailed,
            reads = reads,
            readsFailed = readsFailed,
        )
    }

    private companion object {
        /** Upstream `publicLinks.defaultDays`, which an administrator may change (scripts/mirrors.json). */
        const val DEFAULT_DAYS = 30
        val END_DAYS = listOf(7, 30, 90, 365)

        fun endsWithin(maxDays: Int?): List<LibraryLinkEnd> = when (maxDays) {
            null -> END_DAYS.map { LibraryLinkEnd(it) } + LibraryLinkEnd(null)
            else -> (END_DAYS.filter { it < maxDays } + maxDays).map { LibraryLinkEnd(it) }
        }
    }
}

private fun LibraryArtifactLink.isEnded(now: Instant): Boolean = expiresAt?.let(::parseIsoInstantOrNull)?.let { it <= now } == true

private fun UserRolePermissions?.mayPublish(): Boolean =
    hasAccessStrictOrDenied(PermissionType.ARTIFACTS, Permission.SHARE_PUBLIC)

private fun AclState.Ready.summary(selfId: String?): LibraryPeopleSummary {
    val (self, others) = entries.map { it.principal }.partition { it.type == PrincipalType.USER && it.id == selfId }
    return LibraryPeopleSummary(
        everyone = isPublic,
        includesSelf = self.isNotEmpty(),
        names = others.map { isolated(it.label()) },
        everyoneRoleId = publicRoleId,
    )
}

private fun Principal.label(): String =
    listOfNotNull(name, email, id, idOnTheSource).firstOrNull { it.isNotBlank() }.orEmpty()

private fun LibraryHiddenPlace.toRow() = LibraryHiddenRow(
    name = isolated(title?.takeIf(String::isNotBlank) ?: name),
    reason = when (reason) {
        "no_link" -> LibraryHiddenReason.NO_LINK
        "other_version" -> LibraryHiddenReason.OTHER_VERSION
        else -> LibraryHiddenReason.NOT_SHARED
    },
)
