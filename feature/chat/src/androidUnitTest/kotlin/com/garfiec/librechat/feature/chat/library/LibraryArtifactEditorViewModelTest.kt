package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFileText
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.garfiec.librechat.feature.chat.components.MAX_EDITED_BYTES
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.coEvery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactEditorViewModelTest : LibraryArtifactEditorHarness() {
    @Test
    fun `only the changed files go out, with the version they were made from and the note`() = runTest(testDispatcher) {
        versions[3] = mapOf("index.html" to "<p>\n", "site.css" to "a{}\n", "app.js" to "x\n")
        val viewModel = open()
        type(viewModel, "<h1>\n")
        type(viewModel, "b{}\n", path = "site.css")
        type(viewModel, "y\n", path = "app.js")
        type(viewModel, "x\n")
        assertThat(viewModel.state.value.changed).containsExactly("index.html", "site.css")

        viewModel.requestPublish()
        advanceUntilIdle()
        val asked = viewModel.state.value.question as LibraryEditorQuestion.Publish
        assertThat(asked.version).isEqualTo(4)
        assertThat(asked.paths).containsExactly("index.html", "site.css")
        asked.note.setTextAndPlaceCursorAtEnd(" Bigger title ")
        viewModel.publish()
        advanceUntilIdle()

        val index = LibraryArtifactFileText("index.html", "<h1>\n")
        val css = LibraryArtifactFileText("site.css", "b{}\n")
        assertThat(sent).containsExactly(PublishLibraryArtifactRequest(3, listOf(index, css), "Bigger title"))
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(4, "app.js"))
        assertThat(announced).containsExactly(ArtifactVersionRef("a1", 4))
        assertThat(stored).isNull()
    }

    @Test
    fun `a file keeps its line endings and byte order mark, also around pasted ones`() = runTest(testDispatcher) {
        versions[3] = mapOf("index.html" to "﻿one\r\ntwo\r\n", "site.css" to "a\nb")
        val viewModel = open()
        assertThat(viewModel.text).isEqualTo("one\ntwo\n")

        type(viewModel, "one\n2\r\n3\r")
        type(viewModel, "a\nb\r\nc", path = "site.css")
        publish(viewModel)

        assertThat(sent.single().files.map { it.content }).containsExactly("﻿one\r\n2\r\n3\r\n", "a\nb\nc").inOrder()
        assertThat(sent.single().label).isNull()
    }

    @Test
    fun `a file with mixed line endings, of bytes or too large is not edited`() = runTest(testDispatcher) {
        versions[3] = mapOf(
            "index.html" to "a\r\nb\n",
            "old.txt" to "a\rb",
            "both.txt" to "a\r\nb\rc\r\n",
            "photo.png" to "\u0000PNG",
            "big.txt" to "x".repeat(MAX_EDITED_BYTES + 1),
            "full.txt" to "x".repeat(MAX_EDITED_BYTES),
        )
        val viewModel = open()
        val seen = versions.getValue(3).keys.associateWith { path ->
            choose(viewModel, path)
            viewModel.state.value.content
        }

        for (path in listOf("index.html", "old.txt", "both.txt")) assertThat(seen[path]).isEqualTo(LibraryEditorContent.MixedLineEndings)
        assertThat(seen["photo.png"]).isEqualTo(LibraryEditorContent.NotText)
        assertThat(seen["big.txt"]).isEqualTo(LibraryEditorContent.TooLarge)
        assertThat(seen["full.txt"]).isInstanceOf(LibraryEditorContent.Text::class.java)
    }

    @Test
    fun `a file or a request over the server's limits is not sent`() = runTest(testDispatcher) {
        fileLimit.value = 10
        val viewModel = open()
        type(viewModel, "ééééé\n")
        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.FileTooLarge("index.html", 10))

        fileLimit.value = null
        // Each quote takes two bytes in the request, so this file passes and its request doesn't.
        type(viewModel, "\"".repeat(1_600_000))
        publish(viewModel)

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(LibraryEditorRefusal.REQUEST_TOO_LARGE))
        assertThat(sent).isEmpty()
        assertThat(viewModel.text).hasLength(1_600_000)
    }

    @Test
    fun `every refusal says why, and keeps the text on screen and stored`() = runTest(testDispatcher) {
        val build = ""","errors":[{"code":"syntax","message":"Expected )","path":"site.css","line":1,"column":3}]"""
        fun refusal(reason: LibraryEditorRefusal) = LibraryEditorNotice.Refused(reason)
        val answers = listOf(
            refused(422, "build_failed", build) to
                LibraryEditorNotice.BuildFailed(listOf(LibraryBuildProblem("Expected )", "site.css", 1, 3))),
            refused(503, "build_unavailable") to refusal(LibraryEditorRefusal.BUILD_UNAVAILABLE),
            refused(413, "file_too_large", ""","path":"index.html"""") to LibraryEditorNotice.FileTooLarge("index.html", null),
            refused(413, "version_too_large") to refusal(LibraryEditorRefusal.VERSION_TOO_LARGE),
            Result.Error(ApiException(413, "Payload Too Large")) to refusal(LibraryEditorRefusal.REQUEST_TOO_LARGE),
            Result.Error(ApiException(400, "no", body = """{"error":"content_filter_block"}""")) to refusal(LibraryEditorRefusal.BLOCKED),
            refused(404, "not_found") to refusal(LibraryEditorRefusal.GONE),
            refused(403, "forbidden") to refusal(LibraryEditorRefusal.MAY_NOT_EDIT),
            Result.Error(ApiException(401, "Unauthorized")) to refusal(LibraryEditorRefusal.SIGNED_OUT),
            refused(400, "too_many_labels") to refusal(LibraryEditorRefusal.NOTE_LIMIT),
            Result.Error(ApiException(429, "slow down")) to refusal(LibraryEditorRefusal.TOO_OFTEN),
            refused(400, "invalid_path") to refusal(LibraryEditorRefusal.OTHER),
        )
        val viewModel = open()
        type(viewModel, "mine\n")

        for ((answer, notice) in answers) {
            nextAnswer = { Answer(answer) }
            publish(viewModel)

            assertWithMessage("$answer").that(viewModel.notice).isEqualTo(notice)
            assertThat(viewModel.text).isEqualTo("mine\n")
            assertThat(viewModel.exit.value).isNull()
            assertThat(viewModel.state.value.publishing).isFalse()
            assertThat(stored?.files?.single()?.text).isEqualTo("mine\n")
            assertThat(stored?.unanswered).isEmpty()
        }
    }

    @Test
    fun `offline, or without the right any more, nothing is sent`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        isOnline = false
        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(LibraryEditorRefusal.OFFLINE))

        isOnline = true
        permissions = PermissionBits.VIEW
        publish(viewModel)

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(LibraryEditorRefusal.MAY_NOT_EDIT))
        assertThat(sent).isEmpty()
        assertThat(stored?.files?.single()?.text).isEqualTo("mine\n")
    }

    @Test
    fun `a version that left the user's files alone is published on, and its own change stays`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        choose(viewModel, "site.css")
        colleaguePublishes("site.css" to "theirs\n")

        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, emptyList()))
        assertThat(versions.keys).containsExactly(3, 4)
        assertThat(askedVersion(viewModel)).isEqualTo(5)

        isOnline = false
        publish(viewModel)
        assertThat(askedVersion(viewModel)).isEqualTo(5)
        isOnline = true
        publish(viewModel)

        viewModel.publishOnTop()
        advanceUntilIdle()

        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(5, "site.css"))
        assertThat(sent.last()).isEqualTo(PublishLibraryArtifactRequest(4, listOf(LibraryArtifactFileText("index.html", "mine\n"))))
        assertThat(versions[5]).containsExactly("index.html", "mine\n", "site.css", "theirs\n")
    }

    /** The version the publishing sheet names. */
    private fun TestScope.askedVersion(viewModel: LibraryArtifactEditorViewModel): Int {
        viewModel.requestPublish()
        advanceUntilIdle()
        return (viewModel.state.value.question as LibraryEditorQuestion.Publish).version.also { viewModel.dismissQuestion() }
    }

    @Test
    fun `a taken up draft lists the other files of its version while a newer one is in the way`() = runTest(testDispatcher) {
        type(open(), "mine\n")
        colleaguePublishes("site.css" to "theirs\n")
        isOnline = false
        val viewModel = open()
        viewModel.resumeDraft()
        advanceUntilIdle()
        assertThat(viewModel.state.value.files.map { it.path }).containsExactly("index.html")
        isOnline = true
        viewModel.checkAgain()
        advanceUntilIdle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, emptyList()))
        assertThat(viewModel.state.value.files.map { it.path }).containsExactly("index.html", "site.css")
        choose(viewModel, "site.css")
        assertThat(viewModel.text).isEqualTo("a{}\n")
        assertThat(viewModel.state.value.changed).containsExactly("index.html")

        type(viewModel, "mine too\n")
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("site.css")))
    }

    @Test
    fun `a taken up draft opens at the file that was asked for also while a newer version is in the way`() = runTest(testDispatcher) {
        type(open(), "mine\n")
        colleaguePublishes("site.css" to "theirs\n")
        val viewModel = open(path = "site.css")
        viewModel.resumeDraft()
        advanceUntilIdle()

        assertThat(viewModel.state.value.file?.path).isEqualTo("site.css")
        assertThat(viewModel.text).isEqualTo("a{}\n")
        assertThat(viewModel.state.value.changed).containsExactly("index.html")
        choose(viewModel, "index.html")
        assertThat(viewModel.text).isEqualTo("mine\n")
        assertThat(stored?.files?.map { it.path to it.text }).containsExactly("index.html" to "mine\n")

        // Someone who has begun in the draft's file stays in it.
        val answer = CompletableDeferred<Unit>()
        coEvery { repository.version(ArtifactVersionRef("a1", 3)) } coAnswers {
            answer.await()
            Result.Success(LibraryArtifactDetail(artifact(), version(3)))
        }
        val slow = open(path = "site.css")
        slow.resumeDraft()
        advanceUntilIdle()
        type(slow, "mine 2\n")
        answer.complete(Unit)
        advanceUntilIdle()
        assertThat(slow.state.value.file?.path).isEqualTo("index.html")
        assertThat(slow.state.value.files).hasSize(2)
    }

    @Test
    fun `a file both changed is replaced only once the user agrees`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        colleaguePublishes("index.html" to "theirs\n")

        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("index.html")))
        viewModel.publishOnTop()
        viewModel.requestReplace()
        advanceUntilIdle()
        assertThat(viewModel.state.value.question).isEqualTo(LibraryEditorQuestion.Replace(4, listOf("index.html")))
        viewModel.dismissQuestion()
        advanceUntilIdle()
        assertThat(versions.keys).containsExactly(3, 4)

        viewModel.requestReplace()
        viewModel.replace()
        advanceUntilIdle()

        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(5, "index.html"))
        assertThat(versions[5]!!["index.html"]).isEqualTo("mine\n")
    }

    @Test
    fun `agreeing to replace one version does not cover the next`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        colleaguePublishes("index.html" to "theirs\n")
        publish(viewModel)
        colleaguePublishes("index.html" to "theirs again\n")

        viewModel.requestReplace()
        viewModel.replace()
        advanceUntilIdle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(5, listOf("index.html")))
        assertThat(versions.keys).containsExactly(3, 4, 5)

        // One that comes between the last look and the sending is caught by the server.
        nextAnswer = { colleaguePublishes("site.css" to "theirs\n").let { Answer(null) } }
        viewModel.requestReplace()
        viewModel.replace()
        advanceUntilIdle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(6, emptyList()))
        viewModel.publishOnTop()
        advanceUntilIdle()
        assertThat(versions[7]).containsExactly("index.html", "mine\n", "site.css", "theirs\n")
    }

    @Test
    fun `a file changed after the conflict was found counts in it`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        colleaguePublishes("site.css" to "theirs\n")
        publish(viewModel)

        type(viewModel, "mine too\n", path = "site.css")
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("site.css")))
        viewModel.publishOnTop()
        advanceUntilIdle()

        assertThat(versions.keys).containsExactly(3, 4)
    }

    @Test
    fun `the same change made by someone else leaves nothing to publish`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "same\n")
        colleaguePublishes("index.html" to "same\n")

        publish(viewModel)

        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(4, "index.html"))
        assertThat(sent).isEmpty()
    }

    @Test
    fun `text is stored while someone keeps typing, and offered again after the app was killed`() = runTest(testDispatcher) {
        val viewModel = open()
        repeat(8) {
            viewModel.field.setTextAndPlaceCursorAtEnd("typed $it\n")
            Snapshot.sendApplyNotifications()
            advanceTimeBy(200)
            runCurrent()
        }
        assertThat(stored?.files?.single()?.text).startsWith("typed")
        settle()
        colleaguePublishes("index.html" to "theirs\n")

        val next = open()
        assertThat(next.state.value.question).isEqualTo(LibraryEditorQuestion.Resume(3, listOf("index.html")))
        next.resumeDraft()
        advanceUntilIdle()

        assertThat(next.text).isEqualTo("typed 7\n")
        assertThat(next.state.value.changed).containsExactly("index.html")
        assertThat(next.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("index.html")))
        publish(next)
        assertThat(versions.keys).containsExactly(3, 4)
    }

    @Test
    fun `a draft opens without a connection, and what is typed during the look at the server stays`() = runTest(testDispatcher) {
        type(open(), "typed\n")
        isOnline = false
        val offline = open()
        offline.resumeDraft()
        advanceUntilIdle()
        assertThat(offline.text).isEqualTo("typed\n")
        assertThat(offline.notice).isEqualTo(LibraryEditorNotice.Refused(LibraryEditorRefusal.OFFLINE))

        isOnline = true
        val next = open()
        next.resumeDraft()
        next.field.setTextAndPlaceCursorAtEnd("typed on\n")
        settle()
        next.save()

        assertThat(next.state.value.changed).containsExactly("index.html")
        assertThat(stored?.files?.single()?.text).isEqualTo("typed on\n")
    }

    @Test
    fun `an app killed while publishing finds its version, or offers the draft when there is none`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        val never = CompletableDeferred<Answer>()
        nextAnswer = { never.await() }
        publish(viewModel)
        assertThat(stored?.unanswered?.single()?.base).isEqualTo(3)
        val atKill = stored

        val unsent = open()
        assertThat(unsent.state.value.question).isEqualTo(LibraryEditorQuestion.Resume(3, listOf("index.html")))
        unsent.resumeDraft()
        advanceUntilIdle()
        assertThat(unsent.notice).isEqualTo(LibraryEditorNotice.NotYet(3))

        stored = atKill
        colleaguePublishes("index.html" to "mine\n")
        val arrived = open()

        assertThat(arrived.state.value.question).isNull()
        assertThat(arrived.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(arrived.state.value.version).isEqualTo(4)
        assertThat(arrived.text).isEqualTo("mine\n")
        assertThat(arrived.state.value.changed).isEmpty()
        assertThat(stored).isNull()
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `a found draft stays until the user has answered, and goes when they discard it`() = runTest(testDispatcher) {
        type(open(), "typed\n")
        val left = open()
        left.dismissQuestion()
        advanceUntilIdle()
        assertThat(left.exit.value).isEqualTo(LibraryEditorExit.Back)
        leave(left)
        assertThat(stored?.files?.single()?.text).isEqualTo("typed\n")

        val next = open()
        next.discardDraft()
        advanceUntilIdle()

        assertThat(stored).isNull()
        assertThat(next.text).isEqualTo("<h1>Pier</h1>\n")
    }

    @Test
    fun `back asks only about real changes, and discarding erases the draft`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "typed\n")
        viewModel.requestBack()
        advanceUntilIdle()
        assertThat(viewModel.state.value.question).isEqualTo(LibraryEditorQuestion.Discard)
        assertThat(viewModel.exit.value).isNull()

        viewModel.discard()
        advanceUntilIdle()
        leave(viewModel)
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Back)
        assertThat(stored).isNull()

        val undone = open()
        type(undone, "typed\n")
        type(undone, "<h1>Pier</h1>\n")
        undone.requestBack()
        advanceUntilIdle()
        assertThat(undone.exit.value).isEqualTo(LibraryEditorExit.Back)
        assertThat(stored).isNull()
    }

    @Test
    fun `a screen taken away right after a key stores its text`() = runTest(testDispatcher) {
        val viewModel = open()
        viewModel.field.setTextAndPlaceCursorAtEnd("last\n")

        leave(viewModel)

        assertThat(stored?.files?.single()?.text).isEqualTo("last\n")
    }

    @Test
    fun `a key that arrives while the published editor goes away is kept as the next draft`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "one\n")
        publish(viewModel)
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(4, "index.html"))

        type(viewModel, "one more\n")
        leave(viewModel)

        assertThat(stored?.base).isEqualTo(4)
        assertThat(stored?.files?.single()?.text).isEqualTo("one more\n")
    }

    @Test
    fun `a key that arrives after discarding brings nothing back`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "one\n")
        viewModel.requestBack()
        settle()
        viewModel.discard()

        type(viewModel, "one more\n")
        leave(viewModel)

        assertThat(stored).isNull()
    }

    @Test
    fun `a taken up draft opens at the file that was asked for`() = runTest(testDispatcher) {
        type(open(), "mine\n")
        val viewModel = open(path = "site.css")
        viewModel.resumeDraft()
        advanceUntilIdle()
        assertThat(viewModel.state.value.file?.path).isEqualTo("site.css")
        assertThat(viewModel.text).isEqualTo("a{}\n")

        // Someone who has begun in the file there was stays in it.
        val answer = CompletableDeferred<Unit>()
        nextLook = { answer.await().let { null } }
        val busy = open(path = "site.css")
        busy.resumeDraft()
        runCurrent()
        type(busy, "mine 2\n")
        answer.complete(Unit)
        advanceUntilIdle()
        assertThat(busy.state.value.file?.path).isEqualTo("index.html")
    }

    @Test
    fun `a build problem opens its file at its place, marked until that file changes`() = runTest(testDispatcher) {
        versions[3] = mapOf("index.html" to "a\n", "App.tsx" to "one\ntwo\nthree\n")
        val viewModel = open()

        viewModel.goToProblem(LibraryBuildProblem("Expected )", "App.tsx", line = 2, column = 3))
        advanceUntilIdle()

        assertThat(viewModel.state.value.file?.path).isEqualTo("App.tsx")
        assertThat(viewModel.field.selection.start).isEqualTo(6)
        assertThat(viewModel.state.value.mark).isEqualTo(LibraryEditorMark("App.tsx", 2))
        settle()
        assertThat(viewModel.state.value.mark).isNotNull()
        type(viewModel, "fixed\n")
        assertThat(viewModel.state.value.mark).isNull()
    }

    @Test
    fun `without the edit right there is nothing to edit`() = runTest(testDispatcher) {
        permissions = PermissionBits.VIEW

        assertThat(open().state.value.content).isEqualTo(LibraryEditorContent.Gone)
    }

    @Test
    fun `text the device can't store is said to be at risk, next to any other notice`() = runTest(testDispatcher) {
        val viewModel = open()
        isDiskFine = false
        type(viewModel, "mine\n")
        assertThat(viewModel.state.value.notKept).isTrue()

        nextAnswer = { Answer(refused(503, "build_unavailable")) }
        publish(viewModel)
        type(viewModel, "mine 2\n")
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(LibraryEditorRefusal.BUILD_UNAVAILABLE))
        assertThat(viewModel.state.value.notKept).isTrue()
        isDiskFine = true
        type(viewModel, "mine 3\n")
        assertThat(viewModel.state.value.notKept).isFalse()
        isDiskFine = false

        nextAnswer = { CompletableDeferred<Answer>().await() }
        publish(viewModel)
        viewModel.requestBack()
        advanceUntilIdle()
        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.state.value.question).isEqualTo(LibraryEditorQuestion.Discard)
    }

    @Test
    fun `a stored draft that can't be read is neither lost nor taken for none`() = runTest(testDispatcher) {
        type(open(), "typed\n")
        isDiskFine = false
        val viewModel = open()
        assertThat(viewModel.state.value.content).isEqualTo(LibraryEditorContent.Failed)
        leave(viewModel)

        isDiskFine = true
        viewModel.retry()
        val next = open()

        assertThat(next.state.value.question).isEqualTo(LibraryEditorQuestion.Resume(3, listOf("index.html")))
    }
}
