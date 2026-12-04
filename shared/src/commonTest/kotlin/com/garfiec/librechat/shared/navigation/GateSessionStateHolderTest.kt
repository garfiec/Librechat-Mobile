package com.garfiec.librechat.shared.navigation

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.gate.GateSignInDetails
import com.garfiec.librechat.core.data.gate.GateSignInResult
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.feature.auth.viewmodel.GateProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GateSessionStateHolderTest {

    private val serverUrl = "https://chat.example"
    private val portalUrl = "https://auth.example"

    private class FakeGateAccess(var result: GateSignInResult, private val details: GateSignInDetails) : GateAccess {
        var signInCalls = 0

        override val signInRequired: StateFlow<Set<String>> = MutableStateFlow(emptySet())

        override suspend fun offersBrowserSignIn(portalUrl: String): Boolean = true

        override suspend fun signIn(serverUrl: String, portalUrl: String, clientId: String): GateSignInResult {
            signInCalls++
            return result
        }

        override suspend fun savePageSignIn(serverUrl: String, portalUrl: String, cookies: String) = Unit

        override suspend fun signInDetails(serverUrl: String): GateSignInDetails = details

        override suspend fun warm(serverUrl: String) = Unit
    }

    private fun holderFor(result: GateSignInResult): Pair<GateSessionStateHolder, FakeGateAccess> {
        val access = FakeGateAccess(result, GateSignInDetails(portalUrl, "switchboard", usesBrowserSignIn = true))
        val urls = object : ServerUrlProvider {
            override fun getBaseUrl(): String = serverUrl
        }
        val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("acct-a")))
        // Unconfined so signIn's launch runs to completion inline.
        val holder = GateSessionStateHolder(access, urls, accounts, CoroutineScope(Dispatchers.Unconfined))
        return holder to access
    }

    private fun problemAfter(result: GateSignInResult): GateProblem? {
        val (holder, _) = holderFor(result)
        holder.signIn()
        return holder.problem.value?.problem
    }

    @Test
    fun eachFailedSignInBecomesTheProblemTheDialogWords() {
        assertEquals(GateProblem.UnknownClient("switchboard"), problemAfter(GateSignInResult.UnknownClient("switchboard")))
        assertEquals(
            GateProblem.RedirectNotRegistered("switchboard"),
            problemAfter(GateSignInResult.RedirectNotRegistered("switchboard")),
        )
        assertEquals(GateProblem.Refused("denied"), problemAfter(GateSignInResult.Refused("access_denied", "denied")))
        assertEquals(GateProblem.Failed, problemAfter(GateSignInResult.Failed("state mismatch")))
        // The shell's portal answered discovery once already, so no provider now means it's unreachable.
        assertEquals(GateProblem.Failed, problemAfter(GateSignInResult.NoProvider))
    }

    @Test
    fun aCompletedOrCancelledSignInShowsNoProblem() {
        assertNull(problemAfter(GateSignInResult.Success))
        assertNull(problemAfter(GateSignInResult.Cancelled))
    }

    @Test
    fun theProblemNamesTheGateAndServerItCameFrom() {
        val (holder, _) = holderFor(GateSignInResult.Failed("network"))
        holder.signIn()
        assertEquals(GateSessionProblem(GateProblem.Failed, portalUrl, serverUrl), holder.problem.value)
    }

    @Test
    fun signingInAgainClearsTheProblemWhenItWorks() {
        val (holder, access) = holderFor(GateSignInResult.Refused("access_denied", null))
        holder.signIn()
        access.result = GateSignInResult.Success

        holder.signIn()

        assertEquals(2, access.signInCalls)
        assertNull(holder.problem.value)
    }

    @Test
    fun thePageInsteadOpensTheGatesPageAndClearsTheProblem() {
        val (holder, _) = holderFor(GateSignInResult.Failed("network"))
        holder.signIn()

        holder.openPageInstead()

        assertEquals(GatePageRequest(portalUrl, serverUrl), holder.pageRequest.value)
        assertNull(holder.problem.value)
    }

    @Test
    fun dismissingClearsTheProblem() {
        val (holder, _) = holderFor(GateSignInResult.Failed("network"))
        holder.signIn()

        holder.dismissProblem()

        assertNull(holder.problem.value)
    }
}
