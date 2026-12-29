package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.SideChatCopy
import com.garfiec.librechat.core.data.repository.SideChatRepository
import com.garfiec.librechat.core.data.repository.SideChatTurnSettings
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.model.request.ForkOption
import com.garfiec.librechat.core.model.steer.MAX_QUOTE_COUNT
import com.garfiec.librechat.core.model.steer.mergeRestagedQuotes
import com.garfiec.librechat.feature.chat.viewmodel.SideChatError
import com.garfiec.librechat.feature.chat.viewmodel.SideChatPhase
import com.garfiec.librechat.feature.chat.viewmodel.SideChatState
import com.garfiec.librechat.feature.chat.viewmodel.SideChatSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * One chat's side chat: questions about the chat, asked in a hidden copy of it
 * ([SideChatRepository]) so nothing is added to the chat itself.
 *
 * A side chat sees the chat as it was when its first question was asked: follow-ups continue its
 * thread, and "New side chat" ([newSideChat]) starts another, which brings the copy up to the
 * chat's latest reply. Once the chat moves on from what a side chat sees, it turns read-only
 * ([onTipChanged]) rather than continuing on a stale or reordered history. Earlier side chats stay to
 * switch back to ([selectSideChat]); their copies live as long as this chat's ViewModel and are
 * deleted by [release].
 *
 * With [SideChatStorage.SAVED] ([setStorage]) a new side chat is a fork the user keeps, as on web: one
 * conversation per side chat, never read-only (it is a chat of its own) and never deleted here.
 */
