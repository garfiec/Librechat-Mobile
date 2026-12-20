package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.endpoint.endpointDisplayName
import com.garfiec.librechat.feature.chat.util.blocksSelection
import com.garfiec.librechat.feature.chat.util.requiresSpec
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.SendBlockReason
import com.garfiec.librechat.feature.chat.viewmodel.SendReadinessHandle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The pre-flight every send variant passes through: a live send, a queue drain, and the edit /
 * regenerate / continue / compact resubmits. A synchronous check fails fast on what the user can
 * act on (no model selected, agents denied with the role already loaded); otherwise a bounded wait
 * for [ChatUiState.isSendReady] closes the cold-start window where `startChat` would run before
 * the endpoint config has arrived. A refusal is a typed [SendBlockReason] handed to
 * [surfaceModelSheet]; this delegate writes no state of its own.
 */
class SendReadinessDelegate(
    private val handle: SendReadinessHandle,
    /**
     * A message deleted on screen that the server may still hold. A run must not start before its
     * DELETE lands, or the deleted message would be part of the history the run reads.
     */
    private val deletionPending: () -> Boolean = { false },
    private val commitDeletions: suspend () -> Unit = {},
    /** `ChatViewModel.surfaceModelSheet`: opens the selector with the reason the send was refused. */
    private val surfaceModelSheet: (SendBlockReason) -> Unit,
) {

    /**
     * Suspends until [ChatUiState.isSendReady] becomes true, up to [timeoutMs]; false on timeout.
     * Firing `chatRepository.startChat(...)` before the endpoint config has arrived produces a
     * mislabeled 403, which is what this wait prevents.
     */
    private suspend fun awaitSendReady(timeoutMs: Long = SEND_READY_TIMEOUT_MS): Boolean {
        if (handle.state.isSendReady) return true
        return withTimeoutOrNull(timeoutMs) {
            handle.stateFlow.map { it.isSendReady }.distinctUntilChanged().first { it }
        } != null
    }

    fun runWhenSendReady(action: () -> Unit) = runWhenSendReady(onRefused = {}, action = action)

    /**
     * Runs [action] once the gate passes. [onRefused] fires after the selector has been surfaced,
     * on either refusal: a synchronous pre-flight block or a readiness timeout.
     */
    fun runWhenSendReady(onRefused: () -> Unit, action: () -> Unit) {
        if (deletionPending()) {
            handle.scope.launch {
                commitDeletions()
                runWhenDeletionsSettled(onRefused, action)
            }
            return
        }
        runWhenDeletionsSettled(onRefused, action)
    }

    private fun runWhenDeletionsSettled(onRefused: () -> Unit, action: () -> Unit) {
        val current = handle.state
        // Compare setup: nothing starts a run until it ends (see ChatUiState.canStartRun). The
        // controls already show why, so there is nothing to surface.
        if (!current.canStartRun) {
            onRefused()
            return
        }
        preflightSendBlockReason(current)?.let { reason ->
            surfaceModelSheet(reason)
            onRefused()
            return
        }
        if (current.isSendReady) {
            action()
            return
        }
        handle.scope.launch {
            if (awaitSendReady()) {
                // A setup that began during the wait refuses it too; the caller's onRefused puts
                // back whatever it was holding.
                if (handle.state.canStartRun) action() else onRefused()
            } else {
                surfaceModelSheet(sendReadinessTimeoutReason(handle.state))
                onRefused()
            }
        }
    }

    /**
     * Synchronous pre-flight. Returns a typed reason when sending is guaranteed
     * to fail regardless of outstanding async inits; null when we still need to wait
     * for the readiness signal. This keeps "no model selected" and "agents denied"
     * instantaneous instead of waiting out the readiness timeout.
     */
    private fun preflightSendBlockReason(state: ChatUiState): SendBlockReason? {
        // The server rejects a send naming no spec, `addedEndpoints` or not.
        if (state.modelSpecs.requiresSpec && state.selectedSpec.isNullOrBlank()) {
            return SendBlockReason.SelectModel
        }
        // The server checks only the primary, but Compare offers lane B no raw models under
        // `enforce` either; a reopened lane whose spec can't be read back asks here instead.
        val comparison = state.comparisonState
        if (state.modelSpecs.requiresSpec && comparison.isEnabled &&
            comparison.secondaryEndpoint != EndpointConstants.AGENTS && state.laneBSpec.isNullOrBlank()
        ) {
            return SendBlockReason.SelectSecondaryModel
        }
        if (state.selectedModel == null) {
            return if (state.selectedEndpoint == EndpointConstants.AGENTS) {
                SendBlockReason.SelectAgent
            } else {
                SendBlockReason.SelectModel
            }
        }
        if (state.selectedEndpoint == EndpointConstants.AGENTS && !state.agentsEnabled) {
            return SendBlockReason.AgentsUnavailable
        }
        // As web's `useRequiresKey`: the server would refuse it with `no_user_key`. A key state
        // still loading (or never fetched) lets the send through, as the picker does.
        if (state.endpointKeyStates[state.selectedEndpoint].blocksSelection()) {
            // The name the picker shows for the endpoint, not its config key.
            val label = endpointDisplayName(state.selectedEndpoint, state.endpointConfigs[state.selectedEndpoint])
            return SendBlockReason.ApiKeyRequired(label)
        }
        return null
    }

    /**
     * Fallback for when readiness didn't resolve within the timeout. At this point the
     * async model list is most likely in its final shape, so we can confidently flag
     * stale selections that aren't in the available models.
     */
    private fun sendReadinessTimeoutReason(state: ChatUiState): SendBlockReason {
        if (state.selectedEndpoint == EndpointConstants.AGENTS) {
            return SendBlockReason.AgentNotAvailable
        }
        val modelsForEndpoint = state.availableModels[state.selectedEndpoint].orEmpty()
        val selectedModel = state.selectedModel
        return if (selectedModel != null && selectedModel !in modelsForEndpoint) {
            SendBlockReason.ModelNotAvailable
        } else {
            SendBlockReason.ModelLoadFailed
        }
    }

    private companion object {
        /** Timeout for the pre-send "is the endpoint/config ready" await. Snappier than the
         *  5 s role-load timeout because this only needs one of role OR availableModels to
         *  satisfy the check; usually both have landed by the time a human can tap send. */
        const val SEND_READY_TIMEOUT_MS = 3_000L
    }
}
