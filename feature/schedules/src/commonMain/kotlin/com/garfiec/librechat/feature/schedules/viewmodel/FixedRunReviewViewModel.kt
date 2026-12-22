package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.ToolApprovalDecisions
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.FixedScheduleStop
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.feature.chat.components.PAUSE_PANEL_AUTO_ADVANCE_DELAY_MS
import com.garfiec.librechat.feature.chat.components.PausePanelAutoAdvance
import com.garfiec.librechat.feature.chat.components.pausePanelActiveIndex
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft
import com.garfiec.librechat.feature.chat.util.nextUndecidedCallIndex
import com.garfiec.librechat.feature.chat.util.toResolution
import com.garfiec.librechat.feature.chat.util.toolBatchResolutions
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** The run a review opens: [runId] when known (from the history), else found by schedule and chat. */
data class FixedRunTarget(val scheduleId: String, val conversationId: String, val runId: String? = null)

/**
 * Reviews one fixed-chat run (web `FixedRunReview`): reads its pause and stop target by run id, sends
 * the owner's decisions with the pause's approval reference, and stops it. Each read issues new
 * references, so nothing here is kept past the screen.
 *
 * After a decision it follows the run until it ends or pauses again, writing the chat's messages
 * into the cache then: an open chat shows the cache, and the run's stream is private to the server.
 */
class FixedRunReviewViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val messageRepository: MessageRepository,
    private val conversationRepository: ConversationRepository,
    private val configRepository: ConfigRepository,
    private val target: FixedRunTarget,
    private val clock: Clock = Clock.System,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FixedRunReviewUiState())
    val uiState: StateFlow<FixedRunReviewUiState> = _uiState.asStateFlow()

    private var runId: String? = target.runId
    private var pause: FixedSchedulePause? = null
    private var stopTarget: FixedScheduleStop? = null
    private var reading: Job? = null
    private var deciding: Job? = null
    private var autoAdvance: Job? = null
    private var following: Job? = null
    private var shown = false

    init {
        check()
        readHeader()
    }

    /** The schedule's name and the chat it posts into, for the header; a failed read leaves them out. */
    private fun readHeader() {
        viewModelScope.launch {
            val name = async { (scheduleRepository.getSchedule(target.scheduleId) as? Result.Success)?.data?.name }
            val cached = conversationRepository.observeConversation(target.conversationId).first()?.title?.takeIf { it.isNotBlank() }
            val title = cached ?: (conversationRepository.fetchConversationUncached(target.conversationId) as? Result.Success)
                ?.data?.title
            val scheduleName = name.await()?.takeIf { it.isNotBlank() }
            val chatTitle = title?.takeIf { it.isNotBlank() }
            _uiState.update { it.copy(scheduleName = scheduleName, chatTitle = chatTitle) }
        }
    }

    /**
     * Reads the run afresh: on open, after a failure, and for "Check this run". A target without a run
     * id is searched for again, so the schedule's newest pause in the chat is the one shown.
     */
    fun check() {
        reading?.cancel()
        autoAdvance?.cancel()
        following?.cancel()
        runId = target.runId
        _uiState.update { FixedRunReviewUiState(scheduleName = it.scheduleName, chatTitle = it.chatTitle) }
        reading = viewModelScope.launch {
            val found = runId?.let { Result.Success(it) } ?: findRun()
            val id = when (found) {
                is Result.Success -> found.data
                else -> {
                    _uiState.update { it.copy(phase = FixedRunReviewPhase.Failed) }
                    return@launch
                }
            }
            if (id == null) {
                _uiState.update { it.copy(phase = FixedRunReviewPhase.Unavailable) }
                return@launch
            }
            runId = id
            val stopRead = async { scheduleRepository.getFixedRunStop(id) }
            val pauseRead = async { scheduleRepository.getFixedRunPause(id) }
            val stop = (stopRead.await() as? Result.Success)?.data?.takeIf { it.conversationId == target.conversationId }
            stopTarget = stop
            val read = pauseRead.await()
            pause = (read as? Result.Success)?.data?.takeIf { it.conversationId == target.conversationId }
            val phase = when {
                pause != null -> FixedRunReviewPhase.Ready
                read is Result.Error && !read.isUnavailable -> FixedRunReviewPhase.Failed
                else -> FixedRunReviewPhase.Unavailable
            }
            _uiState.update {
                it.copy(
                    phase = phase,
                    scheduledFor = pause?.scheduledFor,
                    pendingAction = pause?.asPendingAction(),
                    running = stop?.paused == false,
                    stop = stop.stopState(),
                )
            }
            if (pause == null && stop?.paused == false) followLive(id)
        }
    }

    /**
     * Shows the generating run's reply as it streams, read-only (web `followFixedRun`). A sync frame
     * replaces what is shown; the end refreshes the chat's cached messages.
     */
    private fun followLive(runId: String) {
        if (!BackendVersion.supportsFeature(configRepository.detectedBackend.value, LIVE_MIN_VERSION, LIVE_LANDED)) return
        following?.cancel()
        _uiState.update { it.copy(live = FixedRunLive()) }
        following = viewModelScope.launch {
            var output = ""
            var synced = false
            var end: FixedRunLiveEnd? = null
            scheduleRepository.followFixedRun(runId).transformWhile { event ->
                when (event) {
                    is StreamEvent.Sync -> {
                        synced = true
                        output = event.aggregatedContent.joinedText()
                    }
                    is StreamEvent.ContentDelta -> if (synced) output += event.chunk
                    is StreamEvent.Final -> if (synced) {
                        event.responseMessage?.let { message ->
                            output = message.content?.joinedText()?.ifEmpty { null } ?: message.text.orEmpty()
                        }
                        end = if (event.aborted || event.responseMessage?.unfinished == true) {
                            FixedRunLiveEnd.Interrupted
                        } else {
                            FixedRunLiveEnd.Complete
                        }
                    }
                    is StreamEvent.Error -> end = FixedRunLiveEnd.Interrupted
                    else -> Unit
                }
                emit(output)
                end == null
            }.collect { text -> _uiState.update { it.copy(live = FixedRunLive(output = text)) } }
            // A 404 closes the stream with no event: the run ended or moved on before it attached.
            val outcome = end ?: if (synced) FixedRunLiveEnd.Interrupted else FixedRunLiveEnd.Reconcile
            _uiState.update { it.copy(live = FixedRunLive(output = output, end = outcome)) }
            if (outcome != FixedRunLiveEnd.Interrupted) {
                messageRepository.getMessages(target.conversationId, toolPreviews = true)
            }
        }
    }

    fun submit(decisions: List<ToolApprovalResolution>) {
        val current = pause ?: return
        if (_uiState.value.isSubmitting || _uiState.value.phase != FixedRunReviewPhase.Ready) return
        autoAdvance?.cancel()
        if (current.expiresAt <= clock.now().toEpochMilliseconds()) {
            _uiState.update { it.copy(phase = FixedRunReviewPhase.Unavailable) }
            return
        }
        _uiState.update { it.copy(isSubmitting = true) }
        deciding = viewModelScope.launch {
            val result = scheduleRepository.resumeFixedRun(current, decisions)
            if (result is Result.Success) pause = null
            _uiState.update {
                it.copy(
                    isSubmitting = false,
                    phase = when {
                        result is Result.Success -> FixedRunReviewPhase.Submitted
                        result is Result.Error && result.isUnavailable -> FixedRunReviewPhase.Unavailable
                        else -> FixedRunReviewPhase.Failed
                    },
                )
            }
            // The run is generating again, or gone: Stop follows whichever.
            readStop()
            if (result is Result.Success) followRun()
        }
    }

    /**
     * The screen was shown again (a return, or a link to this review): Nav3 keeps this ViewModel for
     * an equal route, so with no decision pending and none being followed the run is read again. A
     * run already decided or stopped keeps its outcome unless the schedule has since started or
     * paused another run in this chat: re-read, it would report the finished run as unavailable.
     */
    fun onShown() {
        if (!shown) {
            shown = true
            return
        }
        if (reading?.isActive == true || deciding?.isActive == true) return
        val state = _uiState.value
        if (state.phase == FixedRunReviewPhase.Submitted || state.stop == FixedRunStop.Stopped) {
            if (target.runId != null) return
            reading = viewModelScope.launch {
                val newer = (findRun() as? Result.Success)?.data
                if (newer != null && newer != runId) check()
            }
            return
        }
        if (pause == null) check()
    }

    private suspend fun followRun() {
        messageRepository.getMessages(target.conversationId, toolPreviews = true)
        var polls = 0
        while (stopTarget?.paused == false && polls++ < MAX_FOLLOW_POLLS) {
            delay(FOLLOW_POLL_MS)
            readStop()
        }
        messageRepository.getMessages(target.conversationId, toolPreviews = true)
    }

    fun stop() {
        val id = runId ?: return
        val stop = stopTarget ?: return
        if (_uiState.value.stop != FixedRunStop.Available) return
        if (stop.expiresAt <= clock.now().toEpochMilliseconds()) {
            _uiState.update { it.copy(stop = FixedRunStop.Failed) }
            return
        }
        autoAdvance?.cancel()
        _uiState.update { it.copy(stop = FixedRunStop.Stopping) }
        viewModelScope.launch {
            val result = scheduleRepository.stopFixedRun(id, stop)
            _uiState.update {
                if (result is Result.Success) {
                    it.copy(stop = FixedRunStop.Stopped, running = false)
                } else {
                    it.copy(stop = FixedRunStop.Failed)
                }
            }
        }
    }

    fun onDraftChange(toolCallId: String, draft: ToolDecisionDraft) {
        _uiState.update { it.copy(drafts = it.drafts + (toolCallId to draft)) }
    }

    fun onSelectCall(toolCallId: String) {
        _uiState.update { it.copy(activeCallId = toolCallId) }
    }

    fun onCollapsedChange(collapsed: Boolean) {
        _uiState.update { it.copy(collapsed = collapsed) }
    }

    fun cancelAutoAdvance() {
        autoAdvance?.cancel()
    }

    /**
     * A decision tapped on the panel, as the chat's: an Approve on a call not yet decided moves on
     * after a beat, and the one completing the batch submits it on the compact layout.
     */
    fun onPickDecision(toolCallId: String, draft: ToolDecisionDraft, advance: PausePanelAutoAdvance) {
        val wasComplete = _uiState.value.drafts[toolCallId]?.toResolution(toolCallId) != null
        autoAdvance?.cancel()
        onDraftChange(toolCallId, draft)
        if (draft.decision != ToolApprovalDecisions.APPROVE || wasComplete) return
        autoAdvance = viewModelScope.launch {
            delay(PAUSE_PANEL_AUTO_ADVANCE_DELAY_MS)
            val state = _uiState.value
            val payload = state.pendingAction?.payload ?: return@launch
            if (state.isSubmitting) return@launch
            val ids = payload.actionRequests.map { it.toolCallId }
            if (ids.isEmpty()) return@launch
            val activeIndex = pausePanelActiveIndex(ids, state.activeCallId)
            if (ids[activeIndex] != toolCallId || state.drafts[toolCallId]?.decision != draft.decision) return@launch
            when (advance) {
                PausePanelAutoAdvance.AdvanceOrSubmit -> {
                    val next = nextUndecidedCallIndex(ids, state.drafts, activeIndex)
                    if (next == null) {
                        toolBatchResolutions(payload, state.drafts)?.let(::submit)
                    } else {
                        onSelectCall(ids[next])
                    }
                }
                PausePanelAutoAdvance.NextTab -> if (activeIndex < ids.lastIndex) onSelectCall(ids[activeIndex + 1])
            }
        }
    }

    private suspend fun readStop() {
        val id = runId ?: return
        val stop = (scheduleRepository.getFixedRunStop(id) as? Result.Success)?.data
            ?.takeIf { it.conversationId == target.conversationId }
        stopTarget = stop
        _uiState.update {
            if (it.stop == FixedRunStop.Stopped) it else it.copy(running = stop?.paused == false, stop = stop.stopState())
        }
    }

    /** The schedule's run in this chat that is waiting or going, from the newest history pages; null when none is. */
    private suspend fun findRun(): Result<String?> {
        var cursor: String? = null
        repeat(MAX_PAGES_SEARCHED) {
            val page = when (val result = scheduleRepository.listRunHistory(before = cursor, limit = PAGE_SIZE)) {
                is Result.Success -> result.data
                is Result.Error -> return result
                is Result.Loading -> return Result.Loading
            }
            page.runs.firstOrNull { it.isActiveRunOf(target) }?.let { return Result.Success(it.id) }
            cursor = page.next ?: return Result.Success(null)
        }
        return Result.Success(null)
    }

    private fun FixedScheduleStop?.stopState(): FixedRunStop =
        if (this != null && expiresAt > clock.now().toEpochMilliseconds()) FixedRunStop.Available else FixedRunStop.None

    private companion object {
        const val LIVE_MIN_VERSION = "0.8.10-rc1"
        const val LIVE_LANDED = "2026-12-11"
        const val PAGE_SIZE = 50
        const val MAX_PAGES_SEARCHED = 4
        const val FOLLOW_POLL_MS = 3_000L
        const val MAX_FOLLOW_POLLS = 100
    }
}

private fun List<MessageContentPart>.joinedText(): String =
    filter { it.type == ContentType.TEXT }.joinToString("") { it.text.orEmpty() }

private fun ScheduleRunEntry.isActiveRunOf(target: FixedRunTarget): Boolean =
    scheduleId == target.scheduleId &&
        (status == ScheduleRunStatus.REQUIRES_ACTION || status == ScheduleRunStatus.STARTED) &&
        (conversationId == null || conversationId == target.conversationId)

/** Expired, resolved elsewhere, or not this user's: web's `unavailable` statuses. */
private val Result.Error.isUnavailable: Boolean
    get() = (exception as? ApiException)?.statusCode in UNAVAILABLE_STATUSES

private val UNAVAILABLE_STATUSES = setOf(401, 403, 404, 409, 410)
