package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.HandoffFailure
import com.garfiec.librechat.core.data.repository.SessionHandoffRepository
import com.garfiec.librechat.core.data.repository.handoffFailure
import com.garfiec.librechat.core.model.handoff.HandoffDraft
import com.garfiec.librechat.core.model.handoff.HandoffReceiptStatus
import com.garfiec.librechat.feature.chat.util.HandoffSelection
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Session handoff from a chat (0.8.10-rc1, upstream `Chat/Handoff/Dialog.tsx`): pick a saved agent
 * and write its input, review the transcript the server will copy, confirm once, then follow the
 * receipt until the copy exists and open it.
 *
 * **A confirmation is sent at most once per proposal.** Once one went out, the sheet only reads its
 * receipt; a failure whose outcome is unknown says so and offers Check status, never a resend. Only
 * a refusal that retired the proposal (`freshProposal`) lets the user draft a new one. Kept for the
 * chat screen's life, so reopening the sheet shows the same outcome.
 */
class SessionHandoffViewModel(
    private val repository: SessionHandoffRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SessionHandoffUiState())
    val uiState: StateFlow<SessionHandoffUiState> = _uiState.asStateFlow()

    private var conversationId: String? = null
    private var selection: HandoffSelection? = null
    private var receiptJob: Job? = null

    /** The sheet is on screen: only then does a copy found by the follow open by itself. */
    private var sheetOpen = false

    /** Called on every open of the sheet with the chat's current branch and the agents on offer. */
    fun bind(conversationId: String, selection: HandoffSelection?, targets: List<HandoffAgentOption>) {
        if (this.conversationId != conversationId) {
            this.conversationId = conversationId
            receiptJob?.cancel()
            _uiState.value = SessionHandoffUiState()
        }
        this.selection = selection
        sheetOpen = true
        _uiState.update { it.copy(selectionAvailable = selection != null, targets = targets) }
    }

    /** The sheet closed: a copy found later waits for the user's Open instead of opening by itself. */
    fun onSheetClosed() {
        sheetOpen = false
        _uiState.update { it.copy(pendingOpen = null) }
    }

    /** The screen opened [SessionHandoffUiState.pendingOpen]. */
    fun onOpened() {
        _uiState.update { it.copy(pendingOpen = null) }
    }

    fun selectTarget(id: String) {
        _uiState.update { it.copy(targetId = id, draftError = null) }
    }

    fun updateInput(text: String) {
        _uiState.update { it.copy(input = text, draftError = null) }
    }

    /** Asks the server for the transcript it would copy. Nothing is copied yet. */
    fun review() {
        val state = _uiState.value
        val chat = conversationId ?: return
        val branch = selection ?: return
        if (!state.canReview) return
        val target = state.targets.first { it.id == state.targetId }
        _uiState.update { it.copy(preparing = true, draftError = null) }
        viewModelScope.launch {
            val result = repository.propose(
                HandoffDraft(chat, branch.anchor, branch.lineage, target.id, state.input),
            )
            when (result) {
                is Result.Success -> {
                    val rows = result.data.messages.map { it.messageId }
                    // The server must have read exactly the branch on screen, or what it shows is not
                    // what the user meant to hand off.
                    if (rows != branch.lineage) {
                        _uiState.update { it.copy(preparing = false, draftError = HandoffDraftError.TRANSCRIPT_MISMATCH) }
                        return@launch
                    }
                    _uiState.update {
                        it.copy(
                            preparing = false,
                            review = HandoffReview(result.data.id, target.id, target.name, state.input, result.data.messages),
                        )
                    }
                }
                is Result.Error -> _uiState.update {
                    it.copy(
                        preparing = false,
                        draftError = if (result.handoffFailure() == HandoffFailure.DENIED) {
                            HandoffDraftError.DENIED
                        } else {
                            HandoffDraftError.UNAVAILABLE
                        },
                    )
                }
                is Result.Loading -> Unit
            }
        }
    }

    /** Back from the review to the draft, which keeps the target and input. */
    fun backToDraft() {
        if (_uiState.value.status != null) return
        _uiState.update { it.copy(review = null) }
    }

    /** Copies the branch and starts the agent. Sent once: the status takes over whatever comes back. */
    fun confirm() {
        val state = _uiState.value
        val review = state.review ?: return
        if (state.status != null) return
        _uiState.update { it.copy(status = HandoffStatus(id = review.proposalId, confirming = true)) }
        viewModelScope.launch {
            when (val result = repository.confirm(review.proposalId, review.input)) {
                is Result.Success -> {
                    val confirmation = result.data
                    val outcome = if (confirmation.admitted) HandoffOutcome.ADMITTED else HandoffOutcome.COPIED
                    updateStatus {
                        it.copy(
                            confirming = false,
                            outcome = outcome,
                            conversationId = confirmation.conversationId ?: confirmation.copied,
                        )
                    }
                    followReceipt(review.proposalId)
                }
                is Result.Error -> {
                    val refused = result.handoffFailure() == HandoffFailure.DENIED_FRESH_PROPOSAL
                    updateStatus {
                        it.copy(confirming = false, outcome = if (refused) HandoffOutcome.REFUSED else null)
                    }
                }
                is Result.Loading -> Unit
            }
        }
    }

    /** Reads the receipt once. Never copies or starts anything. */
    fun checkStatus() {
        val status = _uiState.value.status ?: return
        if (status.confirming || status.checking) return
        receiptJob?.cancel()
        receiptJob = viewModelScope.launch { readReceipt(status.id) }
    }

    /** After a refusal that retired the proposal, back to a fresh draft. */
    fun startFresh() {
        val status = _uiState.value.status ?: return
        if (status.outcome != HandoffOutcome.REFUSED || status.confirming) return
        receiptJob?.cancel()
        _uiState.update { it.copy(status = null, review = null, input = "", targetId = null, draftError = null) }
    }

    /** Reads the receipt until the copy exists, then hands it to the screen to open. */
    private fun followReceipt(id: String) {
        receiptJob?.cancel()
        receiptJob = viewModelScope.launch {
            repeat(RECEIPT_ATTEMPTS) { attempt ->
                if (readReceipt(id)) {
                    val copy = _uiState.value.status?.conversationId
                    if (copy != null && sheetOpen) _uiState.update { it.copy(pendingOpen = copy) }
                    return@launch
                }
                if (attempt < RECEIPT_ATTEMPTS - 1) delay(RECEIPT_INTERVAL_MS)
            }
        }
    }

    /** True when the receipt names the copy or was refused: nothing more to wait for. */
    private suspend fun readReceipt(id: String): Boolean {
        updateStatus { it.copy(checking = true) }
        val result = repository.receipt(id)
        return when (result) {
            is Result.Success -> {
                val receipt = result.data
                val copy = receipt.conversationId?.takeIf { receipt.status != HandoffReceiptStatus.PENDING }
                updateStatus {
                    it.copy(
                        checking = false,
                        receiptDenied = false,
                        receiptStatus = receipt.status,
                        conversationId = copy ?: it.conversationId,
                    )
                }
                copy != null
            }
            is Result.Error -> {
                val denied = result.handoffFailure() == HandoffFailure.DENIED
                updateStatus { it.copy(checking = false, receiptDenied = denied) }
                denied
            }
            is Result.Loading -> false
        }
    }

    private fun updateStatus(transform: (HandoffStatus) -> HandoffStatus) {
        _uiState.update { state -> state.status?.let { state.copy(status = transform(it)) } ?: state }
    }

    private companion object {
        const val RECEIPT_ATTEMPTS = 20
        const val RECEIPT_INTERVAL_MS = 1_500L
    }
}
