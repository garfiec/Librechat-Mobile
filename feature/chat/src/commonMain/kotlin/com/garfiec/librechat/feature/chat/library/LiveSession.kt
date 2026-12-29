package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.data.repository.changedLiveQuestion
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCode
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** `FOREIGN`: the server answers for another account than the one this viewer is open for. */
internal enum class LiveEnd { OFF, FOREIGN }

/** `PAGE`: calls wait for the answer. `PERSON`: the user wants to see what they have allowed. */
internal enum class LiveDialog { PAGE, PERSON }

internal data class LiveState(
    val end: LiveEnd? = null,
    /** The calls that had no result the last time, by name. */
    val problems: Map<String, String> = emptyMap(),
    /** When the newest result on the page was read. */
    val readAt: Long? = null,
    /** What there is to allow, once somebody had to know. */
    val question: LiveQuestion? = null,
    val dialog: LiveDialog? = null,
)

/** [refresh]: seconds after which the page may ask again by itself. */
internal class LiveReply(val answer: LiveAnswer, val refresh: Int? = null)

internal enum class LiveAsked { ASKED, OFF, FAILED }

internal enum class LiveSaved { SAVED, CHANGED, FAILED }

/**
 * One display of a live artifact: answers what its page asks for, and knows what the user has to be
 * told or asked. The page learns a code and nothing else. Port of upstream
 * `client/src/components/Exhibit/live/session.ts`; the check of the web view is the caller's.
 */
