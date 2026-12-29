package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * An artifact of someone's shared chat, or one opened by its public link. As in the web client, a
 * reader's page only shows: what it finds out about the artifact is not sent, it gets no live data
 * and no artifact in it is named.
 */
class SharedArtifactViewModel(
    private val shareRepository: ShareRepository,
    configRepository: ConfigRepository,
    private val source: SharedArtifactSource,
    private val clock: TimeSource = TimeSource.Monotonic,
) : ViewModel() {
    private val _state = MutableStateFlow(SharedArtifactUiState(isLink = source is SharedArtifactSource.PublicLink))
    val state: StateFlow<SharedArtifactUiState> = _state.asStateFlow()

    private var renewed: TimeMark? = null
    private var linkAnswered: TimeMark? = null

    /** The page has been loaded from a new address because it said nothing, and has not shown since. */
    private var retried = false

    init {
        viewModelScope.launch {
            configRepository.startupConfig.collect { config ->
                config?.appTitle?.takeIf(String::isNotBlank)?.let { name -> _state.update { it.copy(appName = name) } }
            }
        }
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(url = null, round = it.round + 1, problem = null) }
            when (val result = shareRepository.getSharedArtifact(source)) {
                is Result.Success -> _state.update { it.showing(result.data.title, result.data.kind, result.data.url) }
                is Result.Error -> {
                    val isGone = (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
                    _state.update { it.copy(problem = if (isGone) SharedArtifactProblem.GONE else SharedArtifactProblem.LOAD) }
                }
                Result.Loading -> Unit
            }
        }
    }

    /** A `{method, params}` message the page passed on; [reply] hands JSON back to it. */
    fun onFrameMessage(raw: String, reply: (String) -> Unit = {}) {
        val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val params = message["params"] as? JsonObject
        when (message["method"]?.jsonPrimitive?.contentOrNull) {
            "ui/notifications/initialized" -> retried = false
            "exhibit/failed" -> _state.update { it.copy(problem = SharedArtifactProblem.FRAME) }
            "exhibit/silent" -> if (retried) _state.update { it.copy(problem = SharedArtifactProblem.FRAME) } else retrySilent()
            "exhibit/ticket" -> params?.let { openPlace(it, reply) }
            "exhibit/lost" -> renew()
            "exhibit/link-refused" -> _state.update { it.copy(linkRefused = true) }
            "ui/open-link" -> openableLink((params?.get("url") as? JsonPrimitive)?.contentOrNull)?.let { url ->
                if (!linkAnswered.isWithin(ASK_AGAIN)) _state.update { it.copy(pendingLink = it.pendingLink ?: url) }
            }
        }
    }

    private fun openPlace(params: JsonObject, reply: (String) -> Unit) {
        val id = params["id"] ?: return
        val ticket = (params["ticket"] as? JsonPrimitive)?.contentOrNull ?: return
        viewModelScope.launch { reply(placeAnswer(id, shareRepository.openSharedPlace(source, ticket))) }
    }

    /**
     * The page's address has ended. The page can say so by itself, so this happens once a minute, and
     * only a new address replaces what is on screen.
     */
    private fun renew() {
        if (renewed.isWithin(RENEW_INTERVAL)) return
        renewed = clock.markNow()
        viewModelScope.launch {
            val next = (shareRepository.getSharedArtifact(source) as? Result.Success)?.data ?: return@launch
            _state.update { it.showing(next.title, next.kind, next.url) }
        }
    }

    /** Most often the address has expired, so a new one is tried once before the user is told. */
    private fun retrySilent() {
        retried = true
        load()
    }

    /** The user has answered the question about a link. */
    fun dismissLink() {
        linkAnswered = clock.markNow()
        _state.update { it.copy(pendingLink = null) }
    }

    fun consumeRefusal() = _state.update { it.copy(linkRefused = false) }

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}

private fun SharedArtifactUiState.showing(title: String, kind: String, url: String) =
    copy(title = title.takeIf(String::isNotBlank), kind = kind.takeIf(String::isNotBlank), url = url, problem = null)
