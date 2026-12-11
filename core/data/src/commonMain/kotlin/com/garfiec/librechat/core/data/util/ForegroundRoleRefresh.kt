package com.garfiec.librechat.core.data.util

import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.data.repository.RoleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * Re-reads the signed-in user's role when the app comes back on screen, or when the network returns
 * while it is, at most once a minute: a phone app is resumed after hours rather than reloaded, so an
 * admin's permission change would otherwise wait for the next sign-in. The request also carries any
 * session check (token refresh) a 503 left pending. The start of a session reads the role itself
 * ([RoleFetchSessionTask]), so the first minute after construction is skipped.
 */
class ForegroundRoleRefresh(
    roleRepository: RoleRepository,
    foregroundSignal: ForegroundSignal,
    connectivityObserver: ConnectivityObserver,
    activeAccountProvider: ActiveAccountProvider,
    appScope: CoroutineScope,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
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
                        roleRepository.fetchUserRole()
                    }
                }
        }
    }

    companion object {
        val MIN_INTERVAL_MILLIS = 1.minutes.inWholeMilliseconds
    }
}
