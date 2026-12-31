package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.acl.AclController
import com.garfiec.librechat.core.data.acl.AclPolicy
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.ArtifactPlace
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * One library artifact: its page, its versions and restore, details, copy, archive, delete and its sharing.
 * While the screen is up, the version it shows is the one a run's display question is answered
 * for (by the page's report); every other question is declined by the repository.
 */
@OptIn(ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
class LibraryArtifactViewerViewModel internal constructor(
    private val repository: ArtifactsRepository,
    liveRepository: LiveArtifactsRepository,
    mcpRepository: McpRepository,
    permissionsRepository: PermissionsRepository,
    roleRepository: RoleRepository,
    support: LivePageSupport,
    era: LiveEra,
    private val savedState: SavedStateHandle,
    private val artifactId: String,
    version: Int?,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val clock: TimeSource = TimeSource.Monotonic,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryArtifactViewerUiState())
    val state: StateFlow<LibraryArtifactViewerUiState> = _state.asStateFlow()

    private var address: LibraryArtifactAddress? = null
    private var artifact: LibraryArtifact? = null

    /** The user manages the server's artifacts. Null until asked, as the address doesn't say it. */
    private var managed: Boolean? = null
    private val copies = LibraryArtifactCopies(repository)
    private val _opened = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** A copy to open. Dropped when the user has left the artifact meanwhile. */
    val opened: SharedFlow<String> = _opened.asSharedFlow()
    private var renderId = Uuid.random().toString()
    private var visible = false
    private var started = false
    private var renewed: TimeMark? = null
    private var linkAnswered: TimeMark? = null

    /** The page has been loaded from a new address because it said nothing, and has not shown since. */
    private var retried = false

    /** The live data of the page on screen, and the connections it asks the user for. */
    internal val live = LibraryLiveData(liveRepository, support, era, viewModelScope, ::reload, now)
    internal val connector = LiveConnector(
        mcpRepository,
        viewModelScope,
        onEnd = live::restart,
        onFailed = { _state.update { it.copy(actionError = LibraryActionError.CONNECT) } },
    )

    internal val sharing = LibraryArtifactSharing(
        repository = repository,
        roleRepository = roleRepository,
        access = AclController(AclPolicy.Artifact, permissionsRepository, roleRepository, viewModelScope),
        scope = viewModelScope,
        selfId = { liveRepository.userId() },
        onOwnAccessChange = { show(_state.value.version, isChosen = false, leaveWhenGone = true) },
    )
    internal val follower = LibraryArtifactFollower(
        repository,
        artifactId,
        state,
        viewModelScope,
        LibraryFollowerHost(
            isVisible = { visible },
            onNext = { next ->
                val page = LibraryNextPage(next.url, live.willServe(next.version.live))
                _state.update { it.copy(next = page) }
            },
            onSwap = { applyAddress(it, isUpdate = true) },
            onChange = ::adopt,
            onMissed = { newest ->
                _state.update { it.copy(next = null) }
                artifact?.let { adopt(it.copy(currentVersion = newest)) }
            },
            onReload = { show(null) },
        ),
    )
    internal val details = LibraryDetailsEditor(repository, viewModelScope, onChanged = ::adopt)
    internal val versions = LibraryArtifactVersions(repository, artifactId, viewModelScope)
    private val holdsShare = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            holdsShare.flatMapLatest { holds -> if (holds) sharing.offered(artifactId) else flowOf(false) }
                .collect { canShare -> _state.update { it.copy(canShare = canShare) } }
        }
        viewModelScope.launch {
            roleRepository.userPermissions.collect { role ->
                val mayCreate = role.hasAccessStrictOrDenied(PermissionType.ARTIFACTS, Permission.CREATE)
                _state.update { it.copy(canCopy = mayCreate) }
            }
        }
        viewModelScope.launch {
            repository.published.collect { if (it.artifactId == artifactId) follower.hear(it.version) }
        }
        // The route still names the version it was opened with, which is not where a following viewer was.
        show(version.takeUnless { savedState.get<Boolean>(FOLLOWING) == true })
    }

    fun retry() = show(_state.value.version.takeUnless { follower.isBehind }, isChosen = false)

    /** Shows [version], or the newest when null. An older one stays on screen. */
    fun show(version: Int?) = show(version, isChosen = true)

    private fun show(version: Int?, isChosen: Boolean, leaveWhenGone: Boolean = false) {
        follower.cancel()
        viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    failed = false,
                    frameFailed = false,
                    problems = null,
                    url = null,
                    next = null,
                    round = it.round + 1,
                    liveDataWebUrl = null,
                )
            }
            when (val result = repository.view(artifactId, version)) {
                is Result.Success -> applyAddress(result.data, isChosen = isChosen)
                is Result.Error -> {
                    val isGone = (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
                    _state.update { it.copy(loading = false, failed = true, deleted = leaveWhenGone && isGone) }
                }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun applyAddress(next: LibraryArtifactAddress, isUpdate: Boolean = false, isChosen: Boolean = false) {
        address = next
        artifact = next.artifact
        renderId = Uuid.random().toString()
        follower.isHeld = next.version.number < next.artifact.currentVersion && (isChosen || follower.isHeld)
        savedState[FOLLOWING] = !follower.isHeld
        publishShown()
        live.show(ArtifactVersionRef(artifactId, next.version.number), next.artifact.title, next.version.live)
        val bits = next.artifact.permissions
        holdsShare.value = PermissionBits.has(bits, PermissionBits.SHARE)
        _state.update {
            it.copy(
                title = next.artifact.title.takeIf(String::isNotBlank),
                kind = next.artifact.kind,
                version = next.version.number,
                currentVersion = next.artifact.currentVersion,
                url = next.url,
                next = null,
                updatedTo = if (isUpdate) next.version.number else it.updatedTo,
                loading = false,
                frameFailed = false,
                problems = null,
                liveDataWebUrl = null,
                canEdit = PermissionBits.has(bits, PermissionBits.EDIT),
                canRestore = PermissionBits.has(bits, PermissionBits.EDIT),
                canDelete = managed == true || PermissionBits.has(bits, PermissionBits.DELETE),
                archived = next.artifact.isArchived,
            )
        }
        follower.release().forEach { onFrameMessage(it.raw, next.url, reply = it.reply) }
        follower.catchUp()
        if (managed == null && !PermissionBits.has(bits, PermissionBits.DELETE)) {
            val read = (repository.get(artifactId) as? Result.Success)?.data ?: return
            managed = read.artifact.managed == true
            if (managed == true) _state.update { it.copy(canDelete = true) }
        }
    }

    /** Loads the page again, from a new address when the one it has has ended. */
    private fun reload() {
        val shown = address ?: return
        if (_state.value.loading) return
        val end = shown.expiresAt?.let(::parseIsoInstantOrNull)
        if (end != null && end <= Clock.System.now()) retry() else _state.update { it.copy(round = it.round + 1) }
    }

    /** Connects to the server the bar names. */
    fun connect() {
        val (reader, server) = live.serverToConnect() ?: return
        connector.connect(reader, server)
    }

    /** The screen is on show (true) or has gone (false). */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (isVisible) {
            publishShown()
        } else {
            repository.setShown(null)
            follower.onHidden()
        }
    }

    /** The app is in the foreground with the screen on show (true), or is not. */
    fun setStarted(isStarted: Boolean) {
        started = isStarted
        live.setSeen(isStarted)
        publishShown()
        if (isStarted) follower.check()
    }

    /** The page at [url] has left the screen. The one that took its place keeps its calls. */
    fun onPageEnd(url: String) {
        if (url == address?.url) live.cancelCalls()
    }

    fun endUpdate(version: Int) = _state.update { if (it.updatedTo == version) it.copy(updatedTo = null) else it }

    private fun publishShown() {
        if (!visible) return
        val version = address?.version?.number ?: return
        repository.setShown(ArtifactVersionRef(artifactId, version), follows = started && !follower.isHeld)
    }

    /**
     * A `{method, params}` message from the page at [from] (null for the one on screen). [reply] hands
     * JSON back to it; [whenPainted] runs a block once the page has been drawn as it is now. Messages of
     * the next page wait until it is on screen; those of a page that is gone are dropped.
     */
    fun onFrameMessage(
        raw: String,
        from: String? = null,
        whenPainted: (() -> Unit) -> Unit = { it() },
        reply: (String) -> Unit = {},
    ) {
        val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val method = message["method"]?.jsonPrimitive?.contentOrNull
        if (follower.hold(from, method, LibraryPageMessage(raw, reply, whenPainted))) return
        if (from != null && from != address?.url) return
        val params = message["params"] as? JsonObject
        when (method) {
            "ui/notifications/initialized" -> retried = false
            "exhibit/failed" -> _state.update { it.copy(frameFailed = true) }
            // Most often the address has expired, so a new one is tried once before the user is told.
            "exhibit/silent" -> if (retried) {
                _state.update { it.copy(frameFailed = true) }
            } else {
                retried = true
                retry()
            }
            "exhibit/report" -> params?.let(::report)
            "tools/call" -> if (params != null) live.call(params, reply) else tellOfWeb()
            "notifications/cancelled" -> params?.let(live::cancelCall)
            "exhibit/checked" -> live.onChecked((params?.get("isAble") as? JsonPrimitive)?.booleanOrNull == true)
            "exhibit/link-refused" -> _state.update { it.copy(actionError = LibraryActionError.LINK_REFUSED) }
            "exhibit/ticket" -> params?.let { openPlace(it, reply) }
            "exhibit/lost" -> renew()
            "ui/open-link" -> openableLink((params?.get("url") as? JsonPrimitive)?.contentOrNull)?.let { url ->
                // Not another address under the one the user is reading, nor a question over the one about their data.
                if (live.ui.value?.consent != null || linkAnswered.isWithin(ASK_AGAIN)) return
                _state.update { it.copy(pendingLink = it.pendingLink ?: url) }
            }
        }
    }

    /**
     * The page answered its calls `off` itself; what is left is to say where they work. The web
     * refuses them too in a page that is not live, and while the server has live data off.
     */
    private fun tellOfWeb() {
        val shown = address?.takeIf { live.ui.value == null && it.version.live != null } ?: return
        viewModelScope.launch {
            if (!repository.liveData.first() || address != shown) return@launch
            _state.update { it.copy(liveDataWebUrl = repository.webUrl(artifactId, shown.version.number)) }
        }
    }

    /** Finds what the user may see in a place of the page, and the address that opens it by itself. */
    private fun openPlace(params: JsonObject, reply: (String) -> Unit) {
        val id = params["id"] ?: return
        val ticket = (params["ticket"] as? JsonPrimitive)?.contentOrNull ?: return
        viewModelScope.launch {
            val result = repository.openPlace(ticket)
            val slot = (result as? Result.Success)?.data
            slot?.let(live::addPlace)
            val inner = (slot?.get("artifactId") as? JsonPrimitive)?.contentOrNull
            val version = (slot?.get("version") as? JsonPrimitive)?.intOrNull
            val own = if (inner != null && version != null) repository.webUrl(inner, version) else null
            reply(placeAnswer(id, result, own))
        }
    }

    /** The page's address has ended. The page can say so by itself, so this happens once a minute. */
    private fun renew() {
        if (renewed.isWithin(RENEW_INTERVAL)) return
        renewed = clock.markNow()
        retry()
    }

    private fun report(findings: JsonObject) {
        val shown = address ?: return
        val ref = ArtifactVersionRef(artifactId, shown.version.number)
        val id = renderId
        val paths = shown.version.files.mapTo(HashSet()) { it.path }
        val explained = explainFindings(findings, paths)
        _state.update { it.copy(problems = readProblems(explained)) }
        viewModelScope.launch { repository.report(ref, explained, id) }
    }

    /** The user has answered the question about a link. */
    fun dismissLink() {
        linkAnswered = clock.markNow()
        _state.update { it.copy(pendingLink = null) }
    }

    fun editDetails() {
        artifact?.let(details::open)
    }

    fun delete() = act {
        val result = repository.delete(artifactId)
        when {
            // Deleted by someone else first is as good.
            result is Result.Success || (result as? Result.Error)?.artifactErrorCode() == LibraryRefusal.NOT_FOUND -> {
                repository.setShown(null)
                _state.update { it.copy(deleted = true) }
            }
            result is Result.Error -> failed(result, LibraryActionError.DELETE)
        }
    }

    /** The address of what is on screen, for those with access: without a version for the newest. */
    val link: String get() = repository.webUrl(artifactId, _state.value.version.takeIf { _state.value.outdated })

    /** Copies the version on screen and opens the copy; [titleOf] words its title from the original's. */
    fun copy(titleOf: suspend (String) -> String) {
        val version = _state.value.version ?: return
        act {
            when (val result = copies.copy(ArtifactVersionRef(artifactId, version), artifact?.title, titleOf)) {
                is Result.Success -> _opened.tryEmit(result.data.artifact.artifactId)
                is Result.Error -> failed(result, result.copyError())
                Result.Loading -> Unit
            }
        }
    }

    /**
     * Archives the artifact for everyone, or takes it out of the archive. An Undo is not [announced] and
     * runs beside another action, as its snackbar is gone once it is tapped.
     */
    fun setArchived(archived: Boolean, announced: Boolean = true) {
        val change: suspend () -> Unit = {
            when (val result = repository.setArchived(artifactId, archived)) {
                is Result.Success -> {
                    adopt(result.data)
                    val title = result.data.title.takeIf(String::isNotBlank)
                    if (announced) _state.update { it.copy(archiveNotice = LibraryArchiveNotice(artifactId, title, archived)) }
                }
                is Result.Error -> failed(result, if (archived) LibraryActionError.ARCHIVE else LibraryActionError.UNARCHIVE)
                Result.Loading -> Unit
            }
        }
        if (announced) act(change) else viewModelScope.launch { change() }
    }

    /** Makes the version on screen the newest, as a new version. */
    fun restoreShown() {
        val current = artifact ?: return
        val from = _state.value.version ?: return
        act {
            when (val result = repository.restore(artifactId, current.currentVersion, from)) {
                is Result.Success -> show(null)
                is Result.Error -> failed(result, LibraryActionError.RESTORE)
                Result.Loading -> Unit
            }
        }
    }

    fun openSharing() {
        val current = artifact ?: return
        sharing.open(current, _state.value.version ?: current.currentVersion)
    }

    fun endError(error: LibraryActionError) = _state.update { if (it.actionError == error) it.copy(actionError = null) else it }

    fun endNotice(notice: LibraryArchiveNotice) =
        _state.update { if (it.archiveNotice === notice) it.copy(archiveNotice = null) else it }

    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** A change made elsewhere first: the screen takes over what it left and says so. */
    private fun failed(result: Result.Error, error: LibraryActionError) {
        when (result.artifactErrorCode()) {
            LibraryRefusal.NOT_FOUND -> _state.update { it.copy(actionError = LibraryActionError.GONE) }
            LibraryRefusal.VERSION_CONFLICT -> {
                _state.update { it.copy(actionError = LibraryActionError.OUTDATED) }
                show(_state.value.version, isChosen = false)
            }
            else -> _state.update { it.copy(actionError = error) }
        }
    }

    /** What a change left of the artifact, without loading its page again. */
    private fun adopt(next: LibraryArtifact) {
        artifact = next
        _state.update {
            it.copy(title = next.title.takeIf(String::isNotBlank), currentVersion = next.currentVersion, archived = next.isArchived)
        }
        follower.hear(next.currentVersion)
    }

    override fun onCleared() {
        if (visible) repository.setShown(null)
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404
        const val FOLLOWING = "following"
    }
}

