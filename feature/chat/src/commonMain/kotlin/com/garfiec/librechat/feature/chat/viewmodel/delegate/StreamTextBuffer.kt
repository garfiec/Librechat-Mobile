package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.feature.chat.util.steerText
import com.garfiec.librechat.feature.chat.viewmodel.LiveReplySegment
import com.garfiec.librechat.feature.chat.viewmodel.StreamingHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The live reply's text, reasoning, and ordered segments so far, and their throttled flush to UI
 * state.
 *
 * Reasoning is kept apart from the text so the live bubble can show it in a collapsed Thinking
 * block — the same place the persisted message renders its THINK parts — instead of as body text.
 * Ordered [segments] preserve the relative order of streamed text, tool calls, and applied steers
 * so an answer never floats above earlier tool calls and injected steers stay visible until Final.
 */
internal class StreamTextBuffer(
    private val handle: StreamingHandle,
    /** Flushed on the same beat: a comparison's lane text ([ComparisonModeDelegate.flushText]). */
    private val flushAlso: () -> Unit = {},
) {
    private val text = StringBuilder()
    private val thinking = StringBuilder()
    private val segments = mutableListOf<LiveReplySegment>()
    private var nextTextSegment = 0
    private var dirty = false
    private var updateJob: Job? = null

    val currentText: String get() = text.toString()
    val currentThinking: String get() = thinking.toString()

    fun appendText(chunk: String) {
        if (chunk.isEmpty()) return
        text.append(chunk)
        val last = segments.lastOrNull()
        if (last is LiveReplySegment.Text) {
            segments[segments.lastIndex] = last.copy(text = last.text + chunk)
        } else {
            segments.add(LiveReplySegment.Text(key = "stream_text_${nextTextSegment++}", text = chunk))
        }
        dirty = true
    }

    fun appendThinking(chunk: String) {
        thinking.append(chunk)
        dirty = true
    }

    fun appendToolCall(toolCallId: String) {
        if (toolCallId.isBlank()) return
        if (segments.any { it is LiveReplySegment.ToolCall && it.toolCallId == toolCallId }) return
        segments.add(LiveReplySegment.ToolCall(key = "tool_call_$toolCallId", toolCallId = toolCallId))
        dirty = true
    }

    fun appendSteer(steerId: String, steerText: String) {
        if (steerId.isBlank() || steerText.isBlank()) return
        val key = "stream_steer_$steerId"
        if (segments.any { it is LiveReplySegment.Steer && it.key == key }) return
        segments.add(LiveReplySegment.Steer(key = key, text = steerText))
        dirty = true
    }

    /**
     * Replaces buffers and ordered segments from a resume snapshot, which is the authoritative
     * state of the reply so far. Reasoning lives in THINK parts' `think` field, not `text`, and
     * injected steers live in STEER parts' `steer` field.
     */
    fun replaceFrom(aggregatedContent: List<MessageContentPart>) {
        text.clear()
        thinking.clear()
        segments.clear()
        nextTextSegment = 0
        var steerIndex = 0
        aggregatedContent.forEach { part ->
            when (part.type) {
                ContentType.THINK -> part.think?.let(thinking::append) ?: part.text?.let(thinking::append)
                ContentType.TEXT, ContentType.TEXT_DELTA -> part.text?.let { chunk ->
                    if (chunk.isNotEmpty()) {
                        text.append(chunk)
                        val last = segments.lastOrNull()
                        if (last is LiveReplySegment.Text) {
                            segments[segments.lastIndex] = last.copy(text = last.text + chunk)
                        } else {
                            segments.add(LiveReplySegment.Text(key = "stream_text_${nextTextSegment++}", text = chunk))
                        }
                    }
                }
                ContentType.TOOL_CALL -> part.toolCall?.id?.takeIf { it.isNotBlank() }?.let { id ->
                    if (segments.none { it is LiveReplySegment.ToolCall && it.toolCallId == id }) {
                        segments.add(LiveReplySegment.ToolCall(key = "tool_call_$id", toolCallId = id))
                    }
                }
                ContentType.STEER -> part.steerText()?.let { steer ->
                    segments.add(LiveReplySegment.Steer(key = "stream_steer_sync_${steerIndex++}", text = steer))
                }
                else -> Unit
            }
        }
        dirty = true
    }

    fun clear() {
        text.clear()
        thinking.clear()
        segments.clear()
        nextTextSegment = 0
        dirty = false
    }

    /**
     * Launches a periodic coroutine that flushes to UI state at most every
     * [STREAMING_UI_UPDATE_INTERVAL_MS] ms. This avoids recomposition spam from high-frequency SSE
     * chunks (each chunk would otherwise trigger a full state copy).
     */
    fun startUpdater() {
        updateJob?.cancel()
        updateJob = handle.scope.launch {
            while (isActive) {
                delay(STREAMING_UI_UPDATE_INTERVAL_MS)
                flush()
            }
        }
    }

    /** Stops the periodic updater and performs a final flush so the last chunk is never lost. */
    fun stopUpdater() {
        updateJob?.cancel()
        updateJob = null
        flush()
    }

    fun flush() {
        flushAlso()
        if (!dirty) return
        dirty = false
        val snapshotSegments = segments.toList()
        handle.update {
            content = content.copy(
                streamingContent = text.toString(),
                streamingThinking = thinking.toString(),
                streamingSegments = snapshotSegments,
            )
        }
    }

    private companion object {
        /** Minimum interval between streaming UI state updates to avoid recomposition spam. */
        const val STREAMING_UI_UPDATE_INTERVAL_MS = 50L
    }
}
