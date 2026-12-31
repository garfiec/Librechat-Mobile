package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModelStore
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.dao.DraftDao
import com.garfiec.librechat.core.data.db.entity.DraftEntity
import com.garfiec.librechat.core.data.repository.ArtifactDraftRepository
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.ArtifactMessage
import com.garfiec.librechat.core.model.EditArtifactRequest
import com.garfiec.librechat.core.model.MessageTexts
import com.garfiec.librechat.feature.chat.components.artifact.Artifact
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorNotice
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorText
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.library.LibraryEditorRefusal
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** The editor against a server that follows the real one's rules for revisions. */
@OptIn(ExperimentalCoroutinesApi::class)
class ArtifactEditorViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val opening = """:::artifact{identifier="pier" type="text/html" title="Pier"}"""
    private val place = ArtifactPlace("c1", "m1", 0, listOf(opening))

    /** The stored code of the message's one artifact, and how often an edit changed it. */
    private var code = "<h1>Pier</h1>"
    private var revision = 0
    private var stored: () -> String? = { "Here:\n\n$opening\n```html\n$code\n```\n:::" }
    private var active = emptySet<String>()
    private var isOnline = true
    private var beforeSending: CompletableDeferred<Unit>? = null
    private val sent = mutableListOf<EditArtifactRequest>()

    /** Runs in place of the next answer to an edit; true lets the edit arrive before it. */
    private var nextAnswer: Pair<Boolean, suspend () -> Result.Error>? = null

    private val lost = Result.Error(IOException("reset"), kind = FailureKind.Network)
    private fun refused(status: Int) = Result.Error(ApiException(status, "no"), kind = FailureKind.Server)

    private fun message() = stored()?.let { ArtifactMessage(MessageTexts(emptyList(), it), mapOf(0 to revision)) }

    /** `unescapeLaTeX` of the server, which both texts of an edit go through. */
    private fun unescaped(text: String) = text.replace(Regex("""\\\\?\$""")) { "$" }

    private val messages = mockk<MessageRepository> {
        coEvery { getArtifactMessage("c1", "m1", any()) } answers { if (isOnline) Result.Success(message()) else lost }
        coEvery { editArtifact("m1", any(), any()) } coAnswers {
            val request = secondArg<EditArtifactRequest>()
            sent += request
            val answer = nextAnswer.also { nextAnswer = null }
            val original = unescaped(request.original).removeSuffix("\n")
            val status = when {
                message() == null -> 404
                request.revision != revision -> 409
                (original.isEmpty() && code.isNotBlank()) || original !in code -> 400
                else -> null
            }
            if (status == null && answer?.first != false) {
                code = code.replaceFirst(original, unescaped(request.updated))
                revision++
            }
            answer?.second?.invoke() ?: status?.let(::refused) ?: Result.Success(message()!!)
        }
    }
    private val chats = mockk<ChatRepository> {
        coEvery { getActiveJobIds() } coAnswers {
            beforeSending?.await()
            if (isOnline) Result.Success(active) else lost
        }
    }
    private val handoff = ArtifactViewerHandoff()
    private val accounts = InMemoryActiveAccountProvider().apply { set(AccountId("a")) }

    /** What the device has stored, which outlives the app. */
    private val rows = mutableMapOf<String, DraftEntity>()
    private var isDiskFine = true
    private val dao = mockk<DraftDao> {
        coEvery { getDraftForAccount(any(), any()) } answers { if (isDiskFine) rows[firstArg()] else throw IOException("disk") }
        coEvery { upsertDraft(any()) } answers {
            if (!isDiskFine) throw IOException("full")
            firstArg<DraftEntity>().let { rows[it.conversationId] = it }
        }
        coEvery { deleteDraftForAccount(any(), any()) } answers { rows.remove(firstArg<String>()) }
    }
    private var drafts = newApp()

    /** The drafts as an app that was just started has them. */
    private fun newApp() = ArtifactDraftRepository(
        draftDao = dao,
        activeAccountProvider = accounts,
        roster = mockk<AccountRoster> { coEvery { contains(any()) } returns true },
        scope = CoroutineScope(testDispatcher),
        dispatcher = testDispatcher,
    )

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open(hadChanges: Boolean = false, place: ArtifactPlace = this@ArtifactEditorViewModelTest.place) =
        ArtifactEditorViewModel(
            messages = messages,
            chats = chats,
            handoff = handoff,
            accounts = accounts,
            drafts = drafts,
            place = place,
            hadChanges = hadChanges,
            scope = CoroutineScope(testDispatcher),
            mainDispatcher = testDispatcher,
            defaultDispatcher = testDispatcher,
        ).also { advanceUntilIdle() }

    private val ArtifactEditorViewModel.field get() = (state.value.content as ArtifactEditorText.Text).field
    private val ArtifactEditorViewModel.text get() = field.text.toString()
    private val ArtifactEditorViewModel.notice get() = state.value.notice

    private fun TestScope.type(viewModel: ArtifactEditorViewModel, text: String) {
        viewModel.field.setTextAndPlaceCursorAtEnd(text)
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    private fun TestScope.save(viewModel: ArtifactEditorViewModel) {
        viewModel.save()
        advanceUntilIdle()
    }

    private fun TestScope.leave(viewModel: ArtifactEditorViewModel) {
        ViewModelStore().apply { put("editor", viewModel) }.clear()
        advanceUntilIdle()
    }

    @Test
    fun `a saved text is in the message and in the viewer that opened the editor`() = runTest(testDispatcher) {
        val shown = Artifact("pier", "text/html", "Pier", null, code, place = place)
        handoff.reopenAfterEdit("c1", ArtifactViewerHandoff.Entry(shown, listOf(shown)))
        val viewModel = open()
        assertThat(viewModel.text).isEqualTo("<h1>Pier</h1>")
        assertThat(viewModel.state.value.canSave).isFalse()

        type(viewModel, "<h1>Quay</h1>\r\n<p>\n")
        assertThat(viewModel.state.value.canSave).isTrue()
        save(viewModel)

        assertThat(sent.single()).isEqualTo(EditArtifactRequest(0, "<h1>Pier</h1>", "<h1>Quay</h1>\n<p>\n", 0))
        assertThat(viewModel.isDone.value).isTrue()
        assertThat(handoff.takeEdited("c1")).isTrue()
        val entry = handoff.takeReopened("c1")!!
        assertThat(entry.artifact.content).isEqualTo("<h1>Quay</h1>\n<p>")
        assertThat(entry.versions).containsExactly(entry.artifact)
        leave(viewModel)
        assertThat(open().notice).isNull()
    }

    @Test
    fun `somebody else's change is shown, and replaced only when the user says so`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        code = "theirs"
        revision = 1
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Conflict("<h1>Pier</h1>", "theirs"))
        // Saving again is not a yes.
        save(viewModel)
        assertThat(viewModel.notice).isInstanceOf(ArtifactEditorNotice.Conflict::class.java)
        assertThat(code).isEqualTo("theirs")

        code = "theirs, again"
        revision = 2
        viewModel.saveMine()
        advanceUntilIdle()
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Conflict("theirs", "theirs, again"))
        assertThat(code).isEqualTo("theirs, again")
        assertThat(viewModel.text).isEqualTo("mine")

        viewModel.saveMine()
        advanceUntilIdle()
        assertThat(code).isEqualTo("mine")
        assertThat(viewModel.isDone.value).isTrue()
    }

    @Test
    fun `a saved text whose answer got lost counts as saved, and is not saved twice`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        nextAnswer = true to { lost }
        save(viewModel)

        assertThat(viewModel.isDone.value).isTrue()
        assertThat(sent).hasSize(1)
        assertThat(revision).isEqualTo(1)
    }

    @Test
    fun `a text saved without an answer is the user's own when they save another`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        nextAnswer = true to {
            isOnline = false
            lost
        }
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Unclear)
        assertThat(viewModel.state.value.canSave).isTrue()

        isOnline = true
        type(viewModel, "mine, longer")
        save(viewModel)
        assertThat(viewModel.isDone.value).isTrue()
        assertThat(code).isEqualTo("mine, longer")
    }

    @Test
    fun `a conflict that may be with the user's own text is not told as one`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        // The request was sent twice, and only the second one's answer came through.
        nextAnswer = true to {
            isOnline = false
            refused(409)
        }
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Unclear)

        isOnline = true
        type(viewModel, "mine, longer")
        save(viewModel)
        assertThat(viewModel.isDone.value).isTrue()
        assertThat(code).isEqualTo("mine, longer")
    }

    @Test
    fun `every failure says why and keeps the text`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        for ((status, reason) in mapOf(
            401 to LibraryEditorRefusal.SIGNED_OUT,
            413 to LibraryEditorRefusal.REQUEST_TOO_LARGE,
            429 to LibraryEditorRefusal.TOO_OFTEN,
            500 to LibraryEditorRefusal.OTHER,
        )) {
            nextAnswer = false to { refused(status) }
            save(viewModel)
            assertWithMessage("$status").that(viewModel.notice).isEqualTo(ArtifactEditorNotice.Refused(reason))
            assertThat(handoff.unsaved).isNull()
        }
        active = setOf("c1")
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Writing)
        isOnline = false
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Refused(LibraryEditorRefusal.OFFLINE))
        isOnline = true
        active = emptySet()
        type(viewModel, "mine\n```\nmore")
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.EndsEarly)

        assertThat(sent).hasSize(4)
        assertThat(code).isEqualTo("<h1>Pier</h1>")
        assertThat(viewModel.text).isEqualTo("mine\n```\nmore")
        assertThat(viewModel.isDone.value).isFalse()
    }

    @Test
    fun `a message that was changed or deleted meanwhile takes no text`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        val before = stored
        for (now in listOf<() -> String?>({ null }, { "No artifact." }, { ":::artifact{title=\"New\"}\nx\n:::\n${before()}" })) {
            stored = now
            nextAnswer = false to { refused(400) }
            save(viewModel)
            assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Refused(LibraryEditorRefusal.GONE))
        }
        assertThat(viewModel.text).isEqualTo("mine")
        leave(viewModel)
        val again = open()
        assertThat(again.text).isEqualTo("mine")
        again.discard()
        assertThat(open().state.value.content).isEqualTo(ArtifactEditorText.Gone)
    }

    @Test
    fun `nothing is edited while a reply is written, or in a message that can't be read`() = runTest(testDispatcher) {
        active = setOf("c1")
        val viewModel = open()
        assertThat(viewModel.state.value.content).isEqualTo(ArtifactEditorText.Writing)
        isOnline = false
        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.state.value.content).isEqualTo(ArtifactEditorText.Failed)
        isOnline = true
        active = setOf("c2")
        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.text).isEqualTo("<h1>Pier</h1>")
    }

    @Test
    fun `leaving asks only about changes`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        viewModel.requestBack()
        assertThat(viewModel.state.value.asksDiscard).isTrue()
        assertThat(viewModel.isDone.value).isFalse()
        viewModel.keepEditing()
        type(viewModel, "<h1>Pier</h1>")
        viewModel.requestBack()
        assertThat(viewModel.isDone.value).isTrue()

        val other = open()
        type(other, "mine")
        other.requestBack()
        other.discard()
        assertThat(other.isDone.value).isTrue()
        leave(other)
        assertThat(open().text).isEqualTo("<h1>Pier</h1>")
        assertThat(rows).isEmpty()
    }

    @Test
    fun `a save goes on when the editor closes, and the open chat and viewer follow it`() = runTest(testDispatcher) {
        for (reaches in listOf(true, false)) {
            val before = code
            val answer = CompletableDeferred<Unit>()
            val viewModel = open()
            type(viewModel, "mine, $reaches")
            nextAnswer = reaches to {
                answer.await()
                lost
            }
            save(viewModel)
            assertThat(viewModel.state.value.saving).isTrue()
            viewModel.requestBack()
            advanceUntilIdle()
            assertThat(viewModel.state.value.asksDiscard).isFalse()
            assertThat(viewModel.isDone.value).isTrue()
            leave(viewModel)
            assertThat(rows).hasSize(1)

            answer.complete(Unit)
            advanceUntilIdle()
            assertThat(handoff.takeLastEdit()?.text).isEqualTo("mine, true".takeIf { reaches })
            assertThat(handoff.takeEdited("c1")).isEqualTo(reaches)
            assertThat(code).isEqualTo(if (reaches) "mine, true" else before)
            // What wasn't saved is there for the next editor.
            assertThat(rows).hasSize(if (reaches) 0 else 1)
        }
        assertThat(open().text).isEqualTo("mine, false")
    }

    @Test
    fun `a save that fails after the editor closed is told in the chat`() = runTest(testDispatcher) {
        for (isKept in listOf(false, true)) {
            val answer = CompletableDeferred<Unit>()
            val viewModel = open()
            isDiskFine = isKept
            type(viewModel, "mine")
            nextAnswer = false to {
                answer.await()
                refused(500)
            }
            save(viewModel)
            if (isKept) viewModel.requestBack()
            leave(viewModel)
            answer.complete(Unit)
            advanceUntilIdle()
            assertThat(handoff.unsaved).isEqualTo(ArtifactViewerHandoff.Unsaved(place, isKept))
            isDiskFine = true
        }
        assertThat(open().text).isEqualTo("mine")
    }

    @Test
    fun `an editor opened again during a save knows the text as the user's own, and follows the save`() = runTest(testDispatcher) {
        for (isSettled in listOf(true, false)) {
            val answer = CompletableDeferred<Unit>()
            val viewModel = open()
            type(viewModel, "mine, $isSettled")
            nextAnswer = true to {
                answer.await()
                lost
            }
            beforeSending = CompletableDeferred()
            save(viewModel)
            viewModel.requestBack()
            leave(viewModel)

            val again = open()
            beforeSending?.complete(Unit)
            advanceUntilIdle()
            assertThat(again.notice).isEqualTo(ArtifactEditorNotice.Restored)
            if (isSettled) {
                answer.complete(Unit)
                advanceUntilIdle()
                assertThat(again.notice).isNull()
                assertThat(again.state.value.isChanged).isFalse()
                assertThat(again.isDone.value).isFalse()
            }
            type(again, "longer, $isSettled")
            save(again)
            assertThat(again.isDone.value).isTrue()
            assertThat(code).isEqualTo("longer, $isSettled")
            assertThat(rows).isEmpty()
            answer.complete(Unit)
            advanceUntilIdle()
            assertThat(handoff.unsaved).isNull()
        }
    }

    @Test
    fun `a save that ends under the editor of another artifact leaves no draft`() = runTest(testDispatcher) {
        val other = ":::artifact{title=\"Other\"}"
        val before = stored
        stored = { "${before()}\n$other\nx\n:::" }
        val first = place.copy(openings = listOf(opening, other))
        val answer = CompletableDeferred<Unit>()
        val viewModel = open(place = first)
        type(viewModel, "mine")
        nextAnswer = true to {
            answer.await()
            lost
        }
        save(viewModel)
        viewModel.requestBack()
        leave(viewModel)
        val otherEditor = open(place = first.copy(index = 1))
        assertThat(rows).hasSize(1)
        answer.complete(Unit)
        advanceUntilIdle()
        assertThat(rows).isEmpty()
        assertThat(otherEditor.text).isEqualTo("x")
    }

    @Test
    fun `a text that was never sent is somebody else's when the message has it`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        active = setOf("c1")
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Writing)
        active = emptySet()
        code = "mine"
        revision = 1
        type(viewModel, "mine, longer")
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Conflict("<h1>Pier</h1>", "mine"))
    }

    @Test
    fun `only a text the device doesn't have counts as lost with the app`() = runTest(testDispatcher) {
        val viewModel = open()
        viewModel.field.setTextAndPlaceCursorAtEnd("mine")
        Snapshot.sendApplyNotifications()
        testDispatcher.scheduler.runCurrent()
        assertThat(viewModel.state.value.isUnstored).isTrue()
        advanceUntilIdle()
        assertThat(viewModel.state.value.isUnstored).isFalse()
        isDiskFine = false
        type(viewModel, "mine, longer")
        assertThat(viewModel.state.value.isUnstored).isTrue()
        isDiskFine = true
        leave(viewModel)
        assertThat(open().state.value.isUnstored).isFalse()

        rows.clear()
        drafts = newApp()
        val temporary = open(place = place.copy(isTemporary = true))
        assertThat(temporary.state.value.isUnstored).isFalse()
        type(temporary, "mine")
        assertThat(temporary.state.value.isUnstored).isTrue()
    }

    @Test
    fun `leaving while saving asks when the device can't keep the text`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        isDiskFine = false
        val answer = CompletableDeferred<Unit>()
        nextAnswer = false to {
            answer.await()
            lost
        }
        save(viewModel)
        viewModel.requestBack()
        advanceUntilIdle()
        assertThat(viewModel.state.value.asksDiscard).isTrue()
        assertThat(viewModel.isDone.value).isFalse()
        answer.complete(Unit)
        advanceUntilIdle()
        assertThat(viewModel.text).isEqualTo("mine")
    }

    @Test
    fun `discarding a text that was saved after all shows it in the chat`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        nextAnswer = true to {
            isOnline = false
            lost
        }
        save(viewModel)
        isOnline = true
        viewModel.discard()
        leave(viewModel)
        assertThat(handoff.takeLastEdit()).isEqualTo(ArtifactViewerHandoff.Edit(place, "mine"))
        assertThat(rows).isEmpty()
    }

    @Test
    fun `typed text outlives the app, also when nothing closed the editor`() = runTest(testDispatcher) {
        type(open(), "mine")
        drafts = newApp()

        val viewModel = open(hadChanges = true)
        assertThat(viewModel.text).isEqualTo("mine")
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Restored)
        save(viewModel)
        assertThat(code).isEqualTo("mine")
        assertThat(rows).isEmpty()
    }

    @Test
    fun `a save the app was killed in is known to the next one`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        nextAnswer = true to { awaitCancellation() }
        save(viewModel)
        drafts = newApp()

        val again = open(hadChanges = true)
        type(again, "mine, longer")
        save(again)
        assertThat(again.isDone.value).isTrue()
        assertThat(code).isEqualTo("mine, longer")
    }

    @Test
    fun `text typed back to what it was leaves no draft`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        assertThat(rows).hasSize(1)
        type(viewModel, "<h1>Pier</h1>")
        assertThat(rows).isEmpty()
    }

    @Test
    fun `the user is told while the device can't store the text, and nothing is written over what can't be read`() =
        runTest(testDispatcher) {
            val viewModel = open()
            isDiskFine = false
            type(viewModel, "mine")
            assertThat(viewModel.state.value.notKept).isTrue()
            assertThat(open().state.value.content).isEqualTo(ArtifactEditorText.Failed)
            isDiskFine = true
            val again = open()
            type(again, "mine, again")
            assertThat(again.state.value.notKept).isFalse()
            assertThat(rows).hasSize(1)
        }

    @Test
    fun `a draft follows its artifact to another place, and leaves the others alone`() = runTest(testDispatcher) {
        val other = ":::artifact{title=\"Other\"}"
        type(open(), "mine")
        val before = stored
        stored = { "$other\nx\n:::\n${before()}" }
        val otherPlace = ArtifactPlace("c1", "m1", 0, listOf(other, opening))
        val otherEditor = open(place = otherPlace)
        assertThat(otherEditor.text).isEqualTo("x")
        type(otherEditor, "y")
        leave(otherEditor)

        val moved = open(place = otherPlace.copy(index = 1))
        assertThat(moved.text).isEqualTo("mine")
        assertThat(moved.notice).isEqualTo(ArtifactEditorNotice.Restored)
        assertThat(open(place = otherPlace).text).isEqualTo("y")
    }

    @Test
    fun `a draft of an artifact that was renamed or rewritten is shown, and replaces nothing unasked`() = runTest(testDispatcher) {
        type(open(), "mine")
        val renamed = opening.replace("Pier", "Quay")
        stored = { "$renamed\n```html\n$code\n```\n:::" }
        code = "theirs"
        val viewModel = open(place = ArtifactPlace("c1", "m1", 0, listOf(renamed)))
        assertThat(viewModel.text).isEqualTo("mine")
        save(viewModel)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Conflict("<h1>Pier</h1>", "theirs"))
        assertThat(code).isEqualTo("theirs")
    }

    @Test
    fun `a temporary chat's text is never stored on the device`() = runTest(testDispatcher) {
        val temporary = place.copy(isTemporary = true)
        val viewModel = open(place = temporary)
        type(viewModel, "mine")
        leave(viewModel)
        assertThat(rows).isEmpty()
        assertThat(open(place = temporary).text).isEqualTo("mine")

        drafts = newApp()
        val lostOne = open(hadChanges = true, place = temporary)
        assertThat(lostOne.text).isEqualTo("<h1>Pier</h1>")
        assertThat(lostOne.notice).isEqualTo(ArtifactEditorNotice.Lost)
    }

    @Test
    fun `dollar signs and backslashes are saved as typed`() = runTest(testDispatcher) {
        code = """cost \$5 and $6, \\$7"""
        val viewModel = open()
        type(viewModel, """cost \$8 and $9, \\\$10""")
        save(viewModel)
        assertThat(viewModel.isDone.value).isTrue()
        assertThat(sent).hasSize(1)
        assertThat(code).isEqualTo("""cost \$8 and $9, \\\$10""")

        val other = open()
        type(other, """$$\\ce{H2O}$$""")
        save(other)
        assertThat(other.notice).isEqualTo(ArtifactEditorNotice.FormulaRewritten)
        assertThat(sent).hasSize(1)
    }

    @Test
    fun `a text the editor was closed on is back, for its account and with what it was based on`() = runTest(testDispatcher) {
        val viewModel = open()
        type(viewModel, "mine")
        code = "theirs"
        revision = 1
        leave(viewModel)

        accounts.set(AccountId("b"))
        assertThat(open().text).isEqualTo("theirs")
        accounts.set(AccountId("a"))
        isOnline = false
        val again = open()
        assertThat(again.text).isEqualTo("mine")
        assertThat(again.notice).isEqualTo(ArtifactEditorNotice.Restored)
        assertThat(again.state.value.canSave).isTrue()
        save(again)
        assertThat(again.notice).isEqualTo(ArtifactEditorNotice.Refused(LibraryEditorRefusal.OFFLINE))
        isOnline = true
        save(again)
        assertThat(again.notice).isEqualTo(ArtifactEditorNotice.Conflict("<h1>Pier</h1>", "theirs"))
    }

    @Test
    fun `an app that was killed before the text was stored says that it is lost`() = runTest(testDispatcher) {
        val viewModel = open(hadChanges = true)
        assertThat(viewModel.notice).isEqualTo(ArtifactEditorNotice.Lost)
        assertThat(viewModel.text).isEqualTo("<h1>Pier</h1>")
        assertThat(viewModel.state.value.isChanged).isFalse()
    }
}
