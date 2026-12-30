package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.artifactError
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryScope
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.model.permissions.shareScopes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The artifact library: the user's own artifacts or those shared with them, searched by title. With
 * [archive], the archived ones of both, which the other list leaves out.
 */
class ArtifactLibraryViewModel internal constructor(
    private val repository: ArtifactsRepository,
    private val roleRepository: RoleRepository,
    permissionsRepository: PermissionsRepository,
    liveRepository: LiveArtifactsRepository,
    private val archive: Boolean,
) : ViewModel() {
    private val _state = MutableStateFlow(ArtifactLibraryUiState(archive = archive))
    val state: StateFlow<ArtifactLibraryUiState> = _state.asStateFlow()

    private var load: Job? = null
    private var cursor: String? = null

    /** [load] is reading the list again behind the rows. */
    private var refreshing = false
    private var liveData = false

    private var held: List<LibraryArtifact> = emptyList()

    /** The artifacts an action is under way for; each takes one at a time. */
    private val busy = mutableSetOf<String>()
    private val copies = LibraryArtifactCopies(repository)
    private val _opened = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** A copy to open. Dropped when the user has left the list meanwhile. */
    val opened: SharedFlow<String> = _opened.asSharedFlow()

    internal val sharing = LibraryArtifactSharing(
        repository = repository,
        roleRepository = roleRepository,
        access = AclController(AclPolicy.Artifact, permissionsRepository, roleRepository, viewModelScope),
        scope = viewModelScope,
        selfId = { liveRepository.userId() },
        onOwnAccessChange = ::reread,
    )

    init {
        viewModelScope.launch {
            repository.available.collect { available -> _state.update { it.copy(available = available) } }
        }
        viewModelScope.launch { roleRepository.userPermissions.collect { draw() } }
        viewModelScope.launch {
            repository.available.first { it == true }
            liveData = repository.liveData.first()
            reload(debounce = false)
        }
    }

    fun selectTab(tab: LibraryTab) {
        if (tab == _state.value.tab) return
        _state.update { it.copy(tab = tab) }
        reload(debounce = false)
    }

    fun setQuery(query: String) {
        if (query == _state.value.query) return
        _state.update { it.copy(query = query) }
        reload(debounce = true)
    }

    fun refresh() = reload(debounce = false)

    /**
     * Back from an artifact, which may be renamed, deleted or no longer the user's to see: reads again
     * as many rows as there are and swaps them in at once, so that the list stays where it was. A
     * next page asked for meanwhile is read along. The rows stay as they are when it fails.
     */
    fun refreshOnReturn() {
        val before = _state.value
        if (load == null || before.loading || (load?.isActive == true && !before.loadingMore)) return
        readAgain(before)
    }

    /** After a change to an artifact: a read under way may still tell of the time before it. */
    private fun reread() {
        val before = _state.value
        val replacing = load?.isActive == true && !refreshing && !before.loadingMore
        if (before.loading || replacing) reload(debounce = false) else readAgain(before)
    }

    private fun readAgain(before: ArtifactLibraryUiState) {
        load?.cancel()
        refreshing = true
        load = viewModelScope.launch {
            val found = mutableListOf<LibraryArtifact>()
            var next: String? = null
            do {
                val after = next
                val page = (list(before, after) as? Result.Success)?.data
                if (page == null) {
                    refreshing = false
                    _state.update {
                        it.copy(
                            loadingMore = false,
                            loadMoreFailed = it.loadMoreFailed || it.loadingMore,
                            // Without rows nothing is left to ask for the ones that come after them.
                            failed = it.failed || (it.rows.isEmpty() && it.hasMore),
                        )
                    }
                    return@launch
                }
                found += page.data
                next = page.nextCursor?.takeIf { it != after }
                val wanted = before.rows.size + if (_state.value.loadingMore) 1 else 0
            } while (next != null && found.size < wanted)
            refreshing = false
            replaceRows(found.distinctBy { it.artifactId }, next)
        }
    }

    /** Every other list-replacing read goes through here; it cancels the one before, a next page's too. */
    private fun reload(debounce: Boolean) {
        if (_state.value.available != true) return
        load?.cancel()
        refreshing = false
        load = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(loading = true, failed = false, loadingMore = false, loadMoreFailed = false) }
            when (val result = list(_state.value, after = null)) {
                is Result.Success -> replaceRows(result.data.data, result.data.nextCursor)
                is Result.Error -> {
                    held = emptyList()
                    _state.update { it.copy(loading = false, failed = true, rows = rows(), hasMore = false) }
                }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun list(state: ArtifactLibraryUiState, after: String?) =
        repository.list(if (archive) LibraryScope.ALL else state.tab.scope, state.query.trim().ifEmpty { null }, archive, after)

    private fun replaceRows(artifacts: List<LibraryArtifact>, next: String?) {
        cursor = next
        held = artifacts
        _state.update {
            it.copy(
                rows = rows(),
                loading = false,
                failed = false,
                hasMore = next != null,
                loadingMore = false,
                loadMoreFailed = false,
            )
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        val after = cursor ?: return
        if (snapshot.loading || snapshot.loadingMore || snapshot.loadMoreFailed) return
        // A search about to replace the list; the page would belong to the old one.
        if (load?.isActive == true && !refreshing) return
        _state.update { it.copy(loadingMore = true) }
        if (refreshing) return
        load = viewModelScope.launch {
            when (val result = list(snapshot, after)) {
                is Result.Success -> {
                    // A cursor answered with itself would page for ever.
                    cursor = result.data.nextCursor?.takeIf { it != after }
                    held = (held + result.data.data).distinctBy { it.artifactId }
                    _state.update { it.copy(rows = rows(), loadingMore = false, hasMore = cursor != null) }
                }
                is Result.Error -> _state.update { it.copy(loadingMore = false, loadMoreFailed = true) }
                Result.Loading -> Unit
            }
        }
    }

    fun retryLoadMore() {
        _state.update { it.copy(loadMoreFailed = false) }
        loadMore()
    }

    /** The artifact's own address, which opens for those with access; not its public link. */
    fun linkTo(artifactId: String): String = repository.webUrl(artifactId, null)

    fun share(artifactId: String) {
        heldOne(artifactId)?.let { sharing.open(it, it.currentVersion) }
    }

    fun rename(artifactId: String, title: String) {
        val artifact = heldOne(artifactId) ?: return
        val trimmed = title.trim()
        if (trimmed.isEmpty() || trimmed == artifact.title) return
        act(artifactId) {
            when (val result = repository.rename(artifact, trimmed)) {
                is Result.Success -> {
                    replace(result.data)
                    reread()
                }
                is Result.Error -> failed(artifactId, result, LibraryActionError.RENAME)
                Result.Loading -> Unit
            }
        }
    }

    fun delete(artifactId: String) = act(artifactId) {
        val result = repository.delete(artifactId)
        when {
            // Deleted by someone else first is as good.
            result is Result.Success || result.isGone() -> remove(artifactId)
            result is Result.Error -> failed(artifactId, result, LibraryActionError.DELETE)
        }
    }

    /** Copies the newest version and opens the copy; [titleOf] words its title from the original's. */
    fun copy(artifactId: String, titleOf: suspend (String) -> String) {
        val artifact = heldOne(artifactId) ?: return
        act(artifactId) {
            when (val result = copies.copy(ArtifactVersionRef(artifactId, artifact.currentVersion), artifact.title, titleOf)) {
                is Result.Success -> _opened.tryEmit(result.data.artifact.artifactId)
                is Result.Error -> failed(artifactId, result, result.copyError())
                Result.Loading -> Unit
            }
        }
    }

    /** Archives the artifact for everyone; from the archive, takes it out. */
    fun archive(artifactId: String) {
        val title = (heldOne(artifactId) ?: return).title.takeIf(String::isNotBlank)
        setArchived(artifactId, !archive) {
            _state.update { it.copy(archiveNotice = LibraryArchiveNotice(artifactId, title, archived = !archive)) }
            remove(artifactId)
        }
    }

    fun undoArchive(notice: LibraryArchiveNotice) = setArchived(notice.artifactId, !notice.archived, onDone = ::reread)

    private fun setArchived(artifactId: String, archived: Boolean, onDone: () -> Unit) = act(artifactId) {
        when (val result = repository.setArchived(artifactId, archived)) {
            is Result.Success -> onDone()
            is Result.Error -> failed(artifactId, result, if (archived) LibraryActionError.ARCHIVE else LibraryActionError.UNARCHIVE)
            Result.Loading -> Unit
        }
    }

    fun endError(error: LibraryActionError) = _state.update { if (it.actionError == error) it.copy(actionError = null) else it }

    fun endNotice(notice: LibraryArchiveNotice) =
        _state.update { if (it.archiveNotice === notice) it.copy(archiveNotice = null) else it }

    private fun act(artifactId: String, block: suspend () -> Unit) {
        if (!busy.add(artifactId)) return
        draw()
        viewModelScope.launch {
            try {
                block()
            } finally {
                busy -= artifactId
                draw()
            }
        }
    }

    private fun failed(artifactId: String, result: Result.Error, error: LibraryActionError) {
        val refusal = result.artifactError()
        val shown = when (refusal?.code) {
            LibraryRefusal.NOT_FOUND -> LibraryActionError.GONE.also { remove(artifactId) }
            LibraryRefusal.REVISION_CONFLICT -> LibraryActionError.OUTDATED.also {
                refusal.current?.artifact?.let(::replace)
                reread()
            }
            else -> error
        }
        _state.update { it.copy(actionError = shown) }
    }

    private fun Result<*>.isGone() = (this as? Result.Error)?.artifactErrorCode() == LibraryRefusal.NOT_FOUND

    private fun heldOne(artifactId: String) = held.firstOrNull { it.artifactId == artifactId }

    /** Takes [next] from the answer to a change and keeps the values that only a list answer carries. */
    private fun replace(next: LibraryArtifact) {
        held = held.map {
            if (it.artifactId == next.artifactId) next.copy(owner = it.owner, everyone = it.everyone, managed = it.managed) else it
        }
        draw()
    }

    private fun remove(artifactId: String) {
        held = held.filter { it.artifactId != artifactId }
        draw()
        reread()
    }

    private fun draw() = _state.update { it.copy(rows = rows()) }

    private fun rows(): List<LibraryArtifactRow> {
        val role = roleRepository.userPermissions.value
        val mayCreate = role.hasAccessStrictOrDenied(PermissionType.ARTIFACTS, Permission.CREATE)
        val mayShare = role.shareScopes(PermissionType.ARTIFACTS).canShare
        return held.map { artifact ->
            LibraryArtifactRow(
                artifactId = artifact.artifactId,
                title = artifact.title.takeIf(String::isNotBlank),
                kind = artifact.kind,
                version = artifact.currentVersion,
                // Without live data on the server, a page that declares some reads none.
                live = artifact.isLive && liveData,
                owner = artifact.owner?.takeIf { archive && it.isNotBlank() },
                menu = libraryMenu(
                    canShare = mayShare && PermissionBits.has(artifact.permissions, PermissionBits.SHARE),
                    canCopy = mayCreate && PermissionBits.has(artifact.permissions, PermissionBits.VIEW),
                    canRename = PermissionBits.has(artifact.permissions, PermissionBits.EDIT),
                    canRemove = artifact.managed == true || PermissionBits.has(artifact.permissions, PermissionBits.DELETE),
                    archived = archive,
                ),
                busy = artifact.artifactId in busy,
            )
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

private val LibraryTab.scope: String
    get() = when (this) {
        LibraryTab.MINE -> LibraryScope.MINE
        LibraryTab.SHARED -> LibraryScope.SHARED
    }
