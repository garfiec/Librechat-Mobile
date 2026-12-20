package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.identity.flatMapAccountOrEmpty
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.events.EventWatch
import com.garfiec.librechat.core.network.api.AgentEventsApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The pull requests conversations follow (0.8.10-rc1), shared by the chat's Watching banner and the
 * drawer's row mark. **In memory only**, per account: the server lists them one conversation at a
 * time, so the drawer marks the chats whose list this session has read.
 */
interface EventWatchRepository {
    /** The active account's known watches, by conversation id. */
    val watches: Flow<Map<String, List<EventWatch>>>

    /** Reads [conversationId]'s watches. A 404 (a server without the route) answers none. */
    suspend fun refresh(conversationId: String): Result<List<EventWatch>>

    /** Stops [watchId]. One already gone (404) counts as stopped. */
    suspend fun stop(conversationId: String, watchId: String): Result<Unit>
}

class EventWatchRepositoryImpl(
    private val api: AgentEventsApi,
    private val activeAccountProvider: ActiveAccountProvider,
) : EventWatchRepository {

    private val byAccount = MutableStateFlow<Map<String, Map<String, List<EventWatch>>>>(emptyMap())

    override val watches: Flow<Map<String, List<EventWatch>>> =
        activeAccountProvider.flatMapAccountOrEmpty(emptyMap()) { account ->
            byAccount.map { it[account.value].orEmpty() }.distinctUntilChanged()
        }

    override suspend fun refresh(conversationId: String): Result<List<EventWatch>> {
        val account = activeAccountProvider.currentAccountId()?.value
        val result = safeApiCall { api.watches(conversationId).watches }
        val answered = when {
            result is Result.Success -> result
            result.isNotFound() -> Result.Success(emptyList())
            else -> return result
        }
        if (account != null) record(account, conversationId) { answered.data }
        return answered
    }

    override suspend fun stop(conversationId: String, watchId: String): Result<Unit> {
        val account = activeAccountProvider.currentAccountId()?.value
        val result = safeApiCall { api.stopWatch(watchId) }
        if (result is Result.Error && !result.isNotFound()) return result
        if (account != null) record(account, conversationId) { known -> known.filterNot { it.id == watchId } }
        return Result.Success(Unit)
    }

    private fun record(account: String, conversationId: String, next: (List<EventWatch>) -> List<EventWatch>) {
        byAccount.update { all ->
            val forAccount = all[account].orEmpty()
            val watches = next(forAccount[conversationId].orEmpty())
            all + (account to forAccount + (conversationId to watches))
        }
    }

    private fun Result<*>.isNotFound(): Boolean =
        ((this as? Result.Error)?.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}
