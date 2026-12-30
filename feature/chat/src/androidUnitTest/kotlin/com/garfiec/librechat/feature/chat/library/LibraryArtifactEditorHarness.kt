package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModelStore
import com.garfiec.librechat.core.common.identity.sha256Hex
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactDraft
import com.garfiec.librechat.core.data.repository.ArtifactDraftStore
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFile
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersionList
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import java.io.IOException

/** The editor against a server that follows the real one's rules for versions, and a store that outlives the editor. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class LibraryArtifactEditorHarness {
    protected val testDispatcher = StandardTestDispatcher()

    /** The artifact's versions by number, each as path to content, and what was sent to make new ones. */
    protected val versions = sortedMapOf(3 to mapOf("index.html" to "<h1>Pier</h1>\n", "site.css" to "a{}\n"))
    protected val sent = mutableListOf<PublishLibraryArtifactRequest>()
    protected var permissions = PermissionBits.VIEW or PermissionBits.EDIT
    protected var isOnline = true

    /** The server keeps this many versions, and clears out the oldest. */
    protected var maxVersions = 200

    /** Answers the next look at the artifact, or lets the server do so when it returns null. */
    protected var nextLook: (suspend () -> Result.Error?)? = null

    /** Answers the next publishing in place of the server. [arrives] says whether the version is made all the same. */
    protected var nextAnswer: (suspend () -> Answer)? = null

    protected class Answer(val error: Result.Error?, val arrives: Boolean = false)

    protected val fileLimit = MutableStateFlow<Long?>(2_000_000)
    protected val lost = Result.Error(IOException("reset"), kind = FailureKind.Network)
    protected val announced = mutableListOf<ArtifactVersionRef>()

    protected fun version(number: Int, files: Map<String, String> = versions.getValue(number)) = LibraryArtifactVersion(
        number = number,
        entry = "index.html",
        files = files.map { (path, text) -> LibraryArtifactFile(path, text.encodeToByteArray().size.toLong(), sha256Hex(text)) },
    )

    protected fun artifact() = LibraryArtifact(artifactId = "a1", currentVersion = versions.lastKey(), permissions = permissions)

    protected fun <T> online(answer: () -> T): Result<T> = if (isOnline) Result.Success(answer()) else lost

    protected val repository = mockk<ArtifactsRepository> {
        every { fileSizeLimit } returns fileLimit
        every { announce(any()) } answers { announced += firstArg<ArtifactVersionRef>() }
        coEvery { this@mockk.get("a1") } coAnswers {
            nextLook?.also { nextLook = null }?.invoke() ?: online { LibraryArtifactView(artifact(), version(versions.lastKey())) }
        }
        coEvery { versions("a1", any()) } answers {
            val before = secondArg<Int?>() ?: Int.MAX_VALUE
            // Two to a page, newest first, without the files.
            val page = versions.keys.filter { it < before }.reversed()
            online {
                LibraryArtifactVersionList(page.take(2).map { LibraryArtifactVersion(it) }, page.getOrNull(1).takeIf { page.size > 2 })
            }
        }
        coEvery { version(any()) } answers {
            val number = firstArg<ArtifactVersionRef>().version
            if (number in versions) online { LibraryArtifactDetail(artifact(), version(number)) } else refused(404, "version_not_found")
        }
        coEvery { file(any(), any()) } answers {
            val files = versions[firstArg<ArtifactVersionRef>().version]
            if (files == null) refused(404, "version_not_found") else online { files.getValue(secondArg()).encodeToByteArray() }
        }
        coEvery { publish("a1", any()) } coAnswers {
            val request = secondArg<PublishLibraryArtifactRequest>()
            sent += request
            val answer = nextAnswer?.also { nextAnswer = null }?.invoke()
            when {
                !isOnline -> lost
                answer?.error != null && !answer.arrives -> answer.error
                request.baseVersion != versions.lastKey() -> refused(409, "version_conflict")
                else -> {
                    make(request)
                    answer?.error ?: Result.Success(LibraryArtifactDetail(artifact(), version(versions.lastKey())))
                }
            }
        }
    }

    /** The version that [request] asks for, whose base is the newest one. */
    protected open fun make(request: PublishLibraryArtifactRequest) = colleaguePublishes(
        *request.files.map { it.path to it.content }.toTypedArray(),
    )

    protected fun refused(status: Int, code: String, more: String = "") =
        Result.Error(ApiException(status, "no", body = """{"error":{"code":"$code"$more}}"""), kind = FailureKind.Server)

    /** The stored draft, which outlives a view model as the database does. */
    protected var stored: ArtifactDraft? = null
    protected var isDiskFine = true
    protected val drafts = object : ArtifactDraftStore {
        override suspend fun load() = if (isDiskFine) Result.Success(stored) else Result.Error(IOException("disk"))
        override fun put(make: () -> ArtifactDraft?): Deferred<Boolean> {
            if (isDiskFine) stored = make()
            return CompletableDeferred(isDiskFine)
        }
    }

    protected fun TestScope.open(
        path: String = "index.html",
        dispatcher: CoroutineDispatcher = testDispatcher,
        store: ArtifactDraftStore = drafts,
    ): LibraryArtifactEditorViewModel {
        val viewModel = LibraryArtifactEditorViewModel(repository, { store }, "a1", path, dispatcher)
        advanceUntilIdle()
        return viewModel
    }

    /** The screen goes away, which a killed app tells nobody. */
    protected fun leave(viewModel: LibraryArtifactEditorViewModel) = ViewModelStore().apply { put("editor", viewModel) }.clear()

    protected val LibraryArtifactEditorViewModel.field: TextFieldState get() = (state.value.content as LibraryEditorContent.Text).field
    protected val LibraryArtifactEditorViewModel.text get() = field.text.toString()
    protected val LibraryArtifactEditorViewModel.notice get() = state.value.notice

    protected fun TestScope.type(viewModel: LibraryArtifactEditorViewModel, text: String, path: String? = null) {
        path?.let { choose(viewModel, it) }
        viewModel.field.setTextAndPlaceCursorAtEnd(text)
        settle()
    }

    /** Twice, for what was typed while the first round ran. */
    protected fun TestScope.settle() = repeat(2) {
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    protected fun TestScope.choose(viewModel: LibraryArtifactEditorViewModel, path: String) {
        viewModel.choose(viewModel.state.value.files.first { it.path == path })
        advanceUntilIdle()
    }

    protected fun TestScope.publish(viewModel: LibraryArtifactEditorViewModel) {
        viewModel.requestPublish()
        advanceUntilIdle()
        viewModel.publish()
        advanceUntilIdle()
    }

    protected open fun colleaguePublishes(vararg files: Pair<String, String>) {
        versions[versions.lastKey() + 1] = versions.getValue(versions.lastKey()) + files
        clearOut()
    }

    private fun clearOut() {
        while (versions.size > maxVersions) versions -= versions.firstKey()
    }

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()
}
