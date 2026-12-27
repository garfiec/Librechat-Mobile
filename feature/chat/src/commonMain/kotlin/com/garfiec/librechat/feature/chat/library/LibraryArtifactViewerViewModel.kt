package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlace
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.liveToolLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * One library artifact: its page, its versions and restore, rename, delete and its public link.
 * While the screen is up, the version it shows is the one a run's display question is answered
 * for (by the page's report); every other question is declined by the repository.
 */
@OptIn(ExperimentalUuidApi::class)
class LibraryArtifactViewerViewModel internal constructor(
    private val repository: ArtifactsRepository,
    liveRepository: LiveArtifactsRepository,
    mcpRepository: McpRepository,
    support: LivePageSupport,
    era: LiveEra,
    private val artifactId: String,
    version: Int?,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryArtifactViewerUiState())
    val state: StateFlow<LibraryArtifactViewerUiState> = _state.asStateFlow()

    private var address: LibraryArtifactAddress? = null
    private var artifact: LibraryArtifact? = null
    private var linked: LibraryArtifactLink? = null
    private var hasEmbeds = false
    private var renderId = Uuid.random().toString()
    private var visible = false
    private var renewed: TimeMark? = null

    /** The live data of the page on screen, and the connections it asks the user for. */
    internal val live = LibraryLiveData(liveRepository, support, era, viewModelScope, ::reload, now)
    internal val connector = LiveConnector(
        mcpRepository,
        viewModelScope,
        onEnd = live::restart,
        onFailed = { _state.update { it.copy(actionError = LibraryActionError.CONNECT) } },
    )

    init {
        show(version)
    }

    fun retry() = show(_state.value.version)

    /** Shows [version], or the newest when null. */
    fun show(version: Int?) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failed = false, frameFailed = false, url = null, liveDataWebUrl = null) }
            when (val result = repository.view(artifactId, version)) {
                is Result.Success -> applyAddress(result.data)
                is Result.Error -> _state.update { it.copy(loading = false, failed = true) }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun applyAddress(next: LibraryArtifactAddress) {
        address = next
        artifact = next.artifact
        renderId = Uuid.random().toString()
        publishShown()
        live.show(ArtifactVersionRef(artifactId, next.version.number), next.artifact.title, next.version.live)
        val bits = next.artifact.permissions
        val sharing = PermissionBits.has(bits, PermissionBits.SHARE) && repository.publicLinks.first()
        _state.update {
            it.copy(
                title = next.artifact.title.takeIf(String::isNotBlank),
                kind = next.artifact.kind,
                version = next.version.number,
                currentVersion = next.artifact.currentVersion,
                url = next.url,
                loading = false,
                canRename = PermissionBits.has(bits, PermissionBits.EDIT),
                canRestore = PermissionBits.has(bits, PermissionBits.EDIT),
                canDelete = next.artifact.managed == true || PermissionBits.has(bits, PermissionBits.DELETE),
                canShare = sharing,
            )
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
        publishShown()
    }

    private fun publishShown() {
        val shown = address?.takeIf { visible }
        repository.setShown(shown?.let { ArtifactVersionRef(artifactId, it.version.number) })
    }

    /** A `{method, params}` message the page passed on; [reply] hands JSON back to it. */
    fun onFrameMessage(raw: String, reply: (String) -> Unit = {}) {
        val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val params = message["params"] as? JsonObject
        when (message["method"]?.jsonPrimitive?.contentOrNull) {
            "exhibit/failed" -> _state.update { it.copy(frameFailed = true) }
            "exhibit/report" -> params?.let(::report)
            "tools/call" -> if (params != null) live.call(params, reply) else tellOfWeb()
            "notifications/cancelled" -> params?.let(live::cancelCall)
            "exhibit/checked" -> live.onChecked((params?.get("isAble") as? JsonPrimitive)?.booleanOrNull == true)
            "exhibit/link-refused" -> _state.update { it.copy(actionError = LibraryActionError.LINK_REFUSED) }
            "exhibit/ticket" -> params?.let { openPlace(it, reply) }
            "exhibit/lost" -> renew()
            "ui/open-link" -> openableLink((params?.get("url") as? JsonPrimitive)?.contentOrNull)?.let { url ->
                // Not another address under the one the user is reading, nor a question over the one about their data.
                if (live.ui.value?.consent == null) _state.update { it.copy(pendingLink = it.pendingLink ?: url) }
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
            val answer = when (val result = repository.openPlace(ticket)) {
                is Result.Success -> buildJsonObject {
                    live.addPlace(result.data)
                    put("id", id)
                    put("slot", result.data)
                    val inner = (result.data["artifactId"] as? JsonPrimitive)?.contentOrNull
                    val version = (result.data["version"] as? JsonPrimitive)?.intOrNull
                    if (inner != null && version != null) put("own", repository.webUrl(inner, version))
                }
                is Result.Error -> buildJsonObject {
                    put("id", id)
                    put("status", (result.exception as? ApiException)?.statusCode)
                }
                Result.Loading -> return@launch
            }
            reply(answer.toString())
        }
    }

    /** The page's address has ended. The page can say so by itself, so this happens once a minute. */
    private fun renew() {
        if (renewed?.let { it.elapsedNow() < RENEW_INTERVAL } == true) return
        renewed = TimeSource.Monotonic.markNow()
        retry()
    }

    private fun report(findings: JsonObject) {
        val shown = address ?: return
        val ref = ArtifactVersionRef(artifactId, shown.version.number)
        val id = renderId
        val paths = shown.version.files.mapTo(HashSet()) { it.path }
        viewModelScope.launch { repository.report(ref, explainFindings(findings, paths), id) }
    }

    fun dismissLink() = _state.update { it.copy(pendingLink = null) }

    fun rename(title: String) {
        val current = artifact ?: return
        val trimmed = title.trim()
        if (trimmed.isEmpty() || trimmed == current.title) return
        act {
            when (val result = repository.rename(current, trimmed)) {
                is Result.Success -> {
                    artifact = result.data
                    _state.update { it.copy(title = result.data.title.takeIf(String::isNotBlank)) }
                }
                is Result.Error -> failed(result, LibraryActionError.RENAME)
                Result.Loading -> Unit
            }
        }
    }

    fun delete() = act {
        when (val result = repository.delete(artifactId)) {
            is Result.Success -> {
                repository.setShown(null)
                _state.update { it.copy(deleted = true) }
            }
            is Result.Error -> failed(result, LibraryActionError.DELETE)
            Result.Loading -> Unit
        }
    }

    fun loadVersions() {
        viewModelScope.launch {
            when (val result = repository.versions(artifactId, null)) {
                is Result.Success -> _state.update { state ->
                    state.copy(versions = result.data.data.map { LibraryVersionRow(it.number, it.label, it.fileCount) })
                }
                is Result.Error -> _state.update { it.copy(actionError = LibraryActionError.VERSIONS) }
                Result.Loading -> Unit
            }
        }
    }

    fun closeVersions() = _state.update { it.copy(versions = null) }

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
        _state.update { it.copy(link = LibraryLinkUi(url = null, busy = true)) }
        viewModelScope.launch {
            when (val result = repository.link(artifactId)) {
                is Result.Success -> {
                    linked = result.data.link
                    hasEmbeds = result.data.hasEmbeds
                    _state.update { it.copy(link = LibraryLinkUi(linkUrl())) }
                    loadHidden()
                    loadReads()
                }
                is Result.Error -> _state.update { it.copy(link = null, actionError = LibraryActionError.LINK) }
                Result.Loading -> Unit
            }
        }
    }

    /** For the version the link shows; one that is made here shows the newest. */
    private fun loadHidden() {
        if (!hasEmbeds) return
        viewModelScope.launch {
            val result = repository.hiddenPlaces(artifactId, linked?.version)
            updateLink { link ->
                when (result) {
                    is Result.Success -> link.copy(hidden = result.data.places.map(LibraryHiddenPlace::toRow), hiddenFailed = false)
                    is Result.Error -> link.copy(hidden = emptyList(), hiddenFailed = true)
                    Result.Loading -> link
                }
            }
        }
    }

    private fun loadReads() {
        if (artifact?.isLive != true) return
        viewModelScope.launch {
            if (!repository.liveData.first()) return@launch
            val result = repository.get(artifactId)
            updateLink { link ->
                when (result) {
                    is Result.Success -> {
                        val calls = result.data.version?.live?.calls.orEmpty().values
                        link.copy(reads = calls.map { liveToolLabel(server = it.server, tool = it.tool) }.distinct())
                    }
                    is Result.Error -> link.copy(readsFailed = true)
                    Result.Loading -> link
                }
            }
        }
    }

    /** Nothing once the sheet is closed. */
    private fun updateLink(change: (LibraryLinkUi) -> LibraryLinkUi) =
        _state.update { it.copy(link = it.link?.let(change)) }

    fun closeSharing() = _state.update { it.copy(link = null) }

    fun setPublicLink(enabled: Boolean) {
        _state.update { it.copy(link = it.link?.copy(busy = true)) }
        viewModelScope.launch {
            val result = if (enabled) {
                repository.saveLink(artifactId, linked).also { if (it is Result.Success) linked = it.data }
            } else {
                repository.withdrawLink(artifactId).also { if (it is Result.Success) linked = null }
            }
            if (result is Result.Error) {
                // Someone else changed the link: show theirs.
                if (result.artifactErrorCode() == LINK_CONFLICT) {
                    openSharing()
                    return@launch
                }
                // The sheet closes so the screen's snackbar, which it would cover, shows the failure.
                _state.update { it.copy(link = null, actionError = LibraryActionError.LINK) }
                return@launch
            }
            updateLink { it.copy(url = linkUrl(), busy = false) }
            loadHidden()
        }
    }

    fun consumeError() = _state.update { it.copy(actionError = null) }

    private fun linkUrl(): String? = linked?.let { repository.publicLinkUrl(it.linkId) }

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

    /** A change made elsewhere first: the screen re-reads the artifact and says so. */
    private fun failed(result: Result.Error, error: LibraryActionError) {
        if (result.artifactErrorCode() == VERSION_CONFLICT) {
            _state.update { it.copy(actionError = LibraryActionError.OUTDATED) }
            show(_state.value.version)
        } else {
            _state.update { it.copy(actionError = error) }
        }
    }

    override fun onCleared() {
        if (visible) repository.setShown(null)
    }

    private companion object {
        const val VERSION_CONFLICT = "version_conflict"
        const val LINK_CONFLICT = "link_conflict"
        val RENEW_INTERVAL = 1.minutes
    }
}

private fun LibraryHiddenPlace.toRow() = LibraryHiddenRow(
    name = isolated(title?.takeIf(String::isNotBlank) ?: name),
    reason = when (reason) {
        "no_link" -> LibraryHiddenReason.NO_LINK
        "other_version" -> LibraryHiddenReason.OTHER_VERSION
        else -> LibraryHiddenReason.NOT_SHARED
    },
)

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
