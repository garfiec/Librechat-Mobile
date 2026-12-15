package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.datastore.ScheduleWatchList
import com.garfiec.librechat.core.data.datastore.SeenRun
import com.garfiec.librechat.core.data.datastore.WatchedSchedule
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.isSchedulesEnabled
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_LANDED
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_MIN_VERSION
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.ScheduleTarget
import com.garfiec.librechat.core.model.schedule.refusedServers
import com.garfiec.librechat.core.model.schedule.skippedServers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Wakes the app to check the schedules. One pending wake-up: a newer one replaces it. */
interface ScheduleCheckScheduler {
    /**
     * Wakes the app at [at]; null cancels a queued check, except on Android one already due. Leaves
     * a check that is running alone: the job re-arms from [ScheduledRunWatcher.check]'s result when
     * it ends.
     */
    suspend fun arm(at: Instant?)
}

/** A check this long after a schedule's run time, so the server has started it. */
internal val AFTER_DUE: Duration = 1.minutes

/** How often a run that hasn't settled yet is checked again. */
internal val SETTLE_POLL: Duration = 2.minutes

/** A run not settled after this long is left alone: it is not one the user is waiting on. */
internal val SETTLE_WINDOW: Duration = 30.minutes

/** When to try again after a check that couldn't read the server and found nothing due soon. */
internal val RETRY_AFTER_FAILURE: Duration = 30.minutes

/** Failed reads are retried only this long after a run's time: a session expired or a server gone stays failing. */
internal val RETRY_WINDOW: Duration = 12.hours

/**
 * Announces scheduled chats' runs, and the server pausing a schedule, while the app isn't open on
 * them. Reads only the server's own `nextRunAt`, never a time computed here: the server applies the
 * timezone and the cadence, and a local one drifts across DST and edits made on the web.
 *
 * A run is new only against [ScheduleWatchList], which every successful list rewrites, so a run the
 * user has already seen on the Schedules screen is never announced.
 */
