package com.garfiec.librechat.core.network.client

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Raised when a role-permission check refused a request (`403 Forbidden: Insufficient permissions`),
 * with the account the request was sent for: an admin changed the role, so the app re-reads it.
 */
class PermissionDeniedSignal {
    private val denials =
        MutableSharedFlow<String?>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The account id of each refused request; null for one sent without an account. */
    val events: SharedFlow<String?> = denials.asSharedFlow()

    fun report(accountId: String?) {
        denials.tryEmit(accountId)
    }
}
