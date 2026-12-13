package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.garfiec.librechat.core.common.identity.deriveServerId
import com.garfiec.librechat.core.data.prefetch.AttachmentWarmer
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ServerStartupConfig
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.LogoConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.google.common.truth.Truth.assertThat
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DeploymentIconSyncTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private val url = "https://chat.example.com"
    private val serverId = deriveServerId(url).value
    private val otherUrl = "https://other.example.org"
    private val currentUrl = MutableStateFlow(url)
    private val config = MutableStateFlow<ServerStartupConfig?>(null)
    private val warmer = mockk<AttachmentWarmer>(relaxed = true)

    private fun withIcon(icon: String?) = StartupConfig(interfaceConfig = InterfaceConfig(logo = LogoConfig(iconUrl = icon)))

    private lateinit var sync: DeploymentIconSync

    private suspend fun TestScope.start(): AccountRoster {
        val roster = AccountRoster(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmpFolder.root, "roster.preferences_pb") },
            Json { ignoreUnknownKeys = true },
        )
        roster.upsertAndActivate(AccountEntry("$serverId:a", url, "Alice", lastActiveAt = 1))
        roster.upsertAndActivate(AccountEntry("$serverId:b", url, "Bob", lastActiveAt = 2))
        roster.upsertAndActivate(AccountEntry("other:c", otherUrl, "Carol", lastActiveAt = 3))
        val configRepository = mockk<ConfigRepository> { every { startupConfigForServer } returns config }
        val serverDataStore = mockk<ServerDataStore> { every { currentUrlFlow } returns currentUrl }
        sync = DeploymentIconSync(configRepository, serverDataStore, roster, warmer, backgroundScope)
        return roster
    }

    private suspend fun AccountRoster.icons() = snapshot().entries.associate { it.displayLabel to it.serverIconUrl }

    @Test
    fun the_server_icon_reaches_every_account_on_that_server_and_is_cached() = runTest(UnconfinedTestDispatcher()) {
        val roster = start()
        config.value = ServerStartupConfig(serverId, withIcon("/images/icon.png"))

        val icon = "https://chat.example.com/images/icon.png"
        assertThat(roster.icons()).containsExactly("Alice", icon, "Bob", icon, "Carol", null)
        coVerify(exactly = 1) { warmer.warm(icon) }
    }

    @Test
    fun a_config_tagged_with_another_server_writes_nothing() = runTest(UnconfinedTestDispatcher()) {
        val roster = start()
        config.value = ServerStartupConfig(deriveServerId(otherUrl).value, withIcon("/icon.png"))

        assertThat(roster.icons().values.toSet()).containsExactly(null)
    }

    @Test
    fun a_withdrawn_or_unsafe_icon_clears_it() = runTest(UnconfinedTestDispatcher()) {
        val roster = start()
        config.value = ServerStartupConfig(serverId, withIcon("https://cdn.example/icon.png"))
        config.value = ServerStartupConfig(serverId, withIcon("javascript:alert(1)"))

        assertThat(roster.icons()["Alice"]).isNull()
    }

    @Test
    fun a_sign_in_that_rewrites_the_entry_gets_the_icon_back() = runTest(UnconfinedTestDispatcher()) {
        val roster = start()
        config.value = ServerStartupConfig(serverId, withIcon("https://cdn.example/icon.png"))
        roster.upsertAndActivate(AccountEntry("$serverId:a", url, "Alice", lastActiveAt = 9))

        assertThat(roster.icons()["Alice"]).isEqualTo("https://cdn.example/icon.png")
    }

    @Test
    fun rewarm_caches_every_account_icon_again() = runTest(UnconfinedTestDispatcher()) {
        val roster = start()
        config.value = ServerStartupConfig(serverId, withIcon("/images/icon.png"))
        roster.updateServerIcon(otherUrl, "https://other.example.org/icon.png")

        sync.rewarm()

        coVerify(exactly = 2) { warmer.warm("https://chat.example.com/images/icon.png") }
        coVerify(exactly = 1) { warmer.warm("https://other.example.org/icon.png") }
    }
}
