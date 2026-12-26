package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingActionPayload
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.HandsFreeHandle
import com.garfiec.librechat.feature.chat.viewmodel.hasNotice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class HandsFreeDelegateTest {

    private val state = MutableStateFlow(ChatUiState())
    private val enabled = MutableStateFlow(true)
    private val voice = FakeVoice()
    private val audio = FakeAudio()

    private fun TestScope.start(): HandsFreeDelegate = HandsFreeDelegate(
        HandsFreeHandle(ChatStateHandle(state, backgroundScope)),
        voice,
        audio,
        enabled,
    ).also {
        it.onVisibilityChanged(true)
        runCurrent()
    }

    private fun setText(text: String) = state.update { it.copy(composer = it.composer.copy(inputText = text)) }

    /** The user dictates [text] and it is sent; its reply is complete and about to be read aloud. */
    private fun TestScope.speak(delegate: HandsFreeDelegate, text: String = "Hello", stopByHand: Boolean = false) {
        delegate.onManualTake()
        voice.startRecording()
        runCurrent()
        voice.hear(text)
        if (stopByHand) delegate.onStoppedByHand()
        voice.finish()
        assertThat(delegate.onTakeCompleted()).isTrue()
        setText("")
        delegate.onTurnStarted(text)
        runCurrent()
        delegate.onReplyEnd("reply")
    }

    private fun TestScope.readReply(delegate: HandsFreeDelegate) {
        delegate.onReadToEnd("reply")
        advanceTimeBy(HandsFreeDelegate.RESUME_DELAY_MS + 1)
        runCurrent()
    }

    private val listening get() = state.value.voice.isRecording

    @Test
    fun `the microphone opens again once the reply to a spoken message has been read`() = runTest {
        val delegate = start()
        speak(delegate)
        assertThat(listening).isFalse()

        readReply(delegate)

        assertThat(listening).isTrue()
        assertThat(audio.held).isTrue()
    }

    @Test
    fun `a typed message, a take stopped by hand or another reading opens nothing`() = runTest {
        val delegate = start()
        delegate.onTurnStarted("Typed")
        delegate.onReplyEnd("reply")
        readReply(delegate)
        assertThat(listening).isFalse()

        speak(delegate, stopByHand = true)
        readReply(delegate)
        assertThat(listening).isFalse()

        speak(delegate)
        delegate.onReadToEnd("another message")
        advanceTimeBy(1_000)
        assertThat(listening).isFalse()
    }

    @Test
    fun `answering a question the run asked ends the conversation`() = runTest {
        val delegate = start()
        speak(delegate)
        delegate.resumeAwaiting()
        val question = PendingAction(payload = PendingActionPayload(type = PendingActionTypes.ASK_USER_QUESTION))
        state.update { it.copy(content = it.content.copy(pendingAction = question)) }
        runCurrent()
        state.update { it.copy(content = it.content.copy(pendingAction = null)) }
        runCurrent()

        delegate.onReplyEnd("reply")
        readReply(delegate)

        assertThat(listening).isFalse()
    }

    @Test
    fun `it stays shut while the chat can't take a message`() = runTest {
        val blockers = listOf<Pair<(HandsFreeDelegate) -> Unit, (HandsFreeDelegate) -> Unit>>(
            { chat: HandsFreeDelegate -> chat.onVisibilityChanged(false) } to { it.onVisibilityChanged(true) },
            { chat: HandsFreeDelegate -> chat.onCoveredChanged(true) } to { it.onCoveredChanged(false) },
            { _: HandsFreeDelegate -> setText("A draft") } to { setText("") },
            { _: HandsFreeDelegate -> audio.inCall = true } to { audio.inCall = false },
            { _: HandsFreeDelegate -> state.update { it.copy(voice = it.voice.copy(currentlyReadingMessageId = "x")) } } to
                { state.update { it.copy(voice = it.voice.copy(currentlyReadingMessageId = null)) } },
        )
        val delegate = start()
        blockers.forEachIndexed { index, (block, unblock) ->
            speak(delegate)
            block(delegate)
            readReply(delegate)
            assertThat(listening).isFalse()
            assertThat(audio.held).isFalse()
            unblock(delegate)
            runCurrent()
            assertThat(index to listening).isEqualTo(index to false)
        }
    }

    @Test
    fun `leaving the chat, losing the audio or switching the mode off stops a take and keeps its words`() = runTest {
        val endings = listOf<(HandsFreeDelegate) -> Unit>(
            { it.onVisibilityChanged(false) },
            { audio.lose() },
            { enabled.value = false },
        )
        val delegate = start()
        for (ending in endings) {
            enabled.value = true
            delegate.onVisibilityChanged(true)
            runCurrent()
            delegate.onManualTake()
            voice.startRecording()
            runCurrent()
            voice.hear("Half a sentence")

            ending(delegate)
            runCurrent()

            assertThat(listening).isFalse()
            assertThat(audio.held).isFalse()
            voice.finish()
            assertThat(delegate.onTakeCompleted()).isFalse()
            assertThat(state.value.inputText).isEqualTo("Half a sentence")
            setText("")
        }
    }

    @Test
    fun `a sheet over the chat stops only a take the app opened itself`() = runTest {
        val delegate = start()
        delegate.onManualTake()
        voice.startRecording()
        runCurrent()
        delegate.onCoveredChanged(true)
        assertThat(listening).isTrue()
        voice.stopRecording()
        voice.finish()
        delegate.onCoveredChanged(false)

        speak(delegate)
        readReply(delegate)
        assertThat(listening).isTrue()
        delegate.onCoveredChanged(true)
        assertThat(listening).isFalse()
    }

    @Test
    fun `it stops listening after fifteen seconds of silence and says so`() = runTest {
        val delegate = start()
        speak(delegate)
        readReply(delegate)

        advanceTimeBy(HandsFreeDelegate.START_SILENCE_MS - 100)
        assertThat(listening).isTrue()
        advanceTimeBy(200)

        assertThat(listening).isFalse()
        assertThat(audio.held).isFalse()
        assertThat(state.value.hasNotice(ChatNotice.HANDS_FREE_HEARD_NOTHING.marker())).isTrue()
    }

    @Test
    fun `a take that heard speech is not cut off`() = runTest {
        val delegate = start()
        speak(delegate)
        readReply(delegate)
        voice.hear("A long thought")

        advanceTimeBy(HandsFreeDelegate.START_SILENCE_MS * 2)

        assertThat(listening).isTrue()
    }

    @Test
    fun `another turn takes the microphone away`() = runTest {
        val delegate = start()
        speak(delegate)
        readReply(delegate)

        state.update { it.copy(content = it.content.copy(isStreaming = true)) }
        runCurrent()

        assertThat(listening).isFalse()
        assertThat(state.value.error).isNull()
    }

    @Test
    fun `reading a message by hand closes the microphone first`() = runTest {
        val delegate = start()
        speak(delegate)
        readReply(delegate)

        delegate.onManualRead()

        assertThat(listening).isFalse()
    }

    @Test
    fun `with the mode off, a dictation is sent and nothing listens`() = runTest {
        enabled.value = false
        val delegate = start()
        speak(delegate)
        readReply(delegate)

        assertThat(listening).isFalse()
        assertThat(audio.acquired).isEqualTo(0)
    }

    private inner class FakeVoice : PlatformVoiceInput {
        override var heardSpeech = false
        override fun startRecording() {
            heardSpeech = false
            state.update { it.copy(voice = it.voice.copy(isRecording = true), error = null) }
        }
        fun hear(text: String) {
            heardSpeech = true
            setText(text)
        }
        override fun stopRecording() =
            state.update { it.copy(voice = it.voice.copy(isRecording = false, isTranscribing = true)) }
        fun finish() = state.update { it.copy(voice = it.voice.copy(isRecording = false, isTranscribing = false)) }
        override fun cancelRecording() = finish()
        override fun onDeviceSpeechResult(transcribedText: String) = Unit
        override fun loadSpeechConfig() = Unit
        override fun release() = Unit
    }

    private class FakeAudio : PlatformAudioGuard {
        var inCall = false
        var acquired = 0
        private var onLost: (() -> Unit)? = null
        val held get() = onLost != null
        override fun acquire(onLost: () -> Unit): Boolean {
            if (inCall) return false
            acquired++
            this.onLost = onLost
            return true
        }
        override fun release() {
            onLost = null
        }
        fun lose() {
            val callback = onLost
            onLost = null
            callback?.invoke()
        }
    }
}
