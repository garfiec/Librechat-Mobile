package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveCallEvent
import com.garfiec.librechat.core.model.exhibits.LiveCallRequest
import com.garfiec.librechat.core.model.exhibits.LiveCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** One call, as the page around an artifact passes it on. */
internal data class LivePageCall(
    val name: String,
    val params: Map<String, JsonPrimitive>,
    /** The page asks for a result that is not from memory. */
    val isFresh: Boolean = false,
)

internal sealed interface LiveAnswer {
    data class Result(val result: JsonElement) : LiveAnswer
    data class Refused(val code: String, val isFinal: Boolean = false) : LiveAnswer
}

/**
 * Counts what the user has decided in any viewer that is open (a Koin single). Whatever was read,
 * or began to be, before a decision is not used after it. Main thread only, like everything here.
 */
internal class LiveEra {
    var current = 0
        private set

    fun begin() {
        current++
    }
}

private data class ResultKey(val ref: ArtifactVersionRef, val name: String, val params: Map<String, JsonPrimitive>)

/** Results a page has read, by its calls. Never written to disk, and gone with the viewer. */
internal class LiveMemory(private val era: LiveEra, private val now: () -> Long) {
    class Kept(val result: JsonElement, val size: Int, val at: Long, val era: Int)

    /** The one that was not used for longest comes first. */
    private val results = LinkedHashMap<Any, Kept>()

    /** The result, if it was read less than [maxAge] milliseconds ago, in this era. */
    fun read(key: Any, maxAge: Long): Kept? {
        val kept = results[key]?.takeIf { it.era == era.current && now() - it.at < maxAge } ?: return null
        results.remove(key)
        results[key] = kept
        return kept
    }

    fun keep(key: Any, result: JsonElement, size: Int) {
        results.remove(key)
        results[key] = Kept(result, size, now(), era.current)
        var total = results.values.sumOf { it.size.toLong() }
        while (total > MAX_TOTAL) {
            val oldest = results.keys.first()
            total -= results.remove(oldest)?.size ?: 0
        }
    }

    /** Leaves those of [artifactId] read less than [spare] milliseconds ago; answers how many went. */
    fun forget(artifactId: String, spare: Long = 0): Int {
        val old = results.filter { (key, kept) ->
            (key as? ResultKey)?.ref?.artifactId == artifactId &&
                (spare == 0L || kept.era != era.current || now() - kept.at >= spare)
        }.keys.toList()
        old.forEach(results::remove)
        return old.size
    }

    fun clear() = results.clear()

    private companion object {
        /** Characters of all results together. */
        const val MAX_TOTAL = 8L * 1024 * 1024
    }
}

/** A call's answer, and when its result was read from the server. */
internal class LiveRead(val answer: LiveAnswer, val at: Long? = null)

/** Why a request for calls has ended. */
internal enum class LiveRequestEnd { DONE, OFF, FOREIGN, FAILED }

/**
 * Makes the calls of one page: from memory, together with an equal one, or with others at once.
 * Port of upstream `client/src/components/Exhibit/live/caller.ts` and `request.ts`; an abort signal
 * there is the caller's own cancellation here.
 */
