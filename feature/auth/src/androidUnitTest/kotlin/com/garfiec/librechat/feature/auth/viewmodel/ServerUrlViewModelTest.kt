package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.SavedStateHandle
import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.common.result.CertificateRejectedException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AccountEntry
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.RosterSnapshot
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.gate.GateSignInDetails
import com.garfiec.librechat.core.data.gate.GateSignInResult
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.HeaderWriteResult
import com.garfiec.librechat.core.data.repository.ServerProbeFailure
import com.garfiec.librechat.core.data.repository.ServerRepository
import com.garfiec.librechat.core.data.repository.ServerResolution
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.HeaderRejection
import com.garfiec.librechat.core.model.server.HeaderWriteFailure
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.ui.components.CustomHeaderRow
import com.garfiec.librechat.feature.auth.screen.GatePageSession
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The add-account mode contract: validating a server being ADDED must never touch the live
 * account's state — no global URL write (the bearer-to-wrong-host leak) and no config
 * publish/cache (that's the srv:-key poisoning). In both modes nothing is stored until the server
 * has been found, and what is stored is the address that answered.
 */
@Suppress("LargeClass") // debt: 886-line file
@OptIn(ExperimentalCoroutinesApi::class)
class ServerUrlViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val serverDataStore = mockk<ServerDataStore>(relaxed = true)
    private val serverRepository = mockk<ServerRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val accountSwitcher = mockk<AccountSwitcher>(relaxed = true)
    private val rosterEntries = MutableStateFlow<List<AccountEntry>>(emptyList())
    private val accountRoster = mockk<AccountRoster> { every { entriesFlow() } returns rosterEntries }

    private val pendingUrl = "https://b.example.com"
    private val config = StartupConfig(serverDomain = pendingUrl)

    private val gateAccess = mockk<GateAccess>(relaxed = true)
    private val portal = "https://auth.example.com/?rd=https%3A%2F%2Fb.example.com%2Fapi%2Fconfig&rm=GET"
    private val gateBlock = ServerResolution.Failed(
        Result.Error(AccessGatewayException(portalUrl = portal), "gateway", FailureKind.AccessGateway),
        ServerProbeFailure.AccessGateway,
    )

    private val liveUrl = "https://live.example.com"
    private val liveHeaders = mapOf("CF-Access-Client-Id" to "id-value")

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        GatePageSession.drop()
        // A relaxed default is not HeaderWriteResult.Saved, and Connect stops on anything else —
        // reading it as "the credential never reached disk". Default to a store that works; the
        // tests about failure say so.
        coEvery { serverRepository.setHeaders(any(), any()) } returns HeaderWriteResult.Saved
        // The typed address answers unless a test says otherwise. A relaxed mock can't make up a
        // sealed result.
        coEvery { configRepository.resolveServer(any(), any()) } coAnswers {
            ServerResolution.Resolved(firstArg<List<String>>().first(), config)
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        addAccount: Boolean,
        reauthAccountId: String? = null,
        cleartextBlockedForDomainNames: Boolean = false,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) = ServerUrlViewModel(
        serverDataStore = serverDataStore,
        serverRepository = serverRepository,
        configRepository = configRepository,
        accountSwitcher = accountSwitcher,
        accountRoster = accountRoster,
        savedStateHandle = savedStateHandle,
        addAccount = addAccount,
        reauthAccountId = reauthAccountId,
        cleartextBlockedForDomainNames = cleartextBlockedForDomainNames,
        gateAccess = gateAccess,
        certificateTrust = certificateTrust,
        ioDispatcher = testDispatcher,
    )

    private val certificateTrust = CertificateTrustRegistry()

    @Test
    fun `a typed address and header rows survive process death over the stored server's prefill`() =
        runTest(testDispatcher) {
            coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
            coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders
            val handle = SavedStateHandle()
            val first = createViewModel(addAccount = false, savedStateHandle = handle)
            advanceUntilIdle()
            first.onUrlChanged(pendingUrl)
            first.addHeaderRow()
            first.onHeaderNameChanged(1, "X-Gateway-Key")
            first.onHeaderValueChanged(1, "secret-1")

            val restored = createViewModel(addAccount = false, savedStateHandle = handle.restoredAfterProcessDeath())
            advanceUntilIdle()

            val state = restored.uiState.value
            assertThat(state.url).isEqualTo(pendingUrl)
            assertThat(state.customHeaders).containsExactly(
                CustomHeaderRow("CF-Access-Client-Id", "id-value"),
                CustomHeaderRow("X-Gateway-Key", "secret-1"),
            ).inOrder()
            assertThat(state.showAdvanced).isTrue()

            restored.validateAndConnect()
            advanceUntilIdle()
            coVerify {
                serverRepository.setHeaders(
                    pendingUrl,
                    mapOf("CF-Access-Client-Id" to "id-value", "X-Gateway-Key" to "secret-1"),
                )
            }
        }

    @Test
    fun `a restored removal of every stored header keeps the editor open`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders
        val handle = SavedStateHandle()
        val first = createViewModel(addAccount = false, savedStateHandle = handle)
        advanceUntilIdle()
        first.removeHeaderRow(0)

        val restored = createViewModel(addAccount = false, savedStateHandle = handle.restoredAfterProcessDeath())
        advanceUntilIdle()

        assertThat(restored.uiState.value.customHeaders).isEmpty()
        assertThat(restored.uiState.value.showAdvanced).isTrue()
    }

    @Test
    fun `normal mode does not publish config when detaching the old session fails`() = runTest(testDispatcher) {
        coEvery { accountSwitcher.prepareForSignIn(any()) } throws IllegalStateException("storage unavailable")
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isValidated).isFalse()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.Generic)
        coVerify(exactly = 0) { configRepository.publishStartupConfig(any()) }
        coVerify(exactly = 0) { serverDataStore.setServerUrl(any()) }
    }

    @Test
    fun `add mode starts a pending session and never touches the global URL`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isValidated).isTrue()
        coVerify(exactly = 1) { accountSwitcher.beginAdd(pendingUrl) }
        coVerify(exactly = 1) { accountSwitcher.attachPendingConfig(config) }
        coVerify(exactly = 0) { accountSwitcher.prepareForSignIn(any()) }
        coVerify(exactly = 0) { serverDataStore.setServerUrl(any()) }
        coVerify(exactly = 0) { configRepository.publishStartupConfig(any()) }
    }

    @Test
    fun `signing back in to an account connects to its server on its own, once`() = runTest(testDispatcher) {
        val lanUrl = "http://192.168.1.5:3080"
        coEvery { accountRoster.snapshot() } returns RosterSnapshot(
            listOf(
                AccountEntry("live", liveUrl, "Live", lastActiveAt = 2L),
                AccountEntry("expired", lanUrl, "Expired", lastActiveAt = 1L),
            ),
            activeId = "live",
        )
        val viewModel = createViewModel(addAccount = true, reauthAccountId = "expired")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.url).isEqualTo(lanUrl)
        assertThat(viewModel.uiState.value.isValidated).isTrue()
        coVerify(exactly = 1) { accountSwitcher.beginAdd(lanUrl, null, "expired") }

        viewModel.consumeValidated()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isValidated).isFalse()
    }

    /**
     * `isValidated` is a one-shot navigation signal, and the screen re-fires its navigate effect
     * whenever it re-composes with the flag still set. Since this ViewModel outlives the forward
     * navigation (it sits in the nav back stack), a latched flag would throw the user forward again
     * the moment they pop BACK onto the screen — in add-account mode, an inescapable loop that only
     * force-stopping the app can break.
     */
    @Test
    fun `the validated signal is consumable so back does not bounce forward`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isValidated).isTrue()

        viewModel.consumeValidated()

        assertThat(viewModel.uiState.value.isValidated).isFalse()
    }

    /** Consuming must not wedge the screen: a second Connect has to navigate again. */
    @Test
    fun `connecting again after a consume re-raises the signal`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()
        viewModel.consumeValidated()

        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isValidated).isTrue()
    }

    @Test
    fun `add mode validation failure cancels the pending session and surfaces the error`() =
        runTest(testDispatcher) {
            coEvery { configRepository.resolveServer(any(), any()) } returns
                ServerResolution.Failed(Result.Error(message = "not librechat"), ServerProbeFailure.NotLibreChat)
            val viewModel = createViewModel(addAccount = true)
            advanceUntilIdle()

            viewModel.onUrlChanged(pendingUrl)
            viewModel.validateAndConnect()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isValidated).isFalse()
            assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.NotLibreChat)
            coVerify(exactly = 1) { accountSwitcher.cancelAdd() }
            coVerify(exactly = 0) { accountSwitcher.beginAdd(any(), any()) }
            coVerify(exactly = 0) { accountSwitcher.prepareForSignIn(any()) }
            coVerify(exactly = 0) { serverDataStore.setServerUrl(any()) }
        }

    @Test
    fun `add mode surfaces a beginAdd failure as an error instead of crashing`() = runTest(testDispatcher) {
        coEvery { accountSwitcher.beginAdd(any(), any()) } throws IllegalStateException("no active account")
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isValidated).isFalse()
        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.AddAccountFailed)
    }

    @Test
    fun `normal mode never stores a URL that failed to resolve`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns
            ServerResolution.Failed(Result.Error(message = "nope"), ServerProbeFailure.Unreachable)
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.Unreachable)
        coVerify(exactly = 0) { accountSwitcher.prepareForSignIn(any()) }
        coVerify(exactly = 0) { serverDataStore.setServerUrl(any()) }
        coVerify(exactly = 0) { configRepository.publishStartupConfig(any()) }
        coVerify(exactly = 0) { accountSwitcher.beginAdd(any(), any()) }
    }

    @Test
    fun `each probe failure reaches the screen as its reason, not the repository's sentence`() =
        runTest(testDispatcher) {
            val expected = mapOf(
                ServerProbeFailure.Unreachable to ServerUrlError.Unreachable,
                ServerProbeFailure.Timeout to ServerUrlError.Timeout,
                ServerProbeFailure.Tls to ServerUrlError.Tls(problem = null),
                ServerProbeFailure.Cleartext to ServerUrlError.Cleartext,
                ServerProbeFailure.AccessGateway to ServerUrlError.AccessGateway,
                ServerProbeFailure.NotLibreChat to ServerUrlError.NotLibreChat,
                ServerProbeFailure.ServerError to ServerUrlError.ServerError,
                ServerProbeFailure.RedirectLoop to ServerUrlError.RedirectLoop,
            )
            assertThat(expected.keys + ServerProbeFailure.HttpStatus).containsExactlyElementsIn(ServerProbeFailure.entries)
            val viewModel = createViewModel(addAccount = false)
            advanceUntilIdle()

            for ((reason, error) in expected) {
                coEvery { configRepository.resolveServer(any(), any()) } returns
                    ServerResolution.Failed(Result.Error(message = "An English sentence"), reason)
                viewModel.onUrlChanged(pendingUrl)
                viewModel.validateAndConnect()
                advanceUntilIdle()

                assertWithMessage(reason.name).that(viewModel.uiState.value.error).isEqualTo(error)
            }
        }

    @Test
    fun `a rejected certificate reaches the screen with its cause`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Failed(
            Result.Error(CertificateRejectedException(CertificateProblem.Expired), "An English sentence"),
            ServerProbeFailure.Tls,
        )
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.Tls(CertificateProblem.Expired))
    }

    @Test
    fun `a certificate for another address shows its details and offers that address`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } answers {
            certificateTrust.failed("chat.example.com", 8443, CertificateProblem.WrongHost, listOf(leafNaming("nas.home.lan")))
            ServerResolution.Failed(Result.Error(CertificateRejectedException(CertificateProblem.WrongHost)), ServerProbeFailure.Tls)
        }
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged("https://chat.example.com:8443/librechat")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        val error = viewModel.uiState.value.error as ServerUrlError.Tls
        assertThat(error.certificate?.leaf?.names).containsExactly("nas.home.lan")
        assertThat(error.connectInstead)
            .isEqualTo(AlternateAddress("nas.home.lan", "https://nas.home.lan:8443/librechat"))
    }

    @Test
    fun `a certificate refused after a redirect moves to that server, headers included`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Failed(
            Result.Error(CertificateRejectedException(CertificateProblem.ClientCertificateRequired)),
            ServerProbeFailure.Tls,
            redirectedTo = "https://chat.example.com:8443",
        )
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()
        viewModel.onUrlChanged("https://example.com")
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "X-Gateway-Key")
        viewModel.onHeaderValueChanged(0, "secret-1")

        viewModel.validateAndConnect()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.url).isEqualTo("https://chat.example.com:8443")
        assertThat(state.clientCertEndpoint).isEqualTo("chat.example.com:8443")
        assertThat((state.error as ServerUrlError.Tls).certificate?.endpoint).isEqualTo("chat.example.com:8443")

        viewModel.validateAndConnect()
        advanceUntilIdle()
        coVerify { serverRepository.setHeaders("https://chat.example.com:8443", mapOf("X-Gateway-Key" to "secret-1")) }
    }

    @Test
    fun `an address that redirects to an unreachable one keeps what was typed`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Failed(
            Result.Error(message = "nope"),
            ServerProbeFailure.Unreachable,
            redirectedTo = "https://chat.example.com",
        )
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()
        viewModel.onUrlChanged(pendingUrl)

        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.url).isEqualTo(pendingUrl)
    }

    @Test
    fun `only one plain name other than the host tried is offered instead`() {
        val url = "https://chat.example.com/librechat"
        assertThat(alternateAddress(url, listOf("*.home.lan", "nas.home.lan"))?.url).isEqualTo("https://nas.home.lan/librechat")
        assertThat(alternateAddress(url, listOf("a.home.lan", "b.home.lan"))).isNull()
        assertThat(alternateAddress(url, listOf("CHAT.example.com"))).isNull()
        assertThat(alternateAddress("https://[fd00::1]:8443", listOf("fd00::2"))?.url).isEqualTo("https://[fd00::2]:8443")
    }

    private fun leafNaming(name: String) = CertificateSummary(
        subject = name,
        names = listOf(name),
        issuer = "Home Lab Root",
        notBeforeMillis = 0,
        notAfterMillis = 1,
        sha256 = "AB",
        isAuthority = false,
    )

    @Test
    fun `another HTTP status keeps its own text`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Failed(
            Result.Error(message = "Request failed (HTTP 401)"),
            ServerProbeFailure.HttpStatus,
        )
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.Unlocalized("Request failed (HTTP 401)"))
    }

    @Test
    fun `an address that cleans to nothing asks for a server URL`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged("#x")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.EmptyUrl)
        coVerify(exactly = 0) { configRepository.resolveServer(any(), any()) }
    }

    /** The config's cache key derives from the live URL, so the URL has to be stored first. */
    @Test
    fun `normal mode stores the resolved URL, reseeds config from that server's cache, then publishes its config`() =
        runTest(testDispatcher) {
            val viewModel = createViewModel(addAccount = false)
            advanceUntilIdle()

            viewModel.onUrlChanged(pendingUrl)
            viewModel.validateAndConnect()
            advanceUntilIdle()

            coVerifyOrder {
                configRepository.resolveServer(listOf(pendingUrl), any())
                accountSwitcher.prepareForSignIn(pendingUrl)
                configRepository.reloadForActiveServer()
                configRepository.publishStartupConfig(config)
            }
            assertThat(viewModel.uiState.value.isValidated).isTrue()
        }

    /**
     * Add mode starts empty: the live server is a known-server row instead. Its headers are a
     * credential and must never be read into a screen about a different account.
     */
    @Test
    fun `add mode starts with an empty field and never reads the active server's headers`() =
        runTest(testDispatcher) {
            coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
            coEvery { serverRepository.headersForServer(any()) } returns liveHeaders

            val viewModel = createViewModel(addAccount = true)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.url).isEmpty()
            assertThat(viewModel.uiState.value.customHeaders).isEmpty()
            assertThat(viewModel.uiState.value.showAdvanced).isFalse()
            coVerify(exactly = 0) { serverRepository.headersForServer(any()) }
        }

    /** The same prefill in normal mode DOES restore the headers — that's what makes logout survivable. */
    @Test
    fun `normal mode prefills the saved headers and opens the advanced section`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.customHeaders)
            .containsExactly(CustomHeaderRow("CF-Access-Client-Id", "id-value"))
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()
    }

    /**
     * The probe is the FIRST request to a gateway-protected server, so it is exactly the request that
     * has to already carry the headers. Persisting them in a separate coroutine (or after the probe)
     * would make the first Connect fail and the second succeed — indistinguishable from flakiness.
     */
    @Test
    fun `normal mode persists the headers before probing the server`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        // Padded on purpose: pasting a token out of a dashboard is the likely entry path, and the
        // trailing whitespace must be normalized away before it is persisted.
        viewModel.onHeaderValueChanged(0, "  id-value  ")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerifyOrder {
            serverRepository.setHeaders(pendingUrl, mapOf("CF-Access-Client-Id" to "id-value"))
            configRepository.resolveServer(listOf(pendingUrl), mapOf("CF-Access-Client-Id" to "id-value"))
            accountSwitcher.prepareForSignIn(pendingUrl)
        }
    }

    /** The add session's identity carries the typed headers to sign-in; the store gets them at completion. */
    @Test
    fun `add mode hands typed headers to beginAdd`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        viewModel.onHeaderValueChanged(0, "id-value")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerifyOrder {
            configRepository.resolveServer(listOf(pendingUrl), mapOf("CF-Access-Client-Id" to "id-value"))
            accountSwitcher.beginAdd(pendingUrl, mapOf("CF-Access-Client-Id" to "id-value"))
        }
        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
    }

    /**
     * The single-tap "add another account on the same server" flow: the user taps the live server's
     * known-server row with an empty editor. An empty map means "delete this server's headers" to the
     * store, so a save would wipe the live session's gateway credential.
     */
    @Test
    fun `add mode tapping a signed-in server never writes over its headers`() =
        runTest(testDispatcher) {
            coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders

            val viewModel = createViewModel(addAccount = true)
            advanceUntilIdle()

            viewModel.connectTo(liveUrl)
            advanceUntilIdle()

            coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
            // The stored credential still rides the probe and the pending session.
            coVerify { configRepository.resolveServer(listOf(liveUrl), liveHeaders) }
            coVerify { accountSwitcher.beginAdd(liveUrl) }
        }

    /**
     * The untouched-editor test above only covers a user who never opened Advanced. Touching a row
     * and leaving it blank is the same situation — add mode's editor starts empty *by design*, so it
     * never represented the active server's stored headers and an empty map from it is not a clear.
     * The URL is the active server's, so writing one deletes a live session's credential.
     */
    @Test
    fun `add mode with a touched but blank editor still writes nothing`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(liveUrl)
        viewModel.addHeaderRow()
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
    }

    /**
     * The store is keyed by server and feeds every live request, so a row typed for the live server's
     * address would replace the signed-in account's gateway credential the moment it was written.
     */
    @Test
    fun `add mode keeps typed headers off the live server when the probe fails`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns
            ServerResolution.Failed(Result.Error(message = "unreachable"), ServerProbeFailure.Unreachable)
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(liveUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "X-Typo")
        viewModel.onHeaderValueChanged(0, "stale")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
        coVerify(exactly = 1) { accountSwitcher.cancelAdd() }
    }

    /** Backing out of the add-mode login after a probe that answered must leave the store as it was. */
    @Test
    fun `add mode keeps typed headers off the store when the probe succeeds`() = runTest(testDispatcher) {
        val typed = mapOf("X-Typo" to "stale")
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(liveUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "X-Typo")
        viewModel.onHeaderValueChanged(0, "stale")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
        coVerify { configRepository.resolveServer(listOf(liveUrl), typed) }
        coVerify { accountSwitcher.beginAdd(liveUrl, typed) }
    }

    /**
     * The refusal message tells the user to re-enter the credential, and it renders in the same slot
     * as the load warning that explains why. Leaving it up while they comply means a stale error over
     * valid input, with the explanation suppressed behind it.
     */
    @Test
    fun `editing a row clears a stale store failure`() = runTest(testDispatcher) {
        coEvery { serverRepository.setHeaders(any(), any()) } returns
            HeaderWriteResult.Refused(HeaderWriteFailure.UnverifiedDelete)

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.addHeaderRow()
        viewModel.removeHeaderRow(0)
        viewModel.validateAndConnect()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.headersSaveFailure).isNotNull()

        viewModel.addHeaderRow()

        assertThat(viewModel.uiState.value.headersSaveFailure).isNull()
    }

    /** Same guard pre-login: an editor that never loaded must not be mistaken for a cleared one. */
    @Test
    fun `normal mode with an untouched editor does not rewrite stored headers`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
    }

    /** Clearing every row IS an edit, so it must still reach the store as an empty map. */
    @Test
    fun `removing the last row persists the clear`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.removeHeaderRow(0)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { serverRepository.setHeaders(liveUrl, emptyMap()) }
    }

    /**
     * Both init awaits can outlast the first frame, and `headersForServer` adds a second suspension on
     * the header store's warm-up. A user typing a rotated token in that window must not have it
     * replaced by the stale persisted set.
     */
    @Test
    fun `a late prefill does not clobber rows the user already typed`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders

        val viewModel = createViewModel(addAccount = false)
        // Deliberately NOT advancing to idle — init is still suspended.
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Secret")
        viewModel.onHeaderValueChanged(0, "rotated-secret")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.customHeaders)
            .containsExactly(CustomHeaderRow("CF-Access-Client-Secret", "rotated-secret"))
    }

    /** A reserved name is rejected inline, before any network or storage write. */
    @Test
    fun `a reserved header name blocks the connect entirely`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "Authorization")
        viewModel.onHeaderValueChanged(0, "Basic abc")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.headerError)
            .isEqualTo(HeaderFieldError(index = 0, reason = HeaderRejection.ReservedName))
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()
        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
        coVerify(exactly = 0) { configRepository.resolveServer(any(), any()) }
    }

    /**
     * A probe without the credential comes back as the gateway's own login page, which surfaces as a
     * generic connection error — sending the user to re-check a URL that was never the problem while
     * the token they typed was never stored.
     */
    @Test
    fun `a header write the store refuses stops the connect instead of probing`() = runTest(testDispatcher) {
        coEvery { serverRepository.setHeaders(any(), any()) } returns
            HeaderWriteResult.Refused(HeaderWriteFailure.StorageUnavailable)

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pendingUrl)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        viewModel.onHeaderValueChanged(0, "id-value")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.headersSaveFailure)
            .isEqualTo(HeaderWriteFailure.StorageUnavailable)
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        coVerify(exactly = 0) { configRepository.resolveServer(any(), any()) }
    }

    /**
     * The pre-login twin of the settings editor's refusal. This screen is reached *because* the
     * server is unreachable, so an editor that could not load its credential is the normal case here,
     * not an edge one — and clearing a row in it must not be able to delete the only copy.
     */
    @Test
    fun `a clear the store refuses stops the connect and names the reason`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns null
        coEvery { serverRepository.setHeaders(any(), any()) } returns
            HeaderWriteResult.Refused(HeaderWriteFailure.UnverifiedDelete)

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.addHeaderRow()
        viewModel.removeHeaderRow(0)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.headersSaveFailure)
            .isEqualTo(HeaderWriteFailure.UnverifiedDelete)
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        // Probing anyway would blame the URL for a credential that was never written.
        coVerify(exactly = 0) { configRepository.resolveServer(any(), any()) }
    }

    @Test
    fun `an unreadable store is flagged rather than shown as an empty editor`() = runTest(testDispatcher) {
        coEvery { serverDataStore.awaitBaseUrl() } returns liveUrl
        coEvery { serverRepository.headersForServer(liveUrl) } returns null

        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.headersLoadFailed).isTrue()
        // Expanded, so the warning isn't hidden behind a collapsed section.
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()
    }

    /**
     * The web UI's login redirect, pasted from a browser. Stored as typed it would validate —
     * `/api/config` resolves against the origin — and every hand-built URL would then carry
     * `/login?redirect_to=…` in front of its path. The deployment address is what gets stored and
     * shown.
     */
    @Test
    fun `a pasted web login URL is stored as the deployment address`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged("$pendingUrl/login?redirect_to=%2Fc%2Fnew")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountSwitcher.prepareForSignIn(pendingUrl) }
        // The cleaned address has no path left, so there is nothing to fall back from.
        coVerify(exactly = 1) { configRepository.resolveServer(listOf(pendingUrl), any()) }
        assertThat(viewModel.uiState.value.url).isEqualTo(pendingUrl)
        assertThat(viewModel.uiState.value.isValidated).isTrue()
    }

    /** The http warning's confirm path goes through the same cleaning as the main path. */
    @Test
    fun `confirming an http URL cleans it the same way`() = runTest(testDispatcher) {
        val httpUrl = "http://10.0.0.5:3080"
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged("$httpUrl/c/new")
        viewModel.validateAndConnect()
        assertThat(viewModel.uiState.value.showHttpWarning).isTrue()
        viewModel.confirmHttpConnection()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountSwitcher.prepareForSignIn(httpUrl) }
        assertThat(viewModel.uiState.value.url).isEqualTo(httpUrl)
    }

    @Test
    fun `where cleartext to a domain name is blocked, an http domain is refused before the prompt`() =
        runTest(testDispatcher) {
            val viewModel = createViewModel(addAccount = false, cleartextBlockedForDomainNames = true)
            advanceUntilIdle()

            viewModel.onUrlChanged("http://chat.example.com:3080")
            viewModel.validateAndConnect()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.showHttpWarning).isFalse()
            assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.Cleartext)
            coVerify(exactly = 0) { configRepository.resolveServer(any(), any()) }
        }

    @Test
    fun `where cleartext to a domain name is blocked, a local http address still gets the prompt`() =
        runTest(testDispatcher) {
            val viewModel = createViewModel(addAccount = false, cleartextBlockedForDomainNames = true)
            advanceUntilIdle()

            for (url in listOf("http://192.168.1.5:3080", "http://nas", "http://nas.local:3080", "http://[fd00::1]:3080")) {
                viewModel.dismissHttpWarning()
                viewModel.onUrlChanged(url)
                viewModel.validateAndConnect()

                assertWithMessage(url).that(viewModel.uiState.value.showHttpWarning).isTrue()
                assertWithMessage(url).that(viewModel.uiState.value.error).isNull()
            }
        }

    @Test
    fun `where cleartext is allowed, an http domain gets the prompt`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged("http://chat.example.com:3080")
        viewModel.validateAndConnect()

        assertThat(viewModel.uiState.value.showHttpWarning).isTrue()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `a dotted DNS name other than local is a qualified domain name, an address or bare name is not`() {
        val qualified = listOf(
            "http://chat.example.com", "http://librechat.lan:3080", "http://host.home.arpa/librechat",
            "http://user@chat.example.com", "http://CHAT.Example.COM.", "http://box.tail1234.ts.net:8080",
        )
        val notQualified = listOf(
            "http://192.168.1.5", "http://10.0.0.5:3080", "http://[::1]:3080", "http://[fd00::1]",
            "http://nas", "http://nas:3080", "http://nas.local", "http://NAS.LOCAL.:3080", "http://localhost",
        )
        for (url in qualified) assertWithMessage(url).that(hostIsQualifiedDomainName(url)).isTrue()
        for (url in notQualified) assertWithMessage(url).that(hostIsQualifiedDomainName(url)).isFalse()
    }

    // --- Subpath or origin ----------------------------------------------------------------------

    private val origin = "https://example.com"
    private val pastedPage = "https://example.com/some/page"
    private val typedHeaders = mapOf("CF-Access-Client-Id" to "id-value")

    private fun originAnswers() {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Resolved(origin, config)
    }

    @Test
    fun `an address with a path offers the origin as the fallback candidate`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pastedPage)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { configRepository.resolveServer(listOf(pastedPage, origin), any()) }
    }

    /** A deployment under a path is a different server from its host; it answered, so it stays. */
    @Test
    fun `a subpath that answers is stored as typed`() = runTest(testDispatcher) {
        val subpath = "https://example.com/librechat"
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(subpath)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountSwitcher.prepareForSignIn(subpath) }
        assertThat(viewModel.uiState.value.url).isEqualTo(subpath)
    }

    @Test
    fun `when only the origin answers, the origin is stored and shown`() = runTest(testDispatcher) {
        originAnswers()
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pastedPage)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountSwitcher.prepareForSignIn(origin) }
        coVerify(exactly = 0) { accountSwitcher.prepareForSignIn(pastedPage) }
        coVerify(exactly = 0) { serverDataStore.setServerUrl(pastedPage) }
        assertThat(viewModel.uiState.value.url).isEqualTo(origin)
        assertThat(viewModel.uiState.value.isValidated).isTrue()
    }

    /**
     * The serverId that keys gateway headers hashes the stored URL. Left under the typed address, the
     * credential would be filed under a server the app never contacts, and every request after the
     * probe would go out without it.
     */
    @Test
    fun `typed headers follow the origin into the add session`() = runTest(testDispatcher) {
        originAnswers()
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.onUrlChanged(pastedPage)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        viewModel.onHeaderValueChanged(0, "id-value")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerifyOrder {
            configRepository.resolveServer(listOf(pastedPage, origin), typedHeaders)
            accountSwitcher.beginAdd(origin, typedHeaders)
        }
        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
    }

    /** Headers stored earlier under the typed address are carried to the probe, and to the origin. */
    @Test
    fun `stored headers for the typed address ride the probe`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(pastedPage) } returns typedHeaders
        originAnswers()
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pastedPage)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        coVerify(exactly = 1) { configRepository.resolveServer(any(), typedHeaders) }
        coVerify(exactly = 1) { serverRepository.setHeaders(origin, typedHeaders) }
        // Not this attempt's to delete: the entry may belong to another account's server.
        coVerify(exactly = 0) { serverRepository.setHeaders(pastedPage, any()) }
    }

    @Test
    fun `a refused re-key stops before anything is stored`() = runTest(testDispatcher) {
        coEvery { serverRepository.setHeaders(origin, any()) } returns
            HeaderWriteResult.Refused(HeaderWriteFailure.StorageUnavailable)
        originAnswers()
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()

        viewModel.onUrlChanged(pastedPage)
        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        viewModel.onHeaderValueChanged(0, "id-value")
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.headersSaveFailure).isEqualTo(HeaderWriteFailure.StorageUnavailable)
        assertThat(viewModel.uiState.value.isValidated).isFalse()
        coVerify(exactly = 0) { accountSwitcher.prepareForSignIn(any()) }
        coVerify(exactly = 0) { serverDataStore.setServerUrl(any()) }
    }

    @Test
    fun `known servers group accounts by server, most recently used first`() {
        val servers = knownServersOf(
            listOf(
                entry("a", "https://chat.example.com", lastActiveAt = 10),
                entry("b", "https://host.example.net/librechat/", lastActiveAt = 30),
                entry("c", "https://chat.example.com", lastActiveAt = 50),
            ),
        )

        assertThat(servers).containsExactly(
            KnownServer("https://chat.example.com", "chat.example.com", "chat.example.com", accountCount = 2),
            KnownServer(
                "https://host.example.net/librechat/",
                "host.example.net/librechat",
                "host.example.net",
                accountCount = 1,
            ),
        ).inOrder()
    }

    @Test
    fun `known servers follow the roster`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = false)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.knownServers).isEmpty()

        rosterEntries.value = listOf(entry("a", liveUrl, lastActiveAt = 1))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.knownServers.map { it.url }).containsExactly(liveUrl)
    }

    @Test
    fun `a known server tap drops rows typed for another server`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(liveUrl) } returns liveHeaders
        val viewModel = createViewModel(addAccount = true)
        advanceUntilIdle()

        viewModel.addHeaderRow()
        viewModel.onHeaderNameChanged(0, "CF-Access-Client-Id")
        viewModel.onHeaderValueChanged(0, "other-server-token")
        viewModel.connectTo(liveUrl)
        advanceUntilIdle()

        coVerify(exactly = 0) { serverRepository.setHeaders(any(), any()) }
        coVerify { configRepository.resolveServer(listOf(liveUrl), liveHeaders) }
        assertThat(viewModel.uiState.value.customHeaders).isEmpty()
    }

    private fun entry(id: String, serverUrl: String, lastActiveAt: Long) =
        AccountEntry(accountId = id, serverUrl = serverUrl, displayLabel = id, lastActiveAt = lastActiveAt)

    @Test
    fun `a one-tap known server leaves no typed header rows to restore`() = runTest(testDispatcher) {
        val handle = SavedStateHandle()
        val first = createViewModel(addAccount = true, savedStateHandle = handle)
        first.addHeaderRow()
        first.onHeaderNameChanged(0, "X-Gateway-Key")
        first.onHeaderValueChanged(0, "for-another-server")
        first.connectTo(liveUrl)
        advanceUntilIdle()

        val restored = createViewModel(addAccount = true, savedStateHandle = handle.restoredAfterProcessDeath())
        advanceUntilIdle()

        assertThat(restored.uiState.value.url).isEqualTo(liveUrl)
        assertThat(restored.uiState.value.customHeaders).isEmpty()
    }

    @Test
    fun `a forward-auth gate shows the gate instead of an error`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns gateBlock
        coEvery { gateAccess.offersBrowserSignIn(portal) } returns true
        val viewModel = createViewModel(addAccount = false)

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isNull()
        assertThat(state.gate?.portalHost).isEqualTo("auth.example.com")
        assertThat(state.gate?.isAuthelia).isTrue()
        assertThat(state.gate?.browserSignIn).isTrue()
    }

    @Test
    fun `signing in to the gate connects again and goes on to sign-in`() = runTest(testDispatcher) {
        var gateSignedIn = false
        coEvery { configRepository.resolveServer(any(), any()) } coAnswers {
            if (gateSignedIn) ServerResolution.Resolved(pendingUrl, config) else gateBlock
        }
        coEvery { gateAccess.offersBrowserSignIn(portal) } returns true
        coEvery { gateAccess.signIn(pendingUrl, portal, "switchboard") } coAnswers {
            gateSignedIn = true
            GateSignInResult.Success
        }
        val viewModel = createViewModel(addAccount = false)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        viewModel.signInToGate()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate).isNull()
        assertThat(viewModel.uiState.value.isValidated).isTrue()
    }

    @Test
    fun `an unknown client opens Advanced and the typed client id is used next time`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns gateBlock
        coEvery { gateAccess.offersBrowserSignIn(portal) } returns true
        coEvery { gateAccess.signIn(pendingUrl, portal, any()) } returns GateSignInResult.Cancelled
        coEvery { gateAccess.signIn(pendingUrl, portal, "switchboard") } returns
            GateSignInResult.UnknownClient("switchboard")
        val viewModel = createViewModel(addAccount = false)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        viewModel.signInToGate()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate?.problem).isEqualTo(GateProblem.UnknownClient("switchboard"))
        assertThat(viewModel.uiState.value.showAdvanced).isTrue()

        viewModel.onGateClientIdChanged("librechat-mobile")
        viewModel.signInToGate()
        advanceUntilIdle()
        coVerify { gateAccess.signIn(pendingUrl, portal, "librechat-mobile") }
    }

    @Test
    fun `a gate with no OAuth provider signs in on its page`() = runTest(testDispatcher) {
        var gateSignedIn = false
        coEvery { configRepository.resolveServer(any(), any()) } coAnswers {
            if (gateSignedIn) ServerResolution.Resolved(pendingUrl, config) else gateBlock
        }
        coEvery { gateAccess.offersBrowserSignIn(portal) } returns false
        coEvery { gateAccess.savePageSignIn(pendingUrl, portal, "authelia_session=s1") } coAnswers {
            gateSignedIn = true
        }
        val viewModel = createViewModel(addAccount = false)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        viewModel.signInToGate()
        assertThat(viewModel.uiState.value.gate?.pageSignIn).isTrue()
        coVerify(exactly = 0) { gateAccess.signIn(any(), any(), any()) }

        viewModel.onGatePageSignedIn("authelia_session=s1")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isValidated).isTrue()
    }

    /** Authelia answers a revoked token with a bare 407; the portal comes from the stored sign-in. */
    @Test
    fun `a refused stored gate token shows the gate it was signed in at`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns ServerResolution.Failed(
            Result.Error(AccessGatewayException(), "gateway", FailureKind.AccessGateway),
            ServerProbeFailure.AccessGateway,
        )
        coEvery { gateAccess.signInDetails(pendingUrl) } returns
            GateSignInDetails(portal, "switchboard", usesBrowserSignIn = true)
        val viewModel = createViewModel(addAccount = false)

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate?.portalHost).isEqualTo("auth.example.com")
        assertThat(viewModel.uiState.value.error).isNull()
    }

    /** Back from a sign-in screen the gate refused; on an expiry this ViewModel is created on return. */
    @Test
    fun `reconnecting for the gate waits for the stored address and shows its gate`() = runTest(testDispatcher) {
        val stored = CompletableDeferred<String>()
        coEvery { serverDataStore.awaitBaseUrl() } coAnswers { stored.await() }
        coEvery { configRepository.resolveServer(any(), any()) } returns gateBlock
        val viewModel = createViewModel(addAccount = false)

        viewModel.reconnectForGate()
        advanceUntilIdle()
        stored.complete(pendingUrl)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate?.serverUrl).isEqualTo(pendingUrl)
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `reconnecting for the gate in add mode shows the gate for the validated address`() = runTest(testDispatcher) {
        val viewModel = createViewModel(addAccount = true)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()
        viewModel.consumeValidated()
        coEvery { configRepository.resolveServer(any(), any()) } returns gateBlock

        viewModel.reconnectForGate()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate?.serverUrl).isEqualTo(pendingUrl)
        assertThat(viewModel.uiState.value.isValidated).isFalse()
    }

    private val accessLogin =
        "https://team.cloudflareaccess.com/cdn-cgi/access/login/b.example.com?kid=k&redirect_url=%2Fapi%2Fconfig&meta=m"

    private fun accessBlock(portalUrl: String? = accessLogin) = ServerResolution.Failed(
        Result.Error(
            AccessGatewayException(portalUrl = portalUrl, signInAtServer = true),
            "gateway",
            FailureKind.AccessGateway,
        ),
        ServerProbeFailure.AccessGateway,
    )

    /**
     * Cloudflare Access is signed in to on the server's own address, which Access redirects to a login
     * URL it mints per request; the login URL from the rejection only names where.
     */
    @Test
    fun `Cloudflare Access signs in on the server's page and stores the refused address as where to sign in`() =
        runTest(testDispatcher) {
            var gateSignedIn = false
            coEvery { serverRepository.headersForServer(pendingUrl) } returns null
            coEvery { configRepository.resolveServer(any(), any()) } coAnswers {
                if (gateSignedIn) ServerResolution.Resolved(pendingUrl, config) else accessBlock()
            }
            coEvery { gateAccess.savePageSignIn(pendingUrl, "$pendingUrl/api/config", "CF_Authorization=jwt") } coAnswers {
                gateSignedIn = true
            }
            val viewModel = createViewModel(addAccount = false)
            viewModel.onUrlChanged(pendingUrl)
            viewModel.validateAndConnect()
            advanceUntilIdle()

            val gate = viewModel.uiState.value.gate
            assertThat(viewModel.uiState.value.error).isNull()
            assertThat(gate?.portalHost).isEqualTo("team.cloudflareaccess.com")
            assertThat(gate?.portalUrl).isEqualTo("$pendingUrl/api/config")
            assertThat(gate?.browserSignIn).isFalse()
            coVerify(exactly = 0) { gateAccess.offersBrowserSignIn(any()) }

            viewModel.signInToGate()
            assertThat(viewModel.uiState.value.gate?.pageSignIn).isTrue()
            // What the page does as it finishes.
            GatePageSession.keep(pendingUrl)
            viewModel.onGatePageSignedIn("CF_Authorization=jwt")
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isValidated).isTrue()
            // The page's provider session stays for the server's SSO, which follows.
            coVerify(exactly = 1) { accountSwitcher.prepareForSignIn(pendingUrl, keepWebSession = true) }
        }

    @Test
    fun `a bare Cloudflare Access challenge shows the server as where to sign in`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(pendingUrl) } returns null
        coEvery { configRepository.resolveServer(any(), any()) } returns accessBlock(portalUrl = null)
        val viewModel = createViewModel(addAccount = false)

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate?.portalHost).isEqualTo("b.example.com")
        assertThat(viewModel.uiState.value.gate?.portalUrl).isEqualTo("$pendingUrl/api/config")
    }

    @Test
    fun `a header that is not an Access credential still offers the Access sign-in`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(pendingUrl) } returns mapOf("X-Api-Key" to "k")
        coEvery { configRepository.resolveServer(any(), any()) } returns accessBlock()
        val viewModel = createViewModel(addAccount = false)

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.gate?.portalUrl).isEqualTo("$pendingUrl/api/config")
    }

    /** The server's own sign-in never comes, so the provider session the page left must not stay. */
    @Test
    fun `a reconnect that fails after the page sign-in clears its provider session`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(pendingUrl) } returns null
        coEvery { configRepository.resolveServer(any(), any()) } returns accessBlock()
        val viewModel = createViewModel(addAccount = false)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()
        var cleared = false
        // What the page does as it finishes.
        GatePageSession.keep(pendingUrl) { cleared = true }

        viewModel.onGatePageSignedIn("CF_Authorization=jwt")
        advanceUntilIdle()

        assertThat(cleared).isTrue()
        assertThat(GatePageSession.take(pendingUrl)).isFalse()
    }

    /** A service token the gateway refuses is fixed in the headers, as before page sign-in existed. */
    @Test
    fun `Cloudflare Access refusing gateway headers stays an error about them`() = runTest(testDispatcher) {
        coEvery { serverRepository.headersForServer(pendingUrl) } returns liveHeaders
        coEvery { configRepository.resolveServer(any(), any()) } returns accessBlock()
        val viewModel = createViewModel(addAccount = false)

        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gate).isNull()
        assertThat(viewModel.uiState.value.error).isEqualTo(ServerUrlError.AccessGateway)
    }

    @Test
    fun `editing the address drops the gate`() = runTest(testDispatcher) {
        coEvery { configRepository.resolveServer(any(), any()) } returns gateBlock
        val viewModel = createViewModel(addAccount = false)
        viewModel.onUrlChanged(pendingUrl)
        viewModel.validateAndConnect()
        advanceUntilIdle()

        viewModel.onUrlChanged("https://c.example.com")

        assertThat(viewModel.uiState.value.gate).isNull()
    }

    private fun SavedStateHandle.restoredAfterProcessDeath(): SavedStateHandle =
        SavedStateHandle(keys().associateWith<String, Any?> { this[it] })
}
