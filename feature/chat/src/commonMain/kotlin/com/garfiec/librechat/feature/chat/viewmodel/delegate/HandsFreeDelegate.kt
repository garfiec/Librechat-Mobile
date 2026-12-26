package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.HandsFreeHandle
import com.garfiec.librechat.feature.chat.viewmodel.isInsertingInHistory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hands-free conversation (web's `useHandsFree`): once the reply to a spoken message has been read
 * aloud to its end, the microphone opens for the next one. Anything else the user does, a tap on the
 * mic or Stop, another turn, a read of their own, ends the conversation until they speak again.
 *
 * While the mode is on, every take also ends when the chat is left, the app goes to the background
 * or the device's audio goes elsewhere, and its words stay in the composer unsent. A take opened here
 * is *unattended*: it also ends under a sheet or dialog, and when nothing is said.
 */
class HandsFreeDelegate(
    private val handle: HandsFreeHandle,
    private val voice: PlatformVoiceInput,
    private val audio: PlatformAudioGuard,
    /** The mode is on and everything it needs is on too. */
    private val enabled: StateFlow<Boolean>,
) {
    /** What a completed take is about to send; the turn that sends exactly this was spoken. */
    private var spokenText: String? = null

    /** The reply being written answers a spoken message. Handed to the chat a new chat opens. */
    var awaitsReply = false
        private set

    /** The read whose end opens the microphone. */
    private var awaitedReading: String? = null
    private var listenJob: Job? = null

    private var unattended = false

    /** The running take was ended by [halt]: its words stay in the composer. */
    private var held = false
    private var stoppedByHand = false

    private var visible = false
    private var covered = false

    init {
        handle.scope.launch {
            handle.stateFlow.map { Mic(it.isRecording, it.isTranscribing, it.isRunning, it.pendingAction?.isAskUserQuestion == true) }
                .distinctUntilChanged()
                .collect(::onMicChanged)
        }
        handle.scope.launch {
            var wasEnabled = false
            enabled.collect { on ->
                if (wasEnabled && !on) {
                    halt()
                    end()
                }
                wasEnabled = on
            }
        }
    }

    /** A dictation ended with words auto-send may send; false leaves them in the composer. */
    fun onTakeCompleted(): Boolean {
        if (held) {
            held = false
            return false
        }
        spokenText = handle.state.composer.messageText.takeIf { enabled.value && !stoppedByHand }
        return true
    }

    /** A message was sent; [text] is all it says. */
    fun onTurnStarted(text: String) {
        val spoken = spokenText == text
        end()
        awaitsReply = spoken
    }

    /** The first turn of the new chat this one opened from was spoken. */
    fun resumeAwaiting() {
        awaitsReply = true
    }

    fun onReplyEnd(readingId: String?) {
        awaitedReading = readingId.takeIf { awaitsReply }
        awaitsReply = false
    }

    fun onReadToEnd(readingId: String) {
        if (readingId != awaitedReading) return
        awaitedReading = null
        listenJob = handle.scope.launch {
            // The room still carries the last word when the read ends.
            delay(RESUME_DELAY_MS)
            if (mayListen()) listen()
        }
    }

    /** The user opened the microphone. */
    fun onManualTake() {
        end()
        startTake(unattended = false)
    }

    /** The user pressed Stop on a take. Auto-send still sends it, but the conversation ends there. */
    fun onStoppedByHand() {
        stoppedByHand = true
        unattended = false
        end()
    }

    /** The user started or stopped a read, so the microphone stays shut, and closes if it was open. */
    fun onManualRead() {
        if (enabled.value) halt()
        end()
    }

    fun onVisibilityChanged(visible: Boolean) {
        this.visible = visible
        if (!visible && enabled.value) halt()
    }

    fun onCoveredChanged(covered: Boolean) {
        this.covered = covered
        if (covered && unattended) halt()
    }

    /** Forgets the conversation, so nothing opens the microphone until the user speaks again. */
    fun end() {
        spokenText = null
        awaitsReply = false
        awaitedReading = null
        listenJob?.cancel()
        listenJob = null
    }

    fun release() = audio.release()

    /** Closes the microphone, leaving what was heard in the composer. */
    private fun halt() {
        if (!unattended && !handle.state.isRecording) return
        end()
        unattended = false
        held = true
        voice.stopRecording()
    }

    private fun startTake(unattended: Boolean) {
        this.unattended = unattended
        held = false
        stoppedByHand = false
    }

    private fun listen() {
        // Before the microphone, so a call or an alarm already sounding keeps it shut.
        if (!audio.acquire(::halt)) return
        startTake(unattended = true)
        voice.startRecording()
        if (!handle.state.isRecording) audio.release()
        listenJob = handle.scope.launch {
            delay(START_SILENCE_MS)
            if (unattended && !voice.heardSpeech) dropUnattended()
        }
    }

    private fun dropUnattended() {
        val listening = handle.state.isRecording
        unattended = false
        voice.cancelRecording()
        if (listening) sayNothingHeard()
    }

    private fun onMicChanged(mic: Mic) {
        // The answer is a turn of its own, and not a spoken one.
        if (mic.answering) end()
        if (mic.recording) {
            if (enabled.value && !audio.acquire(::halt) && unattended) halt()
        } else {
            audio.release()
        }
        if (!unattended) return
        if (mic.running) {
            // Another turn took the chat: what this take hears would answer the wrong reply.
            unattended = false
            voice.cancelRecording()
        } else if (!mic.recording && !mic.transcribing) {
            unattended = false
            if (!voice.heardSpeech && handle.state.error == null) sayNothingHeard()
        }
    }

    private fun sayNothingHeard() = handle.setError(ChatNotice.HANDS_FREE_HEARD_NOTHING.marker())

    private fun mayListen(): Boolean = enabled.value && visible && !covered && handle.state.awaitsNextMessage()

    private fun ChatUiState.awaitsNextMessage(): Boolean {
        val busy = isRunning || isRecording || isTranscribing || currentlyReadingMessageId != null
        val composing = composer.isBeingWritten || composer.pendingReplies.isNotEmpty() || composer.pendingQuotes.isNotEmpty()
        return !busy && !composing && !isEditingQueued && !isInsertingInHistory
    }

    private val ChatUiState.isRunning: Boolean get() = isStreaming || pendingAction != null

    private data class Mic(val recording: Boolean, val transcribing: Boolean, val running: Boolean, val answering: Boolean)

    internal companion object {
        /** Web's `RESUME_DELAY_MS` (`useHandsFree.ts`). */
        const val RESUME_DELAY_MS = 500L

        /** Web's `START_SILENCE_MS` (`silence.ts`). */
        const val START_SILENCE_MS = 15_000L
    }
}
