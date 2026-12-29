package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.LiveArtifactsRepository
import com.garfiec.librechat.core.data.repository.LiveCallEvent
import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCallLine
import com.garfiec.librechat.core.model.exhibits.LiveCallRequest
import com.garfiec.librechat.core.model.exhibits.LiveMissing
import com.garfiec.librechat.core.model.exhibits.LiveOffer
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.garfiec.librechat.core.model.exhibits.LiveWithdrawal
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/** The consent and the calls of a live page, by the cases of upstream `live/__tests__/session.test.ts`. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionTest {
    private val ref = ArtifactVersionRef("a1", 3)
    private var reloads = 0

    /** A server that serves what is allowed, and says `declined` to the rest. */
    private inner class Server : LiveArtifactsRepository {
        override val settings = LiveSettings(cacheSeconds = 60, minRefreshSeconds = 30)
        override val hasCompanySignIn = false
        var user = "u1"
        var allowed = emptySet<String>()
        var isAnswered = false
        var missing = emptyList<LiveMissing>()
        var stamp = "s1"
        var refusals = emptyMap<String, String>()
        var status: Int? = null
        var answerFails: Result.Error? = null
        val requests = mutableListOf<List<LiveCallRequest>>()

        fun current() = LiveQuestion(
            user = user,
            offers = listOf("sales", "stock").filter { name -> missing.none { it.name == name } }
                .map { LiveOffer(it, "crm", it, kind = LiveOffer.KIND_READS, isAllowed = it in allowed) },
            missing = missing,
            isAnswered = isAnswered,
            stamp = stamp,
        )

        override suspend fun userId() = "u1"
        override suspend fun question(ref: ArtifactVersionRef) = Result.Success(current())
        override suspend fun answer(ref: ArtifactVersionRef, stamp: String, allow: List<String>): Result<LiveQuestion> {
            answerFails?.let { return it }
            allowed = allow.toSet()
            isAnswered = true
            return Result.Success(current())
        }

        override suspend fun withdraw(artifactId: String, userId: String): Result<LiveWithdrawal> {
            allowed = emptySet()
            isAnswered = false
            return Result.Success(LiveWithdrawal(isForeign = user != userId))
        }

        override fun calls(ref: ArtifactVersionRef, calls: List<LiveCallRequest>): Flow<LiveCallEvent> = flow {
            requests += calls
            status?.let {
                emit(LiveCallEvent.Failed(it))
                return@flow
            }
            emit(LiveCallEvent.Line(LiveCallLine(user = user), 1))
            calls.forEachIndexed { index, call ->
                val code = refusals[call.name] ?: "declined".takeIf { call.name !in allowed }
                val result = JsonPrimitive("r${requests.size}")
                emit(LiveCallEvent.Line(LiveCallLine(index = index, ok = code == null, result = result, code = code.orEmpty()), 10))
            }
        }
    }

    private val server = Server()
    private val era = LiveEra()

    private fun TestScope.session(mayAsk: Boolean = true) = LiveSession(
        ref = ref,
        userId = "u1",
        calls = mapOf("sales" to LibraryLiveCall("crm", "sales", refresh = 5), "stock" to LibraryLiveCall("crm", "stock")),
        settings = server.settings,
        repository = server,
        memory = LiveMemory(era) { currentTime },
        era = era,
        scope = backgroundScope,
        now = { currentTime },
        reload = { reloads++ },
        mayAsk = { mayAsk },
    )

    private fun call(name: String, isFresh: Boolean = false) = LivePageCall(name, emptyMap(), isFresh)

    private fun allow(vararg names: String) {
        server.allowed = names.toSet()
        server.isAnswered = true
    }

    private fun LiveReply.code() = (answer as? LiveAnswer.Refused)?.code

    private fun LiveReply.result() = (answer as? LiveAnswer.Result)?.result

    @Test
    fun `calls wait for the user's answer and are then made anew`() = runTest {
        val session = session()
        val sales = async { session.answer(call("sales")) }
        val stock = async { session.answer(call("stock")) }
        advanceTimeBy(100)
        assertThat(session.state.value.dialog).isEqualTo(LiveDialog.PAGE)
        assertThat(sales.isCompleted).isFalse()

        assertThat(session.allow(listOf("sales"))).isEqualTo(LiveSaved.SAVED)
        advanceTimeBy(100)

        assertThat(sales.await().result()).isNotNull()
        assertThat(stock.await().code()).isEqualTo("declined")
        assertThat(session.state.value.dialog).isNull()
        // Both went out together, then only what was allowed.
        assertThat(server.requests.map { request -> request.map { it.name } })
            .containsExactly(listOf("sales", "stock"), listOf("sales")).inOrder()
    }

    @Test
    fun `a page asks once for each display, however often it calls`() = runTest {
        val session = session()
        val first = async { session.answer(call("sales")) }
        advanceTimeBy(100)
        session.dismiss()
        runCurrent()
        assertThat(first.await().code()).isEqualTo("declined")

        assertThat(session.answer(call("sales")).code()).isEqualTo("declined")
        assertThat(session.state.value.dialog).isNull()
        assertThat(server.requests).hasSize(1)
    }

    @Test
    fun `the page learns needs_connection where the user learns sign_in`() = runTest {
        allow("sales", "stock")
        server.refusals = mapOf("sales" to "sign_in")
        val session = session()

        val reply = session.answer(call("sales"))

        assertThat(reply.code()).isEqualTo("needs_connection")
        assertThat(reply.refresh).isNull()
        assertThat(session.state.value.problems).containsExactly("sales", "sign_in")
    }

    @Test
    fun `a result is used again until it is too old, and the server's shortest refresh holds`() = runTest {
        allow("sales", "stock")
        val session = session()

        val first = session.answer(call("sales"))
        assertThat(first.refresh).isEqualTo(30)
        advanceTimeBy(20_000)
        assertThat(session.answer(call("sales")).result()).isEqualTo(first.result())
        // Asked for anew by the user, and older than ten seconds.
        assertThat(session.answer(call("sales", isFresh = true)).result()).isNotEqualTo(first.result())
        assertThat(server.requests).hasSize(2)
    }

    @Test
    fun `an answer for another account ends the session and shows nothing`() = runTest {
        allow("sales")
        server.user = "u2"
        val session = session()

        assertThat(session.answer(call("sales")).code()).isEqualTo("off")
        assertThat(session.state.value.end).isEqualTo(LiveEnd.FOREIGN)
        assertThat(session.answer(call("sales")).code()).isEqualTo("off")
        assertThat(server.requests).hasSize(1)
    }

    @Test
    fun `a refused request switches the page off, and too many only says so`() = runTest {
        server.status = 429
        val session = session()
        assertThat(session.answer(call("sales")).code()).isEqualTo("busy")
        assertThat(session.state.value.end).isNull()

        server.status = 403
        assertThat(session.answer(call("sales")).code()).isEqualTo("off")
        assertThat(session.state.value.end).isEqualTo(LiveEnd.OFF)
    }

    @Test
    fun `taking everything back drops what was read and does not ask at once`() = runTest {
        allow("sales", "stock")
        val session = session()
        session.answer(call("sales"))

        assertThat(session.withdraw()).isTrue()

        assertThat(reloads).isEqualTo(1)
        assertThat(session.answer(call("sales")).code()).isEqualTo("declined")
        assertThat(session.state.value.dialog).isNull()
        assertThat(server.requests).hasSize(1)
    }

    @Test
    fun `a decision in another viewer makes this one ask the server again`() = runTest {
        allow("sales", "stock")
        val session = session()
        session.answer(call("sales"))

        era.begin()
        session.answer(call("sales"))

        assertThat(server.requests).hasSize(2)
    }

    @Test
    fun `a question that changed is shown again instead of being allowed`() = runTest {
        val session = session()
        val waiting = async { session.answer(call("sales")) }
        advanceTimeBy(100)
        val body = """{"error":{"code":"live_changed","question":{"user":"u1","stamp":"s2"}}}"""
        server.answerFails = Result.Error(ApiException(409, "changed", body = body))

        assertThat(session.allow(listOf("sales"))).isEqualTo(LiveSaved.CHANGED)

        assertThat(session.state.value.question?.stamp).isEqualTo("s2")
        assertThat(session.state.value.dialog).isEqualTo(LiveDialog.PAGE)
        assertThat(waiting.isCompleted).isFalse()
        waiting.cancel()
    }

    @Test
    fun `a server that could not be looked at is tried again on refresh`() = runTest {
        server.missing = listOf(LiveMissing("sales", "crm", "timeout"))
        allow("stock")
        val session = session()

        assertThat(session.answer(call("sales")).code()).isEqualTo("declined")
        assertThat(session.state.value.problems).containsExactly("sales", "timeout")
        server.missing = emptyList()
        allow("sales", "stock")
        assertThat(session.refresh()).isTrue()

        assertThat(session.answer(call("sales")).result()).isNotNull()
    }

    @Test
    fun `refresh says when everything was read a moment ago`() = runTest {
        allow("sales", "stock")
        val session = session()
        session.answer(call("sales"))

        assertThat(session.refresh()).isFalse()
        advanceTimeBy(11_000)
        assertThat(session.refresh()).isTrue()
        assertThat(reloads).isEqualTo(1)
    }

    @Test
    fun `a call nobody waits for is dropped, and the others go on`() = runTest {
        allow("sales", "stock")
        val session = session()
        val gone = launch { session.answer(call("sales")) }
        val stays = async { session.answer(call("stock")) }
        runCurrent()
        gone.cancel()

        assertThat(stays.await().result()).isNotNull()
        assertThat(server.requests.single().map { it.name }).containsExactly("stock")
    }

    @Test
    fun `a page that may not ask is declined without a sheet`() = runTest {
        val session = session(mayAsk = false)

        assertThat(session.answer(call("sales")).code()).isEqualTo("declined")
        assertThat(session.state.value.dialog).isNull()
    }
}
