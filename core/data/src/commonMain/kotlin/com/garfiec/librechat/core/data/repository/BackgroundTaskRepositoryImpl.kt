package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.FeatureSupport
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.background.BackgroundTaskCancelResponse
import com.garfiec.librechat.core.model.background.BackgroundTaskIndex
import com.garfiec.librechat.core.network.api.ConversationsApi
import kotlin.concurrent.Volatile

class BackgroundTaskRepositoryImpl(
    private val conversationsApi: ConversationsApi,
    private val configRepository: ConfigRepository,
) : BackgroundTaskRepository {

    /**
     * Set when a probe 404'd. Its own field rather than a "supported" flag, which would also read
     * false before the first probe and so re-probe on every open. Reset by [clear].
     */
    @Volatile
    private var routeMissingByProbe = false

    @Volatile
    private var generation = 0L

    private fun support(): FeatureSupport = BackendVersion.featureSupport(
        configRepository.detectedBackend.value,
        minVersion = MIN_VERSION,
        landedDate = LANDED_DATE,
    )

    override fun isRuledOutForServer(): Boolean = routeMissingByProbe || support().isRuledOut

    override suspend fun getTasks(conversationId: String): Result<BackgroundTaskIndex?> {
        val gen = generation
        if (isRuledOutForServer()) return Result.Success(null)
        // A 404 from a server the gate already placed as PRESENT is a proxy or deployment oddity,
        // not evidence about the release, so only an unconfirmed server's 404 latches.
        val probing = !support().isPresent
        return when (val result = safeApiCall { conversationsApi.getBackgroundTasks(conversationId) }) {
            is Result.Success -> result
            is Result.Error -> {
                if (probing && (result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND) {
                    if (generation == gen) routeMissingByProbe = true
                    Result.Success(null)
                } else {
                    result
                }
            }
            is Result.Loading -> Result.Loading
        }
    }

    override suspend fun cancel(conversationId: String, taskIds: List<String>?): Result<BackgroundTaskCancelResponse> =
        safeApiCall { conversationsApi.cancelBackgroundTasks(conversationId, taskIds) }

    override fun clear() {
        generation++
        routeMissingByProbe = false
    }

    private companion object {
        const val MIN_VERSION = "0.8.8"

        /**
         * UTC landing day of the routes (e32e6b540ecd) — the landing day, not the day after: a
         * same-day predecessor only repeats a harmless 404. See VERSION_GATES.md.
         */
        const val LANDED_DATE = "2026-09-25"
        const val HTTP_NOT_FOUND = 404
    }
}