/** Between two new addresses that something in the page asks for. */
internal val RENEW_INTERVAL = 1.minutes

/** After an answer, so that a script can't keep the user in one link question after another. */
internal val ASK_AGAIN = 1.seconds

internal fun TimeMark?.isWithin(interval: Duration): Boolean = this != null && elapsedNow() < interval

/** The answer to a page's `exhibit/ticket`; [own] is the web address of the artifact in the place. */
internal fun placeAnswer(id: JsonElement, result: Result<ArtifactPlace>, own: String? = null): String = buildJsonObject {
    put("id", id)
    if (result is Result.Success) {
        put("slot", result.data)
        own?.let { put("own", it) }
    } else {
        put("status", ((result as? Result.Error)?.exception as? ApiException)?.statusCode)
    }
}.toString()

private val OPENABLE_SCHEMES = setOf("https", "http", "mailto")
private const val MAX_LINK_CHARS = 64 * 1024

/** The address the artifact asked to open, when a person may be asked about it. */
internal fun openableLink(value: String?): String? {
    if (value == null || value.length > MAX_LINK_CHARS) return null
    val scheme = value.substringBefore(':', "").lowercase()
    return value.takeIf { scheme in OPENABLE_SCHEMES }
}

/** The page only knows a file did not come; one the version doesn't have is `not_in_artifact`. */
internal fun explainFindings(findings: JsonObject, paths: Set<String>): JsonObject {
    val failed = findings["failedRequests"] as? JsonArray ?: return findings
    val explained = failed.map { entry ->
        val request = entry as? JsonObject ?: return@map entry
        val url = (request["url"] as? JsonPrimitive)?.contentOrNull
        if (url != null && url in paths) {
            request
        } else {
            JsonObject(request + ("reason" to JsonPrimitive(NOT_IN_ARTIFACT)))
        }
    }
    return JsonObject(findings + ("failedRequests" to JsonArray(explained)))
}

private const val NOT_IN_ARTIFACT = "not_in_artifact"
