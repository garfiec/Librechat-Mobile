package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.garfiec.librechat.core.network.api.ArtifactsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class LiveArtifactsRepositoryTest {
    private val api = mockk<ArtifactsApi>()
    private val config = MutableStateFlow<StartupConfig?>(null)
    private val backend = MutableStateFlow<DetectedBackend?>(null)
    private val account = InMemoryActiveAccountProvider().apply { set(AccountId("server:u1")) }
    private val repository = LiveArtifactsRepositoryImpl(
        api = api,
        configRepository = mockk {
            every { startupConfig } returns config
            every { detectedBackend } returns backend
        },
        activeAccountProvider = account,
        json = Json { ignoreUnknownKeys = true },
    )
    private val ref = ArtifactVersionRef("a1", 3)

    @Test
    fun `live data needs the server's key and a server that is not older`() = runTest {
        assertThat(repository.settings).isNull()
        config.value = StartupConfig(exhibitsLive = LiveSettings(cacheSeconds = 60))
        assertThat(repository.settings?.cacheSeconds).isEqualTo(60)
        backend.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC, null)
        assertThat(repository.settings).isNotNull()
        backend.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL, null)
        assertThat(repository.settings).isNull()
    }

    @Test
    fun `the user is the account's id on the server`() = runTest {
        assertThat(repository.userId()).isEqualTo("u1")
    }

    @Test
    fun `calls end with the status of a refusal, or without one when they break off`() = runTest {
        every { api.liveCalls("a1", 3, any()) } returns flow { throw ApiException(429, "busy") }
        assertThat(repository.calls(ref, emptyList()).toList()).containsExactly(LiveCallEvent.Failed(429))

        every { api.liveCalls("a1", 3, any()) } returns flow {
            emit("""{"user":"u1"}""")
            emit("""{"ind""")
        }
        val events = repository.calls(ref, emptyList()).toList()
        assertThat((events.first() as LiveCallEvent.Line).line.user).isEqualTo("u1")
        assertThat(events.last()).isEqualTo(LiveCallEvent.Failed(null))
    }

    @Test
    fun `only a changed question's refusal brings the new one`() {
        fun refusal(code: String) = Result.Error(
            ApiException(409, code, body = """{"error":{"code":"$code","question":{"user":"u1","stamp":"s2"}}}"""),
        )
        assertThat(refusal("live_changed").changedLiveQuestion()?.stamp).isEqualTo("s2")
        assertThat(refusal("version_conflict").changedLiveQuestion()).isNull()
    }
}
