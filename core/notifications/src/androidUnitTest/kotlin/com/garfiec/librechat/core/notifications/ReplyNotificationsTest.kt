package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.conversation.OpenConversationRegistry
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.notifications.NotificationPermissionStatus
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReplyNotificationsTest {

    private val alice = AccountId("server:alice")
    private val notifier = mockk<PlatformNotifier>(relaxed = true)
    private val scheduledOn = MutableStateFlow(true)
    private val attention = MutableStateFlow(0)

    @Test
    fun scheduleAttention_isShownForTheActiveAccount_andClearedWhenScheduledChatsIsOff() = runTest(UnconfinedTestDispatcher()) {
        val preferences = mockk<PreferenceStore> {
            every { observe(AppPreferences.ReplyNotifications) } returns MutableStateFlow(true)
            every { observe(AppPreferences.ScheduledChatNotifications) } returns scheduledOn
        }
        val permission = mockk<NotificationPermission>(relaxed = true) {
            every { status } returns MutableStateFlow(NotificationPermissionStatus.Allowed)
            every { allows(any()) } returns true
        }
        val config = mockk<ConfigRepository> { every { startupConfig } returns MutableStateFlow(StartupConfig()) }
        ReplyNotifications(
            notifier = notifier,
            permission = permission,
            preferences = preferences,
            configRepository = config,
            accounts = InMemoryActiveAccountProvider(AccountState.Resolved(alice)),
            foregroundSignal = ForegroundSignal(),
            openConversation = OpenConversationRegistry(),
            scope = backgroundScope,
            scheduleAttention = attention,
        )

        attention.value = 2
        coVerify { notifier.showAttention(alice, 2, schedulesLink(alice)) }

        scheduledOn.value = false
        coVerify { notifier.showAttention(alice, 0, schedulesLink(alice)) }
    }
}
