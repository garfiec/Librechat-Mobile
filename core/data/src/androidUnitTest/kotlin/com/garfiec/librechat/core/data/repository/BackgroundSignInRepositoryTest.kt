package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.integration.BackgroundSignInStart
import com.garfiec.librechat.core.network.api.BackgroundSignInApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BackgroundSignInRepositoryTest {

    private val api = mockk<BackgroundSignInApi>()
    private val startupConfig = MutableStateFlow<StartupConfig?>(
        StartupConfig(serverDomain = "https://api.example.com/chat/"),
    )
    private val config = mockk<ConfigRepository> {
        every { serverUrl } returns flowOf("https://typed.example.com")
        every { startupConfig } returns this@BackgroundSignInRepositoryTest.startupConfig
    }
    private val repository = BackgroundSignInRepository(api, config)

    @Test
    fun `a start without the attempt's cookie is a failure, not a page bound to fail`() = runTest {
        coEvery { api.start(any()) } returns (BackgroundSignInStart("https://idp/authorize") to emptyList())
        assertThat(repository.start()).isInstanceOf(Result.Error::class.java)

        coEvery { api.start("/background-sign-in") } returns
            (BackgroundSignInStart("https://idp/authorize") to listOf("background_sign_in=flow"))
        val launch = (repository.start() as Result.Success).data
        assertThat(launch.backgroundReturnPath).isEqualTo("/background-sign-in")
        assertThat(launch.seedCookies).containsExactly("background_sign_in=flow")
        assertThat(launch.serverUrl).isEqualTo("https://typed.example.com")
    }

    @Test
    fun `the web page is on the server's configured address, else the typed one`() = runTest {
        assertThat(repository.webPageUrl()).isEqualTo("https://api.example.com/chat/background-sign-in")
        startupConfig.value = StartupConfig()
        assertThat(repository.webPageUrl()).isEqualTo("https://typed.example.com/background-sign-in")
    }
}