class ScheduledRunWatcher(
    private val scheduleRepository: ScheduleRepository,
    private val watchList: ScheduleWatchList,
    private val configRepository: ConfigRepository,
    private val accounts: ActiveAccountProvider,
    private val replyReader: ReplyReader,
    private val notifications: ReplyNotifications,
    private val scheduler: ScheduleCheckScheduler,
    foregroundSignal: ForegroundSignal,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    /** The balance's next refill, read when a run is skipped for the balance. */
    private val nextBalanceRefill: suspend () -> BalanceRefill? = { null },
    /** Offers Approve and Reject on a fixed-chat run's short, safe pause. */
    private val quickDecisions: FixedRunQuickDecisions? = null,
) {
    // One check at a time: two reading the same stored list would both announce the same run.
    private val checking = Mutex()

    init {
        // Arms, never cancels: a retry after a failed check is not in the stored list, and a process
        // started for anything else would drop it. Only a check that read the server cancels.
        watchList.observe()
            .onEach { list -> nextScheduleCheck(list, clock.now())?.let { scheduler.arm(it) } }
            .launchIn(scope)

        // Coming to the front checks: a schedule made on the web is watched from then on, and a run
        // that ended while the app was closed is shown in the app rather than only marked seen. It
        // arms what it returns, as the job does: a failed check's retry is not in the stored list.
        combine(
            foregroundSignal.isForeground,
            configRepository.startupConfig.map { isSchedulesEnabled(it?.interfaceConfig?.schedules) },
            accounts.state.map { (it as? AccountState.Resolved)?.id },
        ) { foreground, enabled, account -> account.takeIf { foreground && enabled } }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { scheduler.arm(check()) }
            .launchIn(scope)
    }

    /** Announces what changed since the stored list, and returns when to check next (null: never). */
    suspend fun check(): Instant? = checking.withLock { checkOnce() }

    private suspend fun checkOnce(): Instant? {
        // A process started just for this check is still loading the account.
        accounts.state.first { it !is AccountState.Warming }
        val account = accounts.currentAccountId() ?: return null
        val config = configRepository.startupConfig.value ?: configRepository.fetchStartupConfig().getOrNull()
        if (config != null && !isSchedulesEnabled(config.interfaceConfig?.schedules)) {
            watchList.clear(account)
            return null
        }
        val after = if (config != null) {
            val before = watchList.snapshot(account)
            scheduleRepository.listSchedules().getOrNull()?.also { listed ->
                if (accounts.currentAccountId() == account) {
                    val notices = scheduledRunNotices(before, listed.schedules, account)
                    val names = listed.schedules.associate { it.id to it.name }
                    withMissedRuns(notices, missedRuns(account, names), account).forEach { announce(it) }
                }
            }
        } else {
            null
        }
        // Offline, the stored list still says a run is due, which checks again soon.
        return if (after == null) fallbackCheck() else nextFromStored()
    }

    /**
     * When to check next without reading the server: the stored list's time or a retry while a run
     * is under [RETRY_WINDOW] old, whichever is sooner. A failed read long past a run's time would
     * otherwise wait for another schedule's run, or stop checking until the app opens.
     */
    suspend fun fallbackCheck(): Instant? {
        val stored = accounts.currentAccountId()?.let { watchList.snapshot(it) } ?: return null
        val now = clock.now()
        return listOfNotNull(nextScheduleCheck(stored, now), retryAfterFailure(stored, now)).minOrNull()
    }

    private suspend fun nextFromStored(): Instant? =
        accounts.currentAccountId()?.let { nextScheduleCheck(watchList.snapshot(it), clock.now()) }

    /**
     * The runs in the history since the last one counted, on a server that keeps one. The first
     * read for an account only records where the history stands, so it never announces the past.
     * Null when the history can't be read: the per-schedule notices stand alone then.
     */
    private suspend fun missedRuns(account: AccountId, names: Map<String, String>): MissedRuns? {
        if (!keepsRunHistory()) return null
        val seen = watchList.seenRun(account)
        val runs = scheduleRepository.listRunHistory(limit = MISSED_RUNS_PAGE).getOrNull()?.runs ?: return null
        if (accounts.currentAccountId() != account) return null
        val newest = runs.firstOrNull()
        watchList.markRunSeen(account, SeenRun(firedAt = newest?.firedAt.orEmpty(), id = newest?.id.orEmpty()))
        return seen?.let { missedRunsSince(runs, it, names) }
    }

    /** A process the OS started for this check hasn't placed the server yet. */
    private suspend fun keepsRunHistory(): Boolean {
        val detected = configRepository.detectedBackend.value
            ?: configRepository.checkBackendVersion().let { configRepository.detectedBackend.value }
        return BackendVersion.supportsFeature(detected, SCHEDULE_RUN_HISTORY_MIN_VERSION, SCHEDULE_RUN_HISTORY_LANDED)
    }

    private suspend fun announce(notice: ScheduledRunNotification) {
        val conversationId = notice.conversationId
        val withPreview = when {
            notice.outcome == ScheduledRunOutcome.Finished && conversationId != null ->
                notice.copy(preview = replyReader.read(conversationId, notice.accountId).preview)
            notice.outcome == ScheduledRunOutcome.SkippedForBalance -> notice.copy(balanceRefill = nextBalanceRefill())
            notice.reviewsFixedRun && conversationId != null && quickDecisions != null ->
                notice.copy(quickApproval = quickDecisions.offerFor(notice.scheduleId, conversationId))
            else -> notice
        }
        notifications.announce(withPreview)
    }
}

/**
 * What changed between the schedules the app last saw and [after]: each new settled or paused run,
 * and each schedule the server turned off (which outranks its run). A schedule seen for the first
 * time is only recorded, so the first list never announces its history.
 */
