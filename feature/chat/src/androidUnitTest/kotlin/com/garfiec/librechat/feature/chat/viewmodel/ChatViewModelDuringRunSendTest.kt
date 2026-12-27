package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.AskUserQuestionItem
import com.garfiec.librechat.core.model.AskUserQuestionRequest
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.FileReference
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingActionPayload
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.core.model.PendingSteer
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.preferences.ChatFontSize
import com.garfiec.librechat.core.model.preferences.ChatHeaderAlignment
import com.garfiec.librechat.core.model.preferences.ChatHeaderContent
import com.garfiec.librechat.core.model.preferences.ContextBarPlacement
import com.garfiec.librechat.core.model.preferences.DuringRunAction
import com.garfiec.librechat.core.model.preferences.StarredModelsDisplay
import com.garfiec.librechat.core.model.preferences.UploadRoutingMode
import com.garfiec.librechat.core.model.request.ChatResumeRequest
import com.garfiec.librechat.core.model.request.SteerRequest
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.core.model.response.ChatResumeResponse
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.core.model.response.SteerResponse
import com.garfiec.librechat.feature.chat.components.AttachedFile
import com.garfiec.librechat.feature.chat.util.AbortFrameFixtures
import com.garfiec.librechat.feature.chat.util.AskAnswerDraft
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PickedFile
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformFileHandler
import com.garfiec.librechat.feature.chat.viewmodel.delegate.awaitUploadsThenSend
import com.google.common.truth.Truth.assertThat
import io.mockk.CapturingSlot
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Regression guard for the during-run send preference actually reaching the send decision.
 *
 * The defect this locks down: `ChatPrefsState` is merged into the state by the `uiState` combine,
 * i.e. onto the EXPOSED flow only, while [ChatViewModel.sendDuringRun] decides from the private
 * backing state — where the slice still held `ChatPrefsState()`'s default. Every during-run send
 * followed that default, and the other route was unreachable from the composer whatever the user chose.
 *
 * It failed *invisibly*, which is why nothing caught it: the send button takes its icon from the
 * exposed state, so it showed the user's choice and then did the default. Asserting on
 * `uiState.value` cannot reproduce that — the combine populates the copy a test would read. Only
 * driving the real send path does, so this test builds the whole ViewModel and calls
 * [ChatViewModel.sendDuringRun], the exact entry point the composer's send button routes to.
 *
 * ### Why the stream is opened via resume rather than a send
 * `steerMessage` requires `isStreaming`. Resuming (`/chat/status` reports active) reaches that in
 * one hop, without the send-readiness gates, optimistic-message plumbing and upload wait a real
 * `sendMessage` drags in — none of which this behaviour depends on.
 *
 * ### Why every case runs through [duringRunTest]
 * A live stream arms `StreamingManagerDelegate`'s UI flush, a `while (isActive) { delay(50) }` loop
 * that re-posts itself forever. `runTest` ends a test body by advancing the scheduler to idle, and
 * with that loop parked on the scheduler "idle" is unreachable: the run does not fail, it spins
 * forever, and `runTest`'s own timeout cannot preempt it because the timeout never gets scheduled.
 * An `@After` hook is too late — the drain happens first. So the helper cancels the ViewModel scope
 * inside the body, in a `finally` so a failed assertion still reports instead of hanging, and the
 * tests drive with [runCurrent] (what is due *now*, leaving the `delay(50)` parked) rather than
 * `advanceUntilIdle()`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // debt: 978-line file
class ChatViewModelDuringRunSendTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private val fixture = ChatViewModelTestFixture()
    private val agentRepository get() = fixture.agentRepository
    private val chatRepository get() = fixture.chatRepository
    private val messageRepository get() = fixture.messageRepository
    private val configRepository get() = fixture.configRepository
    private val conversationRepository get() = fixture.conversationRepository
    private val favoritesRepository get() = fixture.favoritesRepository
    private val keyRepository get() = fixture.keyRepository
    private val roleRepository get() = fixture.roleRepository
    private val serverDataStore get() = fixture.serverDataStore
    private val settingsDataStore get() = fixture.settingsDataStore
    private val platformDelegateFactory get() = fixture.platformDelegateFactory
    private val serverFileSelectionHandoff get() = fixture.serverFileSelectionHandoff
    private val selectionHandoff get() = fixture.selectionHandoff
    private val fileHandler = mockk<PlatformFileHandler>(relaxed = true)

    /** The resumed run's SSE events. Hot, so a test can end the run by emitting an error. */
    private val resumedStream = MutableSharedFlow<StreamEvent>(extraBufferCapacity = 8)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fixture.stubDefaults()

        // Open the steering gate: 0.8.8-rc1 clears the version comparison outright, so the test
        // does not depend on the dev-build date gate or on the generated commit map.
        every { configRepository.detectedBackend } returns
            MutableStateFlow(DetectedBackend("0.8.8-rc1", BackendBuildClass.RC))
        every { configRepository.detectedBackendVersion } returns MutableStateFlow("0.8.8-rc1")

        // Collection-typed flows read by init-time delegates: relaxed mockk hands back a bare
        // Object for the erased element type, which those delegates cast to Map/List.
        // A real endpoint + model, because a queue drain goes through `runWhenSendReady`, which
        // REFUSES (and re-queues) when nothing is selected — so without these the second turn in
        // the turn-identity test below would never start.
        every { configRepository.endpointConfigs } returns MutableStateFlow(mapOf(ENDPOINT to EndpointConfig()))
        every { configRepository.availableModels } returns MutableStateFlow(mapOf(ENDPOINT to listOf(MODEL)))
        every { settingsDataStore.selectedMcpServers } returns flowOf(emptySet())
        every { settingsDataStore.enabledTools } returns flowOf(emptySet())

        // Every source of the `uiState` combine. A relaxed mock hands back a flow that never
        // emits, and one silent source stalls the whole combine — `uiState.value` would then sit
        // on `stateIn`'s `ChatUiState()` placeholder forever and every assertion below would read
        // defaults rather than this ViewModel's state.
        every { serverDataStore.currentUrlFlow } returns flowOf("https://example.test")
        every { settingsDataStore.chatFontSize } returns flowOf(ChatFontSize.MEDIUM)
        every { settingsDataStore.starredModelsDisplay } returns flowOf(StarredModelsDisplay.OFF)
        every { settingsDataStore.chatHeaderContent } returns flowOf(ChatHeaderContent.TITLE)
        every { settingsDataStore.chatHeaderAlignment } returns flowOf(ChatHeaderAlignment.LEFT)
        every { settingsDataStore.contextBarPlacement } returns flowOf(ContextBarPlacement.OPTIONS_SHEET)
        every { settingsDataStore.contextGaugeExpanded } returns flowOf(false)

        // buildSendSpec reads the attachment list; the relaxed factory would hand back an
        // untyped stub that fails the List cast.
        every { platformDelegateFactory.createFileHandler(any()) } returns fileHandler
        every { fileHandler.attachedFiles } returns MutableStateFlow(emptyList())

        coEvery { conversationRepository.getConversation(any(), any()) } returns Result.Error(message = "test")
        coEvery { chatRepository.steerChat(any()) } returns
            Result.Success(SteerResponse(status = "queued", steerId = "steer-1"))
        coEvery { chatRepository.resumeChat(any()) } returns
            Result.Success(ChatResumeResponse(status = "resuming"))

        // The conversation opens onto a live run: `resumeActiveStreamIfNeeded` sees active=true and
        // flips `isStreaming` on. `resumedStream` is a hot flow the test drives: left alone the run
        // stays open for the whole test, and emitting an error ends it.
        coEvery { chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } returns
            ChatStatusResponse(active = true)
        every { chatRepository.resumeStream(any()) } returns resumedStream
        // The next turn's stream (a queue drain sends through `startChat`). Never emits, so the
        // second run just stays open.
        every {
            chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(),
            )
        } returns MutableSharedFlow()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `send during a run steers when the preference is steer`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            // The preference has to reach `_uiState`, not just the exposed copy: `sendDuringRun`
            // decides from the former while the button takes its face from the latter.
            assertThat(vm.uiState.value.isStreaming).isTrue()

            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 1) {
                chatRepository.steerChat(match { it.conversationId == CONVERSATION_ID && it.text == TEXT })
            }
            assertThat(vm.uiState.value.messageQueue).isEmpty()
        }

    @Test
    fun `send during a run interrupts when the preference is interrupt`() =
        duringRunTest(DuringRunAction.INTERRUPT) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 1) { chatRepository.steerChat(match { it.text == TEXT && it.preempt == true }) }
        }

    @Test
    fun `a steer does not destroy a staged attachment routing batch`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            assertThat(vm.uiState.value.isStreaming).isTrue()
            every { settingsDataStore.uploadRoutingMode } returns flowOf(UploadRoutingMode.MANUAL)
            val picked = listOf(
                PickedFile(ref = "report.pdf", name = "report.pdf", mimeType = "application/pdf"),
            )
            every { fileHandler.describe(any()) } returns picked
            vm.onFilesSelected(picked.map { it.ref })
            runCurrent()
            assertThat(vm.uiState.value.composer.pendingUploadRouting).isNotNull()

            vm.onInputChanged(TEXT)
            vm.steerMessage()
            runCurrent()

            // A staged batch is deliberately not in `attachedFiles` — nothing is uploaded until the
            // user answers — so `steerMessage`'s attachment check waves it through, and the
            // `clearComposer()` that follows would wipe the batch with no upload and no error.
            // `withUploadGate` guards the other two send paths but this one bypasses it entirely.
            coVerify(exactly = 0) { chatRepository.steerChat(any()) }
            assertThat(vm.uiState.value.composer.pendingUploadRouting).isNotNull()
            assertThat(vm.uiState.value.inputText).isEqualTo(TEXT)
        }

    @Test
    fun `cancelling a queued edit discards a pick made during it rather than re-homing it`() {
        val preference = MutableSharedFlow<UploadRoutingMode>()
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = { every { settingsDataStore.uploadRoutingMode } returns preference },
        ) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()

            vm.editQueued(queued.localId)
            runCurrent()
            assertThat(vm.uiState.value.isEditingQueued).isTrue()

            val picked = listOf(
                PickedFile(ref = "report.pdf", name = "report.pdf", mimeType = "application/pdf"),
            )
            every { fileHandler.describe(any()) } returns picked
            vm.onFilesSelected(picked.map { it.ref })
            runCurrent()

            // Cancel restores the stashed new-message draft over the whole tray. The queued item
            // goes back unchanged — correctly, since cancel discards composer changes and a file
            // picked during the edit is one of them.
            vm.cancelQueuedEdit()
            runCurrent()

            preference.emit(UploadRoutingMode.AUTO)
            runCurrent()

            // Landing it now would attach it to a draft it was not picked for, while the message
            // it WAS picked for is already back in the queue without it.
            verify(exactly = 0) { fileHandler.onFilesSelected(any()) }
            assertThat(vm.uiState.value.messageQueue.map { it.localId }).containsExactly(queued.localId)
        }
    }

    @Test
    fun `a queued edit does not steal a pick that has not settled yet`() {
        // Held open on the preference read, standing in for the whole asynchronous intake window.
        val preference = MutableSharedFlow<UploadRoutingMode>()
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = { every { settingsDataStore.uploadRoutingMode } returns preference },
        ) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()

            val picked = listOf(
                PickedFile(ref = "report.pdf", name = "report.pdf", mimeType = "application/pdf"),
            )
            every { fileHandler.describe(any()) } returns picked
            vm.onFilesSelected(picked.map { it.ref })
            runCurrent()

            vm.editQueued(queued.localId)
            runCurrent()

            // The ghost bubble stays tappable through the intake window — there is no sheet or
            // scrim yet. `editQueued` swaps the whole composer, and `captureComposer` cannot stash
            // a file that has not reached the tray, so the pick would land on the queued item
            // instead: attached to a message the user did not pick it for, and gone from the one
            // they did as soon as the stashed draft came back.
            assertThat(vm.uiState.value.isEditingQueued).isFalse()
            assertThat(vm.uiState.value.messageQueue.map { it.localId }).containsExactly(queued.localId)
        }
    }

    @Test
    fun `send during a run queues when the preference is queue`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            // The negative control. Without it the test above would also pass on a build that
            // steers unconditionally, ignoring the preference in the other direction.
            assertThat(vm.uiState.value.isStreaming).isTrue()

            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 0) { chatRepository.steerChat(any()) }
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly(TEXT)
        }

    @Test
    fun `send during a run with a file attached queues instead of steering`() {
        val file = AttachedFile(uri = "content://a.pdf", name = "a.pdf", uploadProgress = 1f, fileId = "file-1")
        return duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = { every { fileHandler.attachedFiles } returns MutableStateFlow(listOf(file)) },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 0) { chatRepository.steerChat(any()) }
            val queued = vm.uiState.value.messageQueue.single()
            assertThat(queued.text).isEqualTo(TEXT)
            assertThat(queued.attachments.map { it.fileId }).containsExactly("file-1")
        }
    }

    @Test
    fun `text typed while a queued message waits on an upload is what is queued`() {
        val tray = MutableStateFlow(listOf(UPLOADING))
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = { routeWaitThroughTray(tray) },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.queueMessage()
            runCurrent()
            assertThat(vm.uiState.value.messageQueue).isEmpty()

            vm.onInputChanged("$TEXT edited")
            tray.value = listOf(UPLOADING.copy(uploadProgress = 1f, fileId = "file-1"))
            advanceTimeBy(250)
            runCurrent()

            val queued = vm.uiState.value.messageQueue.single()
            assertThat(queued.text).isEqualTo("$TEXT edited")
            assertThat(queued.attachments.map { it.fileId }).containsExactly("file-1")
            assertThat(vm.uiState.value.inputText).isEmpty()
        }
    }

    @Test
    fun `text typed while a queued edit waits on an upload is what the item keeps`() {
        val tray = MutableStateFlow<List<AttachedFile>>(emptyList())
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = { routeWaitThroughTray(tray) },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()

            vm.editQueued(queued.localId)
            runCurrent()
            tray.value = listOf(UPLOADING)
            vm.onInputChanged("edited")
            vm.commitQueuedEdit()
            runCurrent()
            assertThat(vm.uiState.value.isEditingQueued).isTrue()

            vm.onInputChanged("edited again")
            tray.value = listOf(UPLOADING.copy(uploadProgress = 1f, fileId = "file-1"))
            advanceTimeBy(250)
            runCurrent()

            assertThat(vm.uiState.value.messageQueue.single().text).isEqualTo("edited again")
            assertThat(vm.uiState.value.isEditingQueued).isFalse()
        }
    }

    /** Parks a gated send on the real upload wait over [tray], as both platform handlers do. */
    private fun routeWaitThroughTray(tray: MutableStateFlow<List<AttachedFile>>) {
        every { fileHandler.attachedFiles } returns tray
        every { fileHandler.hasPendingUploads() } answers { tray.value.any { it.isUploading } }
        every { fileHandler.pendingUploadSendJob } returns null
        coEvery { fileHandler.waitForUploadsAndSend(any(), any()) } coAnswers {
            tray.awaitUploadsThenSend(firstArg(), setError = {}, doSend = secondArg())
        }
    }

    /**
     * The composer, not the card, is the input the user reaches for — and the resume route picks
     * the body it accepts off the pause's PAYLOAD. A pause carrying `questions` rejects a bare
     * `answer` outright, so a composer send that took the single-question path here would 400 and
     * leave the run paused with Stop as the only escape.
     *
     * Driven through `sendDuringRun` rather than the delegate: the routing is the subject, and
     * `PendingActionDelegate` submits whichever channel it is handed.
     */
    @Test
    fun `answering a one-question batch from the composer submits the batched channel`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            resumedStream.emit(pendingBatch("topic"))
            runCurrent()
            assertThat(vm.uiState.value.pendingAction).isNotNull()

            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            val request = slot<ChatResumeRequest>()
            coVerify(exactly = 1) { chatRepository.resumeChat(capture(request)) }
            assertThat(request.captured.answers).isEqualTo(mapOf("topic" to TEXT))
            assertThat(request.captured.answer).isNull()
            assertThat(vm.uiState.value.messageQueue).isEmpty()
        }

    /**
     * A multi-question batch is answered from the composer one question per send, in payload
     * order, and the resume goes up only once every id has an answer — a partial map is a 400
     * ("Answers are required for every question"), so there is nothing to submit before that.
     * Routing the text to the queue instead reads as broken: the send appears to work while the
     * run stays paused.
     *
     * The draft assertions are the half a routing-only test cannot see. An answer recorded where
     * only the delegate can read it leaves the card's field empty and its Send disabled, and
     * nothing goes up — so asserting on the same map the card renders from is asserting on what
     * is on screen.
     */
    @Test
    fun `the composer answers a multi-question batch one question per send`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            resumedStream.emit(pendingBatch("topic", "depth"))
            runCurrent()
            assertThat(vm.uiState.value.pendingAction).isNotNull()

            vm.onInputChanged("kotlin")
            vm.sendDuringRun()
            runCurrent()

            // First answer recorded and visible in the card, nothing resumed, nothing queued or
            // steered — the run is still paused on the second question.
            coVerify(exactly = 0) { chatRepository.resumeChat(any()) }
            coVerify(exactly = 0) { chatRepository.steerChat(any()) }
            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(vm.uiState.value.inputText).isEmpty()
            assertThat(vm.uiState.value.askAnswerDrafts)
                .containsExactly("topic", AskAnswerDraft(freeText = "kotlin"))

            vm.onInputChanged("very deep")
            vm.sendDuringRun()
            runCurrent()

            val request = slot<ChatResumeRequest>()
            coVerify(exactly = 1) { chatRepository.resumeChat(capture(request)) }
            assertThat(request.captured.answers)
                .isEqualTo(mapOf("topic" to "kotlin", "depth" to "very deep"))
            assertThat(request.captured.answer).isNull()
            assertThat(vm.uiState.value.messageQueue).isEmpty()

            // The accepted resume clears the pause, and nothing hands the consumed sends back:
            // the composer stays empty instead of refilling with every answer already submitted.
            assertThat(vm.uiState.value.pendingAction).isNull()
            assertThat(vm.uiState.value.askAnswerDrafts).isEmpty()
            assertThat(vm.uiState.value.inputText).isEmpty()
        }

    /**
     * The card is the other writer of the same drafts, and the composer must not fight it: a send
     * fills the first field the CARD has left blank. A private copy on either side leaves the two
     * disagreeing about which question is still open.
     */
    @Test
    fun `a composer send fills the question the card has not answered`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            resumedStream.emit(pendingBatch("topic", "depth"))
            runCurrent()

            vm.updateAskAnswerDraft("topic", AskAnswerDraft(freeText = "kotlin"))
            vm.onInputChanged("very deep")
            vm.sendDuringRun()
            runCurrent()

            val request = slot<ChatResumeRequest>()
            coVerify(exactly = 1) { chatRepository.resumeChat(capture(request)) }
            assertThat(request.captured.answers)
                .isEqualTo(mapOf("topic" to "kotlin", "depth" to "very deep"))
        }

    /**
     * Nothing left to answer means nothing to take: the send is refused and the words stay in the
     * composer rather than being cleared into a batch that is already on its way up.
     */
    @Test
    fun `a send against an already-answered batch keeps the composer text`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            resumedStream.emit(pendingBatch("topic", "depth"))
            runCurrent()

            vm.updateAskAnswerDraft("topic", AskAnswerDraft(freeText = "kotlin"))
            vm.updateAskAnswerDraft("depth", AskAnswerDraft(freeText = "very deep"))
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 0) { chatRepository.resumeChat(any()) }
            assertThat(vm.uiState.value.inputText).isEqualTo(TEXT)
            assertThat(vm.uiState.value.messageQueue).isEmpty()
        }

    @Test
    fun `a steer preference degrades to queueing on a server without the steer route`() =
        duringRunTest(
            preference = DuringRunAction.STEER,
            // No detected backend at all: the gate fails closed, which is what makes the
            // preference safe to honour without re-checking at the send site.
            arrange = { every { configRepository.detectedBackend } returns MutableStateFlow(null) },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            coVerify(exactly = 0) { chatRepository.steerChat(any()) }
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly(TEXT)
        }

    /**
     * Turn identity, end to end through the ViewModel.
     *
     * `SteeringDelegateTest` covers the same rule by calling `onTurnBoundary()` on the delegate
     * directly, which proves the logic but not the WIRING — it would still pass if
     * `beginStreaming` stopped calling it. This drives a genuine second turn instead: a queued
     * follow-up drains when the first run dies, and the drain is what re-arms `isStreaming`.
     *
     * That is the interleaving `SteerRecord.turnEpoch` exists for. The ack carries no run id and
     * `isStreaming` is global, so without the epoch a slow 202 from the finished turn is
     * indistinguishable from one belonging to the turn now running — and it would mint a chip
     * against a run that never accepted it, which no later event can ever retire.
     */
    @Test
    fun `an ack that outlives its turn is re-homed rather than attached to the next run`() {
        val ack = CompletableDeferred<Result<SteerResponse>>()
        return duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = { coEvery { chatRepository.steerChat(any()) } coAnswers { ack.await() } },
        ) { vm ->
            // A follow-up is queued first: draining it is what starts the second turn below.
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()

            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()
            // In flight: the POST has gone out but the 202 has not come back.
            assertThat(vm.uiState.value.pendingSteers.map { it.text }).containsExactly(TEXT)

            // Run A dies. A stream error deliberately HOLDS the queue rather than auto-firing it,
            // so the second turn starts where the user starts it: "Send queued".
            resumedStream.emit(StreamEvent.Error("connection reset"))
            runCurrent()
            assertThat(vm.uiState.value.isQueuePaused).isTrue()

            vm.sendQueuedNow()
            runCurrent()
            assertThat(vm.uiState.value.isStreaming).isTrue()

            // Only now does run A's ack arrive, while run B is streaming.
            ack.complete(Result.Success(SteerResponse(status = "queued", steerId = "steer-late")))
            runCurrent()

            // Re-homed as a follow-up, not rendered as a pending steer against run B.
            assertThat(vm.uiState.value.pendingSteers).isEmpty()
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly(TEXT)
        }
    }

    /**
     * A steer the server PARKED is held for the user on conversation open, not fired.
     *
     * `SteeringDelegateTest` asserts the same thing, but through fakes that cannot express the
     * failure: its `enqueueFollowUp` only appends to a list (the real one self-drains) and its
     * `pauseQueue` sets a flag unconditionally (the real one ignores an empty queue). Both halves
     * of the actual bug were therefore invisible to it, and a parked steer auto-sent itself on
     * open — found on device.
     *
     * This runs the real wiring: `/chat/status` reports the parked steer on open, and the
     * assertion is that no send went out and the text is sitting in a HELD queue.
     */
    @Test
    fun `a parked steer is held on conversation open instead of firing`() =
        duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                // The conversation opens onto a finished run whose un-injected steer the server
                // parked, and hands it over claim-on-read exactly as the live server does.
                coEvery { chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } coAnswers {
                    val claim = arg<(List<PendingSteer>) -> Unit>(1)
                    claim(listOf(PendingSteer(steerId = "parked-1", text = TEXT, createdAt = 1L)))
                    ChatStatusResponse(active = false)
                }
            },
        ) { vm ->
            assertThat(vm.uiState.value.isStreaming).isFalse()

            // Held, not sent: the whole point is that the user last saw this parked behind a Stop.
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly(TEXT)
            assertThat(vm.uiState.value.isQueuePaused).isTrue()
            coVerify(exactly = 0) {
                chatRepository.startChat(
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(),
                )
            }
        }

    /**
     * Builds a ViewModel already attached to a live run, runs [body] against it, and cancels its
     * scope before `runTest` drains the scheduler. The `finally` matters: without it a failed
     * assertion would leave the streaming flush loop parked and the run would hang instead of
     * reporting the failure. See the class KDoc.
     */
    /**
     * A clean finish with a non-empty queue must not erase the id of the reply that just settled.
     *
     * This is the only place the interleaving is visible. `drainNext` runs inside `endStream`, and
     * nothing between there and `beginStreaming` suspends — `awaitReplySettled`'s predicate was
     * already made true by the finalize, and `viewModelScope.launch` on an already-Main dispatcher
     * runs inline — so the whole chain completes in the same dispatch as the finalize, before
     * Compose gets a frame. A clear at the turn boundary therefore erased the flag before anything
     * could read it, and the activity groups of the reply just finishing folded at the same instant
     * the live tool cards vanished. Delegate-level tests cannot see this: the drain is what closes
     * the loop, and only the assembled ViewModel has one.
     */
    @Test
    fun `a queue drain does not erase the reply that just settled`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            // Queued while the first run streams, so the clean finish below drains it.
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            assertThat(vm.uiState.value.messageQueue).hasSize(1)

            resumedStream.emit(cleanFinal())
            runCurrent()

            // The drain really ran — without this the assertion below could pass simply because
            // no second turn ever started.
            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(vm.uiState.value.isStreaming).isTrue()

            assertThat(vm.uiState.value.justSettledMessageId).isEqualTo(SETTLED_ID)
        }

    @Test
    fun `a queued turn whose start fails goes back to the queue, held, and the composer keeps its text`() {
        val file = AttachedFile(uri = "content://a.pdf", name = "a.pdf", uploadProgress = 1f, fileId = "file-1")
        val attached = MutableStateFlow(listOf(file))
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = {
                every { fileHandler.attachedFiles } returns attached
                every {
                    chatRepository.startChat(
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(),
                    )
                } returns flow {
                    throw ApiException(
                        statusCode = 403,
                        message = "Insufficient permissions to access this agent",
                        serverAuthored = true,
                    )
                }
            },
        ) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()
            assertThat(queued.attachments.map { it.fileId }).containsExactly("file-1")
            attached.value = emptyList()
            vm.onInputChanged("still typing")

            resumedStream.emit(cleanFinal())
            runCurrent()

            coVerify(exactly = 1) {
                chatRepository.startChat(
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(),
                )
            }
            val state = vm.uiState.value
            assertThat(state.messageQueue).containsExactly(queued)
            assertThat(state.messageQueue.single().attachments).isEqualTo(queued.attachments)
            assertThat(state.messageQueue.single().attachments.map { it.fileId }).containsExactly("file-1")
            assertThat(state.isQueuePaused).isTrue()
            assertThat(state.inputText).isEqualTo("still typing")
            assertThat(state.isStreaming).isFalse()
            assertThat(state.messages.map { it.text }).doesNotContain("the next turn")
        }
    }

    @Test
    fun `a queued turn stopped before it was created goes back to the queue, held`() {
        val next = MutableSharedFlow<StreamEvent>(extraBufferCapacity = 8)
        return duringRunTest(
            preference = DuringRunAction.QUEUE,
            arrange = {
                every {
                    chatRepository.startChat(
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(),
                    )
                } returns next
                coEvery { chatRepository.abortChat(any(), any(), any(), any()) } returns
                    Result.Success(ChatAbortResponse())
            },
        ) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()
            vm.onInputChanged("still typing")
            resumedStream.emit(cleanFinal())
            runCurrent()
            assertThat(vm.uiState.value.messageQueue).isEmpty()

            vm.stopGeneration()
            runCurrent()
            next.emit(AbortFrameFixtures.earlyAbortFrame(userText = "the next turn"))
            runCurrent()

            val state = vm.uiState.value
            assertThat(state.messageQueue).containsExactly(queued)
            assertThat(state.isQueuePaused).isTrue()
            assertThat(state.inputText).isEqualTo("still typing")
            assertThat(state.messages.map { it.text }).doesNotContain("the next turn")
        }
    }

    @Test
    fun `a queued turn whose stop the server refused before it was created goes back to the queue, held`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            val queued = vm.uiState.value.messageQueue.single()
            vm.onInputChanged("still typing")
            resumedStream.emit(cleanFinal())
            runCurrent()
            assertThat(vm.uiState.value.messageQueue).isEmpty()

            coEvery { chatRepository.abortChat(any(), any(), any(), any()) } returns Result.Error(message = "Job not found")
            coEvery { chatRepository.checkStreamStatus(any(), any()) } returns ChatStatusResponse(active = false)
            vm.stopGeneration()
            runCurrent()

            val state = vm.uiState.value
            assertThat(state.messageQueue).containsExactly(queued)
            assertThat(state.isQueuePaused).isTrue()
            assertThat(state.inputText).isEqualTo("still typing")
            assertThat(state.messages.map { it.text }).doesNotContain("the next turn")
        }

    /**
     * A steer the reply finished before taking (no tool step to inject at) comes back on the
     * Final and is sent as a follow-up, and the user is told. Run on the real queue: the drain starts
     * inline in the Final's own dispatch and its send clears the error channel, which is why the
     * notice is a one-shot signal and must still have been emitted once the drain is under way.
     */
    @Test
    fun `a steer the reply finished before taking is sent as a follow-up and the user is told`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            val notices = mutableListOf<Int>()
            backgroundScope.launch { vm.steersQueuedAsFollowUp.collect { notices += it } }
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()
            assertThat(vm.uiState.value.pendingSteers.map { it.text }).containsExactly(TEXT)
            assertThat(notices).isEmpty()

            resumedStream.emit(cleanFinal(listOf(PendingSteer(steerId = "steer-1", text = TEXT, createdAt = 1L))))
            runCurrent()

            assertThat(vm.uiState.value.pendingSteers).isEmpty()
            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(vm.uiState.value.isStreaming).isTrue()
            assertThat(notices).containsExactly(1)
        }

    @Test
    fun `a server-reported steer sent as a follow-up leaves the staged file in the composer`() {
        val tray = MutableStateFlow(emptyList<AttachedFile>())
        return duringRunTest(DuringRunAction.STEER, arrange = { backTray(tray) }) { vm ->
            val starts = captureStarts()
            resumedStream.emit(StreamEvent.PendingSteersSynced(listOf(REPORTED_STEER)))
            runCurrent()
            assertThat(vm.uiState.value.pendingSteers.map { it.text }).containsExactly(TEXT)
            tray.value = listOf(STAGED)

            resumedStream.emit(cleanFinal(listOf(REPORTED_STEER)))
            runCurrent()

            assertThat(starts.map { it.first }).containsExactly(TEXT)
            assertThat(tray.value).containsExactly(STAGED)
            assertThat(starts.single().second).isEmpty()
        }
    }

    @Test
    fun `a parked steer claimed on conversation open leaves the staged file in the composer`() {
        val tray = MutableStateFlow(listOf(STAGED))
        return duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                backTray(tray)
                coEvery { chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } coAnswers {
                    arg<(List<PendingSteer>) -> Unit>(1)(listOf(REPORTED_STEER))
                    ChatStatusResponse(active = false)
                }
            },
        ) { vm ->
            val held = vm.uiState.value.messageQueue.single()
            assertThat(held.text).isEqualTo(TEXT)
            assertThat(tray.value).containsExactly(STAGED)
            assertThat(held.attachments.map { it.fileId }).isEmpty()
        }
    }

    @Test
    fun `a server-reported steer handed back during a queued edit does not take the edited message's file`() {
        val tray = MutableStateFlow(listOf(STAGED))
        return duringRunTest(DuringRunAction.QUEUE, arrange = { backTray(tray) }) { vm ->
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            tray.value = emptyList()
            vm.editQueued(vm.uiState.value.messageQueue.single().localId)
            runCurrent()
            assertThat(vm.uiState.value.isEditingQueued).isTrue()
            assertThat(tray.value).containsExactly(STAGED)

            resumedStream.emit(cleanFinal(listOf(REPORTED_STEER)))
            runCurrent()

            val queue = vm.uiState.value.messageQueue
            assertThat(queue.map { it.text }).containsExactly("the next turn", TEXT)
            assertThat(queue.first { it.text != TEXT }.attachments).containsExactly(STAGED)
            assertThat(queue.first { it.text == TEXT }.attachments.map { it.fileId }).isEmpty()
        }
    }

    /** Backs the composer's attachments with [tray], including the swap a queued edit makes. */
    private fun backTray(tray: MutableStateFlow<List<AttachedFile>>) {
        every { fileHandler.attachedFiles } returns tray
        every { fileHandler.restoreAttachedFiles(any()) } answers { tray.value = firstArg() }
    }

    /** Records the text and file ids of every `startChat` the ViewModel fires. */
    private fun captureStarts(): List<Pair<String, List<String?>>> {
        val starts = mutableListOf<Pair<String, List<String?>>>()
        every {
            chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(),
            )
        } answers {
            starts += firstArg<String>() to arg<List<FileReference>?>(17).orEmpty().map { it.fileId }
            MutableSharedFlow()
        }
        return starts
    }

    /**
     * The server parks a handed-back steer even though the Final delivered it, and a ViewModel
     * opened later claims that copy and holds it as a second queued row. The read that claims it
     * here must go out before the follow-up starts: the server keeps the copy while a run is active.
     */
    @Test
    fun `a steer handed back on a clean finish claims the parked copy before the follow-up starts`() {
        val calls = mutableListOf<String>()
        duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                coEvery { chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } coAnswers {
                    calls += "status"
                    if (calls.count { it == "status" } == 1) {
                        ChatStatusResponse(active = true)
                    } else {
                        arg<(List<PendingSteer>) -> Unit>(1)(
                            listOf(PendingSteer(steerId = "steer-1", text = TEXT, createdAt = 1L)),
                        )
                        ChatStatusResponse(active = false)
                    }
                }
                every {
                    chatRepository.startChat(
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                        any(),
                    )
                } answers {
                    calls += "start"
                    MutableSharedFlow()
                }
            },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            resumedStream.emit(cleanFinal(listOf(PendingSteer(steerId = "steer-1", text = TEXT, createdAt = 1L))))
            runCurrent()

            assertThat(calls).containsExactly("status", "status", "start").inOrder()
            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(vm.uiState.value.isQueuePaused).isFalse()
        }
    }

    /**
     * The same hand-back into a queue already HELD (here by a refused steer) is not sent after the
     * reply — the clean finish leaves a paused queue alone — so saying it will be would be untrue.
     */
    @Test
    fun `a steer handed back into a held queue is not announced as sent after`() =
        duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                coEvery { chatRepository.steerChat(any()) } returnsMany listOf(
                    Result.Error(
                        exception = ApiException(statusCode = 200, message = "refused", body = """{"type":"moderation"}"""),
                    ),
                    Result.Success(SteerResponse(status = "queued", steerId = "steer-2")),
                )
            },
        ) { vm ->
            val notices = mutableListOf<Int>()
            backgroundScope.launch { vm.steersQueuedAsFollowUp.collect { notices += it } }
            vm.onInputChanged("refused words")
            vm.sendDuringRun()
            runCurrent()
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isTrue()
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()
            assertThat(vm.uiState.value.pendingSteers.map { it.text }).containsExactly(TEXT)

            resumedStream.emit(cleanFinal(listOf(PendingSteer(steerId = "steer-2", text = TEXT, createdAt = 1L))))
            runCurrent()

            assertThat(vm.uiState.value.isStreaming).isFalse()
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly("refused words", TEXT).inOrder()
            assertThat(notices).isEmpty()
        }

    /**
     * A steer the server REFUSED waits for the user, through a clean finish that would otherwise
     * drain it, and the screen says so. Run on the real queue for the reason the parked-steer test
     * gives: the delegate's fakes cannot tell a self-draining enqueue from a held one.
     */
    @Test
    fun `a refused steer is held through a clean finish until the user sends it`() =
        duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                coEvery { chatRepository.steerChat(any()) } returns Result.Error(
                    exception = ApiException(
                        statusCode = 200,
                        message = "The server refused this message.",
                        body = """{"type":"message_limit","windowInMinutes":1,"retryAfterSeconds":30}""",
                    ),
                )
            },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            // Said at once, while the run is still streaming.
            assertThat(vm.uiState.value.isStreaming).isTrue()
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isTrue()
            assertThat(vm.uiState.value.error).isEqualTo(ChatNotice.MESSAGE_LIMIT_RETRY.marker(30L))

            resumedStream.emit(cleanFinal())
            runCurrent()

            // A clean finish drains an ordinary queue; this one stays put.
            assertThat(vm.uiState.value.isStreaming).isFalse()
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly(TEXT)
            assertThat(vm.uiState.value.pausedQueueCount).isEqualTo(1)
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isTrue()
            coVerify(exactly = 0) {
                chatRepository.startChat(
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                    any(),
                )
            }

            vm.sendQueuedNow()
            runCurrent()

            assertThat(vm.uiState.value.isStreaming).isTrue()
            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isFalse()
        }

    @Test
    fun `cancelling the refused message retires the explanation but not the hold`() =
        duringRunTest(
            preference = DuringRunAction.STEER,
            arrange = {
                coEvery { chatRepository.steerChat(any()) } returns Result.Error(
                    exception = ApiException(statusCode = 200, message = "refused", body = """{"type":"moderation"}"""),
                )
            },
        ) { vm ->
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()
            vm.onInputChanged("the next turn")
            vm.queueMessage()
            runCurrent()
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isTrue()

            vm.cancelQueued(vm.uiState.value.messageQueue.first { it.text == TEXT }.localId)
            runCurrent()

            // The other follow-up is still held, but nothing in it was refused.
            assertThat(vm.uiState.value.messageQueue.map { it.text }).containsExactly("the next turn")
            assertThat(vm.uiState.value.isQueuePaused).isTrue()
            assertThat(vm.uiState.value.isQueueHeldForRefusal).isFalse()
        }

    // ─── pending quotes (v0.8.7) ─────────────

    /** Captures the `quotes` argument of every `startChat` the ViewModel fires. */
    private fun captureStartChatQuotes(): MutableList<List<String>?> {
        val captured = mutableListOf<List<String>?>()
        every {
            chatRepository.startChat(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(),
                captureNullable(captured),
            )
        } returns MutableSharedFlow()
        return captured
    }

    @Test
    fun `a fresh send drains the staged quotes onto the request`() =
        duringRunTest(
            DuringRunAction.QUEUE,
            arrange = {
                // No live run: this is the plain fresh-submit path.
                coEvery { chatRepository.checkStreamStatus(eq(CONVERSATION_ID), any()) } returns
                    ChatStatusResponse(active = false)
            },
        ) { vm ->
            val captured = captureStartChatQuotes()
            vm.quote("the selected excerpt")
            vm.onInputChanged("about this part")
            vm.sendMessage()
            runCurrent()

            assertThat(captured.last()).containsExactly("the selected excerpt")
            // Atomic take: the chips are gone the moment the send owns them.
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
        }

    @Test
    fun `a queued message carries the staged replies in its text`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            vm.quote("the selected excerpt", reply = "Is that so?")
            vm.queueMessage()
            runCurrent()

            val queued = vm.uiState.value.messageQueue.single()
            assertThat(queued.text).isEqualTo("> the selected excerpt\n\nIs that so?")
            assertThat(queued.quotes).isEmpty()
            assertThat(vm.uiState.value.composer.pendingReplies).isEmpty()
        }

    @Test
    fun `a queued message carries the staged quotes through its drain`() =
        duringRunTest(DuringRunAction.QUEUE) { vm ->
            val captured = captureStartChatQuotes()
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            // Composer-origin queue takes the chips with it (web takeComposerContext): they pair
            // with THIS item, not with whatever the user sends next.
            assertThat(vm.uiState.value.messageQueue.single().quotes)
                .containsExactly("the selected excerpt")
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()

            resumedStream.emit(cleanFinal())
            runCurrent()

            assertThat(vm.uiState.value.messageQueue).isEmpty()
            assertThat(captured.last()).containsExactly("the selected excerpt")
        }

    // ─── steer quotes (v0.8.8-rc2) ───────────────────────────────────

    /** Captures the `SteerRequest` the ViewModel actually posts. */
    private fun captureSteerRequest(response: SteerResponse): CapturingSlot<SteerRequest> {
        val slot = slot<SteerRequest>()
        coEvery { chatRepository.steerChat(capture(slot)) } returns Result.Success(response)
        return slot
    }

    @Test
    fun `a composer steer carries the staged quotes and clears them`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            // `POST /chat/steer` carries quotes from v0.8.8-rc2, so they leave the composer with
            // the words — leaving them staged would glue them onto whatever is sent next instead.
            val request = captureSteerRequest(SteerResponse(status = "queued", steerId = "s1", quotesAccepted = true))
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            assertThat(request.captured.quotes).containsExactly("the selected excerpt")
            assertThat(request.captured.text).isEqualTo(TEXT)
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
        }

    @Test
    fun `an ack that drops the quotes does NOT re-stage them`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            // A pre-quotes server 202s while dropping the excerpts, but the steer is still queued
            // and will still inject: re-staging here would deliver them twice, once inside the
            // injected part and once on the next send. The applied event is where the loss is real.
            captureSteerRequest(SteerResponse(status = "queued", steerId = "s1", quotesAccepted = null))
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
        }

    @Test
    fun `a quote-less applied event re-stages the excerpts exactly once`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            // The injected part carries no quotes, so the local record holds the only copy. Both
            // recovery triggers can fire for one steer, so the restore has to be idempotent.
            captureSteerRequest(SteerResponse(status = "queued", steerId = "s1", quotesAccepted = null))
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()

            resumedStream.emit(StreamEvent.SteerApplied(steerId = "s1", text = TEXT, quotes = emptyList()))
            runCurrent()
            assertThat(vm.uiState.value.pendingQuotes).containsExactly("the selected excerpt")

            resumedStream.emit(StreamEvent.SteerApplied(steerId = "s1", text = TEXT, quotes = emptyList()))
            runCurrent()
            assertThat(vm.uiState.value.pendingQuotes).containsExactly("the selected excerpt")
        }

    @Test
    fun `an applied event that kept the quotes re-stages nothing`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            captureSteerRequest(SteerResponse(status = "queued", steerId = "s1", quotesAccepted = true))
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            resumedStream.emit(
                StreamEvent.SteerApplied(steerId = "s1", text = TEXT, quotes = listOf("the selected excerpt")),
            )
            runCurrent()
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
        }

    @Test
    fun `a rejected steer re-homes its quotes onto the queued follow-up`() =
        duringRunTest(DuringRunAction.STEER) { vm ->
            // The queue sends through the normal path, where quotes work on any server — so the
            // excerpts ride the spec rather than going back to the composer.
            coEvery { chatRepository.steerChat(any()) } returns
                Result.Error(exception = ApiException(statusCode = 409, message = "no active run", body = null))
            vm.quote("the selected excerpt")
            vm.onInputChanged(TEXT)
            vm.sendDuringRun()
            runCurrent()

            assertThat(vm.uiState.value.messageQueue.single().quotes).containsExactly("the selected excerpt")
            assertThat(vm.uiState.value.pendingQuotes).isEmpty()
        }

    @Test
    fun `quote capture is gated on server version and endpoint`() {
        val gatedOn = ChatUiState(
            gates = FeatureGatesState(backendVersion = "0.8.7"),
            selection = ModelSelectionState(choice = ModelChoice.Raw("anthropic", null)),
        )
        assertThat(gatedOn.quoteCaptureAvailable).isTrue()

        // Pre-0.8.7 servers ignore the field and would silently drop the excerpts; unknown
        // versions fail CLOSED for the same reason.
        assertThat(
            gatedOn.copy(gates = FeatureGatesState(backendVersion = "0.8.6")).quoteCaptureAvailable,
        ).isFalse()
        assertThat(
            gatedOn.copy(gates = FeatureGatesState(backendVersion = null)).quoteCaptureAvailable,
        ).isFalse()
        // Assistants endpoints bypass the server-side merge (web quotesSupported).
        assertThat(
            gatedOn.copy(
                selection = ModelSelectionState(choice = ModelChoice.Raw("assistants", null)),
            ).quoteCaptureAvailable,
        ).isFalse()
    }

    /** A live pause carrying a batched `ask_user_question`, as the SSE stream announces one. */
    private fun pendingBatch(vararg ids: String) = StreamEvent.PendingActionRequested(
        PendingAction(
            actionId = "act_1",
            conversationId = CONVERSATION_ID,
            payload = PendingActionPayload(
                type = PendingActionTypes.ASK_USER_QUESTION,
                // Upstream keeps `question` populated with the first item as a display fallback
                // even on a batch, so a build reading it would see a single-question pause here.
                question = AskUserQuestionRequest(question = "Which one?"),
                questions = ids.map { AskUserQuestionItem(id = it, question = "Which $it?") },
            ),
        ),
    )

    /** The run finishing cleanly, handing back [pendingSteers] it never injected. */
    private fun cleanFinal(pendingSteers: List<PendingSteer> = emptyList()) = StreamEvent.Final(
        requestMessage = null,
        responseMessage = com.garfiec.librechat.core.model.Message(
            messageId = SETTLED_ID,
            conversationId = CONVERSATION_ID,
            text = "done",
            isCreatedByUser = false,
        ),
        conversation = null,
        pendingSteers = pendingSteers,
    )

    private fun duringRunTest(
        preference: DuringRunAction,
        arrange: () -> Unit = {},
        body: suspend TestScope.(ChatViewModel) -> Unit,
    ) = runTest(testDispatcher) {
        arrange()
        every { settingsDataStore.duringRunAction } returns flowOf(preference)
        // Stages the (endpoint, model) `init` applies, so the conversation opens with a real
        // selection rather than waiting on the model pipeline.
        selectionHandoff.put(conversationId = CONVERSATION_ID, choice = ModelChoice.Raw(ENDPOINT, MODEL))
        val vm = newViewModel()
        runCurrent()
        try {
            body(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun newViewModel(): ChatViewModel =
        fixture.build(
            defaultDispatcher = testDispatcher,
            initialConversationId = CONVERSATION_ID,
        )

    private companion object {
        const val CONVERSATION_ID = "conv-1"
        const val ENDPOINT = "anthropic"
        const val MODEL = "claude-haiku-4-5"
        const val TEXT = "Answer only in French."
        const val SETTLED_ID = "assistant-1"
        val STAGED = AttachedFile(uri = "content://a.png", name = "a.png", uploadProgress = 1f, fileId = "file-1")
        val REPORTED_STEER = PendingSteer(steerId = "steer-1", text = TEXT, createdAt = 1L)
        val UPLOADING = AttachedFile(uri = "content://a.pdf", name = "a.pdf", uploadProgress = 0.4f)
    }
}
