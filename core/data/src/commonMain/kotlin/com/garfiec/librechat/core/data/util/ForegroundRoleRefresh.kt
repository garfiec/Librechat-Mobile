package com.garfiec.librechat.core.data.util

import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.network.client.PermissionDeniedSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Re-reads what can change while the app sleeps — the signed-in user's role and the balance with its
 * next reset — when the app comes back on screen, or when the network returns while it is, at most
 * once a minute: a phone app is resumed after hours rather than reloaded. The role request also carries
 * any session check (token refresh) a 503 left pending. The start of a session reads both itself, so the
 * first minute after construction is skipped. A role-permission 403 ([PermissionDeniedSignal]) on the
 * active account re-reads the role too, at most once a minute on its own clock.
 */
@Suppress("LongParameterList") // one dependency per thing re-read, plus the signals that trigger it
class ForegroundRoleRefresh(
    private val roleRepository: RoleRepository,
    private val balanceStatus: BalanceStatus,
    foregroundSignal: ForegroundSignal,
    connectivityObserver: ConnectivityObserver,
    permissionDeniedSignal: PermissionDeniedSignal,
    activeAccountProvider: ActiveAccountProvider,
    appScope: CoroutineScope,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _reconnecting = MutableStateFlow(false)

    /** True while a refresh on return has been running longer than [BANNER_DELAY_MILLIS]. */
    val reconnecting: StateFlow<Boolean> = _reconnecting.asStateFlow()

    init {
        var last = now()
        appScope.launch {
            combine(foregroundSignal.isForeground, connectivityObserver.isConnected) { foreground, online -> foreground && online }
                .distinctUntilChanged()
                .filter { it }
                .collect {
                    val signedIn = (activeAccountProvider.state.value as? AccountState.Resolved)?.id != null
                    if (signedIn && now() - last >= MIN_INTERVAL_MILLIS) {
                        last = now()
                        refreshOnReturn()
                    }
                }
        }
        var lastDenied: Long? = null
        appScope.launch {
            permissionDeniedSignal.events.collect { accountId ->
                val active = (activeAccountProvider.state.value as? AccountState.Resolved)?.id?.value ?: return@collect
                if (accountId != null && accountId != active) return@collect
                val previous = lastDenied
                if (previous == null || now() - previous >= MIN_INTERVAL_MILLIS) {
                    lastDenied = now()
                    roleRepository.fetchUserRole()
                }
            }
        }
    }

    private suspend fun refreshOnReturn() {
        try {
            coroutineScope {
                val banner = launch {
                    delay(BANNER_DELAY_MILLIS)
                    _reconnecting.value = true
                }
                val role = launch { roleRepository.fetchUserRole() }
                val balance = launch { balanceStatus.refresh() }
                role.join()
                balance.join()
                banner.cancel()
            }
        } finally {
            _reconnecting.value = false
        }
    }

    companion object {
        val MIN_INTERVAL_MILLIS = 1.minutes.inWholeMilliseconds

        /** A refresh quicker than this shows no banner, so a normal resume doesn't flash one. */
        val BANNER_DELAY_MILLIS = 1.seconds.inWholeMilliseconds
    }
}