internal fun scheduledRunNotices(
    before: List<WatchedSchedule>,
    after: List<Schedule>,
    accountId: AccountId,
): List<ScheduledRunNotification> {
    val seen = before.associateBy { it.id }
    return after.mapNotNull { schedule ->
        val last = seen[schedule.id] ?: return@mapNotNull null
        if (last.enabled && !schedule.enabled && schedule.disabledReason != null) {
            return@mapNotNull ScheduledRunNotification(
                accountId = accountId,
                scheduleId = schedule.id,
                name = schedule.name,
                conversationId = null,
                outcome = ScheduledRunOutcome.Paused,
            )
        }
        val run = schedule.lastRun ?: return@mapNotNull null
        val firedAt = run.firedAt ?: return@mapNotNull null
        // A run paused for approval and then finished keeps its firedAt: the status is what moved.
        if (firedAt == last.lastRunFiredAt && run.status == last.lastRunStatus) return@mapNotNull null
        val outcome = when (run.status) {
            ScheduleRunStatus.SUCCESS -> ScheduledRunOutcome.Finished
            ScheduleRunStatus.ERROR, ScheduleRunStatus.INTERRUPTED -> ScheduledRunOutcome.Failed
            ScheduleRunStatus.REQUIRES_ACTION -> ScheduledRunOutcome.NeedsApproval
            ScheduleRunStatus.SKIPPED_BALANCE -> ScheduledRunOutcome.SkippedForBalance
            else -> return@mapNotNull null
        }
        ScheduledRunNotification(
            accountId = accountId,
            scheduleId = schedule.id,
            name = schedule.name,
            // Keyed on the conversation, not the outcome: a failed run that generated keeps its chat,
            // and one refused before generating has none (the Schedules list explains it).
            conversationId = run.conversationId
                ?: schedule.targetConversationId.takeIf {
                    schedule.target == ScheduleTarget.FIXED && outcome == ScheduledRunOutcome.NeedsApproval
                },
            outcome = outcome,
            reviewsFixedRun = schedule.target == ScheduleTarget.FIXED && outcome == ScheduledRunOutcome.NeedsApproval,
            skippedServers = run.skippedServers().map { it.server },
            refusedServers = run.refusedServers(),
        )
    }
}

/** How much history one check reads: a phone asleep longer than this many runs still says "50 runs". */
internal const val MISSED_RUNS_PAGE = 50

/**
 * The runs in [runs] (newest first) after [seen] that have ended or wait on the owner. A run still
 * generating is left to its schedule's own notice, which comes when it ends. [names] are the
 * schedules' names by id: runs that are all one listed schedule's are told under its name.
 */
internal fun missedRunsSince(runs: List<ScheduleRunEntry>, seen: SeenRun, names: Map<String, String> = emptyMap()): MissedRuns {
    val seenAt = seen.firedAt.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val missed = runs
        .takeWhile { run ->
            val at = run.firedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@takeWhile false
            seenAt == null || at > seenAt || (at == seenAt && run.id > seen.id)
        }
        .filter { it.status != ScheduleRunStatus.STARTED }
    val failed = missed.filter { it.status in FAILED_RUNS }
    return MissedRuns(
        count = missed.size,
        failed = failed.size,
        waiting = missed.count { it.status == ScheduleRunStatus.REQUIRES_ACTION },
        scheduleName = missed.map { it.scheduleId }.distinct().singleOrNull()?.let { names[it] }?.takeIf { it.isNotBlank() },
        lastFailedAt = failed.firstOrNull()?.firedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    )
}

private val FAILED_RUNS = setOf(ScheduleRunStatus.ERROR, ScheduleRunStatus.INTERRUPTED, ScheduleRunStatus.REFUSED)

/**
 * Two or more runs since the last check are told in one notification that opens the run history,
 * in place of each schedule's run notice; a schedule the server paused is still told on its own.
 */
internal fun withMissedRuns(
    notices: List<ScheduledRunNotification>,
    missed: MissedRuns?,
    accountId: AccountId,
): List<ScheduledRunNotification> {
    if (missed == null || missed.count < 2) return notices
    return notices.filter { it.outcome == ScheduledRunOutcome.Paused } + ScheduledRunNotification(
        accountId = accountId,
        scheduleId = "",
        name = "",
        conversationId = null,
        outcome = ScheduledRunOutcome.Missed,
        missed = missed,
    )
}

/**
 * When to check next: soon while a run is generating or due but not started (within
 * [SETTLE_WINDOW]), else [AFTER_DUE] past the earliest enabled schedule's `nextRunAt`. Null when no
 * schedule will run.
 */
internal fun nextScheduleCheck(schedules: List<WatchedSchedule>, now: Instant): Instant? =
    schedules.filter { it.enabled }.mapNotNull { schedule ->
        val runningSince = schedule.runningSinceMillis?.let(Instant::fromEpochMilliseconds)
        val due = schedule.nextRunAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        when {
            runningSince != null && now - runningSince < SETTLE_WINDOW -> now + SETTLE_POLL
            due == null -> null
            due > now -> due + AFTER_DUE
            now - due < SETTLE_WINDOW -> now + SETTLE_POLL
            else -> null
        }
    }.minOrNull()

internal fun retryAfterFailure(schedules: List<WatchedSchedule>, now: Instant): Instant? =
    (now + RETRY_AFTER_FAILURE).takeIf {
        schedules.any { schedule ->
            val due = schedule.nextRunAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
            schedule.enabled && due != null && now - due < RETRY_WINDOW
        }
    }
