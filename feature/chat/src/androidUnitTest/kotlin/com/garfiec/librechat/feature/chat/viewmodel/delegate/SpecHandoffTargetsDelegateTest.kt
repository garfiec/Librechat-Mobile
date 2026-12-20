package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpecHandoffTargetsDelegateTest {

    private val repository = mockk<AgentRepository>()

    private fun reply(tool: String) = Message(
        messageId = "m1",
        conversationId = "c1",
        content = listOf(MessageContentPart(type = ContentType.TOOL_CALL, toolCall = AgentToolCall(id = "t1", name = tool))),
    )

    @Test
    fun specs_are_read_only_once_a_reply_hands_off_to_one() = runTest(UnconfinedTestDispatcher()) {
        val target = HandoffTarget(id = "model_spec__abc", name = "Fast model")
        coEvery { repository.getHandoffTargets() } returns Result.Success(listOf(target))
        val messages = MutableStateFlow(listOf(reply("lc_transfer_to_agent_billing")))
        val delegate = SpecHandoffTargetsDelegate(backgroundScope, repository)

        delegate.start(messages)
        coVerify(exactly = 0) { repository.getHandoffTargets() }

        messages.value = listOf(reply("lc_transfer_to_model_spec__abc"))
        messages.value = listOf(reply("lc_transfer_to_model_spec__abc"), reply("web_search"))

        coVerify(exactly = 1) { repository.getHandoffTargets() }
        assertThat(delegate.targets.value).containsExactly(target)
    }
}