internal class LiveSession(
    private val ref: ArtifactVersionRef,
    private val userId: String,
    private val calls: Map<String, LibraryLiveCall>,
    /** Null where live data is switched off. */
    private val settings: LiveSettings?,
    private val repository: LiveArtifactsRepository,
    private val memory: LiveMemory,
    private val era: LiveEra,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    /** Loads the page again. */
    private val reload: () -> Unit,
    /** Whether the consent sheet may still open because the page asks for data. */
    private val mayAsk: () -> Boolean = { true },
) {
    private val initialEnd = LiveEnd.OFF.takeIf { settings == null }
    private val _state = MutableStateFlow(LiveState(end = initialEnd))
    val state: StateFlow<LiveState> = _state.asStateFlow()

    /** Names that are refused without asking the server again. */
    private val refused = HashSet<String>()

    /** Those among them whose server could not be looked at just now. Trying again can help. */
    private val unknown = HashMap<String, String>()

    /** One sheet for each display: a page cannot open it again and again. */
    private var hasAsked = false
    private var asking: Deferred<Boolean>? = null
    private var closed: CompletableDeferred<Unit>? = null

    private val caller = LiveCaller(ref, userId, repository, memory, era, scope, now, ::maxAgeOf) { end ->
        when (end) {
            LiveRequestEnd.OFF -> {
                startOver()
                _state.update { it.copy(end = LiveEnd.OFF) }
            }
            LiveRequestEnd.FOREIGN -> leaveToOther()
            LiveRequestEnd.DONE, LiveRequestEnd.FAILED -> Unit
        }
    }

    private fun refreshOf(name: String): Int? =
        calls[name]?.refresh?.takeIf { it > 0 }?.let { maxOf(it, settings?.minRefreshSeconds ?: 0) }

    private fun maxAgeOf(name: String): Long =
        MILLIS * minOf(settings?.cacheSeconds ?: 0, refreshOf(name) ?: Int.MAX_VALUE)

    /**
     * The user has decided something, or it is not known whether that has arrived. What was read
     * before is not used again, and calls on their way are made anew, so that the server decides.
     */
    private fun startOver() {
        era.begin()
        memory.forget(ref.artifactId)
    }

    private fun leaveToOther() {
        era.begin()
        memory.clear()
        _state.update { it.copy(end = LiveEnd.FOREIGN) }
        close()
    }

    private fun note(name: String, code: String?, at: Long? = null) = _state.update { state ->
        state.copy(
            problems = if (code != null) state.problems + (name to code) else state.problems - name,
            readAt = listOfNotNull(at, state.readAt).maxOrNull(),
        )
    }

    private suspend fun inquire(): Result<LiveQuestion> {
        val result = repository.question(ref)
        if (result is Result.Success && result.data.user != userId) {
            leaveToOther()
            return Result.Error(message = "Another account is signed in")
        }
        return result
    }

    private suspend fun load(): Result<LiveQuestion> {
        while (true) {
            val before = era.current
            val result = inquire()
            // Else the user has decided meanwhile, and it may be from before that.
            if (result is Result.Success && era.current != before) continue
            if (result is Result.Success) _state.update { it.copy(question = result.data) }
            return result
        }
    }

    private fun refuseAll() {
        unknown.clear()
        refused += calls.keys
    }

    /** What was not allowed, or could not be, is not asked for again. */
    private fun learn(question: LiveQuestion) {
        refused.clear()
        unknown.clear()
        question.offers.filterNot { it.isAllowed }.forEach { refused += it.name }
        question.missing.forEach {
            refused += it.name
            if (it.code !in LiveCode.FINAL) unknown[it.name] = it.code
        }
    }

    /** Asks the user once, and ends when they have answered or there is nothing to ask; false when that failed. */
    private suspend fun askOnce(): Boolean {
        val question = (load() as? Result.Success)?.data ?: return false
        // They have answered in the other sheet while this was read.
        if (hasAsked) return true
        hasAsked = true
        if (question.isAnswered || !mayAsk()) {
            learn(question)
            // So that a page can't tell quickly that the user has none of the servers.
            if (question.offers.isEmpty()) delay(NOTHING_TO_ASK_MS)
            return true
        }
        val answered = CompletableDeferred<Unit>()
        closed = answered
        _state.update { it.copy(dialog = LiveDialog.PAGE) }
        answered.await()
        return true
    }

    private fun ask(): Deferred<Boolean> = asking ?: scope.async(start = CoroutineStart.LAZY) {
        try {
            askOnce()
        } finally {
            asking = null
        }
    }.also {
        asking = it
        it.start()
    }

    private fun close() {
        _state.update { it.copy(dialog = null) }
        closed?.complete(Unit)
        closed = null
    }

    /** What the page gets for [call]. Only for a page whose web view has passed the check. */
    suspend fun answer(call: LivePageCall): LiveReply {
        val name = call.name
        if (name !in calls) return refuse(LiveCode.NOT_ALLOWED)
        while (true) {
            asking?.await()
            if (_state.value.end != null) return refuse(LiveCode.OFF)
            if (name in refused) {
                // Only the user learns more: the page must not know which servers they have.
                note(name, unknown[name] ?: LiveCode.DECLINED)
                return refuse(LiveCode.DECLINED)
            }
            val before = era.current
            val read = caller.call(call)
            if (_state.value.end != null) return refuse(LiveCode.OFF)
            // Decided by an older consent. The newest one counts, also for a result that is here.
            if (era.current != before) continue
            val code = (read.answer as? LiveAnswer.Refused)?.code
            if (code == LiveCode.DECLINED && (!hasAsked || asking != null)) {
                if (ask().await()) continue
                note(name, LiveCode.FAILED)
                return refuse(LiveCode.FAILED)
            }
            if (code == LiveCode.DECLINED) refused += name
            note(name, code, read.at)
            return LiveReply(forPage(read.answer), refreshOf(name).takeUnless { isLast(read.answer) })
        }
    }

    /** Loads the page with new data. False: everything on it was read a moment ago. */
    fun refresh(): Boolean {
        val (end, problems, readAt) = _state.value
        val gone = memory.forget(ref.artifactId, LiveCaller.FRESH_MS)
        val isRecent = readAt != null && now() - readAt < LiveCaller.FRESH_MS
        if (gone == 0 && isRecent && problems.isEmpty()) return false
        if (unknown.isNotEmpty()) {
            refused -= unknown.keys
            unknown.clear()
            // There may be more to allow than the last time.
            hasAsked = false
        }
        _state.update { it.copy(problems = emptyMap(), end = if (end == LiveEnd.OFF) initialEnd else end) }
        reload()
        return true
    }

    /** After something has changed outside, such as a new connection: begins from the start. */
    fun restart() {
        hasAsked = false
        refused.clear()
        unknown.clear()
        _state.update { it.copy(problems = emptyMap(), question = null, end = initialEnd) }
        reload()
    }

    /** Opens the sheet for the user, whatever the page does; [inquireForReview] fills it. */
    fun review() {
        if (_state.value.dialog == null) _state.update { it.copy(dialog = LiveDialog.PERSON, question = null) }
    }

    suspend fun inquireForReview(): LiveAsked = when (val result = load()) {
        is Result.Success -> LiveAsked.ASKED
        is Result.Error -> if (result.artifactErrorCode() == LIVE_DISABLED) LiveAsked.OFF else LiveAsked.FAILED
        Result.Loading -> LiveAsked.FAILED
    }

    /** Allows exactly [names]. `CHANGED`: there is a new question, which has to be looked at first. */
    suspend fun allow(names: List<String>): LiveSaved {
        val dialog = _state.value.dialog
        val question = _state.value.question ?: return LiveSaved.FAILED
        val result = repository.answer(ref, question.stamp, names)
        startOver()
        val saved = when (result) {
            is Result.Success -> result.data
            is Result.Error -> {
                val next = result.changedLiveQuestion()
                if (next != null && next.user == userId) {
                    _state.update { it.copy(question = next) }
                    return LiveSaved.CHANGED
                }
                // It may have been saved all the same, and the user must not be told otherwise.
                (inquire() as? Result.Success)?.data?.takeIf { it.isKept(names) } ?: return LiveSaved.FAILED
            }
            Result.Loading -> return LiveSaved.FAILED
        }
        hasAsked = true
        learn(saved)
        _state.update { it.copy(question = saved) }
        close()
        if (dialog == LiveDialog.PERSON || question.offers.any { it.isAllowed && it.name !in names }) {
            // What was allowed before may be shown on the page.
            _state.update { it.copy(problems = emptyMap()) }
            reload()
        }
        return LiveSaved.SAVED
    }

    /** Closes the sheet, if there is one. Calls that waited for it are refused. */
    fun dismiss() {
        if (_state.value.dialog == LiveDialog.PAGE) refuseAll()
        close()
    }

    suspend fun withdraw(): Boolean {
        val result = repository.withdraw(ref.artifactId, userId)
        startOver()
        val withdrawal = (result as? Result.Success)?.data ?: return false
        if (withdrawal.isForeign) {
            leaveToOther()
            return false
        }
        // They have just said no, so the page that loads again must not ask at once.
        hasAsked = true
        refuseAll()
        close()
        _state.update { it.copy(problems = emptyMap(), question = null) }
        reload()
        return true
    }

    private companion object {
        const val MILLIS = 1_000L
        const val NOTHING_TO_ASK_MS = 1_000L
        const val LIVE_DISABLED = "live_disabled"
    }
}

private fun refuse(code: String) = LiveReply(LiveAnswer.Refused(code))

/** A page learns that something is needed first, and not what kind of sign-in the server has. */
private fun forPage(answer: LiveAnswer): LiveAnswer = when (answer) {
    is LiveAnswer.Result -> answer
    is LiveAnswer.Refused -> LiveAnswer.Refused(if (answer.code == LiveCode.SIGN_IN) LiveCode.NEEDS_CONNECTION else answer.code)
}

/** Whether asking again by itself is of no use. */
private fun isLast(answer: LiveAnswer): Boolean =
    answer is LiveAnswer.Refused && (answer.isFinal || answer.code in LiveCode.FINAL)

/**
 * Whether exactly these calls are allowed, as far as the page's calls go. Nothing is known about a
 * missing one: what the user allowed for it earlier may still hold.
 */
private fun LiveQuestion.isKept(names: List<String>): Boolean =
    isAnswered && missing.isEmpty() && offers.all { it.isAllowed == (it.name in names) }
