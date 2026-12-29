package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.queuedturn.AgentQueuedTurnReceipt
import com.garfiec.librechat.core.model.queuedturn.EnqueueQueuedTurnRequest
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnOutcome
import com.garfiec.librechat.core.model.queuedturn.isDefiniteQueuedTurnRejection
import com.garfiec.librechat.core.model.queuedturn.isDefiniteQueuedTurnsUnsupported
import com.garfiec.librechat.core.network.api.QUEUED_TURNS_ROUTE
import com.garfiec.librechat.core.network.api.QueuedTurnsApi
import com.garfiec.librechat.core.network.api.chatRefusalText
import com.garfiec.librechat.core.network.api.queuedTurnRoute
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class QueuedTurnRepositoryImpl(
    private val queuedTurnsApi: QueuedTurnsApi,
    private val activeAccountProvider: ActiveAccountProvider,
) : QueuedTurnRepository {

    private val latchMutex = Mutex()
    private var unsupportedFor: String? = null
    private var unsupportedLatched = false

    override suspend fun enqueue(
        request: EnqueueQueuedTurnRequest,
        reasoningRoute: Boolean,
    ): QueuedTurnOutcome<AgentQueuedTurnReceipt> = if (isUnsupported()) {
        // The route is already known to be absent; another POST would only buy another 404
        // before the turn falls back to the local drain.
        QueuedTurnOutcome.Unsupported
    } else {
        enqueueLive(request, reasoningRoute)
    }

    private suspend fun enqueueLive(
        request: EnqueueQueuedTurnRequest,
        reasoningRoute: Boolean,
    ): QueuedTurnOutcome<AgentQueuedTurnReceipt> = call(
        // An absent versioned route says nothing about v1: this turn falls back alone.
        latchWhenAbsent = queuedTurnRoute(request, reasoningRoute) == QUEUED_TURNS_ROUTE,
    ) {
        val response = queuedTurnsApi.enqueueQueuedTurn(request, reasoningRoute)
        // A 2xx with `supported:false` is the announced capability saying no. It reads as an
        // ordinary success, so without this the caller would treat an absent receipt as a
        // committed row and refuse to drain a turn nothing will ever run.
        if (!response.capability.supported) return@call QueuedTurnOutcome.Unsupported
        val receipt = response.receipt ?: return@call QueuedTurnOutcome.Indeterminate(
            statusCode = null,
            code = null,
            message = "Enqueue accepted without a receipt",
        )
        QueuedTurnOutcome.Committed(receipt)
    }

    override suspend fun list(
        conversationId: String,
        clientRequestIds: List<String>,
    ): QueuedTurnOutcome<List<AgentQueuedTurnReceipt>> = call {
        val response = queuedTurnsApi.listQueuedTurns(conversationId, clientRequestIds)
        if (!response.capability.supported) {
            QueuedTurnOutcome.Unsupported
        } else {
            QueuedTurnOutcome.Committed(response.queuedTurns)
        }
    }

    override suspend fun cancel(queuedTurnId: String): QueuedTurnOutcome<AgentQueuedTurnReceipt> =
        call {
            val receipt = queuedTurnsApi.cancelQueuedTurn(queuedTurnId).receipt
                ?: return@call QueuedTurnOutcome.Indeterminate(
                    statusCode = null,
                    code = null,
                    message = "Cancel accepted without a receipt",
                )
            QueuedTurnOutcome.Committed(receipt)
        }

    override suspend fun isUnsupported(): Boolean = latchMutex.withLock {
        unsupportedLatched && unsupportedFor == activeAccountId()
    }

    /**
     * Runs [block] off the main thread and turns anything it throws into the outcome the failure
     * actually proves.
     *
     * Deliberately not `safeApiCall`: that maps every failure to one displayable `Result.Error`,
     * which is precisely the collapse this feature cannot survive — and it logs at error level on
     * a path where an old server answering 404 is the expected, correct answer.
     */
    private suspend fun <T> call(
        latchWhenAbsent: Boolean = true,
        block: suspend () -> QueuedTurnOutcome<T>,
    ): QueuedTurnOutcome<T> {
        val origin = activeAccountId()
        return apiCallCatching(block) { e ->
            val api = e as? ApiException
            // A middleware refusal (rate limit, ban, moderation) answers before the controller runs,
            // so it proves nothing was committed — on a 200, which the status test below cannot read.
            api?.chatRefusalText?.let { text ->
                return@apiCallCatching QueuedTurnOutcome.Rejected(
                    statusCode = api.statusCode,
                    code = StreamErrorType.parse(text)?.wire,
                    message = StreamErrorType.refusalMarker(text) ?: api.message,
                )
            }
            val code = ServerErrorCode.generationCodeOf(api?.body)
            classify(api?.statusCode, code, api?.message).also {
                // **Only an UNCODED answer latches.** A coded `QUEUED_TURNS_UNSUPPORTED` is
                // `authorizeConversation` saying THIS conversation is ineligible — it is not an agents
                // conversation, or its agent is ephemeral, which is an everyday case here. Latching
                // that would disable the feature for the whole account after one ephemeral-agent chat,
                // silently and for the rest of the session. An uncoded 404/501 is the route itself
                // being absent, which is a property of the deployment.
                if (it is QueuedTurnOutcome.Unsupported && code == null && latchWhenAbsent) latch(origin)
            }
        }
    }

    private suspend fun latch(origin: String?) = latchMutex.withLock {
        if (origin != null && activeAccountId() == origin) {
            unsupportedFor = origin
            unsupportedLatched = true
        }
    }

    private fun activeAccountId(): String? = activeAccountProvider.currentAccountId()?.value

    /**
     * The outcome a failure proves.
     *
     * [code] must come from `generationCodeOf`, not `ServerErrorCode.from`: the unsupported test is
     * `code == null`, and `from`'s `error` fallback would read an English sentence there as a code
     * — turning "this route does not exist" into "it exists and refused", which keeps the client
     * polling it.
     */
    private fun classify(
        status: Int?,
        code: String?,
        message: String?,
    ): QueuedTurnOutcome<Nothing> = when {
        isDefiniteQueuedTurnsUnsupported(status, code) -> QueuedTurnOutcome.Unsupported
        isDefiniteQueuedTurnRejection(status, code) -> QueuedTurnOutcome.Rejected(status, code, message)
        else -> QueuedTurnOutcome.Indeterminate(status, code, message)
    }
}
