package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.identity.flatMapAccountOrEmpty
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.dao.MessageDao
import com.garfiec.librechat.core.data.db.dao.ToolCallPartDao
import com.garfiec.librechat.core.data.db.entity.ToolCallPartEntity
import com.garfiec.librechat.core.data.mapper.decodeStoredTrigger
import com.garfiec.librechat.core.data.mapper.feedbackColumnValue
import com.garfiec.librechat.core.data.mapper.toEntity
import com.garfiec.librechat.core.data.mapper.toModel
import com.garfiec.librechat.core.data.mapper.toModels
import com.garfiec.librechat.core.model.ArtifactMessage
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.EditArtifactRequest
import com.garfiec.librechat.core.model.EventChatSource
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.MessageTexts
import com.garfiec.librechat.core.model.MinimalFeedback
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.playground.PlaygroundInsertRequest
import com.garfiec.librechat.core.model.playground.PlaygroundState
import com.garfiec.librechat.core.model.playground.REASON_BUSY
import com.garfiec.librechat.core.model.request.BranchMessageRequest
import com.garfiec.librechat.core.model.request.OwnerTextRequest
import com.garfiec.librechat.core.model.request.UpdateMessageRequest
import com.garfiec.librechat.core.model.response.OwnerText
import com.garfiec.librechat.core.model.response.SubagentAttachmentCallsEntry
import com.garfiec.librechat.core.model.response.SubagentAttachmentFile
import com.garfiec.librechat.core.network.api.MessagesApi
import com.garfiec.librechat.core.network.api.SUBAGENT_CALLS_BATCH
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.time.Clock