@OptIn(ExperimentalUuidApi::class)
class SideChatDelegate(
    private val scope: CoroutineScope,
    /** Outlives the ViewModel: the copy's delete must finish after the chat is left. */
    private val cleanupScope: CoroutineScope,
    private val repository: SideChatRepository,
    private val chatRepository: ChatRepository,
    private val conversationRepository: ConversationRepository,
    private val activeAccountProvider: ActiveAccountProvider,
    private val conversationId: () -> String?,
    /** The chat's latest finished reply, the point the side chat sees up to; null when there is none. */
    private val tipMessageId: () -> String?,
    private val turnSettings: () -> SideChatTurnSettings,
    private val now: () -> Instant = { Clock.System.now() },
) {
    /** Starts anywhere, so a draft saved for a side chat of an earlier visit never matches one of this. */
    private var nextId = Random.nextInt(ID_START_BOUND)

    private val _state = MutableStateFlow(SideChatState(currentId = nextId++))
    val state: StateFlow<SideChatState> = _state.asStateFlow()

    /** The latest copy, which a new side chat brings up to the chat's tip. */
    private var copy: SideChatCopy? = null

    /** Every copy made, by conversation id, for [release] to delete. */
    private val copies = LinkedHashMap<String, SideChatCopy>()

    /** The shown side chat's copy and last reply there; null until its first answer. */
    private var threadCopy: SideChatCopy? = null
    private var threadTail: String? = null

    /** The chat's tip the shown side chat sees; null until its first answer. */
    private var threadBase: String? = null

    /** The tip the running question was asked at, which becomes the side chat's base if it's the first. */
    private var askedTip: String? = null

    /** The side chats not shown, by id. */
    private val parked = LinkedHashMap<Int, ParkedSideChat>()
    private var job: Job? = null

    /** Whether the next copy is a saved fork; a side chat that has its copy keeps the kind it has. */
    private var savesNext = false

    /** Whether the chat is on screen, in an app in the foreground. */
    private var visible = false

    /** The running side turn's id on the server, known once it started; Stop waits for it. */
    private var running: RunningTurn? = null

    fun ask(text: String) {
        val question = text.trim()
        val sourceId = conversationId()
        val tip = tipMessageId()
        if (question.isEmpty() || sourceId == null || tip == null || job?.isActive == true) return
        if (_state.value.readOnly) return
        if (threadBase != null && threadBase != tip) {
            onTipChanged(tip)
            return
        }
        askedTip = tip
        val quotes = _state.value.quotes
        _state.update {
            it.copy(
                pendingQuestion = question,
                pendingQuotes = quotes,
                quotes = emptyList(),
                streamingText = "",
                runningTools = emptyList(),
                phase = if (threadTail == null) SideChatPhase.PREPARING else SideChatPhase.ANSWERING,
                error = null,
                failedQuestion = null,
            )
        }
        job = scope.launch {
            val settings = turnSettings()
            val ready = readyCopy(sourceId, tip, settings)
            val target = (ready as? Result.Success)?.data ?: return@launch fail(
                question,
                // Making a copy runs a turn, which the concurrent-message limit refuses like any other.
                if (((ready as? Result.Error)?.exception as? ApiException)?.isConcurrencyRefusal() == true) {
                    SideChatError.BUSY
                } else {
                    SideChatError.NOT_STARTED
                },
            )
            answer(question, quotes, target, threadTail ?: target.headMessageId, settings)
        }
    }

    /** Stops the side reply once the server has started it; before that there is nothing to name. */
    fun stop() {
        val turn = running ?: return
        scope.launch {
            chatRepository.abortChat(turn.conversationId, isTemporary = !turn.saved, turn.generationCreatedAt) { }
        }
    }

    /** The type of the side chats started from now on; null where the user has no choice of it. */
    fun setStorage(choice: SideChatStorage?) {
        savesNext = choice == SideChatStorage.SAVED
        _state.update { it.copy(storageChoice = choice, saved = if (threadCopy == null) savesNext else it.saved) }
    }

    fun onVisibilityChanged(visible: Boolean) {
        this.visible = visible
    }

    /** Puts the sheet away and names the shown side chat's own conversation; null when it has none to open. */
    fun openAsMain(): String? {
        val id = threadCopy?.takeIf { it.saved && threadTail != null && job?.isActive != true }?.conversationId
        if (id != null) close()
        return id
    }

    fun open() {
        if (tipMessageId() != null) _state.update { it.copy(open = true) }
    }

    /**
     * Opens the side chat with [passage] on its next question, in a new one when the shown one is
     * read-only. False when the question can't hold another passage.
     */
    fun askBeside(passage: String): Boolean {
        val quote = passage.trim()
        val tip = tipMessageId()
        if (quote.isEmpty() || tip == null) return true
        onTipChanged(tip)
        // A saved side chat never ends, but one behind the chat may not hold what the passage is from.
        val behind = threadCopy?.let { it.saved && it.sourceHeadMessageId != tip } == true
        if (_state.value.readOnly || behind) newSideChat()
        val quotes = _state.value.quotes
        if (quote !in quotes) {
            if (quotes.size >= MAX_QUOTE_COUNT) return false
            _state.update { it.copy(quotes = it.quotes + quote) }
        }
        open()
        return true
    }

    /** Takes [quote] off the next question. */
    fun removeQuote(quote: String) = _state.update { it.copy(quotes = it.quotes - quote) }

    /** Hides the sheet; the side chat stays until the chat is left. */
    fun close() {
        _state.update { it.copy(open = false) }
    }

    /** Starts another side chat, keeping this one; its first question sees the chat's latest reply. */
    fun newSideChat() {
        val shown = _state.value
        if (job?.isActive == true || shown.turns.isEmpty()) return
        park(shown)
        threadCopy = null
        threadTail = null
        threadBase = null
        _state.update {
            SideChatState(
                open = it.open,
                currentId = nextId++,
                others = parkedSummaries(),
                quotes = it.quotes,
                saved = savesNext,
                storageChoice = it.storageChoice,
            )
        }
    }

    /**
     * The chat's latest reply is now [tip]. Every side chat that sees another tip turns read-only
     * and stays so, also if the chat goes back to it: its answers were about a chat that changed.
     * A null tip (comparison, or messages loading) changes nothing.
     */
    fun onTipChanged(tip: String?) {
        if (tip == null) return
        var changed = false
        for (entry in parked.entries) {
            val chat = entry.value
            if (!chat.readOnly && chat.base != null && chat.base != tip) {
                changed = true
                entry.setValue(chat.copy(readOnly = true))
            }
        }
        val shownStale = !_state.value.readOnly && threadBase != null && threadBase != tip
        if (!changed && !shownStale) return
        _state.update { it.copy(readOnly = it.readOnly || shownStale, others = parkedSummaries()) }
    }

    /** Shows side chat [id]. The shown one is kept if it has turns; an empty one is dropped. */
    fun selectSideChat(id: Int) {
        val shown = _state.value
        if (job?.isActive == true || id == shown.currentId) return
        val target = parked.remove(id) ?: return
        if (shown.turns.isNotEmpty()) park(shown)
        threadCopy = target.copy
        threadTail = target.tail
        threadBase = target.base
        _state.update {
            SideChatState(
                open = it.open,
                turns = target.turns,
                currentId = id,
                readOnly = target.readOnly,
                lastActivity = target.lastActivity,
                others = parkedSummaries(),
                quotes = it.quotes,
                saved = target.copy?.saved == true,
                storageChoice = it.storageChoice,
            )
        }
    }

    private fun park(shown: SideChatState) {
        parked[shown.currentId] = ParkedSideChat(
            copy = threadCopy,
            tail = threadTail,
            base = threadBase,
            turns = shown.turns,
            readOnly = shown.readOnly,
            lastActivity = shown.lastActivity,
        )
    }

    private fun parkedSummaries(): List<SideChatSummary> = parked.entries.sortedBy { it.key }.map { (id, chat) ->
        SideChatSummary(
            id = id,
            title = chat.turns.firstOrNull { it.isCreatedByUser }?.text.orEmpty(),
            lastActivity = chat.lastActivity,
            readOnly = chat.readOnly,
            saved = chat.copy?.saved == true,
        )
    }

    /**
     * Deletes the copies; the chat is being left. A side reply still running is stopped first: its
     * final save would otherwise write into a deleted copy. A saved side chat's reply is left to finish.
     */
    fun release() {
        val turn = running?.takeIf { !it.saved }
        job?.cancel()
        val made = copies.values.toList()
        copies.clear()
        copy = null
        if (made.isEmpty()) return
        cleanupScope.launch {
            if (turn != null) {
                chatRepository.abortChat(turn.conversationId, isTemporary = true, turn.generationCreatedAt) { }
            }
            made.forEach { repository.discard(it) }
        }
    }

    /**
     * The copy to ask in: made on the first question, brought up to [tip] at the start of each new
     * side chat, kept as it is for follow-ups.
     */
    private suspend fun readyCopy(sourceId: String, tip: String, settings: SideChatTurnSettings): Result<SideChatCopy> {
        // A saved copy whose first question failed is asked in again, not left behind in the chat list.
        threadCopy?.takeIf { threadTail != null || (it.saved && it.sourceHeadMessageId == tip) }
            ?.let { return Result.Success(it) }
        if (savesNext) return savedCopy(sourceId, tip)
        val latest = copy
        // Only the copy's first turn files it; a later turn carrying the project would move it again.
        val withProject = settings.copy(chatProjectId = projectOf(sourceId))
        val result = if (latest == null) {
            repository.createCopy(sourceId, tip, withProject)
        } else {
            repository.updateCopy(latest, sourceId, tip, withProject)
        }
        val made = (result as? Result.Success)?.data
        if (made == null) {
            Logger.w((result as? Result.Error)?.exception) { "Side chat copy failed" }
            return result
        }
        copy = made
        copies[made.conversationId] = made
        threadCopy = made
        _state.update { it.copy(saved = false) }
        return result
    }

    /** A fork up to [tip] through the ordinary fork route, so it is in the chat list like any other. */
    private suspend fun savedCopy(sourceId: String, tip: String): Result<SideChatCopy> {
        val accountId = activeAccountProvider.currentAccountId()
        val forked = conversationRepository.forkConversation(sourceId, tip, ForkOption.DIRECT_PATH)
        val response = when (forked) {
            is Result.Success -> forked.data
            is Result.Error -> return forked
            is Result.Loading -> null
        }
        val id = response?.conversation?.conversationId
        val head = response?.messages?.let { all -> all.firstOrNull { m -> all.none { it.parentMessageId == m.messageId } } }
        if (accountId == null || id == null || head == null) return Result.Error(message = "The fork came back incomplete")
        val made = SideChatCopy(accountId, id, head.messageId, tip, isFork = true, saved = true)
        threadCopy = made
        _state.update { it.copy(saved = true) }
        return Result.Success(made)
    }

    /**
     * Deletes a fork whose first question the server refused to run. By the retry the chat has often
     * moved on and needs another fork, which would leave this one in the chat list, a bare duplicate.
     */
    private fun dropUnusedFork(fork: SideChatCopy) {
        threadCopy = null
        _state.update { it.copy(saved = savesNext) }
        cleanupScope.launch { conversationRepository.delete(fork.conversationId) }
    }

    /** A saved side chat's reply, read in the sheet as it was written, isn't unread in the chat list. */
    private fun markRead(reply: Conversation?) {
        val id = reply?.conversationId ?: return
        val repliedAt = reply.lastResponseAt ?: return
        val accountId = threadCopy?.accountId
        val read = _state.value.open && visible
        cleanupScope.launch {
            conversationRepository.stampReply(reply, accountId)
            if (read) conversationRepository.markSeen(id, repliedAt)
        }
    }

    /** Read without caching: a temporary chat has no cached row, and one would put it in the chat list. */
    private suspend fun projectOf(sourceId: String): String? {
        val chat = conversationRepository.observeConversation(sourceId).first()
            ?: (conversationRepository.fetchConversationUncached(sourceId) as? Result.Success)?.data
        return chat?.chatProjectId
    }

    private suspend fun answer(
        question: String,
        quotes: List<String>,
        target: SideChatCopy,
        parent: String,
        settings: SideChatTurnSettings,
    ) {
        _state.update { it.copy(phase = SideChatPhase.ANSWERING) }
        try {
            var end: StreamEvent? = null
            val tools = LinkedHashMap<String, String>()
            chatRepository.startChat(
                text = question,
                conversationId = target.conversationId,
                endpoint = settings.endpoint,
                endpointType = settings.endpointType,
                key = settings.key,
                modelDisplayLabel = settings.modelDisplayLabel,
                model = settings.model,
                userMessageId = Uuid.random().toString(),
                parentMessageId = parent,
                agentId = settings.agentId,
                webSearch = settings.webSearch,
                ephemeralAgent = settings.ephemeralAgent,
                // Every side turn says so: v0.8.4 to v0.8.9 clear the copy's expiry on a save without it.
                isTemporary = !target.saved,
                modelParams = settings.modelParams,
                spec = settings.spec,
                quotes = quotes.ifEmpty { null },
            )
                .transformWhile { event ->
                    emit(event)
                    event !is StreamEvent.Final && event !is StreamEvent.Error
                }
                .collect { event ->
                    when (event) {
                        is StreamEvent.Created -> running = RunningTurn(
                            target.conversationId,
                            event.generationCreatedAt ?: running?.generationCreatedAt,
                            target.saved,
                        )
                        is StreamEvent.ContentDelta ->
                            _state.update { it.copy(streamingText = it.streamingText + event.chunk) }
                        is StreamEvent.ToolCallStart -> {
                            tools[event.toolCallId] = event.toolName
                            _state.update { it.copy(runningTools = tools.values.toList()) }
                        }
                        is StreamEvent.ToolCallComplete -> {
                            tools.remove(event.toolCallId)
                            _state.update { it.copy(runningTools = tools.values.toList()) }
                        }
                        is StreamEvent.ToolCallClosed -> {
                            tools.remove(event.toolCallId)
                            _state.update { it.copy(runningTools = tools.values.toList()) }
                        }
                        is StreamEvent.Final, is StreamEvent.Error -> end = event
                        else -> Unit
                    }
                }
            settle(question, quotes, end)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            val refused = e.isConcurrencyRefusal()
            fail(question, if (refused) SideChatError.BUSY else SideChatError.FAILED)
            if (refused && target.saved && threadTail == null) dropUnusedFork(target)
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // Transport failures arrive as many unrelated types; each ends this one side turn.
            Logger.w(e) { "Side chat turn failed" }
            fail(question, SideChatError.FAILED)
        } finally {
            running = null
        }
    }

    private fun settle(question: String, quotes: List<String>, end: StreamEvent?) {
        val reply = (end as? StreamEvent.Final)?.responseMessage
        if (reply == null || (end as StreamEvent.Final).earlyAbort) {
            fail(question, SideChatError.FAILED)
            return
        }
        threadTail = reply.messageId
        if (threadCopy?.saved == true) markRead(end.conversation)
        // A saved side chat keeps no base, so the chat moving on never ends it.
        if (threadBase == null && threadCopy?.saved != true) threadBase = askedTip
        val asked = end.requestMessage ?: Message(
            messageId = reply.parentMessageId.orEmpty(),
            conversationId = reply.conversationId,
            parentMessageId = null,
            text = question,
            isCreatedByUser = true,
            quotes = quotes.ifEmpty { null },
        )
        _state.update {
            it.copy(
                turns = it.turns + asked + reply,
                pendingQuestion = null,
                pendingQuotes = emptyList(),
                streamingText = "",
                runningTools = emptyList(),
                phase = SideChatPhase.IDLE,
                lastActivity = now(),
            )
        }
        // The chat may have moved on while this answer streamed.
        onTipChanged(tipMessageId())
    }

    private fun fail(question: String, error: SideChatError) {
        _state.update {
            it.copy(
                pendingQuestion = null,
                pendingQuotes = emptyList(),
                quotes = mergeRestagedQuotes(it.quotes, it.pendingQuotes),
                streamingText = "",
                runningTools = emptyList(),
                phase = SideChatPhase.IDLE,
                error = error,
                failedQuestion = question,
            )
        }
    }

    /** Upstream's concurrent-message limiter refuses with a typed `concurrent` payload. */
    private fun ApiException.isConcurrencyRefusal(): Boolean {
        val payload = body ?: return false
        val type = runCatching { Json.parseToJsonElement(payload).jsonObject["type"] as? JsonPrimitive }.getOrNull()
        return type?.contentOrNull == CONCURRENT_VIOLATION
    }

    private data class ParkedSideChat(
        val copy: SideChatCopy?,
        val tail: String?,
        val base: String?,
        val turns: List<Message>,
        val readOnly: Boolean,
        val lastActivity: Instant?,
    )

    private data class RunningTurn(val conversationId: String, val generationCreatedAt: Long?, val saved: Boolean)

    private companion object {
        const val ID_START_BOUND = 1 shl 30
        const val CONCURRENT_VIOLATION = "concurrent"
    }
}