internal class LiveCaller(
    private val ref: ArtifactVersionRef,
    private val userId: String,
    private val repository: LiveArtifactsRepository,
    private val memory: LiveMemory,
    private val era: LiveEra,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    /** Milliseconds for which a result of this call can be used again. */
    private val maxAgeOf: (name: String) -> Long,
    private val onEnd: (LiveRequestEnd) -> Unit,
) {
    private class Running(val call: LivePageCall, val key: ResultKey) {
        val answer = CompletableDeferred<LiveAnswer>()
        var waiting = 0

        /** The last one who waited is gone. */
        var leave: () -> Unit = {}
    }

    private val running = HashMap<Pair<Int, ResultKey>, Running>()
    private val collected = ArrayList<Running>()
    private var flushing: Job? = null

    suspend fun call(call: LivePageCall): LiveRead {
        val key = ResultKey(ref, call.name, call.params)
        val maxAge = maxAgeOf(call.name)
        memory.read(key, if (call.isFresh) minOf(FRESH_MS, maxAge) else maxAge)?.let {
            return LiveRead(LiveAnswer.Result(it.result), it.at)
        }
        val id = era.current to key
        val entry = running[id] ?: begin(call, key, id)
        entry.waiting++
        try {
            val answer = entry.answer.await()
            return LiveRead(answer, now().takeIf { answer is LiveAnswer.Result })
        } finally {
            entry.waiting--
            if (entry.waiting == 0 && !entry.answer.isCompleted) {
                if (running[id] === entry) running.remove(id)
                entry.leave()
            }
        }
    }

    private fun begin(call: LivePageCall, key: ResultKey, id: Pair<Int, ResultKey>): Running {
        val entry = Running(call, key)
        entry.leave = { collected.remove(entry) }
        entry.answer.invokeOnCompletion { if (running[id] === entry) running.remove(id) }
        running[id] = entry
        collected += entry
        if (flushing?.isActive != true) {
            flushing = scope.launch {
                delay(COLLECT_MS)
                flushing = null
                val entries = collected.toList()
                collected.clear()
                entries.chunked(MAX_CALLS).forEach(::send)
            }
        }
        return entry
    }

    private fun send(entries: List<Running>) {
        val open = entries.toMutableSet()
        val request = scope.launch {
            val end = read(entries, open)
            onEnd(end.first)
            open.toList().forEach { it.answer.complete(LiveAnswer.Refused(end.second)) }
        }
        entries.forEach { entry ->
            entry.leave = {
                open -= entry
                if (open.isEmpty()) request.cancel()
            }
        }
    }

    /** Settles the entries whose answers come; the second value is the code for those left [open]. */
    private suspend fun read(entries: List<Running>, open: MutableSet<Running>): Pair<LiveRequestEnd, String> {
        val started = era.current
        var user: String? = null
        var end = LiveRequestEnd.DONE to LiveCode.FAILED
        repository.calls(ref, entries.map { LiveCallRequest(it.call.name, it.call.params) }).takeWhile { event ->
            when (event) {
                is LiveCallEvent.Failed -> end = endOf(event.status)
                is LiveCallEvent.Line -> {
                    user = event.line.user ?: user
                    // Nothing of an answer for another account reaches the page.
                    if (user != null && user != userId) end = LiveRequestEnd.FOREIGN to LiveCode.OFF
                }
            }
            end.first == LiveRequestEnd.DONE
        }.collect { event ->
            val line = (event as LiveCallEvent.Line).line
            val entry = line.index?.let(entries::getOrNull)?.takeIf { user != null && it in open } ?: return@collect
            val result = line.result.takeIf { line.ok }
            if (result != null && era.current == started && maxAgeOf(entry.call.name) > 0) {
                memory.keep(entry.key, result, event.size)
            }
            open -= entry
            entry.answer.complete(result?.let(LiveAnswer::Result) ?: LiveAnswer.Refused(line.code, line.isFinal))
        }
        return end
    }

    private fun endOf(status: Int?): Pair<LiveRequestEnd, String> = when (status) {
        HTTP_FORBIDDEN, HTTP_NOT_FOUND -> LiveRequestEnd.OFF to LiveCode.OFF
        HTTP_TOO_MANY -> LiveRequestEnd.FAILED to LiveCode.BUSY
        else -> LiveRequestEnd.FAILED to LiveCode.FAILED
    }

    internal companion object {
        /** Whoever asks for a new result gets the last one if it is not older than this. */
        const val FRESH_MS = 10_000L

        /** Calls that a page makes in one moment go out together. */
        private const val COLLECT_MS = 10L

        /** As many as the server takes in one request. */
        private const val MAX_CALLS = 10
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY = 429
    }
}
