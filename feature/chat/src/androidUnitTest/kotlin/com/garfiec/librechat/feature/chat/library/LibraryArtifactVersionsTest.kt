package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersionList
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactVersionsTest {
    private val repository = mockk<ArtifactsRepository>()

    private fun page(numbers: IntProgression, next: Int?) = Result.Success(
        LibraryArtifactVersionList(numbers.map { LibraryArtifactVersion(it, fileCount = 2, createdAt = "2026-12-28T18:40:00Z") }, next),
    )

    private fun servePages() {
        coEvery { repository.versions("a1", null) } coAnswers {
            delay(5)
            page(30 downTo 6, next = 6)
        }
        coEvery { repository.versions("a1", 6) } returns page(5 downTo 1, next = null)
    }

    private fun TestScope.opened(): LibraryArtifactVersions {
        servePages()
        return LibraryArtifactVersions(repository, "a1", this).also {
            it.open()
            advanceUntilIdle()
        }
    }

    private fun LibraryArtifactVersions.numbers() = ui.value!!.rows.map { it.number }

    @Test
    fun `the list opens at once and reads its first page once, however often it is asked for`() = runTest {
        servePages()
        val versions = LibraryArtifactVersions(repository, "a1", this)

        versions.open()
        versions.open()
        versions.loadMore()
        runCurrent()
        assertThat(versions.ui.value!!.loading).isTrue()
        advanceUntilIdle()

        assertThat(versions.numbers()).isEqualTo((30 downTo 6).toList())
        assertThat(versions.ui.value!!.rows.first()).isEqualTo(LibraryVersionRow(30, null, 2, "2026-12-28T18:40:00Z"))
        coVerify(exactly = 1) { repository.versions(any(), any()) }
    }

    @Test
    fun `older versions follow until there are none`() = runTest {
        val versions = opened()

        versions.loadMore()
        advanceUntilIdle()
        versions.loadMore()
        advanceUntilIdle()

        assertThat(versions.numbers()).isEqualTo((30 downTo 1).toList())
        assertThat(versions.ui.value!!.hasMore).isFalse()
        coVerify(exactly = 2) { repository.versions(any(), any()) }
    }

    @Test
    fun `a page that can't be read keeps the others and waits for a retry`() = runTest {
        val versions = opened()
        coEvery { repository.versions("a1", 6) } returns Result.Error(ApiException(500, "Down"))

        versions.loadMore()
        advanceUntilIdle()
        versions.loadMore()
        advanceUntilIdle()
        assertThat(versions.ui.value!!.failed).isTrue()
        assertThat(versions.numbers()).hasSize(25)
        coVerify(exactly = 1) { repository.versions("a1", 6) }

        servePages()
        versions.retry()
        advanceUntilIdle()
        assertThat(versions.numbers()).hasSize(30)
        assertThat(versions.ui.value!!.failed).isFalse()
    }

    @Test
    fun `a list closed while a page is read opens again from the newest, without that page`() = runTest {
        servePages()
        val versions = LibraryArtifactVersions(repository, "a1", this)
        versions.open()
        runCurrent()

        versions.close()
        assertThat(versions.ui.value).isNull()
        coEvery { repository.versions("a1", null) } returns page(31 downTo 7, next = 7)
        versions.open()
        advanceUntilIdle()

        assertThat(versions.numbers()).isEqualTo((31 downTo 7).toList())
    }

    private fun LibraryArtifactVersions.note(text: String) {
        editNote(9)
        ui.value!!.note!!.text.setTextAndPlaceCursorAtEnd(text)
        saveNote()
    }

    private fun LibraryArtifactVersions.noted() = ui.value!!.rows.single { it.number == 9 }.note

    @Test
    fun `a note is set trimmed, left alone when it did not change, and removed when emptied`() = runTest {
        val versions = opened()
        coEvery { repository.setNote(ArtifactVersionRef("a1", 9), any()) } answers {
            Result.Success(LibraryArtifactVersion(9, label = secondArg()))
        }

        versions.note(" Before the redesign ")
        advanceUntilIdle()
        assertThat(versions.noted()).isEqualTo("Before the redesign")
        assertThat(versions.ui.value!!.note).isNull()

        versions.note("Before the redesign")
        advanceUntilIdle()
        assertThat(versions.ui.value!!.note).isNull()
        coVerify(exactly = 1) { repository.setNote(any(), any()) }

        versions.note("  ")
        advanceUntilIdle()
        assertThat(versions.noted()).isNull()
        coVerify(exactly = 1) { repository.setNote(any(), null) }
    }

    @Test
    fun `a note is sent once, stays open until the answer, and keeps its text when it is refused`() = runTest {
        val versions = opened()
        val refusal = ApiException(400, "No", body = """{"error":{"code":"too_many_labels"}}""")
        coEvery { repository.setNote(any(), any()) } coAnswers {
            delay(5)
            Result.Error(refusal)
        }

        versions.note("Mine")
        versions.saveNote()
        versions.closeNote()
        runCurrent()
        assertThat(versions.ui.value!!.note!!.saving).isTrue()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.setNote(any(), any()) }
        val open = versions.ui.value!!.note!!
        assertThat(open.problem).isEqualTo(LibrarySaveProblem.NOTE_LIMIT)
        assertThat(open.text.trimmed).isEqualTo("Mine")
        versions.closeNote()
        assertThat(versions.ui.value!!.note).isNull()
        assertThat(versions.noted()).isNull()
    }

    @Test
    fun `a version that was cleared out meanwhile is not called a deleted artifact`() = runTest {
        val versions = opened()
        val refusal = ApiException(404, "No", body = """{"error":{"code":"version_not_found"}}""")
        coEvery { repository.setNote(any(), any()) } returns Result.Error(refusal)

        versions.note("Mine")
        advanceUntilIdle()

        assertThat(versions.ui.value!!.note!!.problem).isEqualTo(LibrarySaveProblem.FAILED)
    }

    @Test
    fun `a note put back after its answer was lost is sent, as the change may have arrived`() = runTest {
        val versions = opened()
        coEvery { repository.setNote(any(), any()) } returns Result.Error(IllegalStateException("Lost"))
        versions.note("Mine")
        advanceUntilIdle()

        coEvery { repository.setNote(any(), null) } returns Result.Success(LibraryArtifactVersion(9))
        versions.ui.value!!.note!!.text.setTextAndPlaceCursorAtEnd("")
        versions.saveNote()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.setNote(ArtifactVersionRef("a1", 9), null) }
        assertThat(versions.ui.value!!.note).isNull()
    }
}
