package com.garfiec.librechat.core.notifications.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ScheduleWatchList
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.notifications.BalanceRefill
import com.garfiec.librechat.core.notifications.FixedRunQuickDecisions
import com.garfiec.librechat.core.notifications.LiveReplies
import com.garfiec.librechat.core.notifications.NotificationAsk
import com.garfiec.librechat.core.notifications.ReplyNotifications
import com.garfiec.librechat.core.notifications.ReplyReader
import com.garfiec.librechat.core.notifications.ReplyWatcher
import com.garfiec.librechat.core.notifications.ScheduledRunWatcher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import org.koin.core.module.Module
import org.koin.dsl.module

val notificationsModule = module {
    includes(notificationsPlatformModule)
    // Eager: its guards clear stale notifications in a process started only for a background watch.
    single(createdAtStart = true) {
        ReplyNotifications(
            notifier = get(),
            permission = get(),
            preferences = get(),
            configRepository = get(),
            accounts = get(),
            foregroundSignal = get(),
            openConversation = get(),
            scope = get(KoinQualifiers.ApplicationScope),
            scheduleAttention = get<ScheduleWatchList>().attentionCount(),
        )
    }
    single {
        val replyNotifications = get<PreferenceStore>().observe(AppPreferences.ReplyNotifications)
            .stateIn(get(KoinQualifiers.ApplicationScope), SharingStarted.Eagerly, false)
        LiveReplies(keepAlive = get(), replyNotificationsOn = { replyNotifications.value })
    }
    single { NotificationAsk(preferences = get(), permission = get(), configRepository = get()) }
    single { ReplyReader(conversationRepository = get(), messageRepository = get()) }
    single {
        ReplyWatcher(
            chatRepository = get(),
            replyReader = get(),
            accounts = get(),
            notifications = get(),
            configRepository = get(),
        )
    }
    single {
        FixedRunQuickDecisions(scheduleRepository = get(), accounts = get(), notifier = get(), notifications = get())
    }
    // Eager: it re-arms the next schedule check in any process, including one started for a check.
    single(createdAtStart = true) {
        ScheduledRunWatcher(
            scheduleRepository = get(),
            watchList = get(),
            configRepository = get(),
            accounts = get(),
            replyReader = get(),
            notifications = get(),
            scheduler = get(),
            foregroundSignal = get(),
            scope = get(KoinQualifiers.ApplicationScope),
            quickDecisions = get(),
            nextBalanceRefill = {
                get<BalanceStatus>().freshSummary()?.let { summary ->
                    summary.nextRefill?.let { BalanceRefill(it, summary.reset) }
                }
            },
        )
    }
}

/**
 * Binds `PlatformNotifier`, `NotificationPermission`, `ReplyWatchScheduler`, `ScheduleCheckScheduler` and
 * `LiveReplyKeepAlive`.
 */
expect val notificationsPlatformModule: Module
