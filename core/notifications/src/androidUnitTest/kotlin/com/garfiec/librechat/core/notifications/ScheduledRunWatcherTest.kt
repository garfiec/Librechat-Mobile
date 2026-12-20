package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ScheduleWatchList
import com.garfiec.librechat.core.data.datastore.SeenRun
import com.garfiec.librechat.core.data.datastore.WatchedSchedule
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleDisabledReason
import com.garfiec.librechat.core.model.schedule.ScheduleLastRun
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleMcpFailureReason
import com.garfiec.librechat.core.model.schedule.ScheduleMcpOutcome
import com.garfiec.librechat.core.model.schedule.ScheduleMcpStatus
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.ScheduleTarget
import com.garfiec.librechat.core.model.schedule.SkippedServer
import com.garfiec.librechat.core.model.schedule.SkippedServerCause
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ScheduledRunWatcherTest {

    private val alice = AccountId("server:alice")
    private val now = Instant.parse("2026-11-10T09:00:00Z")
    private val daily = ScheduleCadence.structured("daily", hour = 9, minute = 0)

    private fun seen(
        firedAt: String? = "2026-11-09T09:00:00Z",
        status: String? = ScheduleRunStatus.SUCCESS,
        enabled: Boolean = true,
        nextRunAt: String? = null,
        runningSince: Instant? = null,
    ) = WatchedSchedule(
        id = "s1",
        name = "Morning brief",
        enabled = enabled,
        nextRunAt = nextRunAt,
        lastRunFiredAt = firedAt,
        lastRunStatus = status,
        runningSinceMillis = runningSince?.toEpochMilliseconds(),
    )

    private fun server(
        firedAt: String = "2026-11-10T09:00:00Z",
        status: String = ScheduleRunStatus.SUCCESS,
        enabled: Boolean = true,
        disabledReason: String? = null,
    ) = Schedule(
        id = "s1",
        name = "Morning brief",
        cadence = daily,
        enabled = enabled,
        disabledReason = disabledReason,
        lastRun = ScheduleLastRun(conversationId = "c2", status = status, firedAt = firedAt),
    )

    private fun noticesFor(before: WatchedSchedule, after: Schedule) =
        scheduledRunNotices(listOf(before), listOf(after), alice)

    @Test
    fun aNewRun_isAnnouncedByItsOutcome_withItsChat() {
        assertEquals(
            listOf(ScheduledRunNotification(alice, "s1", "Morning brief", "c2", ScheduledRunOutcome.Finished)),
            noticesFor(seen(), server()),
        )
        val failed = noticesFor(seen(), server(status = ScheduleRunStatus.ERROR)).single()
        assertEquals(ScheduledRunOutcome.Failed, failed.outcome)
        assertEquals("c2", failed.conversationId)
        // A run refused before generating has no chat: it opens the Schedules list instead.
        val refusedEarly = server(status = ScheduleRunStatus.ERROR).let { it.copy(lastRun = it.lastRun!!.copy(conversationId = null)) }
        assertNull(noticesFor(seen(), refusedEarly).single().conversationId)
        assertEquals(ScheduledRunOutcome.Failed, noticesFor(seen(), server(status = ScheduleRunStatus.INTERRUPTED)).single().outcome)
        assertEquals(
            ScheduledRunOutcome.SkippedForBalance,
            noticesFor(seen(), server(status = ScheduleRunStatus.SKIPPED_BALANCE)).single().outcome,
        )
    }

    @Test
    fun aRunThatWentWithoutAServer_orHadToolsRefused_saysSo() {
        val run = server().lastRun!!.copy(
            mcp = listOf(
                ScheduleMcpOutcome(server = "github", status = ScheduleMcpStatus.READY),
                ScheduleMcpOutcome(server = "slack", status = ScheduleMcpStatus.REAUTH_REQUIRED, skipped = true),
                ScheduleMcpOutcome(
                    server = "drive",
                    status = ScheduleMcpStatus.PERMISSION_DENIED,
                    reason = ScheduleMcpFailureReason.TOOL_POLICY_DENIED,
                    automaticReplay = false,
                ),
            ),
        )
        val notice = noticesFor(seen(), server().copy(lastRun = run)).single()
        assertEquals(listOf(SkippedServer("slack", SkippedServerCause.SIGN_IN)), notice.skippedServers)
        assertEquals(listOf("drive"), notice.refusedServers)
    }

    @Test
    fun aFixedChatRunPausedForApproval_opensItsReview() {
        val fixed = server(status = ScheduleRunStatus.REQUIRES_ACTION).let {
            it.copy(
                target = ScheduleTarget.FIXED,
                targetConversationId = "fixed-chat",
                lastRun = it.lastRun!!.copy(conversationId = null),
            )
        }
        val notice = noticesFor(seen(), fixed).single()
        assertEquals("fixed-chat", notice.conversationId)
        assertEquals("librechat://schedule-review/s1?conversation=fixed-chat&account=server%3Aalice", notice.link)
        // The same run finishing opens its chat, as any other run does.
        val finishedRun = fixed.copy(lastRun = fixed.lastRun!!.copy(status = ScheduleRunStatus.SUCCESS))
        val finished = noticesFor(seen(), finishedRun)
        assertEquals(false, finished.single().reviewsFixedRun)
    }

    private fun run(id: String, firedAt: String, status: String = ScheduleRunStatus.SUCCESS) =
        ScheduleRunEntry(id = id, scheduleId = "s1", firedAt = firedAt, status = status, conversationId = "c-$id")

    @Test
    fun missedRuns_areTheEndedRunsAfterTheLastOneCounted() {
        val runs = listOf(
            run("r5", "2026-11-10T08:30:00Z", ScheduleRunStatus.STARTED),
            run("r4", "2026-11-10T08:00:00Z", ScheduleRunStatus.ERROR),
            run("r3", "2026-11-10T07:00:00Z", ScheduleRunStatus.REQUIRES_ACTION),
            run("r2", "2026-11-10T06:00:00Z"),
            run("r1", "2026-11-10T05:00:00Z"),
        )

        val failedAt = Instant.parse("2026-11-10T08:00:00Z")
        assertEquals(
            MissedRuns(count = 3, failed = 1, waiting = 1, lastFailedAt = failedAt),
            missedRunsSince(runs, SeenRun("2026-11-10T05:00:00Z", "r1")),
        )
        assertEquals(MissedRuns(count = 4, failed = 1, waiting = 1, lastFailedAt = failedAt), missedRunsSince(runs, SeenRun("", "")))
        assertEquals(MissedRuns(0, 0, 0), missedRunsSince(runs, SeenRun("2026-11-10T08:30:00Z", "r5")))
    }

    @Test
    fun missedRuns_ofOneListedSchedule_areToldUnderItsName() {
        val runs = listOf(run("r2", "2026-11-10T08:00:00Z"), run("r1", "2026-11-10T07:00:00Z"))
        val other = runs +
            ScheduleRunEntry(id = "r0", scheduleId = "s2", firedAt = "2026-11-10T06:30:00Z", status = ScheduleRunStatus.SUCCESS)
        val seen = SeenRun("2026-11-10T06:00:00Z", "r")

        assertEquals("Hourly digest", missedRunsSince(runs, seen, mapOf("s1" to "Hourly digest")).scheduleName)
        assertEquals(null, missedRunsSince(other, seen, mapOf("s1" to "Hourly digest", "s2" to "Weekly")).scheduleName)
        assertEquals(null, missedRunsSince(runs, seen).scheduleName)
    }

    @Test
    fun severalMissedRuns_areToldOnce_besideAPausedSchedule() {
        val finished = ScheduledRunNotification(alice, "s1", "Morning brief", "c2", ScheduledRunOutcome.Finished)
        val paused = ScheduledRunNotification(alice, "s2", "Weekly", null, ScheduledRunOutcome.Paused)

        val told = withMissedRuns(listOf(finished, paused), MissedRuns(3, 1, 0), alice)

        assertEquals(listOf(ScheduledRunOutcome.Paused, ScheduledRunOutcome.Missed), told.map { it.outcome })
        assertEquals("librechat://schedule-runs?account=server%3Aalice", told.last().link)
        assertEquals(listOf(finished), withMissedRuns(listOf(finished), MissedRuns(1, 0, 0), alice))
        assertEquals(listOf(finished), withMissedRuns(listOf(finished), null, alice))
    }

    @Test
    fun aRunAlreadySeen_orStillStarting_orSkippedForOverlap_isNot() {
        assertEquals(emptyList(), noticesFor(seen(firedAt = "2026-11-10T09:00:00Z"), server()))
        assertEquals(emptyList(), noticesFor(seen(), server(status = ScheduleRunStatus.STARTED)))
        assertEquals(emptyList(), noticesFor(seen(), server(status = ScheduleRunStatus.SKIPPED_OVERLAP)))
    }

    @Test
    fun aRunPausedForApproval_isAnnounced_andAgainWhenItFinishes() {
        val paused = noticesFor(seen(), server(status = ScheduleRunStatus.REQUIRES_ACTION))
        assertEquals(ScheduledRunOutcome.NeedsApproval, paused.single().outcome)

        val sameRunFinished = noticesFor(
            seen(firedAt = "2026-11-10T09:00:00Z", status = ScheduleRunStatus.REQUIRES_ACTION),
            server(status = ScheduleRunStatus.SUCCESS),
        )
        assertEquals(ScheduledRunOutcome.Finished, sameRunFinished.single().outcome)
    }

    @Test
    fun theServerPausingASchedule_isAnnouncedInsteadOfItsRun_andOpensTheList() {
        val notices = noticesFor(
            seen(),
            server(status = ScheduleRunStatus.ERROR, enabled = false, disabledReason = ScheduleDisabledReason.TOO_MANY_FAILURES),
        )
        assertEquals(ScheduledRunOutcome.Paused, notices.single().outcome)
        assertNull(notices.single().conversationId)
    }

    @Test
    fun theUserTurningAScheduleOff_isNotAnnounced() {
        assertEquals(emptyList(), noticesFor(seen(firedAt = "2026-11-10T09:00:00Z"), server(enabled = false)))
    }

    @Test
    fun aScheduleSeenForTheFirstTime_isOnlyRecorded() {
        assertEquals(emptyList(), scheduledRunNotices(emptyList(), listOf(server()), alice))
    }

    @Test
    fun theNextCheck_isAMinuteAfterTheEarliestServerRunTime() {
        val schedules = listOf(
            seen(nextRunAt = "2026-11-10T12:00:00Z"),
            seen(nextRunAt = "2026-11-10T10:00:00Z"),
            seen(nextRunAt = "2026-11-10T09:30:00Z", enabled = false),
        )
        assertEquals(Instant.parse("2026-11-10T10:01:00Z"), nextScheduleCheck(schedules, now))
    }

    @Test
    fun aRunGeneratingOrDueButNotStarted_isCheckedAgainSoon_untilItIsTooOld() {
        val generating = seen(nextRunAt = "2026-11-11T09:00:00Z", runningSince = now - 5.minutes)
        assertEquals(now + SETTLE_POLL, nextScheduleCheck(listOf(generating), now))
        assertEquals(now + SETTLE_POLL, nextScheduleCheck(listOf(seen(nextRunAt = "2026-11-10T08:58:00Z")), now))

        val stale = seen(nextRunAt = "2026-11-11T09:00:00Z", runningSince = now - 1.hours)
        assertEquals(Instant.parse("2026-11-11T09:01:00Z"), nextScheduleCheck(listOf(stale), now))
        assertNull(nextScheduleCheck(listOf(seen(nextRunAt = "2026-11-10T07:00:00Z")), now))
    }

    @Test
    fun noScheduleThatWillRun_meansNoCheck() {
        assertNull(nextScheduleCheck(emptyList(), now))
        assertNull(nextScheduleCheck(listOf(seen(nextRunAt = null)), now))
    }

    private val scheduleRepository = mockk<ScheduleRepository>()
    private val watchList = mockk<ScheduleWatchList>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val replyReader = mockk<ReplyReader>()
    private val notifications = mockk<ReplyNotifications>(relaxed = true)
    private val accounts = InMemoryActiveAccountProvider().apply { set(alice) }

    private val foreground = ForegroundSignal()
    private val scheduler = mockk<ScheduleCheckScheduler>(relaxed = true)

    private fun TestScope.watcher(
        schedulesFlag: Boolean,
        stored: List<WatchedSchedule>? = null,
        detected: DetectedBackend? = null,
        refill: BalanceRefill? = null,
    ) = run {
        val config = StartupConfig(interfaceConfig = InterfaceConfig(schedules = JsonPrimitive(schedulesFlag)))
        every { configRepository.startupConfig } returns MutableStateFlow(config)
        every { configRepository.detectedBackend } returns MutableStateFlow(detected)
        coEvery { configRepository.checkBackendVersion() } returns Result.Error(RuntimeException("offline"))
        every { watchList.observe() } returns (stored?.let { flowOf(it) } ?: emptyFlow())
        ScheduledRunWatcher(
            scheduleRepository = scheduleRepository,
            watchList = watchList,
            configRepository = configRepository,
            accounts = accounts,
            replyReader = replyReader,
            notifications = notifications,
            scheduler = scheduler,
            foregroundSignal = foreground,
            scope = backgroundScope,
            clock = object : Clock {
                override fun now() = this@ScheduledRunWatcherTest.now
            },
            nextBalanceRefill = { refill },
        )
    }

    @Test
    fun aRunSkippedForTheBalance_saysWhenItRefills() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(listOf(server(status = ScheduleRunStatus.SKIPPED_BALANCE))))
        val announced = slot<AppNotification>()
        coEvery { notifications.announce(capture(announced)) } returns Unit
        val refill = BalanceRefill(Instant.parse("2026-12-01T00:00:00Z"), reset = true)

        watcher(schedulesFlag = true, refill = refill).check()

        assertEquals(refill, (announced.captured as ScheduledRunNotification).balanceRefill)
    }

    @Test
    fun aCheck_announcesWhatChangedSinceTheStoredList_withThePreview() = runTest {
        // Read before listing: the list itself rewrites what is stored.
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns Result.Success(ScheduleListResponse(listOf(server())))
        coEvery { replyReader.read("c2", alice) } returns FinishedReply("t", "Rain at noon", failed = false, isTemporary = false)
        val announced = slot<AppNotification>()
        coEvery { notifications.announce(capture(announced)) } returns Unit

        watcher(schedulesFlag = true).check()

        coVerifyOrder {
            watchList.snapshot(alice)
            scheduleRepository.listSchedules()
        }
        assertEquals(
            ScheduledRunNotification(alice, "s1", "Morning brief", "c2", ScheduledRunOutcome.Finished, preview = "Rain at noon"),
            announced.captured,
        )
    }

    @Test
    fun comingToTheFront_announcesARunThatEndedWhileAway() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(listOf(server(status = ScheduleRunStatus.ERROR))))
        watcher(schedulesFlag = true)
        runCurrent()

        foreground.set(true)
        runCurrent()

        coVerify { notifications.announce(match { it is ScheduledRunNotification && it.outcome == ScheduledRunOutcome.Failed }) }
    }

    @Test
    fun aCheck_onAServerWithSchedulesOff_forgetsTheList() = runTest {
        watcher(schedulesFlag = false).check()

        coVerify { watchList.clear(alice) }
        coVerify(exactly = 0) { scheduleRepository.listSchedules() }
        coVerify(exactly = 0) { notifications.announce(any()) }
    }

    @Test
    fun aFailedCheck_longPastTheRunTime_triesAgainLater() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen(nextRunAt = "2026-11-10T07:00:00Z"))
        coEvery { scheduleRepository.listSchedules() } returns Result.Error(RuntimeException("502"))

        assertEquals(now + RETRY_AFTER_FAILURE, watcher(schedulesFlag = true).check())
    }

    @Test
    fun twoChecksAtOnce_announceARunOnce() = runTest {
        var stored = listOf(seen())
        coEvery { watchList.snapshot(alice) } answers { stored }
        coEvery { scheduleRepository.listSchedules() } coAnswers {
            delay(100)
            // As the repository does: a successful list rewrites what is stored.
            stored = listOf(seen(firedAt = "2026-11-10T09:00:00Z", status = ScheduleRunStatus.ERROR))
            Result.Success(ScheduleListResponse(listOf(server(status = ScheduleRunStatus.ERROR))))
        }
        val watcher = watcher(schedulesFlag = true)

        launch { watcher.check() }
        launch { watcher.check() }
        testScheduler.advanceUntilIdle()

        coVerify(exactly = 1) { notifications.announce(any()) }
    }

    @Test
    fun comingToTheFront_whileTheServerIsDown_armsTheRetry() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen(nextRunAt = "2026-11-10T07:00:00Z"))
        coEvery { scheduleRepository.listSchedules() } returns Result.Error(RuntimeException("502"))
        watcher(schedulesFlag = true)
        runCurrent()

        foreground.set(true)
        runCurrent()

        coVerify { scheduler.arm(now + RETRY_AFTER_FAILURE) }
    }

    @Test
    fun aStartThatFindsNothingDue_leavesAQueuedCheckAlone() = runTest {
        watcher(schedulesFlag = true, stored = listOf(seen(nextRunAt = "2026-11-10T07:00:00Z")))
        runCurrent()

        coVerify(exactly = 0) { scheduler.arm(any()) }
    }

    @Test
    fun aStartWithARunComing_armsItsCheck() = runTest {
        watcher(schedulesFlag = true, stored = listOf(seen(nextRunAt = "2026-11-10T10:00:00Z")))
        runCurrent()

        coVerify { scheduler.arm(Instant.parse("2026-11-10T10:01:00Z")) }
    }

    @Test
    fun aFailedCheck_moreThan12HoursAfterTheRun_stopsRetrying() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen(nextRunAt = "2026-11-09T20:00:00Z"))
        coEvery { scheduleRepository.listSchedules() } returns Result.Error(RuntimeException("401"))

        assertNull(watcher(schedulesFlag = true).check())
    }

    @Test
    fun aFailedCheck_retriesAMissedRun_beforeAnotherSchedulesLaterRun() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(
            seen(nextRunAt = "2026-11-10T07:00:00Z"),
            seen(nextRunAt = "2026-11-13T09:00:00Z"),
        )
        coEvery { scheduleRepository.listSchedules() } returns Result.Error(RuntimeException("502"))

        assertEquals(now + RETRY_AFTER_FAILURE, watcher(schedulesFlag = true).check())
    }

    private val withHistory = DetectedBackend(version = "0.8.10-rc1", classification = BackendBuildClass.RC)

    @Test
    fun theFirstHistoryRead_onlyRecordsWhereItStands() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(listOf(server(status = ScheduleRunStatus.ERROR))))
        coEvery { watchList.seenRun(alice) } returns null
        coEvery { scheduleRepository.listRunHistory(null, MISSED_RUNS_PAGE) } returns Result.Success(
            ScheduleRunHistory(listOf(run("r2", "2026-11-10T09:00:00Z", ScheduleRunStatus.ERROR), run("r1", "2026-11-10T08:00:00Z"))),
        )

        watcher(schedulesFlag = true, detected = withHistory).check()

        coVerify { watchList.markRunSeen(alice, SeenRun("2026-11-10T09:00:00Z", "r2")) }
        coVerify { notifications.announce(match { it is ScheduledRunNotification && it.outcome == ScheduledRunOutcome.Failed }) }
    }

    @Test
    fun runsMissedWhileAsleep_areToldInOneNotification() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(listOf(server(status = ScheduleRunStatus.ERROR))))
        coEvery { watchList.seenRun(alice) } returns SeenRun("2026-11-10T06:00:00Z", "r1")
        coEvery { scheduleRepository.listRunHistory(null, MISSED_RUNS_PAGE) } returns Result.Success(
            ScheduleRunHistory(
                listOf(
                    run("r3", "2026-11-10T09:00:00Z", ScheduleRunStatus.ERROR),
                    run("r2", "2026-11-10T07:00:00Z"),
                    run("r1", "2026-11-10T06:00:00Z"),
                ),
            ),
        )
        val announced = mutableListOf<AppNotification>()
        coEvery { notifications.announce(capture(announced)) } returns Unit

        watcher(schedulesFlag = true, detected = withHistory).check()

        val told = announced.single() as ScheduledRunNotification
        assertEquals(ScheduledRunOutcome.Missed, told.outcome)
        assertEquals(
            MissedRuns(
                count = 2,
                failed = 1,
                waiting = 0,
                scheduleName = "Morning brief",
                lastFailedAt = Instant.parse("2026-11-10T09:00:00Z"),
            ),
            told.missed,
        )
        coVerify { watchList.markRunSeen(alice, SeenRun("2026-11-10T09:00:00Z", "r3")) }
    }

    @Test
    fun aServerWithoutRunHistory_isNeverAskedForIt() = runTest {
        coEvery { watchList.snapshot(alice) } returns listOf(seen())
        coEvery { scheduleRepository.listSchedules() } returns Result.Success(ScheduleListResponse(listOf(server())))
        coEvery { replyReader.read("c2", alice) } returns FinishedReply("t", "", failed = false, isTemporary = false)

        watcher(schedulesFlag = true).check()

        coVerify(exactly = 0) { scheduleRepository.listRunHistory(any(), any()) }
        coVerify { notifications.announce(match { it is ScheduledRunNotification && it.outcome == ScheduledRunOutcome.Finished }) }
    }
}
