package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactError
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactErrorBody
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryDetailsEditorTest {
    private val sent = mutableListOf<UpdateLibraryArtifactRequest>()
    private var answer: (UpdateLibraryArtifactRequest) -> Result<LibraryArtifact> = { Result.Success(GUIDE.copy(revision = 8)) }
    private val repository = mockk<ArtifactsRepository> {
        coEvery { update("a1", any()) } coAnswers {
            delay(5)
            sent += secondArg<UpdateLibraryArtifactRequest>()
            answer(secondArg())
        }
    }
    private val changed = mutableListOf<LibraryArtifact>()

    private fun TestScope.editing(artifact: LibraryArtifact = GUIDE) =
        LibraryDetailsEditor(repository, this, onChanged = { changed += it }).also { it.open(artifact) }

    private fun LibraryDetailsEditor.type(title: String? = null, description: String? = null) {
        title?.let { ui.value!!.title.setTextAndPlaceCursorAtEnd(it) }
        description?.let { ui.value!!.description.setTextAndPlaceCursorAtEnd(it) }
    }

    private fun conflict(current: LibraryArtifact): Result.Error {
        val error = LibraryArtifactError("revision_conflict", current = LibraryArtifactDetail(current))
        return Result.Error(ApiException(409, "Conflict", body = Json.encodeToString(LibraryArtifactErrorBody(error))))
    }

    @Test
    fun `only what changed is sent, trimmed, and an emptied description as an empty one`() = runTest {
        for ((title, description) in listOf(" New " to null, null to " Later ", null to "  ", "New" to "Later")) {
            val editor = editing()
            editor.type(title, description)
            editor.save()
            advanceUntilIdle()
            assertThat(editor.ui.value).isNull()
        }

        assertThat(sent).containsExactly(
            UpdateLibraryArtifactRequest(7, title = "New"),
            UpdateLibraryArtifactRequest(7, description = "Later"),
            UpdateLibraryArtifactRequest(7, description = ""),
            UpdateLibraryArtifactRequest(7, title = "New", description = "Later"),
        ).inOrder()
        assertThat(changed.map { it.revision }).containsExactly(8, 8, 8, 8)
    }

    @Test
    fun `saving what did not change closes the dialog and asks the server nothing`() = runTest {
        val editor = editing(GUIDE.copy(description = null))
        editor.type(title = " Guide ")

        editor.save()
        advanceUntilIdle()

        assertThat(editor.ui.value).isNull()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `a title that is blank or too long and a description that is too long can't be saved`() = runTest {
        val editor = editing()
        for ((title, description, isFine) in listOf(
            Triple(" ", "", false),
            Triple("x".repeat(201), "", false),
            Triple("x".repeat(200) + " ", "x".repeat(2_000), true),
            Triple("x", "x".repeat(2_001), false),
        )) {
            editor.type(title, description)
            assertThat(editor.ui.value!!.canSave).isEqualTo(isFine)
        }
        editor.save()
        advanceUntilIdle()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `a second tap sends nothing, and the dialog can't be left before the answer`() = runTest {
        val editor = editing()
        editor.type("New")

        editor.save()
        editor.save()
        editor.close()
        runCurrent()
        assertThat(editor.ui.value!!.saving).isTrue()
        advanceUntilIdle()

        assertThat(sent).hasSize(1)
        assertThat(editor.ui.value).isNull()
    }

    @Test
    fun `a conflict keeps what the user wrote, takes over the rest, and saving again builds on it`() = runTest {
        val editor = editing()
        editor.type(title = "Mine")
        answer = { if (it.expectedRevision == 7) conflict(THEIRS) else Result.Success(THEIRS.copy(title = "Mine", revision = 9)) }

        editor.save()
        advanceUntilIdle()
        val open = editor.ui.value!!
        assertThat(open.problem).isEqualTo(LibrarySaveProblem.CONFLICT)
        assertThat(open.saving).isFalse()
        assertThat(open.title.trimmed).isEqualTo("Mine")
        assertThat(open.description.trimmed).isEqualTo("Their text")
        assertThat(open.isChanged).isTrue()
        editor.type(title = "Theirs")
        assertThat(open.isChanged).isFalse()
        editor.type(title = "Mine")
        editor.save()
        advanceUntilIdle()

        assertThat(sent.last()).isEqualTo(UpdateLibraryArtifactRequest(8, title = "Mine"))
        assertThat(changed.map { it.title }).containsExactly("Theirs", "Mine").inOrder()
        assertThat(editor.ui.value).isNull()
    }

    @Test
    fun `a save whose answer was lost is found done by the next try`() = runTest {
        val editor = editing()
        editor.type("New", "")
        answer = { Result.Error(IllegalStateException("Lost")) }
        editor.save()
        advanceUntilIdle()
        assertThat(editor.ui.value!!.problem).isEqualTo(LibrarySaveProblem.FAILED)
        assertThat(editor.ui.value!!.title.trimmed).isEqualTo("New")

        answer = { conflict(GUIDE.copy(title = "New", description = null, revision = 8)) }
        editor.save()
        advanceUntilIdle()

        assertThat(editor.ui.value).isNull()
        assertThat(changed.single().title).isEqualTo("New")
    }

    @Test
    fun `a refusal says why and keeps the text`() = runTest {
        val refusals = mapOf(
            ApiException(404, "No", body = """{"error":{"code":"not_found"}}""") to LibrarySaveProblem.GONE,
            ApiException(403, "No", body = """{"error":{"code":"forbidden"}}""") to LibrarySaveProblem.MAY_NOT_EDIT,
            ApiException(400, "No", body = """{"error":"content_filter_block","message":"No"}""") to LibrarySaveProblem.BLOCKED,
            ApiException(429, "No", body = """{"message":"Too many"}""") to LibrarySaveProblem.FAILED,
        )
        for ((refusal, problem) in refusals) {
            val editor = editing()
            editor.type("New")
            answer = { Result.Error(refusal) }

            editor.save()
            advanceUntilIdle()

            assertThat(editor.ui.value!!.problem).isEqualTo(problem)
            assertThat(editor.ui.value!!.title.trimmed).isEqualTo("New")
            assertThat(editor.ui.value!!.canSave).isTrue()
        }
    }

    private companion object {
        val GUIDE = LibraryArtifact(artifactId = "a1", title = "Guide", description = "For June", revision = 7)
        val THEIRS = GUIDE.copy(title = "Theirs", description = "Their text", revision = 8)
    }
}
