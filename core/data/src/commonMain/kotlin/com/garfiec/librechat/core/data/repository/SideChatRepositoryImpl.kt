package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.data.datastore.SideChatCleanupStore
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.request.CreateMessageRequest
import com.garfiec.librechat.core.model.request.ForkConversationRequest
import com.garfiec.librechat.core.model.request.ForkOption
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.core.network.api.ConversationsApi
import com.garfiec.librechat.core.network.api.MessagesApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
class SideChatRepositoryImpl(
    private val messagesApi: MessagesApi,
    private val conversationsApi: ConversationsApi,
    private val chatRepository: ChatRepository,
    private val cleanupStore: SideChatCleanupStore,
    private val activeAccountProvider: ActiveAccountProvider,
    private val dispatcher: CoroutineDispatcher,
    private val newId: () -> String = { Uuid.random().toString() },
) : SideChatRepository {

    override suspend fun createCopy(
        sourceConversationId: String,
        tipMessageId: String,
        settings: SideChatTurnSettings,
    ): Result<SideChatCopy> = withContext(dispatcher) {
        safeApiCall {
            val accountId = activeAccountProvider.currentAccountId() ?: throw SideChatCopyException("No active account")
            val path = SideChatCopyPlan.pathTo(messagesApi.getRawMessages(sourceConversationId), tipMessageId)
                ?: throw SideChatCopyException("The chat's path to $tipMessageId isn't on the server")
            seed(accountId, path, tipMessageId, settings) ?: fork(accountId, sourceConversationId, tipMessageId)
        }
    }

    override suspend fun updateCopy(
        copy: SideChatCopy,
        sourceConversationId: String,
        tipMessageId: String,
        settings: SideChatTurnSettings,
    ): Result<SideChatCopy> {
        if (tipMessageId == copy.sourceHeadMessageId) return Result.Success(copy)
        if (!copy.isFork) {
            val appended = withContext(dispatcher) {
                safeApiCall {
                    ensureActive(copy.accountId)
                    val path = SideChatCopyPlan.pathTo(messagesApi.getRawMessages(sourceConversationId), tipMessageId)
                    val copied = path?.indexOfFirst { it.messageIdOrNull() == copy.sourceHeadMessageId } ?: -1
                    if (path == null || copied < 0) return@safeApiCall null
                    val writes = SideChatCopyPlan.requests(
                        path.drop(copied + 1),
                        copy.conversationId,
                        copy.headMessageId,
                        newId,
                    )
                    writeAll(copy.conversationId, writes)
                    copy.copy(headMessageId = writes.last().messageId, sourceHeadMessageId = tipMessageId)
                }
            }
            // A failed append leaves the copy's head unknown: start over rather than ask in a half-copied chat.
            val data = (appended as? Result.Success)?.data
            if (data != null) return Result.Success(data)
        }
        return createCopy(sourceConversationId, tipMessageId, settings)
    }

    override suspend fun discard(copy: SideChatCopy) {
        withContext(NonCancellable + dispatcher) { delete(copy.accountId, copy.conversationId) }
    }

    override suspend fun sweepLeftovers() {
        withContext(dispatcher) {
            val accountId = activeAccountProvider.currentAccountId() ?: return@withContext
            cleanupStore.pending(accountId).forEach { delete(accountId, it) }
        }
    }

    /**
     * A temporary chat holding [path], or null when the server has no route to write messages.
     * Whatever doesn't end in a copy deletes the conversation it made.
     */
    private suspend fun seed(
        accountId: AccountId,
        path: List<JsonObject>,
        tipMessageId: String,
        settings: SideChatTurnSettings,
    ): SideChatCopy? {
        val conversationId = bootstrap(settings)
        cleanupStore.add(accountId, conversationId)
        var settled = false
        try {
            ensureActive(accountId)
            val writes = SideChatCopyPlan.requests(path, conversationId, NO_PARENT, newId)
            if (!writeFirst(conversationId, writes.first())) return null
            writeAll(conversationId, writes.drop(1))
            settled = true
            return SideChatCopy(accountId, conversationId, writes.last().messageId, tipMessageId, isFork = false)
        } finally {
            if (!settled) withContext(NonCancellable) { delete(accountId, conversationId) }
        }
    }

    /** Writes [write]; false when the server has no route for it (404/405), which makes no copy. */
    private suspend fun writeFirst(conversationId: String, write: CreateMessageRequest): Boolean =
        try {
            messagesApi.createMessage(conversationId, write)
            true
        } catch (e: ApiException) {
            if (e.statusCode !in ROUTE_MISSING) throw e
            false
        }

    /**
     * Creates the copy as a temporary chat with one throwaway turn: the message route writes only
     * into a conversation that exists, and only a new conversation can be made temporary. The
     * throwaway turn sits on its own branch, so the side chat's prompt never includes it.
     */
    private suspend fun bootstrap(settings: SideChatTurnSettings): String {
        var created: String? = null
        val end = chatRepository.startChat(
            text = BOOTSTRAP_TEXT,
            conversationId = null,
            endpoint = settings.endpoint,
            endpointType = settings.endpointType,
            key = settings.key,
            modelDisplayLabel = settings.modelDisplayLabel,
            model = settings.model,
            parentMessageId = NO_PARENT,
            agentId = settings.agentId,
            webSearch = settings.webSearch,
            ephemeralAgent = settings.ephemeralAgent,
            isTemporary = true,
            modelParams = settings.modelParams,
            spec = settings.spec,
            chatProjectId = settings.chatProjectId,
        )
            .onEach { if (it is StreamEvent.Created) created = it.conversationId }
            .first { it is StreamEvent.Final || it is StreamEvent.Error }
        val conversationId = (end as? StreamEvent.Final)?.conversation?.conversationId ?: created
        if (end !is StreamEvent.Final || end.aborted || end.isUnsavedError || conversationId == null) {
            throw SideChatCopyException("The side chat couldn't be started: ${(end as? StreamEvent.Error)?.message}")
        }
        return conversationId
    }

    private suspend fun fork(accountId: AccountId, sourceConversationId: String, tipMessageId: String): SideChatCopy {
        ensureActive(accountId)
        val response = conversationsApi.forkConversation(
            ForkConversationRequest(
                conversationId = sourceConversationId,
                messageId = tipMessageId,
                option = ForkOption.DIRECT_PATH,
                splitAtTarget = false,
                latestMessageId = tipMessageId,
            ),
        )
        val conversationId = response.conversation.conversationId
            ?: throw SideChatCopyException("The fork came back without a conversation")
        cleanupStore.add(accountId, conversationId)
        var settled = false
        try {
            conversationsApi.archive(conversationId, isArchived = true)
            val messages = response.messages
            val head = messages.firstOrNull { message -> messages.none { it.parentMessageId == message.messageId } }
                ?: throw SideChatCopyException("The fork came back without messages")
            settled = true
            return SideChatCopy(accountId, conversationId, head.messageId, tipMessageId, isFork = true)
        } finally {
            if (!settled) withContext(NonCancellable) { delete(accountId, conversationId) }
        }
    }

    /** Writes [writes] in any order: each names its parent, and the server orders by those links. */
    private suspend fun writeAll(conversationId: String, writes: List<CreateMessageRequest>) = coroutineScope {
        val gate = Semaphore(PARALLEL_WRITES)
        writes.map { write -> async { gate.withPermit { messagesApi.createMessage(conversationId, write) } } }.awaitAll()
    }

    /**
     * Deletes [conversationId] and forgets it once the server no longer has it. The client sends
     * every request to the active account's server, so another account's copy waits for a sweep
     * under its own account: a 404 from the wrong server would wrongly read as gone.
     */
    private suspend fun delete(accountId: AccountId, conversationId: String) {
        if (activeAccountProvider.currentAccountId() != accountId) return
        val result = safeApiCall { conversationsApi.deleteConversation(conversationId) }
        val gone = result is Result.Success ||
            ((result as Result.Error).exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
        if (gone) cleanupStore.remove(accountId, conversationId)
    }

    /** Stops before a request that would reach another account's server. */
    private fun ensureActive(accountId: AccountId) {
        if (activeAccountProvider.currentAccountId() != accountId) {
            throw SideChatCopyException("The active account changed")
        }
    }

    private fun JsonObject.messageIdOrNull(): String? = (this["messageId"] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val BOOTSTRAP_TEXT = "Reply with just: ok"
        const val PARALLEL_WRITES = 8
        const val HTTP_NOT_FOUND = 404
        val ROUTE_MISSING = setOf(404, 405)
    }
}

private class SideChatCopyException(message: String) : IllegalStateException(message)
