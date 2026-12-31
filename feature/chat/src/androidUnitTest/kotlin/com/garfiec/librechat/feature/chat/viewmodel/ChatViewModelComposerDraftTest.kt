package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.model.Prompt
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformVoiceInput
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ShareData
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Text the app puts in the composer for the user is saved as the chat's draft just as typed text
 * is, so leaving the chat and coming back shows what was on screen, not the keystroke before it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelComposerDraftTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val fixture = ChatViewModelTestFixture()
    private val voice = mockk<PlatformVoiceInput>(relaxed = true)
    private val voiceHandle = slot<VoiceHandle>()
    private val onDictated = slot<() -> Unit>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fixture.stubDefaults()
        // A relaxed role's `hasAccess` is false, which would gate the prompt load off.
        coEvery { fixture.permissionGate.awaitRole() } returns UserRolePermissions(name = "USER")
        coEvery { fixture.promptRepository.getAllGroups() } returns
            Result.Success(listOf(group(PIRATE_ID, PIRATE), group(GREETING_ID, GREETING_TEMPLATE)))
        every { fixture.platformDelegateFactory.createVoiceInput(capture(voiceHandle), capture(onDictated)) } returns
            voice
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a prompt picked from the slash picker is saved as the draft`() = draftTest { vm ->
        vm.onInputChanged("/")
        vm.handleSlashCommand(vm.uiState.value.availablePrompts.first { it.id == PIRATE_ID })

        assertEquals(PIRATE, vm.uiState.value.inputText)
        coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, PIRATE) }
    }

    @Test
    fun `a filled-in variable prompt is saved as the draft`() = draftTest { vm ->
        vm.onInputChanged("/")
        vm.handleSlashCommand(vm.uiState.value.availablePrompts.first { it.id == GREETING_ID })
        vm.confirmVariablePrompt("Hello Ada")

        coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, "Hello Ada") }
    }

    @Test
    fun `a prompt handed over from the library is saved as the draft`() = draftTest { vm ->
        fixture.promptInsertionHandoff.put(PIRATE)
        vm.consumePendingPromptInsertion()

        coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, PIRATE) }
    }

    @Test
    fun `a request about an artifact goes below what is typed, unsent, and is saved with it`() = draftTest { vm ->
        vm.onInputChanged("half-typed")

        fixture.promptInsertionHandoff.put("Fix it", append = true)
        vm.consumePendingPromptInsertion()
        advanceUntilIdle()

        assertEquals("half-typed\nFix it", vm.uiState.value.inputText)
        coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, "half-typed\nFix it") }
    }

    @Test
    fun `a request about an artifact waits for the draft of a chat that is opened again`() {
        val draft = CompletableDeferred<String?>()
        coEvery { fixture.draftRepository.awaitDraft(CONVERSATION) } coAnswers { draft.await() }
        draftTest(initialConversationId = CONVERSATION) { vm ->
            fixture.promptInsertionHandoff.put("Fix it", append = true)
            vm.consumePendingPromptInsertion()
            advanceUntilIdle()
            draft.complete(DRAFT)
            advanceUntilIdle()

            assertEquals("$DRAFT\nFix it", vm.uiState.value.inputText)
        }
    }

    @Test
    fun `dictated text is saved as the draft`() = draftTest {
        voiceHandle.captured.update { composer = composer.copy(inputText = "dictated words") }

        coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, "dictated words") }
    }

    @Test
    fun `a voice state change that leaves the text alone saves nothing`() = draftTest {
        voiceHandle.captured.update { voice = voice.copy(isRecording = true) }

        coVerify(exactly = 0) { fixture.draftRepository.saveDraft(any(), any()) }
    }

    @Test
    fun `words dictated into a reply go to it and are not sent`() = draftTest { vm ->
        vm.onInputChanged("typed")
        vm.openQuoteReply("a passage")
        vm.dictateQuoteReply()

        voiceHandle.captured.update { composer = composer.withDictation("spoken") }
        onDictated.captured()

        assertEquals("spoken", vm.uiState.value.composer.quoteReply?.text)
        assertEquals("typed", vm.uiState.value.inputText)
    }

    @Test
    fun `leaving a hands-free chat mid-sentence keeps the words as the draft, unsent`() {
        every { fixture.preferenceStore.observe(AppPreferences.HandsFreeConversation) } returns MutableStateFlow(true)
        every { fixture.settingsDataStore.autoSendAfterStt } returns MutableStateFlow(true)
        every { fixture.settingsDataStore.sttEndOfSpeech } returns MutableStateFlow(true)
        every { fixture.settingsDataStore.autoReadEnabled } returns MutableStateFlow(true)
        every { fixture.settingsDataStore.sttEngine } returns MutableStateFlow("external")
        draftTest { vm ->
            vm.onVisibilityChanged(true)
            vm.startRecording()
            voiceHandle.captured.update { voice = voice.copy(isRecording = true) }

            vm.onVisibilityChanged(false)

            verify(exactly = 1) { voice.stopRecording() }
            voiceHandle.captured.update {
                voice = voice.copy(isRecording = false)
                composer = composer.withDictation("half a sentence")
            }
            onDictated.captured()
            advanceUntilIdle()
            assertEquals("half a sentence", vm.uiState.value.inputText)
        }
    }

    @Test
    fun `a share that arrives before the saved draft goes below it`() {
        val draft = shareBeforeDraft(NEW_CHAT)
        draftTest { vm ->
            draft.complete(DRAFT)
            advanceUntilIdle()

            assertEquals(DRAFT_WITH_SHARE, vm.uiState.value.inputText)
        }
    }

    @Test
    fun `a share that arrives before the saved draft is saved together with it`() {
        val draft = shareBeforeDraft(NEW_CHAT)
        draftTest {
            draft.complete(DRAFT)
            advanceUntilIdle()

            coVerify(exactly = 0) { fixture.draftRepository.saveDraft(NEW_CHAT, SHARED) }
            coVerify { fixture.draftRepository.saveDraft(NEW_CHAT, DRAFT_WITH_SHARE) }
        }
    }

    @Test
    fun `a share into an existing chat keeps the draft still loading there`() {
        val draft = shareBeforeDraft(CONVERSATION)
        draftTest(initialConversationId = CONVERSATION) { vm ->
            draft.complete(DRAFT)
            advanceUntilIdle()

            assertEquals(DRAFT_WITH_SHARE, vm.uiState.value.inputText)
            coVerify { fixture.draftRepository.saveDraft(CONVERSATION, DRAFT_WITH_SHARE) }
        }
    }

    /** Stages a text share for the next ViewModel and holds its draft read until the result completes. */
    private fun shareBeforeDraft(draftKey: String): CompletableDeferred<String?> {
        val draft = CompletableDeferred<String?>()
        coEvery { fixture.draftRepository.awaitDraft(draftKey) } coAnswers { draft.await() }
        val shares = MutableSharedFlow<ShareData>(replay = 1)
        shares.tryEmit(ShareData(text = SHARED))
        every { fixture.platformDelegateFactory.createShareConsumer().sharesFor(any()) } returns shares
        return draft
    }

    private fun draftTest(
        initialConversationId: String? = null,
        body: suspend TestScope.(ChatViewModel) -> Unit,
    ) = runTest(testDispatcher) {
        val vm = fixture.build(defaultDispatcher = testDispatcher, initialConversationId = initialConversationId)
        advanceUntilIdle()
        try {
            body(vm)
            advanceUntilIdle()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun group(id: String, text: String) = PromptGroup(
        id = id,
        name = id,
        author = "author-1",
        authorName = "Author",
        command = id,
        productionId = "$id-p",
        prompts = listOf(Prompt(id = "$id-p", groupId = id, author = "author-1", prompt = text, type = "text")),
    )

    private companion object {
        const val NEW_CHAT = "__new_chat__"
        const val CONVERSATION = "conv-1"
        const val DRAFT = "half-typed question"
        const val SHARED = "shared link"
        const val DRAFT_WITH_SHARE = "$DRAFT\n$SHARED"
        const val PIRATE_ID = "pirate"
        const val PIRATE = "You are a pirate. Answer in pirate speak."
        const val GREETING_ID = "greeting"
        const val GREETING_TEMPLATE = "Hello {{name}}"
    }
}
