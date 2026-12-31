package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventAppInstall
import com.garfiec.librechat.core.model.events.EventConnectionKind
import com.garfiec.librechat.core.model.events.EventConnectionUsage
import com.garfiec.librechat.core.model.events.EventDeadLetterPage
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSetupConnections
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventSources
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.model.integration.IntegrationProviderAccount
import com.garfiec.librechat.core.model.integration.IntegrationProviderInfo
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class EventConnectionsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = mockk<EventSetupRepository>()
    private val automations = mockk<EventAutomationRepository>()
    private val integrations = mockk<IntegrationsRepository> { every { onSignInEnded() } just runs }
    private val userRepository = mockk<UserRepository>()
    private val roleRepository = mockk<RoleRepository> { every { userPermissions } returns MutableStateFlow(null) }
    private val acme = EventSetupConnection(
        id = "c1",
        provider = "github",
        account = EventSetupConnection.Account("1", "acme"),
    )
    private val mona = acme.copy(
        id = "c2",
        account = EventSetupConnection.Account("2", "mona"),
        kind = EventConnectionKind.GITHUB_TOKEN,
        integration = "i1",
    )
    private val source = EventSource("s1", "Build server", url = "https://chat.example.com/s1")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.access() } returns Result.Success(EventSetupAccess(read = true, manage = true, use = true))
        connected(acme)
        coEvery { repository.sources() } returns Result.Success(EventSources(listOf(source), configured = true))
        coEvery { repository.deadLetters(any(), any()) } returns Result.Success(EventDeadLetterPage(total = 2))
        coEvery { automations.list() } returns Result.Success(EventSubscriptionsResponse())
        coEvery { integrations.list() } returns Result.Error(message = "Not found")
        coEvery { userRepository.getUser() } returns Result.Success(User(id = "u1", email = "mona@example.com"))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun connected(vararg connections: EventSetupConnection, tokens: Boolean = false) {
        coEvery { repository.connections() } returns
            Result.Success(EventSetupConnections(connections.toList(), configured = true, tokens = tokens))
    }

    private fun viewModel(config: StartupConfig = StartupConfig(agentEventsEnabled = true)): EventConnectionsViewModel {
        val configRepository = mockk<ConfigRepository> {
            every { startupConfig } returns MutableStateFlow(config)
            every { serverUrl } returns MutableStateFlow("https://chat.example.com/")
        }
        return EventConnectionsViewModel(
            repository, automations, integrations, userRepository, configRepository, mockk(relaxed = true), roleRepository,
        )
    }

    private fun refusal(code: String) = Result.Error(ApiException(400, "", body = """{"code":"$code"}"""))

    @Test
    fun a_server_without_events_or_a_user_without_access_is_told_so() = runTest(dispatcher) {
        assertThat(viewModel(StartupConfig()).uiState.value.notOffered).isTrue()
        coVerify(exactly = 0) { repository.access() }

        coEvery { repository.access() } returns Result.Success(EventSetupAccess())
        assertThat(viewModel().uiState.value.notOffered).isTrue()
        coVerify(exactly = 0) { repository.connections() }
    }

    @Test
    fun a_viewer_reads_no_automations_and_a_user_no_failed_deliveries() = runTest(dispatcher) {
        coEvery { repository.access() } returns Result.Success(EventSetupAccess(read = true, use = false))
        val viewer = viewModel().uiState.value
        assertThat(viewer.usedBy).isNull()
        assertThat(viewer.deadLetters).isEqualTo(2)
        coVerify(exactly = 0) { automations.list() }

        coEvery { repository.access() } returns Result.Success(EventSetupAccess(use = true))
        assertThat(viewModel().uiState.value.deadLetters).isNull()
    }

    @Test
    fun a_connection_finished_in_the_browser_is_announced_on_the_return() = runTest(dispatcher) {
        coEvery { repository.install("github") } returns
            Result.Success(EventAppInstall(url = "https://github.com/apps/x", authorize = "https://github.com/login"))
        val vm = viewModel()

        vm.connect("github", installed = false)
        assertThat(vm.uiState.value.openUrl).isEqualTo("https://github.com/apps/x")
        vm.consumeUrl()

        vm.refresh()
        assertThat(vm.uiState.value.arrived).isNull()
        assertThat(vm.uiState.value.awaiting).isEqualTo("github")

        val personal = acme.copy(id = "c8", kind = "github_token")
        coEvery { repository.addToken("ghp_1", null) } returns Result.Success(personal)
        connected(acme, personal)
        vm.addToken("ghp_1", "") {}
        assertThat(vm.uiState.value.awaiting).isEqualTo("github")

        val new = acme.copy(id = "c9", account = EventSetupConnection.Account("9", "globex"))
        connected(acme, personal, new)
        vm.refresh()
        assertThat(vm.uiState.value.arrived).isEqualTo(new)
        assertThat(vm.uiState.value.awaiting).isNull()

        vm.connect("github", installed = true)
        assertThat(vm.uiState.value.openUrl).isEqualTo("https://github.com/login")
    }

    @Test
    fun only_a_secure_address_is_opened() = runTest(dispatcher) {
        coEvery { repository.install("github") } returns Result.Success(EventAppInstall(url = "javascript:alert(1)"))
        val vm = viewModel()

        vm.connect("github", installed = false)

        assertThat(vm.uiState.value.openUrl).isNull()
        assertThat(vm.uiState.value.awaiting).isNull()
        assertThat(vm.uiState.value.notice?.kind).isEqualTo(Kind.FAILED)
    }

    @Test
    fun a_new_secret_stays_until_it_is_saved() = runTest(dispatcher) {
        val made = EventSourceSecret(source, "whsec_1")
        coEvery { repository.addSource("Build server") } returns Result.Success(made)
        val vm = viewModel()
        var closed = false

        vm.addSource(" Build server ") { closed = true }
        vm.refresh()

        assertThat(closed).isTrue()
        assertThat(vm.uiState.value.secret).isEqualTo(made)
        vm.onSecretSaved()
        assertThat(vm.uiState.value.secret).isNull()
    }

    @Test
    fun a_source_that_may_have_been_made_unseen_says_so() = runTest(dispatcher) {
        val vm = viewModel()
        coEvery { repository.addSource(any()) } returns Result.Error(IOException("timeout"))
        vm.addSource("Build server") {}
        assertThat(vm.uiState.value.formError?.kind).isEqualTo(Kind.SECRET_UNCONFIRMED)

        coEvery { repository.addSource(any()) } returns refusal("CONNECTION_SOURCE_LIMIT")
        vm.addSource("Build server") {}
        assertThat(vm.uiState.value.formError?.kind).isEqualTo(Kind.SOURCE_LIMIT)
        assertThat(vm.uiState.value.isWorking).isFalse()
    }

    @Test
    fun a_replaced_secret_nobody_saw_says_the_old_one_still_works() = runTest(dispatcher) {
        coEvery { repository.rotateSecret("s1") } returns Result.Error(IOException("timeout"))
        val vm = viewModel()
        var answered = false

        vm.rotateSecret(source) { answered = true }

        assertThat(answered).isTrue()
        assertThat(vm.uiState.value.notice?.kind).isEqualTo(Kind.ROTATION_UNCONFIRMED)
    }

    @Test
    fun access_granted_while_the_page_is_open_shows_on_the_return() = runTest(dispatcher) {
        coEvery { repository.access() } returns Result.Success(EventSetupAccess())
        val vm = viewModel()
        assertThat(vm.uiState.value.notOffered).isTrue()

        coEvery { repository.access() } returns Result.Success(EventSetupAccess(use = true))
        vm.refresh()
        assertThat(vm.uiState.value.notOffered).isFalse()
    }

    @Test
    fun a_refused_token_keeps_the_form_open() = runTest(dispatcher) {
        coEvery { repository.addToken("ghp_1", null) } returns refusal("CONNECTION_TOKEN_INVALID")
        val vm = viewModel()
        var closed = false

        vm.addToken(" ghp_1 ", " ") { closed = true }

        assertThat(closed).isFalse()
        assertThat(vm.uiState.value.formError?.kind).isEqualTo(Kind.TOKEN_REFUSED)
    }

    @Test
    fun an_account_signed_in_to_is_used_at_once() = runTest(dispatcher) {
        val launch = McpOAuthLaunch.InApp("GitHub", "https://github.com/login", "https://chat.example.com", emptyList())
        val offer = IntegrationProviderInfo(provider = "github", features = listOf("pulls", "events"))
        val account = IntegrationAccount(
            id = "i1",
            provider = "github",
            account = IntegrationProviderAccount(id = "2", login = "mona"),
            features = mapOf("events" to true),
        )
        connected(acme, tokens = true)
        coEvery { integrations.list() } returns Result.Success(IntegrationList(providers = listOf(offer)))
        coEvery { integrations.connect("github", "GitHub", listOf("events"), any()) } returns Result.Success(launch)
        coEvery { repository.addAccount("i1") } answers {
            connected(acme, mona, tokens = true)
            Result.Success(mona)
        }
        val vm = viewModel()
        assertThat(vm.uiState.value.canSignIn).isTrue()

        vm.signIn()
        assertThat(vm.uiState.value.signIn).isEqualTo(launch)
        coEvery { integrations.list() } returns Result.Success(IntegrationList(listOf(offer), listOf(account)))
        vm.onSignInOutcome(McpOAuthOutcome.Success)

        coVerify(exactly = 1) { repository.addAccount("i1") }
        assertThat(vm.uiState.value.unusedAccounts).isEmpty()
        assertThat(vm.uiState.value.connectionsOf("github")).containsExactly(acme, mona)
    }

    @Test
    fun removing_says_what_stops_and_a_refusal_says_why() = runTest(dispatcher) {
        coEvery { repository.usage("c1") } returns Result.Success(EventConnectionUsage(subscriptions = 3, watches = 1))
        coEvery { repository.remove(acme) } returns refusal("CONNECTION_AUDIT_UNAVAILABLE")
        val vm = viewModel()

        vm.askToRemove(acme)
        assertThat(vm.uiState.value.removal?.usage?.subscriptions).isEqualTo(3)
        vm.confirmRemoval()

        assertThat(vm.uiState.value.removal).isNull()
        assertThat(vm.uiState.value.busyIds).isEmpty()
        assertThat(vm.uiState.value.notice).isEqualTo(EventSetupNotice(Kind.NOT_RECORDED, "github"))
        // The server lists a removed account until its webhooks are gone.
        coEvery { repository.remove(acme) } returns Result.Success(Unit)
        vm.askToRemove(acme)
        vm.confirmRemoval()
        assertThat(vm.uiState.value.setup?.connections).isEmpty()
    }
}
