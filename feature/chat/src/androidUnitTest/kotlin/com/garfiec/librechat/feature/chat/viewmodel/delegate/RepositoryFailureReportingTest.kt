package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.message
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.PresetRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonHandle
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.PresetPromptHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import java.io.IOException

/** Repository calls that return [Result.Error] rather than throwing must still surface the failure. */
class RepositoryFailureReportingTest {

    @Test
    fun `a failed comparison branch reports the error and keeps the comparison`() {
        val messageRepository = mockk<MessageRepository>()
        coEvery { messageRepository.branchMessage(any(), any(), any()) } returns Result.Error(message = "boom")
        val comparison = ComparisonState(parallelMessageId = "m-parallel")
        val flow = MutableStateFlow(
            ChatUiState(
                conversation = ConversationMetaState(conversationId = "c1"),
                comparisonState = comparison,
            ),
        )
        var reloaded = false
        val delegate = ComparisonModeDelegate(
            handle = ComparisonHandle(ChatStateHandle(flow, CoroutineScope(Dispatchers.Unconfined))),
            messageRepository = messageRepository,
            reloadConversation = { _, _ -> reloaded = true },
            currentModelSpecs = { null },
        )

        delegate.branchFromComparison("agent_secondary____1")

        assertThat(flow.value.error).isEqualTo(ChatNotice.CONTINUE_RESPONSE_FAILED.marker())
        assertThat(flow.value.comparisonState).isEqualTo(comparison)
        assertThat(flow.value.pendingNavigationConversationId).isNull()
        assertThat(reloaded).isFalse()
    }

    @Test
    fun `a failed preset save reports the error`() {
        val presetRepository = mockk<PresetRepository>()
        coEvery { presetRepository.create(any()) } returns Result.Error(message = "boom")
        val flow = MutableStateFlow(ChatUiState())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(
                ChatStateHandle(flow, CoroutineScope(Dispatchers.Unconfined)),
                persistDraft = {},
            ),
            presetRepository = presetRepository,
            promptRepository = mockk<PromptRepository>(relaxed = true),
        )

        delegate.savePreset("My preset")

