package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.events.AddEventSourceRequest
import com.garfiec.librechat.core.model.events.AddEventTokenRequest
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventAppInstall
import com.garfiec.librechat.core.model.events.EventConnectionUsage
import com.garfiec.librechat.core.model.events.EventDeadLetterPage
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSetupConnections
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventSources
import com.garfiec.librechat.core.model.events.InstallEventAppRequest
import com.garfiec.librechat.core.model.events.MarkEventConnectionRequest
import com.garfiec.librechat.core.network.api.AgentEventsApi

/** What events arrive from and how they fare (0.9.0-rc1): connections, webhook sources, failed deliveries. Never cached. */
class EventSetupRepository(private val api: AgentEventsApi) {
    suspend fun access(): Result<EventSetupAccess> = safeApiCall { api.setupAccess() }

    suspend fun connections(): Result<EventSetupConnections> = safeApiCall { api.setupConnections() }

    suspend fun install(provider: String): Result<EventAppInstall> =
        safeApiCall { api.installApp(InstallEventAppRequest(provider)) }

    suspend fun usage(id: String): Result<EventConnectionUsage> = safeApiCall { api.connectionUsage(id) }

    suspend fun setSuspended(id: String, suspended: Boolean): Result<EventSetupConnection> = safeApiCall {
        val status = if (suspended) EventSetupConnection.SUSPENDED else EventSetupConnection.ACTIVE
        api.markConnection(id, MarkEventConnectionRequest(status))
    }

    suspend fun remove(connection: EventSetupConnection): Result<Unit> = safeApiCall {
        if (connection.isPersonal) api.removeToken(connection.id) else api.removeConnection(connection.id)
    }

    suspend fun addToken(token: String, name: String?): Result<EventSetupConnection> =
        safeApiCall { api.addToken(AddEventTokenRequest(token = token, name = name)) }

    /** Uses the GitHub account the user signed in to, by its integration id. */
    suspend fun addAccount(integration: String): Result<EventSetupConnection> =
        safeApiCall { api.addToken(AddEventTokenRequest(integration = integration)) }

    suspend fun sources(): Result<EventSources> = safeApiCall { api.sources() }

    suspend fun addSource(name: String): Result<EventSourceSecret> = safeApiCall { api.addSource(AddEventSourceRequest(name)) }

    suspend fun rotateSecret(id: String): Result<EventSourceSecret> = safeApiCall { api.rotateSecret(id) }

    suspend fun retireSecret(id: String): Result<EventSource> = safeApiCall { api.retireSecret(id) }

    suspend fun removeSource(id: String): Result<Unit> = safeApiCall { api.removeSource(id) }

    suspend fun everyonesActivity(before: String?): Result<EventActivityPage> = safeApiCall { api.everyonesActivity(before) }

    suspend fun deadLetters(limit: Int, offset: Int): Result<EventDeadLetterPage> = safeApiCall { api.deadLetters(limit, offset) }

    suspend fun requeueLetter(id: String): Result<Unit> = safeApiCall { api.requeueLetter(id) }

    suspend fun dismissLetter(id: String): Result<Unit> = safeApiCall { api.dismissLetter(id) }
}
