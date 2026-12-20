package com.garfiec.librechat.core.notifications

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.conversation.OpenConversationRegistry
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.config.replyNotificationSoundAllowed
import com.garfiec.librechat.core.model.config.replyNotificationsAllowed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold

/**
 * Announces replies the user wasn't watching, and keeps the posted ones honest: they are removed
 * when the active account changes (one could otherwise open under the wrong account), when their
 * chat is opened, and when the user turns Replies off. Created at Koin start, so those guards also
 * run in a process the OS started for a background watch, which has no UI.
 */
class ReplyNotifications(
    private val notifier: PlatformNotifier,
    private val permission: NotificationPermission,
    private val preferences: PreferenceStore,
    private val configRepository: ConfigRepository,
    private val accounts: ActiveAccountProvider,
    private val foregroundSignal: ForegroundSignal,
    private val openConversation: OpenConversationRegistry,
    scope: CoroutineScope,
    /** How many of the active account's schedules need attention the user hasn't seen. */
    scheduleAttention: Flow<Int> = emptyFlow(),
) {
    private val _inApp = MutableSharedFlow<AppNotification>(extraBufferCapacity = 4)

    /** What to show as a snackbar: the app is in front, on another screen. */
    val inApp: SharedFlow<AppNotification> = _inApp.asSharedFlow()

    init {
        // Only a move away from a signed-in account: the boot transition out of Warming is often the
        // tap on one of these notifications starting the app.
        accounts.state
            .runningFold(null as AccountState? to null as AccountState?) { (_, last), next -> last to next }
            .onEach { (previous, current) ->
                val left = (previous as? AccountState.Resolved)?.id ?: return@onEach
                if ((current as? AccountState.Resolved)?.id != left) notifier.cancelAll()
            }
            .launchIn(scope)

        combine(foregroundSignal.isForeground, openConversation.openConversationId) { foreground, open ->
            open.takeIf { foreground }
        }
            .distinctUntilChanged()
            .onEach { open -> open?.let(notifier::cancel) }
            .launchIn(scope)

        preferences.observe(AppPreferences.ReplyNotifications)
            .filter { enabled -> !enabled }
            .onEach { notifier.cancelAll(NotificationTopic.Replies) }
            .launchIn(scope)
        preferences.observe(AppPreferences.ScheduledChatNotifications)
            .filter { enabled -> !enabled }
            .onEach { notifier.cancelAll(NotificationTopic.ScheduledChats) }
            .launchIn(scope)

        // The badge follows the active account's count, and the Scheduled chats switch.
        combine(
            scheduleAttention,
            preferences.observe(AppPreferences.ScheduledChatNotifications),
            accounts.state.map { (it as? AccountState.Resolved)?.id },
            permission.status,
        ) { count, enabled, account, _ -> Triple(count, enabled, account) }
            .distinctUntilChanged()
            .onEach { (count, enabled, account) -> showAttention(count, enabled, account ?: return@onEach) }
            .launchIn(scope)
    }

    private suspend fun showAttention(count: Int, enabled: Boolean, account: AccountId) {
        val config = configRepository.startupConfig.value ?: configRepository.fetchStartupConfig().getOrNull()
        val shown = enabled && config != null && config.interfaceConfig.replyNotificationsAllowed &&
            permission.allows(NotificationTopic.ScheduledChats)
        notifier.showAttention(account, if (shown) count else 0, schedulesLink(account))
    }

    suspend fun announce(notification: AppNotification) {
        permission.refresh()
        // A process started just for the watch has no config yet. Without one the server's gate is
        // unknown, and an operator's `false` must win.
        val config = configRepository.startupConfig.value ?: configRepository.fetchStartupConfig().getOrNull()
        when (deliveryOf(notification, deliveryContext(notification, config))) {
            ReplyDelivery.System -> {
                val silent = !config?.interfaceConfig.replyNotificationSoundAllowed
                when (notification) {
                    is ReplyNotification -> notifier.post(notification, notification.link, silent)
                    is ScheduledRunNotification -> notifier.post(notification, notification.link, silent)
                }
            }
            ReplyDelivery.InApp -> _inApp.tryEmit(notification)
            ReplyDelivery.Drop -> Logger.d { "Notification not shown" }
        }
    }

    /**
     * Gives an announced reply its chat's title once the title stream delivers it. Only a system
     * notification is replaced, silently; a snackbar already shown is not repeated.
     */
    suspend fun retitle(notification: ReplyNotification) {
        val config = configRepository.startupConfig.value ?: return
        if (deliveryOf(notification, deliveryContext(notification, config)) != ReplyDelivery.System) return
        notifier.retitle(notification, notification.link)
    }

    private suspend fun deliveryContext(notification: AppNotification, config: StartupConfig?): ReplyDeliveryContext {
        val topic = when (notification) {
            is ReplyNotification -> NotificationTopic.Replies
            is ScheduledRunNotification -> NotificationTopic.ScheduledChats
        }
        return ReplyDeliveryContext(
            activeAccountId = accounts.currentAccountId(),
            foreground = foregroundSignal.isForeground.value,
            openConversationId = openConversation.openConversationId.value,
            enabled = preferences.observe(topic.toggle).first(),
            serverAllows = config != null && config.interfaceConfig.replyNotificationsAllowed,
            systemAllows = permission.allows(topic),
        )
    }
}
