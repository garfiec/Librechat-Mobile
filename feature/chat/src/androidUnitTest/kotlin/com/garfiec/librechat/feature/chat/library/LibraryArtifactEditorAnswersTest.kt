package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/** What becomes of the text when a publishing gets no answer, a late one, or company. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactEditorAnswersTest : LibraryArtifactEditorHarness() {
    @Test
    fun `a version whose answer was lost is found, also under a newer one, and not published twice`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { Answer(lost, arrives = true) }

        publish(viewModel)
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(4, "index.html"))

        val second = open()
        type(second, "mine 2\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(second)
        assertThat(second.notice).isEqualTo(LibraryEditorNotice.Unclear)
        assertThat(second.text).isEqualTo("mine 2\n")
        colleaguePublishes("index.html" to "mine 2\n")
        repeat(3) { colleaguePublishes("index.html" to "theirs $it\n") }
        isOnline = true
        second.checkAgain()
        advanceUntilIdle()

        assertThat(second.exit.value).isEqualTo(LibraryEditorExit.Published(5, "index.html"))
        assertThat(sent).hasSize(2)
    }

    @Test
    fun `a version that didn't arrive can be sent again, and one that arrives late isn't doubled`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { Answer(refused(502, "")) }
        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.NotYet(3))
        assertThat(stored?.unanswered).hasSize(1)

        // The first arrives while the second is on its way.
        nextAnswer = { colleaguePublishes("index.html" to "mine\n").let { Answer(null) } }
        publish(viewModel)

        assertThat(versions.keys).containsExactly(3, 4)
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(4, "index.html"))
    }

    @Test
    fun `what was typed after a lost answer goes on top of the version that did arrive`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        colleaguePublishes("index.html" to "mine\n")
        isOnline = true

        type(viewModel, "mine, and more\n")
        publish(viewModel)

        assertThat(sent.last().baseVersion).isEqualTo(4)
        assertThat(versions[5]!!["index.html"]).isEqualTo("mine, and more\n")
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(5, "index.html"))
    }

    /** Does nothing until [drain], so that a test can act while the editor works something out. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()
        var isHolding = false
        override fun isDispatchNeeded(context: CoroutineContext) = isHolding
        override fun dispatch(context: CoroutineContext, block: Runnable) = waiting.addLast(block)
        fun release(settle: () -> Unit) {
            isHolding = false
            while (waiting.isNotEmpty()) {
                waiting.removeFirst().run()
                settle()
            }
        }
    }

    @Test
    fun `a colleague's version that has the lost text isn't taken for ours in the other files`() = runTest(testDispatcher) {
        val viewModel = open()
        choose(viewModel, "site.css")
        type(viewModel, "mine\n", path = "index.html")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        colleaguePublishes("index.html" to "mine\n", "site.css" to "theirs\n")
        isOnline = true

        type(viewModel, "my css\n", path = "site.css")
        publish(viewModel)

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("site.css")))
        assertThat(versions[versions.lastKey()]!!["site.css"]).isEqualTo("theirs\n")
    }

    @Test
    fun `a version made after ours was cleared out keeps its own changes`() = runTest(testDispatcher) {
        maxVersions = 1
        val viewModel = open()
        choose(viewModel, "site.css")
        type(viewModel, "mine\n", path = "index.html")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        colleaguePublishes("index.html" to "mine\n")
        colleaguePublishes("site.css" to "theirs\n")
        isOnline = true

        type(viewModel, "my css\n", path = "site.css")
        publish(viewModel)

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(5, listOf("site.css")))
        assertThat(versions[versions.lastKey()]!!["site.css"]).isEqualTo("theirs\n")
    }

    @Test
    fun `a key typed into another file while publishing on top is not put over the other version`() = runTest(testDispatcher) {
        val held = HeldDispatcher()
        val viewModel = open(dispatcher = held)
        choose(viewModel, "site.css")
        type(viewModel, "mine\n", path = "index.html")
        choose(viewModel, "site.css")
        colleaguePublishes("site.css" to "theirs\n")
        publish(viewModel)
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, emptyList()))

        held.isHolding = true
        viewModel.publishOnTop()
        runCurrent()
        viewModel.field.setTextAndPlaceCursorAtEnd("my css\n")
        held.release { settle() }
        settle()
        assertThat(viewModel.text).isEqualTo("my css\n")
        publish(viewModel)

        assertThat(viewModel.notice).isInstanceOf(LibraryEditorNotice.Conflict::class.java)
        assertThat((viewModel.notice as LibraryEditorNotice.Conflict).paths).containsExactly("site.css")
        assertThat(versions[versions.lastKey()]!!["site.css"]).isEqualTo("theirs\n")
    }

    @Test
    fun `what is typed while a draft is checked outlives the news that the draft is published`() = runTest(testDispatcher) {
        type(open(), "typed\n")
        colleaguePublishes("index.html" to "typed\n")
        val answer = CompletableDeferred<Unit>()
        nextLook = { answer.await().let { null } }
        val viewModel = open()
        viewModel.resumeDraft()
        runCurrent()
        type(viewModel, "typed on\n")

        answer.complete(Unit)
        settle()

        assertThat(viewModel.text).isEqualTo("typed on\n")
        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(stored?.files?.single()?.text).isEqualTo("typed on\n")
        publish(viewModel)
        assertThat(versions[5]!!["index.html"]).isEqualTo("typed on\n")
    }

    @Test
    fun `a key typed while its file is published stays, and is told apart from what is out`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        val answer = CompletableDeferred<Answer>()
        nextAnswer = { answer.await() }
        publish(viewModel)
        viewModel.field.setTextAndPlaceCursorAtEnd("mine 2\n")
        answer.complete(Answer(null))
        settle()

        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(stored?.files?.single()?.text).isEqualTo("mine 2\n")
        assertThat(stored?.base).isEqualTo(4)
    }

    @Test
    fun `an editor nobody typed into leaves a newer draft alone`() = runTest(testDispatcher) {
        val older = open()
        type(open(), "newer\n")

        older.save()
        leave(older)

        assertThat(stored?.files?.single()?.text).isEqualTo("newer\n")
    }

    @Test
    fun `an undone change that did arrive is said to be out, and can be taken back`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        colleaguePublishes("index.html" to "mine\n")
        isOnline = true
        type(viewModel, "<h1>Pier</h1>\n")

        viewModel.checkAgain()
        advanceUntilIdle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.state.value.changed).containsExactly("index.html")
        publish(viewModel)
        assertThat(versions[5]!!["index.html"]).isEqualTo("<h1>Pier</h1>\n")
    }

    @Test
    fun `undoing everything doesn't forget a version that may have arrived`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        type(viewModel, "<h1>Pier</h1>\n")
        assertThat(stored?.unanswered).hasSize(1)

        viewModel.requestBack()
        advanceUntilIdle()
        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Back)
        leave(viewModel)
        assertThat(stored?.unanswered).hasSize(1)
        colleaguePublishes("index.html" to "mine\n")
        isOnline = true
        val next = open()
        next.resumeDraft()
        advanceUntilIdle()

        assertThat(next.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(next.text).isEqualTo("<h1>Pier</h1>\n")
        assertThat(next.state.value.changed).containsExactly("index.html")
    }

    @Test
    fun `nothing is said to be published when nothing was`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        type(viewModel, "<h1>Pier</h1>\n")
        isOnline = true

        viewModel.checkAgain()
        advanceUntilIdle()
        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.NotYet(3))

        colleaguePublishes("site.css" to "theirs\n")
        viewModel.checkAgain()
        advanceUntilIdle()
        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.NotMade(4))
    }

    @Test
    fun `an edit published while the version before it was still being built goes out on top of it`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { Answer(Result.Error(ApiException(504, "Gateway Timeout"), kind = FailureKind.Server)) }
        publish(viewModel)
        type(viewModel, "mine 2\n")
        nextAnswer = { colleaguePublishes("index.html" to "mine\n").let { Answer(null) } }

        publish(viewModel)

        assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Published(5, "index.html"))
        assertThat(versions[5]!!["index.html"]).isEqualTo("mine 2\n")
    }

    @Test
    fun `checking again says that the earlier text is out`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { isOnline = false; Answer(null) }
        publish(viewModel)
        type(viewModel, "mine 2\n")
        colleaguePublishes("index.html" to "mine\n")
        isOnline = true

        viewModel.checkAgain()
        advanceUntilIdle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(stored?.files?.single()?.text).isEqualTo("mine 2\n")
    }

    @Test
    fun `back while publishing leaves, and the next look tells what became of it`() = runTest(testDispatcher) {
        for (arrives in listOf(true, false)) {
            val before = versions.lastKey()
            val viewModel = open()
            type(viewModel, "mine $arrives\n")
            nextAnswer = { CompletableDeferred<Answer>().await() }
            publish(viewModel)
            viewModel.requestBack()
            advanceUntilIdle()
            assertThat(viewModel.exit.value).isEqualTo(LibraryEditorExit.Back)
            leave(viewModel)
            assertThat(stored?.files?.single()?.text).isEqualTo("mine $arrives\n")
            assertThat(stored?.unanswered).hasSize(1)

            if (arrives) colleaguePublishes("index.html" to "mine $arrives\n")
            val next = open()
            next.resumeDraft()
            advanceUntilIdle()
            val expected = if (arrives) LibraryEditorNotice.Arrived(before + 1) else LibraryEditorNotice.NotYet(before)
            assertThat(next.notice).isEqualTo(expected)
        }
    }

    @Test
    fun `text taken back is told to be out when the larger of two unanswered versions has it`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n", path = "index.html")
        nextAnswer = { Answer(lost) }
        publish(viewModel)
        type(viewModel, "my css\n", path = "site.css")
        nextAnswer = {
            nextLook = { lost }
            Answer(lost, arrives = true)
        }
        publish(viewModel)
        assertThat(versions[4]!!["site.css"]).isEqualTo("my css\n")
        type(viewModel, "a{}\n")

        viewModel.checkAgain()
        advanceUntilIdle()

        assertThat(viewModel.exit.value).isNull()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(viewModel.state.value.changed).containsExactly("site.css")
    }

    @Test
    fun `a refusal is told as it is while an earlier version is unanswered`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { Answer(lost) }
        publish(viewModel)

        val answers = mapOf(
            refused(503, "build_unavailable") to LibraryEditorRefusal.BUILD_UNAVAILABLE,
            refused(429, "") to LibraryEditorRefusal.TOO_OFTEN,
            refused(401, "") to LibraryEditorRefusal.SIGNED_OUT,
            refused(400, "") to LibraryEditorRefusal.OTHER,
        )
        for ((answer, reason) in answers) {
            nextAnswer = { Answer(answer) }
            publish(viewModel)
            assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(reason))
            assertThat(stored?.unanswered).hasSize(1)
        }
    }

    @Test
    fun `a version found on opening again is announced to the other screens`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        nextAnswer = { CompletableDeferred<Answer>().await() }
        publish(viewModel)
        viewModel.requestBack()
        advanceUntilIdle()
        leave(viewModel)
        colleaguePublishes("index.html" to "mine\n")

        val next = open()

        assertThat(next.notice).isEqualTo(LibraryEditorNotice.Arrived(4))
        assertThat(announced).containsExactly(ArtifactVersionRef("a1", 4))
    }

    @Test
    fun `an autosave leaves a conflict found meanwhile on screen`() = runTest(testDispatcher) {
        val held = HeldDispatcher()
        val viewModel = open(dispatcher = held)
        type(viewModel, "mine\n")
        colleaguePublishes("index.html" to "theirs\n")
        nextLook = { held.run { isHolding = true }.let { null } }
        publish(viewModel)
        var ran = 0
        held.release {
            held.isHolding = ++ran <= 2
            runCurrent()
            // The versions are compared and the screen is read, and what conflicts is being worked out.
            if (ran == 2) {
                viewModel.field.setTextAndPlaceCursorAtEnd("mine 2\n")
                Snapshot.sendApplyNotifications()
                advanceTimeBy(501)
                runCurrent()
            }
        }
        settle()

        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Conflict(4, listOf("index.html")))
    }

    @Test
    fun `an unanswered version is unclear whatever the look for it is refused with`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine\n")
        for (status in listOf(401, 429, 500)) {
            nextAnswer = {
                nextLook = { Result.Error(ApiException(status, "no")) }
                Answer(lost)
            }
            publish(viewModel)
            assertWithMessage("$status").that(viewModel.notice).isEqualTo(LibraryEditorNotice.Unclear)
        }
    }

    @Test
    fun `an artifact gone or closed to the user while a version is unanswered says so and keeps both`() = runTest(testDispatcher) {
        val reasons = mapOf(403 to LibraryEditorRefusal.MAY_NOT_EDIT, 404 to LibraryEditorRefusal.GONE)
        val viewModel = open()
        type(viewModel, "mine\n")
        for ((status, reason) in reasons) {
            nextAnswer = {
                nextLook = { Result.Error(ApiException(status, "no")) }
                Answer(lost)
            }
            publish(viewModel)
            assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Refused(reason))
            assertThat(viewModel.text).isEqualTo("mine\n")
            assertThat(stored?.unanswered).isNotEmpty()
        }
    }

    @Test
    fun `a look for a resumed draft that ends late takes nothing from what was sent meanwhile`() = runTest(testDispatcher) {
        type(open(), "typed\n")
        val answer = CompletableDeferred<Unit>()
        nextLook = { answer.await().let { null } }
        val viewModel = open()
        viewModel.resumeDraft()
        runCurrent()
        nextAnswer = { CompletableDeferred<Answer>().await() }
        publish(viewModel)
        assertThat(stored?.unanswered).hasSize(1)

        answer.complete(Unit)
        settle()

        assertThat(stored?.unanswered).hasSize(1)
        assertThat(viewModel.state.value.publishing).isTrue()
    }

    @Test
    fun `the note of a published draft isn't put on the next version`() = runTest(testDispatcher) {
        val sentNow = open()
        type(sentNow, "mine\n")
        sentNow.requestPublish()
        advanceUntilIdle()
        (sentNow.state.value.question as LibraryEditorQuestion.Publish).note.setTextAndPlaceCursorAtEnd("First")
        sentNow.save()
        colleaguePublishes("index.html" to "mine\n")
        val viewModel = open()
        viewModel.resumeDraft()
        advanceUntilIdle()
        assertThat(viewModel.notice).isEqualTo(LibraryEditorNotice.Arrived(4))

        type(viewModel, "more\n")
        publish(viewModel)

        assertThat(sent.last().label).isNull()
    }
}
