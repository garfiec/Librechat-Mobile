package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.FeatureSupport
import com.garfiec.librechat.core.common.di.ioDispatcher
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.exhibits.LiveCallLine
import com.garfiec.librechat.core.model.exhibits.LiveCallRequest
import com.garfiec.librechat.core.model.exhibits.LiveCallsRequest
import com.garfiec.librechat.core.model.exhibits.LiveConsentRequest
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.garfiec.librechat.core.model.exhibits.LiveWithdrawal
import com.garfiec.librechat.core.model.exhibits.WithdrawLiveRequest
import com.garfiec.librechat.core.network.api.ArtifactsApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** What a request for a page's calls brings, in order. */
sealed interface LiveCallEvent {
    /** [size]: characters of the line as it came. */
    data class Line(val line: LiveCallLine, val size: Int) : LiveCallEvent

    /** The request was refused with [status], or broke off when null. Nothing follows. */
    data class Failed(val status: Int?) : LiveCallEvent
}

/** What a live artifact's page may read, and the reading (`exhibits.live`, 0.9.0-rc1). */
interface LiveArtifactsRepository {
    /** Null while the server has live data turned off, or is known to be older than it. */
    val settings: LiveSettings?

    /** Somebody can sign in with a company account on this server. */
    val hasCompanySignIn: Boolean

    /** The server's id of the signed-in user; each answer below names the user it is for. */
    suspend fun userId(): String
    suspend fun question(ref: ArtifactVersionRef): Result<LiveQuestion>

    /** Allows exactly the calls named in [allow]. */
    suspend fun answer(ref: ArtifactVersionRef, stamp: String, allow: List<String>): Result<LiveQuestion>

    /** Takes back what [userId] has allowed for every version. */
    suspend fun withdraw(artifactId: String, userId: String): Result<LiveWithdrawal>

    fun calls(ref: ArtifactVersionRef, calls: List<LiveCallRequest>): Flow<LiveCallEvent>
}

class LiveArtifactsRepositoryImpl(
    private val api: ArtifactsApi,
    private val configRepository: ConfigRepository,
    private val activeAccountProvider: ActiveAccountProvider,
    private val json: Json,
) : LiveArtifactsRepository {
    override val settings: LiveSettings?
        get() {
            val support = BackendVersion.featureSupport(configRepository.detectedBackend.value, MIN_VERSION, LANDED)
            return configRepository.startupConfig.value?.exhibitsLive?.takeIf { support != FeatureSupport.ABSENT }
        }

    override val hasCompanySignIn: Boolean
        get() = configRepository.startupConfig.value?.openidLoginEnabled == true

    /** An account id is `<serverId>:<userKey>`. */
    override suspend fun userId(): String = activeAccountProvider.awaitResolvedAccount().value.substringAfter(':')

    override suspend fun question(ref: ArtifactVersionRef) = safeApiCall { api.liveQuestion(ref.artifactId, ref.version) }

    override suspend fun answer(ref: ArtifactVersionRef, stamp: String, allow: List<String>) =
        safeApiCall { api.answerLiveQuestion(ref.artifactId, ref.version, LiveConsentRequest(stamp, allow)) }

    override suspend fun withdraw(artifactId: String, userId: String) =
        safeApiCall { api.withdrawLiveConsent(artifactId, WithdrawLiveRequest(userId)) }

    override fun calls(ref: ArtifactVersionRef, calls: List<LiveCallRequest>): Flow<LiveCallEvent> =
        api.liveCalls(ref.artifactId, ref.version, LiveCallsRequest(calls))
            .map<String, LiveCallEvent> { LiveCallEvent.Line(json.decodeFromString(LiveCallLine.serializer(), it), it.length) }
            .catch { emit(LiveCallEvent.Failed((it as? ApiException)?.statusCode)) }
            .flowOn(ioDispatcher)

    private companion object {
        const val MIN_VERSION = "0.9.0-rc1"
        const val LANDED = "2026-12-23"
    }
}

/** With a `live_changed` refusal of an answer: what there is to allow now. */
fun Result.Error.changedLiveQuestion(): LiveQuestion? = artifactError()?.takeIf { it.code == "live_changed" }?.question
