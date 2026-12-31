package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.exhibits.CopyLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.DeclineArtifactDisplay
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryBuildError
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlaces
import com.garfiec.librechat.core.model.exhibits.LiveSettings
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.network.api.ArtifactsApi
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

class ArtifactsRepositoryTest {
    private val api = mockk<ArtifactsApi> {
        coEvery { decline(any(), any(), any()) } just runs
    }
    private val config = MutableStateFlow<StartupConfig?>(StartupConfig(exhibitsEnabled = true))
    private val role = MutableStateFlow<UserRolePermissions?>(null)
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns config }
    private val roleRepository = mockk<RoleRepository> { every { userPermissions } returns role }

    private fun TestScope.repository() = ArtifactsRepositoryImpl(
        api = api,
        serverUrlProvider = object : ServerUrlProvider {
            override fun getBaseUrl() = "https://chat.example.com/sub/"
        },
        configRepository = configRepository,
        roleRepository = roleRepository,
        scope = backgroundScope,
    )

    private fun event(version: Int) = StreamEvent.ArtifactVersion(
        artifactId = "a1",
        version = version,
        kind = "html",
        title = "T",
        ask = "ask-$version",
    )

    @Test
    fun `a version nobody is looking at is declined at once with the run's ask`() = runTest {
        val repository = repository()

        repository.answerDisplay(event(2))
        runCurrent()

        coVerify(exactly = 1, timeout = 5_000) { api.decline("a1", 2, DeclineArtifactDisplay(renderId = "ask-2", declined = true)) }
    }

    @Test
    fun `the version the viewer shows is left for the viewer's report to answer`() = runTest {
        val repository = repository()
        repository.setShown(ArtifactVersionRef("a1", 2))

        repository.answerDisplay(event(2))
        repository.answerDisplay(event(3))
        runCurrent()

        coVerify(exactly = 1, timeout = 5_000) { api.decline("a1", 3, any()) }
        coVerify(exactly = 0) { api.decline("a1", 2, any()) }
    }

    @Test
    fun `a new version is left for a viewer that follows, but not one the viewer won't show`() = runTest {
        val repository = repository()
        repository.setShown(ArtifactVersionRef("a1", 2), follows = true)

        repository.answerDisplay(event(3))
        repository.answerDisplay(event(1))
        repository.answerDisplay(event(4).copy(inspect = true))
        repository.answerDisplay(event(3).copy(artifactId = "other"))
        runCurrent()

        coVerify(exactly = 1, timeout = 5_000) { api.decline("a1", 1, any()) }
        coVerify(exactly = 1, timeout = 5_000) { api.decline("a1", 4, any()) }
        coVerify(exactly = 1, timeout = 5_000) { api.decline("other", 3, any()) }
        coVerify(exactly = 0) { api.decline("a1", 3, any()) }
    }

    @Test
    fun `the library is off without the server flag and waits for the role with it`() = runTest {
        val repository = repository()

        assertThat(repository.available.first()).isNull()
        role.value = UserRolePermissions(name = "USER", permissions = mapOf("ARTIFACTS" to mapOf("USE" to false)))
        assertThat(repository.available.first()).isFalse()
        role.value = UserRolePermissions(name = "USER", permissions = mapOf("ARTIFACTS" to mapOf("USE" to true)))
        assertThat(repository.available.first()).isTrue()
        config.value = StartupConfig(exhibitsEnabled = null)
        assertThat(repository.available.first()).isFalse()
    }

    @Test
    fun `an artifact's web addresses open under the deployment root`() = runTest {
        assertThat(repository().webUrl("a1", 3)).isEqualTo("https://chat.example.com/sub/a/a1?v=3")
        assertThat(repository().webUrl("a1", null)).isEqualTo("https://chat.example.com/sub/a/a1")
        assertThat(repository().publicLinkUrl("L1")).isEqualTo("https://chat.example.com/sub/share/artifact/L1")
    }

    @Test
    fun `leaving the screen does not stop a change to an artifact`() = runTest {
        val asked = Channel<Unit>(Channel.UNLIMITED)
        val answer = CompletableDeferred<Unit>()
        val finished = Channel<String>(Channel.UNLIMITED)
        suspend fun answerLater(what: String) {
            asked.send(Unit)
            answer.await()
            finished.send(what)
        }
        coEvery { api.archive("a1") } coAnswers { answerLater("archive").let { LibraryArtifact(artifactId = "a1") } }
        coEvery { api.unarchive("a1") } coAnswers { answerLater("unarchive").let { LibraryArtifact(artifactId = "a1") } }
        coEvery { api.copy("a1", CopyLibraryArtifactRequest(2, "Copy", "k")) } coAnswers {
            answerLater("copy").let { LibraryArtifactDetail(LibraryArtifact(artifactId = "a2")) }
        }
        coEvery { api.update("a1", any()) } coAnswers { answerLater("details").let { LibraryArtifact(artifactId = "a1") } }
        coEvery { api.label("a1", 2, "Note") } coAnswers { answerLater("note").let { LibraryArtifactVersion(2) } }
        coEvery { api.delete("a1") } coAnswers { answerLater("delete") }
        coEvery { api.publish("a1", any()) } coAnswers {
            answerLater("publish").let { LibraryArtifactDetail(LibraryArtifact(artifactId = "a1")) }
        }
        val repository = repository()

        val screen = launch {
            launch { repository.setArchived("a1", true) }
            launch { repository.setArchived("a1", false) }
            launch { repository.copy(ArtifactVersionRef("a1", 2), "Copy", "k") }
            launch { repository.update("a1", UpdateLibraryArtifactRequest(1, title = "New")) }
            launch { repository.setNote(ArtifactVersionRef("a1", 2), "Note") }
            launch { repository.delete("a1") }
            launch { repository.publish("a1", PublishLibraryArtifactRequest(1, emptyList())) }
        }
        repeat(7) { asked.receive() }
        screen.cancelAndJoin()
        answer.complete(Unit)

        assertThat(List(7) { finished.receive() })
            .containsExactly("archive", "unarchive", "copy", "details", "note", "delete", "publish")
    }

    @Test
    fun `hidden places are asked for the link's version or for the newest`() = runTest {
        coEvery { api.hiddenPlaces(any(), any()) } returns LibraryHiddenPlaces()

        repository().hiddenPlaces("a1", null)
        repository().hiddenPlaces("a1", 2)

        coVerify { api.hiddenPlaces("a1", "live") }
        coVerify { api.hiddenPlaces("a1", "2") }
    }

    @Test
    fun `live data is on with the server's key alone`() = runTest {
        assertThat(repository().liveData.first()).isFalse()
        config.value = StartupConfig(exhibitsEnabled = true, exhibitsLive = LiveSettings())
        assertThat(repository().liveData.first()).isTrue()
    }

    @Test
    fun `a file that failed to load says how, and its address stays out of the log`() = runTest {
        coEvery { api.file("a1", 2, "plans/merger.md") } throws IOException("https://x/files/plans/merger.md timed out")

        val (result, logged) = logging { repository().file(ArtifactVersionRef("a1", 2), "plans/merger.md") }

        assertThat((result as Result.Error).exception).isInstanceOf(IOException::class.java)
        assertThat(logged.filter { "merger" in it }).isEmpty()
    }

    @Test
    fun `a refused build says where it failed, and the source it quotes stays out of the log`() = runTest {
        val problem = """{"code":"syntax","message":"near secretPlan","path":"App.tsx","line":4}"""
        val body = """{"error":{"code":"build_failed","errors":[$problem]}}"""
        coEvery { api.publish("a1", any()) } throws ApiException(422, body, body = body)

        val (result, logged) = logging { repository().publish("a1", PublishLibraryArtifactRequest(1, emptyList())) }

        val found = (result as Result.Error).artifactError()?.errors?.single()
        assertThat(found).isEqualTo(LibraryBuildError("near secretPlan", "App.tsx", 4))
        assertThat(logged.filter { "secretPlan" in it }).isEmpty()
    }

    @Test
    fun `details that lost to another change stay out of the log`() = runTest {
        val body = """{"error":{"code":"revision_conflict","current":{"artifact":{"artifactId":"a1","description":"secretPlan"}}}}"""
        coEvery { api.update("a1", any()) } throws ApiException(409, body, body = body)

        val (result, logged) = logging { repository().update("a1", UpdateLibraryArtifactRequest(1, title = "New")) }

        assertThat((result as Result.Error).artifactError()?.current?.artifact?.description).isEqualTo("secretPlan")
        assertThat(logged.filter { "secretPlan" in it }).isEmpty()
    }

    /** What [block] returns, and what it logged. */
    private suspend fun <T> logging(block: suspend () -> T): Pair<T, List<String>> {
        val logged = mutableListOf<String>()
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                logged += "$message ${throwable?.message}"
            }
        }
        Logger.addLogWriter(writer)
        return try {
            block() to logged
        } finally {
            Logger.setLogWriters(Logger.config.logWriterList - writer)
        }
    }
}
