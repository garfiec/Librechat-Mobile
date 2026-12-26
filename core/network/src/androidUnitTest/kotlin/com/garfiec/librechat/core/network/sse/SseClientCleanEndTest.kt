package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.StreamErrorCodes
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.TitleStreamEvent
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.url
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import org.junit.Test

/**
 * A body that ends without the run's end is a drop, not a finished run.
 *
 * Servers before v0.8.9-rc1 send no keepalive (rc1's can be switched off), so a proxy or CDN idle timeout during a long tool call or a
 * human-review pause closes a live stream cleanly — and the server's own `res.destroy()` on a
 * publication failure asks the client to reconnect. Read as terminal, the caller tore the live turn
 * down and reloaded before anything was saved. Only the resume can tell: a sync frame if the run is
 * live, a final frame or a 404 if it is not.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SseClientCleanEndTest {

    private companion object {
        const val SERVER = "https://chat.example.com"
        const val PATH = "api/agents/chat/stream/abc"
        const val EVENT_CAP = 50
        const val CREATED = "data: {\"created\":true}\n\n"
        const val DELTA =
            "data: {\"event\":\"on_message_delta\",\"data\":{\"id\":\"s1\"," +
                "\"delta\":{\"content\":[{\"type\":\"text\",\"text\":\"Alpine \"}]}}}\n\n"
        const val FINAL = "data: {\"final\":true,\"conversation\":{\"conversationId\":\"abc\"}}\n\n"
    }

    /** Answers the n-th request (0-based) with `bodies[n]`, repeating the last one. */
    private fun client(requests: MutableList<HttpRequestData>, vararg bodies: String): SseClient {
        val engine = MockEngine(
            MockEngineConfig().apply {
                // Unconfined for the same reason as SseClientOriginBindingTest: a handler on a real
                // thread lets runTest fast-forward virtual time into the parser's stall watchdog.
                dispatcher = Dispatchers.Unconfined
                addHandler { request ->
                    requests += request
                    respond(bodies[minOf(requests.size - 1, bodies.lastIndex)], HttpStatusCode.OK)
                }
            },
        )
        return SseClient(
            json = Json { ignoreUnknownKeys = true },
            transport = SseHttpTransport(HttpClient(engine) { defaultRequest { url(SERVER) } }),
        )
    }

    @Test
    fun `a stream that closes without the final frame resumes instead of ending`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        val events = client(requests, CREATED + DELTA, FINAL).connect(PATH).toList()

        assertThat(requests).hasSize(2)
        assertThat(requests[0].url.parameters["resume"]).isNull()
        assertThat(requests[1].url.parameters["resume"]).isEqualTo("true")
        assertThat(events.filterIsInstance<StreamEvent.Error>()).isEmpty()
        assertThat(events.filterIsInstance<StreamEvent.Retrying>()).hasSize(1)
        assertThat(events.filterIsInstance<StreamEvent.ContentDelta>().single().chunk).isEqualTo("Alpine ")
        assertThat(events.last()).isInstanceOf(StreamEvent.Final::class.java)
    }

    /** The connection can fail while the consumer is still busy with the event before it. */
    @Test
    fun `a connection that drops while an event is being handled resumes`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        val body = ByteChannel(autoFlush = true)
        body.writeStringUtf8(CREATED + DELTA)
        val engine = MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Unconfined
                addHandler { request ->
                    requests += request
                    if (requests.size == 1) respond(body, HttpStatusCode.OK) else respond(FINAL, HttpStatusCode.OK)
                }
            },
        )
        val client = SseClient(
            json = Json { ignoreUnknownKeys = true },
            transport = SseHttpTransport(HttpClient(engine) { defaultRequest { url(SERVER) } }),
        )
        val events = mutableListOf<StreamEvent>()

        client.connect(PATH).collect { event ->
            if (event is StreamEvent.ContentDelta) {
                body.cancel(IOException("connection reset"))
                delay(1)
            }
            events += event
        }

        assertThat(events.filterIsInstance<StreamEvent.ContentDelta>()).hasSize(1)
        assertThat(events.filterIsInstance<StreamEvent.Error>()).isEmpty()
        assertThat(events.filterIsInstance<StreamEvent.Retrying>()).hasSize(1)
        assertThat(events.last()).isInstanceOf(StreamEvent.Final::class.java)
    }

    /**
     * A 200 whose body carries no event at all (a captive portal's page) is no progress: it climbs
     * the ladder rather than reconnecting forever, and reports the ceiling for the consumer to
     * adjudicate — not as a network error, since every connection succeeded.
     */
    @Test
    fun `a body with no events climbs the ladder to the retry ceiling`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        // Bounded: a client that counted bytes as progress would reconnect forever, and should fail
        // this test rather than hang it.
        val events = client(requests, "<html>sign in to the Wi-Fi</html>").connect(PATH).take(EVENT_CAP).toList()

        assertThat(requests).hasSize(6)
        val error = events.filterIsInstance<StreamEvent.Error>().single()
        assertThat(error.code).isEqualTo(StreamErrorCodes.RETRY_EXHAUSTED)
        assertThat(error.isNetworkError).isFalse()
        assertThat(events.filterIsInstance<StreamEvent.Retrying>().all { it.attempt <= it.maxAttempts }).isTrue()
    }

    /** An in-band error is the run's end: the server closes after it, and there is nothing to resume. */
    @Test
    fun `a stream that reported an error is not resumed`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        val events = client(requests, CREATED + "data: {\"error\":\"boom\"}\n\n", FINAL).connect(PATH).toList()

        assertThat(requests).hasSize(1)
        assertThat(events.filterIsInstance<StreamEvent.Error>()).hasSize(1)
        assertThat(events.filterIsInstance<StreamEvent.Retrying>()).isEmpty()
    }

    @Test
    fun `a title stream hands over the title and ends at its settled frame`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        val title = "data: {\"event\":\"title\",\"data\":{\"conversationId\":\"abc\",\"title\":\"Alpine trip\"}}\n\n"
        val settled = "data: {\"final\":true,\"titleSettled\":true}\n\n"
        val events = client(requests, ": keep-alive\n\n" + title + settled).titleStream("abc").toList()

        assertThat(requests.single().url.encodedPath).endsWith("api/convos/abc/title/stream")
        assertThat(events).containsExactly(
            TitleStreamEvent.Title("Alpine trip", setByUser = false),
            TitleStreamEvent.Ended(settled = true),
        ).inOrder()
    }

    @Test
    fun `a title stream that closes without its end frame is unsettled and not retried`() = runTest(UnconfinedTestDispatcher()) {
        val requests = mutableListOf<HttpRequestData>()
        val events = client(requests, ": keep-alive\n\n").titleStream("abc").toList()

        assertThat(requests).hasSize(1)
        assertThat(events).containsExactly(TitleStreamEvent.Ended(settled = false))
    }
}