class MessageRepositoryImpl(
    private val messagesApi: MessagesApi,
    private val messageDao: MessageDao,
    private val toolCallPartDao: ToolCallPartDao,
    private val activeAccountProvider: ActiveAccountProvider,
    private val roster: AccountRoster,
    private val dispatcher: CoroutineDispatcher,
) : MessageRepository {

    override fun observeMessages(conversationId: String): Flow<List<Message>> =
        activeAccountProvider.flatMapAccountOrEmpty(emptyList<Message>()) { account ->
            messageDao.observeMessagesForAccount(conversationId, account.value)
                .map { entities -> entities.toModels() }
        }.flowOn(dispatcher)

    override suspend fun eventChatSources(conversationIds: Collection<String>): Map<String, EventChatSource> {
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return emptyMap()
        if (conversationIds.isEmpty()) return emptyMap()
        return withContext(dispatcher) {
            buildMap {
                conversationIds.distinct().chunked(TRIGGER_QUERY_CHUNK).forEach { chunk ->
                    messageDao.triggersForAccount(accountId, chunk).forEach { row ->
                        if (row.conversationId in this) return@forEach
                        decodeStoredTrigger(row.trigger)?.let(EventChatSource::of)?.let { put(row.conversationId, it) }
                    }
                }
            }
        }
    }

    override suspend fun getPlayground(conversationId: String): Result<PlaygroundState> =
        safeApiCall { messagesApi.getPlayground(conversationId) }

    override suspend fun insertPlayground(conversationId: String, request: PlaygroundInsertRequest): Result<String> =
        safeApiCall { messagesApi.insertPlayground(conversationId, request).messageId }

    override suspend fun getMessages(conversationId: String, toolPreviews: Boolean): Result<List<Message>> {
        val result = retryWhileHistoryBusy {
            // Capture identity before the network suspend so an in-flight account switch can't
            // mis-attribute these rows; skip caching when unresolved rather than stamping a null orphan.
            val accountId = activeAccountProvider.currentAccountId()?.value
            // Read before the request: a turn cached while it is out may be missing from the reply.
            val cachedBefore = accountId?.let { messageDao.messageIdsForConversation(conversationId, it) }
            val messages = messagesApi.getMessages(conversationId, toolPreviews)
            if (accountId != null) {
                withContext(NonCancellable) {
                    messageDao.replaceAllForConversation(
                        conversationId,
                        accountId,
                        messages.entitiesFor(accountId),
                        deletable = cachedBefore,
                    )
                }
            }
            messages
        }
        return result.orCachedMessages(conversationId)
    }

    override suspend fun fetchMessagesFull(conversationId: String): Result<List<Message>> =
        retryWhileHistoryBusy { messagesApi.getMessagesOnce(conversationId) }
            .orCachedMessages(conversationId)

    override suspend fun getToolCallPart(
        conversationId: String,
        messageId: String,
        partIndex: Int,
        toolCallId: String,
        stepId: String?,
        agentId: String?,
    ): Result<AgentToolCall> = safeApiCall {
        messagesApi.getToolCallPart(conversationId, messageId, partIndex, toolCallId, stepId, agentId).toolCall
    }

    override suspend fun getSubagentAttachmentCalls(
        conversationId: String,
        messageId: String,
        files: List<SubagentAttachmentFile>,
    ): Result<List<SubagentAttachmentCallsEntry>> = safeApiCall {
        files.distinct().chunked(SUBAGENT_CALLS_BATCH).flatMap { batch ->
            messagesApi.getSubagentAttachmentCalls(conversationId, messageId, batch).parts
        }
    }

    override suspend fun storedToolCallParts(
        conversationId: String,
        refs: List<ToolCallPartRef>,
    ): Map<ToolCallPartRef, AgentToolCall> {
        if (refs.isEmpty()) return emptyMap()
        val accountId = activeAccountProvider.currentAccountId()?.value ?: return emptyMap()
        val wanted = refs.mapTo(HashSet()) { it.normalized() }
        val rows = wanted.map { it.messageId }.distinct().chunked(STORED_PART_CHUNK).flatMap { ids ->
            toolCallPartDao.forMessages(accountId, conversationId, ids)
        }
        return withContext(dispatcher) {
            rows.mapNotNull { row ->
                val ref = row.ref()
                if (ref !in wanted) return@mapNotNull null
                val call = runCatching { partJson.decodeFromString(AgentToolCall.serializer(), row.toolCall) }
                    .onFailure { Logger.w(it) { "Dropping an unreadable stored tool call (${row.toolCallId})" } }
                    .getOrNull() ?: return@mapNotNull null
                // Only full calls are ever written; a preview here would pass for the whole.
                if (call.isPreview) null else ref to call
            }.toMap()
        }
    }

    override suspend fun storeToolCallParts(
        conversationId: String,
        parts: Map<ToolCallPartRef, AgentToolCall>,
        originAccount: AccountId?,
    ) {
        if (parts.isEmpty()) return
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return
        val now = Clock.System.now().toEpochMilliseconds()
        val rows = withContext(dispatcher) {
            parts.mapNotNull { (ref, call) ->
                if (call.isPreview) return@mapNotNull null
                val normalized = ref.normalized()
                val encoded = partJson.encodeToString(AgentToolCall.serializer(), call)
                if (encoded.length > MAX_STORED_PART_CHARS) return@mapNotNull null
                ToolCallPartEntity(
                    messageId = normalized.messageId,
                    toolCallId = normalized.toolCallId,
                    stepId = normalized.stepId.orEmpty(),
                    agentId = normalized.agentId.orEmpty(),
                    accountId = accountId,
                    conversationId = conversationId,
                    toolCall = encoded,
                    chars = encoded.length.toLong(),
                    storedAt = now,
                )
            }
        }
        if (rows.isEmpty()) return
        suspendRunCatching { withContext(NonCancellable) { toolCallPartDao.storeWithinBudget(rows, MAX_STORED_CHARS_PER_ACCOUNT) } }
            .onFailure { Logger.w(it) { "Failed to keep ${rows.size} full tool call(s) for $conversationId" } }
    }

    override suspend fun storedToolCallPartSizes(conversationId: String, originAccount: AccountId?): Map<ToolCallPartRef, Long> {
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return emptyMap()
        return toolCallPartDao.sizesForConversation(accountId, conversationId).associate { size ->
            ToolCallPartRef(size.messageId, size.toolCallId, size.stepId, size.agentId).normalized() to size.chars
        }
    }

    /** On a network failure, the active account's cached rows when there are any. */
    private suspend fun Result<List<Message>>.orCachedMessages(conversationId: String): Result<List<Message>> {
        val result = this
        if (result is Result.Error) {
            val account = activeAccountProvider.currentAccountId()
            val cached = account
                ?.let { messageDao.observeMessagesForAccount(conversationId, it.value).first() }
                ?: emptyList()
            if (cached.isNotEmpty()) {
                Logger.d { "Using cached messages for $conversationId (network unavailable)" }
                return Result.Success(cached.toModels())
            }
        }
        return result
    }

    override suspend fun cacheMessages(messages: List<Message>, originAccount: AccountId?) {
        if (messages.isEmpty()) return
        // Origin-capture: stamp the account that started the stream (threaded from send time), so a
        // finalize landing after a switch attributes to it — not the live active account. Skip when
        // unresolved (warming / logged out) or when the origin account was removed since capture: a
        // null-stamped row is invisible to every account-filtered read and unreapable by the scoped
        // logout purge, and resurrecting a removed account's rows would leak purged data.
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return
        messageDao.upsertAllIndexed(messages.entitiesFor(accountId))
    }

    override suspend fun refreshMessages(
        conversationId: String,
        originAccount: AccountId?,
        toolPreviews: Boolean,
    ): Result<List<Message>> {
        // Origin-capture: a deferred caller may reach here after a switch. The GET rides the LIVE
        // snapshot, so firing it once the origin is no longer active would carry this conversation id
        // to another account's server under its bearer. Serve the cache instead — a routine skip.
        if (!originTransportAllowed(originAccount, activeAccountProvider)) {
            val account = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
            val cached = account
                ?.let { messageDao.observeMessagesForAccount(conversationId, it).first() }
                ?: emptyList()
            return if (cached.isNotEmpty()) {
                Result.Success(cached.toModels())
            } else {
                Result.Error(IllegalStateException("Skipped message refresh for a non-active account"))
            }
        }
        return retryWhileHistoryBusy {
            val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
            val messages = messagesApi.getMessages(conversationId, toolPreviews)
            if (accountId != null) {
                // Full replace: delete stale cache then insert fresh server data (delete leg scoped
                // to account). NonCancellable so a cancelled caller cannot abandon the thread between
                // the delete and the insert legs — the transaction would roll back, but this keeps the
                // "one whole thread per transaction" contract true rather than merely usually true.
                withContext(NonCancellable) {
                    messageDao.replaceAllForConversation(
                        conversationId,
                        accountId,
                        messages.entitiesFor(accountId),
                    )
                }
            }
            messages
        }
    }

    override suspend fun deleteMessage(
        conversationId: String,
        messageId: String,
        originAccount: AccountId?,
    ): Result<Unit> {
        // The DELETE rides the live snapshot: after a switch it would reach another account's server.
        if (!originTransportAllowed(originAccount, activeAccountProvider)) {
            return Result.Error(IllegalStateException("Skipped message delete for a non-active account"))
        }
        return safeApiCall { messagesApi.deleteMessage(conversationId, messageId) }
    }

    override suspend fun updateFeedback(
        conversationId: String,
        messageId: String,
        feedback: MinimalFeedback?,
    ): Result<Unit> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            messagesApi.updateFeedback(conversationId, messageId, feedback)
            // Update local cache, scoped to the active account; skip when unresolved.
            // The column is Feedback JSON, so encode through the mapper that reads it back.
            if (accountId != null) {
                messageDao.updateFeedback(messageId, feedbackColumnValue(feedback), accountId)
            }
        }
    }

    override suspend fun updateMessageText(
        conversationId: String,
        messageId: String,
        text: String,
    ): Result<Unit> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            messagesApi.updateMessage(conversationId, messageId, UpdateMessageRequest(text = text))
            if (accountId != null) messageDao.updateText(messageId, text, accountId)
        }
    }

    override suspend fun updateMessageContentPart(
        conversationId: String,
        messageId: String,
        index: Int,
        text: String,
    ): Result<Unit> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            messagesApi.updateMessage(
                conversationId,
                messageId,
                UpdateMessageRequest(text = text, index = index),
            )
            // The PUT answers a sanitized subset of the message that omits `content` entirely, so
            // the cached row has to be rewritten here rather than from the response. Read-modify-
            // write through the mapper (not a SQL column update) because the column is the encoded
            // part list, and `upsertReindexed` rather than `upsertAllIndexed` because this write
            // leaves `updatedAt` alone — see that method for what the dedupe would cost.
            if (accountId != null) {
                val cached = messageDao.getByIdForAccount(messageId, accountId)?.toModel()
                val parts = cached?.content
                if (cached != null && parts != null && index in parts.indices) {
                    messageDao.upsertReindexed(
                        cached.copy(content = parts.withEditedPart(index, text)).toEntity().copy(accountId = accountId),
                    )
                }
            }
        }
    }

    override suspend fun getArtifactMessage(
        conversationId: String,
        messageId: String,
        originAccount: AccountId?,
    ): Result<ArtifactMessage?> = forArtifact(originAccount) {
        val message = messagesApi.getRawMessage(conversationId, messageId).firstOrNull()?.toArtifactMessage()
        message?.also { cacheTexts(messageId, it.texts, originAccount) }
    }

    override suspend fun editArtifact(
        messageId: String,
        request: EditArtifactRequest,
        originAccount: AccountId?,
    ): Result<ArtifactMessage> = forArtifact(originAccount) {
        messagesApi.editArtifact(messageId, request).toArtifactMessage()
            .also { cacheTexts(messageId, it.texts, originAccount) }
    }

    /** Runs [block] unless its request would reach another account's server after a switch. */
    private suspend fun <T> forArtifact(originAccount: AccountId?, block: suspend () -> T): Result<T> =
        if (originTransportAllowed(originAccount, activeAccountProvider)) {
            safeApiCall { block() }
        } else {
            Result.Error(IllegalStateException("Skipped an artifact's message for a non-active account"))
        }

    /**
     * Puts [texts] into the cached message, whose other parts stay as they are. One that isn't cached stays out:
     * a temporary chat's never is.
     */
    private suspend fun cacheTexts(messageId: String, texts: MessageTexts, originAccount: AccountId?) {
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return
        val cached = messageDao.getByIdForAccount(messageId, accountId)?.toModel() ?: return
        val parts = cached.content.orEmpty()
        val edited = cached.copy(
            text = texts.text ?: cached.text,
            content = if (parts.size == texts.parts.size) {
                cached.content?.mapIndexed { index, part -> texts.parts[index]?.let { part.copy(text = it) } ?: part }
            } else {
                cached.content
            },
        )
        if (edited != cached) messageDao.upsertReindexed(edited.toEntity().copy(accountId = accountId))
    }

    override suspend fun getOwnerTexts(conversationId: String, messageIds: List<String>): Result<List<OwnerText>> =
        safeApiCall {
            messagesApi.getOwnerTexts(conversationId, OwnerTextRequest(messageIds.take(OWNER_TEXT_BATCH))).messages
        }

    override suspend fun branchMessage(
        conversationId: String,
        messageId: String,
        agentId: String?,
    ): Result<Message> {
        return safeApiCall {
            messagesApi.branchMessage(
                BranchMessageRequest(
                    conversationId = conversationId,
                    messageId = messageId,
                    agentId = agentId,
                ),
            )
        }
    }

    // Maps server messages to entities stamped with the account captured at request time.
    private fun List<Message>.entitiesFor(accountId: String) =
        map { it.toEntity().copy(accountId = accountId) }

    /**
     * The edited part list, mirroring what the server stored: it SPREADS the new text over the
     * existing part (`{...currentPart, [type]: text}`) rather than replacing it, so the part keeps
     * its other fields. Writing the text into the field the part's own type names is what makes a
     * THINK edit land in `think` and not in `text`.
     *
     * Known local-only loss: a text part persisted in the `{ value, annotations }` form (the
     * Assistants thread sync) is normalized to a plain string by `FlexibleTextSerializer`, which
     * drops the annotations on re-encode. The server preserves them; the cache does not, until the
     * next fetch re-reads the row.
     */
    private fun List<MessageContentPart>.withEditedPart(index: Int, text: String) =
        mapIndexed { i, part ->
            when {
                i != index -> part
                part.type == ContentType.THINK -> part.copy(think = text)
                else -> part.copy(text = text)
            }
        }

    private fun ToolCallPartEntity.ref() = ToolCallPartRef(messageId, toolCallId, stepId, agentId).normalized()

    private companion object {
        /** Messages per stored-part read, under SQLite's bind limit. */
        const val STORED_PART_CHUNK = 400

        /**
         * What stored full tool calls may cost one account, in characters; the oldest go first.
         * Previews exist to keep this bulk out of the cache, so this is a bounded convenience, not a
         * mirror of every card ever opened.
         */
        const val MAX_STORED_CHARS_PER_ACCOUNT = 16_000_000L

        /** A call larger than this is held in memory for the session but never stored. */
        const val MAX_STORED_PART_CHARS = 2_000_000
    }
}