        assertThat(flow.value.error).isEqualTo(ChatNotice.PRESET_SAVE_FAILED.marker())
    }

    @Test
    fun `a refused live read of an external slash prompt says why and inserts nothing`() {
        mapOf(
            refusal(404, """{"code":"not_found"}""", "Not found") to ChatNotice.PROMPT_NOT_FOUND,
            refusal(404, """{"code":"not_found","message":"Prompt not found in Langfuse"}""") to
                ChatNotice.PROMPT_NOT_FOUND,
            refusal(404, """{"code":"not_available"}""", "Not found") to ChatNotice.PROMPT_SOURCE_OFF,
            refusal(409, """{"code":"source_changed"}""", "Request failed (HTTP 409)") to
                ChatNotice.PROMPT_SOURCE_CHANGED,
            refusal(409, """{"code":"not_configured"}""", "Request failed (HTTP 409)") to
                ChatNotice.PROMPT_SOURCE_CHANGED,
            refusal(502, """{"code":"unauthorized"}""", "Server error. Please try again later.") to
                ChatNotice.PROMPT_SOURCE_CHANGED,
            refusal(422, """{"code":"unsupported_type"}""", "Request failed (HTTP 422)") to
                ChatNotice.PROMPT_RESOLVE_FAILED,
            refusal(502, """{"code":"upstream","status":500}""", "Server error. Please try again later.") to
                ChatNotice.PROMPT_RESOLVE_FAILED,
        ).forEach { (failure, notice) ->
            assertThat(errorAfterSlashPickFailing(failure)).isEqualTo(notice.marker())
        }
    }

    @Test
    fun `a refused live read keeps the server's own sentence, a 401, a 403 and a network failure`() {
        assertThat(errorAfterSlashPickFailing(refusal(429, """{"message":"Too many prompt requests"}""")))
            .isEqualTo("Too many prompt requests")
        assertThat(errorAfterSlashPickFailing(refusal(401, "Unauthorized", "Sign in again to continue.")))
            .isEqualTo("Sign in again to continue.")
        assertThat(errorAfterSlashPickFailing(refusal(403, """{"code":"not_found"}""", "Access denied")))
            .isEqualTo("Access denied")
        assertThat(errorAfterSlashPickFailing(IOException("unreachable")))
            .isEqualTo(FailureKind.Network.message())
    }

    /** A refusal as the HTTP client builds it: [fallback] is its own wording for a body with no message. */
    private fun refusal(status: Int, body: String, fallback: String? = null) = ApiException(
        statusCode = status,
        message = fallback ?: Regex("\"message\":\"([^\"]+)\"").find(body)!!.groupValues[1],
        body = body,
        serverAuthored = fallback == null,
    )

    /** The error shown after picking an external `/` prompt whose live read fails with [failure]. */
    private fun errorAfterSlashPickFailing(failure: Throwable): String? {
        val group = PromptGroup(
            id = "g-1",
            name = "Ext",
            author = "a",
            authorName = "A",
            command = "ext",
            source = "langfuse",
        )
        val promptRepository = mockk<PromptRepository>(relaxed = true)
        every { promptRepository.revision } returns MutableStateFlow(0L)
        coEvery { promptRepository.getAllGroups() } returns Result.Success(listOf(group))
        coEvery { promptRepository.withResolvedText(any()) } returns failure.toSafeError()
        val flow = MutableStateFlow(ChatUiState())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(
                ChatStateHandle(flow, CoroutineScope(Dispatchers.Unconfined)),
                persistDraft = {},
            ),
            presetRepository = mockk<PresetRepository>(relaxed = true),
            promptRepository = promptRepository,
        )
        delegate.loadAvailablePrompts()
        flow.value = flow.value.copy(composer = flow.value.composer.copy(inputText = "/ext"))

        delegate.handleSlashCommand(flow.value.presetPrompts.availablePrompts.single())

        assertThat(flow.value.composer.inputText).isEqualTo("/ext")
        return flow.value.error
    }

    @Test
    fun `a failed preset load is a failure, not no presets, and reopening the picker retries it`() {
        val presetRepository = mockk<PresetRepository>()
        coEvery { presetRepository.getAll(any()) } returns Result.Error(message = "offline")
        val flow = MutableStateFlow(ChatUiState())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(
                ChatStateHandle(flow, CoroutineScope(Dispatchers.Unconfined)),
                persistDraft = {},
            ),
            presetRepository = presetRepository,
            promptRepository = mockk<PromptRepository>(relaxed = true),
        )

        delegate.loadPresets()
        assertThat(flow.value.presetPrompts.presetsLoadFailed).isTrue()

        coEvery { presetRepository.getAll(any()) } returns Result.Success(listOf(Preset(presetId = "p1", title = "Mine")))
        delegate.refreshPresets()

        assertThat(flow.value.presetPrompts.presetsLoadFailed).isFalse()
        assertThat(flow.value.presets.map { it.title }).containsExactly("Mine")
    }

    @Test
    fun `reopening the picker re-reads presets after a successful load`() {
        val presetRepository = mockk<PresetRepository>()
        coEvery { presetRepository.getAll(any()) } returnsMany listOf(
            Result.Success(listOf(Preset(presetId = "p1", title = "Mine"))),
            Result.Success(
                listOf(Preset(presetId = "p1", title = "Mine"), Preset(presetId = "p2", title = "From web")),
            ),
        )
        val flow = MutableStateFlow(ChatUiState())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(
                ChatStateHandle(flow, CoroutineScope(Dispatchers.Unconfined)),
                persistDraft = {},
            ),
            presetRepository = presetRepository,
            promptRepository = mockk<PromptRepository>(relaxed = true),
        )

        delegate.loadPresets()
        delegate.refreshPresets()

        assertThat(flow.value.presets.map { it.title }).containsExactly("Mine", "From web")
        coVerify { presetRepository.getAll(forceRefresh = true) }
    }
}
