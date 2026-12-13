package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.events.EventWatch
import com.garfiec.librechat.core.model.events.EventWatchesResponse
import com.garfiec.librechat.core.network.api.AgentEventsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class EventWatchRepositoryTest {

    private val api = mockk<AgentEventsApi>()
    private val accounts = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("srv:a")))
    private val repository = EventWatchRepositoryImpl(api, accounts)
    private val watch = EventWatch(id = "w1", conversationId = "c1", label = "acme/app#12")

    @Test
    fun `a read is kept for the account and a stop takes the watch off`() = runTest {
        coEvery { api.watches("c1") } returns EventWatchesResponse(listOf(watch))
        coEvery { api.stopWatch("w1") } returns Unit

        assertThat((repository.refresh("c1") as Result.Success).data).containsExactly(watch)
        assertThat(repository.watches.first()["c1"]).containsExactly(watch)

        repository.stop("c1", "w1")
        assertThat(repository.watches.first()["c1"]).isEmpty()
    }

    @Test
    fun `a server without the route answers none and a watch already gone counts as stopped`() = runTest {
        coEvery { api.watches("c1") } throws ApiException(404, "Not found")
        coEvery { api.stopWatch("w1") } throws ApiException(404, "Not found", body = """{"code":"watch_not_found"}""")

        assertThat((repository.refresh("c1") as Result.Success).data).isEmpty()
        assertThat(repository.stop("c1", "w1")).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `any other failure is reported and keeps what was known`() = runTest {
        coEvery { api.watches("c1") } returns EventWatchesResponse(listOf(watch)) andThenThrows ApiException(500, "boom")

        repository.refresh("c1")
        assertThat(repository.refresh("c1")).isInstanceOf(Result.Error::class.java)
        assertThat(repository.watches.first()["c1"]).containsExactly(watch)
    }
}