private val partJson = Json { ignoreUnknownKeys = true }

/**
 * A history read that met a Playground write in progress (409 `conversation_busy`) is asked again
 * after a short wait, at most [HISTORY_BUSY_DELAYS_MS]`.size` more times: the write lands in moments,
 * and the caller keeps its cached rows meanwhile. Any other result returns at once.
 */
internal suspend fun <T> retryWhileHistoryBusy(
    delays: List<Long> = HISTORY_BUSY_DELAYS_MS,
    block: suspend () -> T,
): Result<T> {
    var result = safeApiCall { block() }
    for (wait in delays) {
        if (!result.isHistoryBusy()) break
        delay(wait)
        result = safeApiCall { block() }
    }
    return result
}

internal fun Result<*>.isHistoryBusy(): Boolean {
    val error = (this as? Result.Error)?.exception as? ApiException ?: return false
    return error.statusCode == 409 && ServerErrorCode.generationCodeOf(error.body) == REASON_BUSY
}

internal val HISTORY_BUSY_DELAYS_MS = listOf(500L, 1_000L, 2_000L)

/** Conversation ids per trigger query, under SQLite's bind limit with the account id. */
private const val TRIGGER_QUERY_CHUNK = 400

/** Only a part whose text is a plain string counts: that is how the server finds a message's artifacts. */
private fun JsonObject.toArtifactMessage() = ArtifactMessage(
    texts = MessageTexts(
        parts = (this["content"] as? JsonArray).orEmpty().map { part ->
            (part as? JsonObject)?.takeIf { it.string("type") == "text" }?.string("text")
        },
        text = string("text"),
    ),
    revisions = (this["artifactRevisions"] as? JsonObject).orEmpty().entries.mapNotNull { (index, revision) ->
        index.toIntOrNull()?.let { it to ((revision as? JsonPrimitive)?.intOrNull ?: 0) }
    }.toMap(),
)

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
