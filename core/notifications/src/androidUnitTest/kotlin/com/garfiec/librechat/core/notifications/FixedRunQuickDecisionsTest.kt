package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.PendingActionPayload
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.core.model.ToolApprovalRequest
import com.garfiec.librechat.core.model.ToolReviewConfig
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FixedRunQuickDecisionsTest {

    private val alice = AccountId("server:alice")
    private val scheduleRepository = mockk<ScheduleRepository>()
    private val notifier = mockk<PlatformNotifier>(relaxed = true)
    private val notifications = mockk<ReplyNotifications>(relaxed = true)

    private fun pause(
        name: String = "list_pull_requests_mcp_github",
        arguments: kotlinx.serialization.json.JsonElement? = buildJsonObject { put("repo", "acme/api") },
        allowed: List<String> = listOf("approve", "reject"),
        source: String? = null,
        calls: Int = 1,
    ) = FixedSchedulePause(
        conversationId = "c1",
        generationCreatedAt = 1L,
        actionId = "a1",
        expiresAt = Long.MAX_VALUE,
        approvalRef = "ref",
        payload = PendingActionPayload(
            type = PendingActionTypes.TOOL_APPROVAL,
            actionRequests = List(calls) { ToolApprovalRequest(name = name, arguments = arguments, toolCallId = "t$it", source = source) },
            reviewConfigs = List(calls) { ToolReviewConfig(toolCallId = "t$it", allowedDecisions = allowed) },
        ),
    )

    @Test
    fun aShortSafeCall_isOfferedWithItsServerToolAndArguments() {
        assertEquals(
            QuickApproval("r1", "t0", tool = "list_pull_requests", server = "github", arguments = "repo: acme/api", canReject = true),
            quickApprovalOf("r1", pause()),
        )
        assertEquals("q", quickApprovalOf("r1", pause(arguments = JsonPrimitive("q"), allowed = listOf("approve")))?.arguments)
        assertEquals(false, quickApprovalOf("r1", pause(allowed = listOf("approve")))?.canReject)
    }

    @Test
    fun anythingThatNeedsReading_isLeftToTheReview() {
        assertNull(quickApprovalOf("r1", pause(calls = 2)))
        assertNull(quickApprovalOf("r1", pause(source = ToolApprovalRequest.SOURCE_LIBRECHAT_CODE)))
        assertNull(quickApprovalOf("r1", pause(allowed = listOf("reject", "edit"))))
        assertNull(quickApprovalOf("r1", pause(arguments = JsonPrimitive("x".repeat(QUICK_APPROVAL_MAX_ARGUMENTS + 1)))))
        assertNull(quickApprovalOf("r1", pause(arguments = buildJsonObject { putJsonObject("nested") { put("a", 1) } })))
    }

    @Test
    fun aTap_takesTheButtonsAwayAtOnce_andARepeatTapOnTheSamePauseIsRefused() {
        val decisions =
            FixedRunQuickDecisions(scheduleRepository, InMemoryActiveAccountProvider(), notifier, notifications)
        val target = QuickDecisionTarget(alice, "s1", "Daily", "c1", "r1", "t0")

        assertTrue(decisions.claim(target))
        verify(exactly = 1) { notifier.cancel(reviewNotificationKey("c1")) }
        assertFalse(decisions.claim(target))
        assertTrue(decisions.claim(target.copy(toolCallId = "t1")))
    }

    @Test
    fun theTarget_roundTripsThroughItsText() {
        val target = QuickDecisionTarget(alice, "s1", "Digest", "c1", "r1", "t0")
        assertEquals(target, QuickDecisionTarget.decode(target.encode()))
        assertNull(QuickDecisionTarget.decode("not json"))
    }

    private fun decisions(
        account: AccountId = alice,
        accounts: InMemoryActiveAccountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(account)),
    ) = FixedRunQuickDecisions(
        scheduleRepository = scheduleRepository,
        accounts = accounts,
        notifier = notifier,
        notifications = notifications,
    )

    @Test
    fun theRunWaitingInTheChat_isFoundAndOffered() = runTest {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns Result.Success(
            ScheduleRunHistory(
                listOf(ScheduleRunEntry(id = "r1", scheduleId = "s1", status = ScheduleRunStatus.REQUIRES_ACTION, conversationId = "c1")),
            ),
        )
        coEvery { scheduleRepository.getFixedRunPause("r1") } returns Result.Success(pause())

        assertEquals("t0", decisions().offerFor("s1", "c1")?.toolCallId)
    }

    @Test
    fun anApprove_rereadsThePause_sendsIt_andRemovesTheNotification() = runTest {
        coEvery { scheduleRepository.getFixedRunPause("r1") } returns Result.Success(pause())
        coEvery { scheduleRepository.resumeFixedRun(any(), any()) } returns Result.Success(Unit)

        assertTrue(decisions().decide(QuickDecisionTarget(alice, "s1", "Digest", "c1", "r1", "t0"), approve = true))

        coVerify { scheduleRepository.resumeFixedRun(any(), listOf(ToolApprovalResolution("t0", "approve"))) }
        verify { notifier.cancel(reviewNotificationKey("c1")) }
    }

    @Test
    fun aDecisionInAColdProcess_waitsForTheAccountToResolve() = runTest {
        coEvery { scheduleRepository.getFixedRunPause("r1") } returns Result.Success(pause())
        coEvery { scheduleRepository.resumeFixedRun(any(), any()) } returns Result.Success(Unit)
        val accounts = InMemoryActiveAccountProvider()

        val target = QuickDecisionTarget(alice, "s1", "Digest", "c1", "r1", "t0")
        val sent = async { decisions(accounts = accounts).decide(target, approve = true) }
        runCurrent()
        accounts.set(alice)

        assertTrue(sent.await())
    }

    @Test
    fun aPauseThatMovedOn_orAnotherAccount_isNotDecided_andSaysSo() = runTest {
        coEvery { scheduleRepository.getFixedRunPause("r1") } returns Result.Success(pause(calls = 2))
        val target = QuickDecisionTarget(alice, "s1", "Digest", "c1", "r1", "t0")

        assertFalse(decisions().decide(target, approve = true))
        assertFalse(decisions(account = AccountId("server:bob")).decide(target, approve = true))

        coVerify(exactly = 0) { scheduleRepository.resumeFixedRun(any(), any()) }
        coVerify(exactly = 2) {
            notifications.announce(match { it is ScheduledRunNotification && it.decisionFailed && it.reviewsFixedRun })
        }
    }
}
