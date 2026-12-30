package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactDraft
import com.garfiec.librechat.core.data.repository.ArtifactDraftStore
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.random.Random

/**
 * Random sessions of one user, a colleague and a bad connection. After every step two promises hold: what the
 * user typed is stored or published until they discard it, and no version of theirs replaces a colleague's
 * text that they neither saw nor agreed to replace. And when the editor says that the changes are out, no
 * text the user took back is out too, unless it says which file still differs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactEditorPromisesTest : LibraryArtifactEditorHarness() {
    private val paths = listOf("index.html", "site.css", "app.js")
    private var random = Random(0)
    private val log = mutableListOf<String>()
    private var count = 0

    /** Every content a file ever had on the server. */
    private val everOut = mutableSetOf<Pair<String, String>>()

    /** Contents that the user wrote, saw in the editor or agreed to replace. */
    private val known = mutableSetOf<Pair<String, String>>()

    /** What the user typed last in each file, unless they took it back. */
    private val typed = mutableMapOf<String, String>()

    /** What the user put in each file last, also when that is what it had before. */
    private val wanted = mutableMapOf<String, String>()

    /** Hardly any answer comes, so that several versions sent wait for one. */
    private var isBadLine = false

    /** The files whose newest text came from the user. */
    private val isOurs = mutableSetOf<String>()
    private var editor: LibraryArtifactEditorViewModel? = null
    private var kill: () -> Unit = {}

    /** A request that got no answer and is still under way. */
    private var late: PublishLibraryArtifactRequest? = null

    @Test
    fun `text is never lost and a colleague's never overwritten unasked`() = runTest(testDispatcher) {
        repeat(SESSIONS) { seed ->
            start(seed)
            repeat(STEPS) {
                step()
                settle()
                check(seed)
            }
            kill()
        }
    }

    private fun start(seed: Int) {
        random = Random(seed)
        log.clear()
        log += "seed $seed"
        listOf(everOut, known, sent).forEach { it.clear() }
        listOf(typed, wanted).forEach { it.clear() }
        isOurs.clear()
        isBadLine = random.nextBoolean()
        versions.clear()
        versions[3] = paths.associateWith { "$it 0\n" }
        paths.forEach { everOut += it to "$it 0\n" }
        outAt.clear()
        outAt[3] = versions.getValue(3)
        maxVersions = listOf(1, 2, 200).random(random)
        stored = null
        isOnline = true
        nextLook = null
        nextAnswer = null
        late = null
        editor = null
        kill = {}
    }

    private fun chance(percent: Int) = random.nextInt(100) < percent

    private fun TestScope.step() {
        val open = editor ?: return if (chance(30)) elsewhere() else openEditor()
        val state = open.state.value
        when (random.nextInt(12)) {
            0, 1, 2 -> typeSomewhere(open)
            3, 4, 5 -> publishOrAnswer(open)
            6 -> elsewhere()
            7 -> {
                log += "check again"
                if (state.notice == LibraryEditorNotice.Unclear || state.notice is LibraryEditorNotice.NotYet) {
                    nextLook = { meanwhile().let { null } }
                    open.checkAgain()
                    settle()
                    checkClaim(open)
                    if (open.exit.value != null) close(open)
                }
            }
            8 -> goBack(open)
            9 -> {
                log += "killed"
                kill()
            }
            10 -> state.files.randomOrNull(random)?.let {
                log += "look at ${it.path}"
                choose(open, it.path)
                see(open)
            }
            else -> {
                isOnline = !isOnline || chance(30)
                log += "online $isOnline"
            }
        }
    }

    private fun TestScope.openEditor() {
        var isAlive = true
        val opened = open(
            path = paths.random(random),
            store = object : ArtifactDraftStore by drafts {
                override fun put(make: () -> ArtifactDraft?) = drafts.put(if (isAlive) make else ({ stored }))
            },
        )
        editor = opened
        kill = {
            isAlive = false
            opened.viewModelScope.cancel()
            editor = null
        }
        log += "open: ${opened.state.value.question}, ${opened.notice}"
        checkClaim(opened)
        if (opened.state.value.question !is LibraryEditorQuestion.Resume) return see(opened)
        when (random.nextInt(10)) {
            0 -> {
                log += "discard the draft"
                listOf(typed, wanted).forEach { it.clear() }
                opened.discardDraft()
            }
            1 -> {
                opened.dismissQuestion()
                close(opened)
            }
            else -> {
                nextLook = { meanwhile().let { null } }
                opened.resumeDraft()
            }
        }
    }

    private fun TestScope.goBack(open: LibraryArtifactEditorViewModel) {
        open.requestBack()
        settle()
        log += "back: ${open.state.value.question}, ${open.exit.value}"
        if (open.state.value.question == LibraryEditorQuestion.Discard) {
            if (chance(50)) return open.dismissQuestion()
            listOf(typed, wanted).forEach { it.clear() }
            open.discard()
            settle()
        }
        if (open.exit.value != null) close(open)
    }

    private fun close(open: LibraryArtifactEditorViewModel) {
        leave(open)
        editor = null
    }

    private fun see(open: LibraryArtifactEditorViewModel) {
        val path = open.state.value.file?.path ?: return
        if (open.state.value.content is LibraryEditorContent.Text) known += path to open.text
    }

    private fun TestScope.typeSomewhere(open: LibraryArtifactEditorViewModel) {
        val file = open.state.value.files.randomOrNull(random) ?: return
        choose(open, file.path)
        type(open)
    }

    private fun type(open: LibraryArtifactEditorViewModel) {
        val path = open.state.value.file?.path ?: return
        if (open.state.value.content !is LibraryEditorContent.Text) return
        see(open)
        val text = when {
            chance(20) -> known.filter { it.first == path }.random(random).second
            chance(35) -> outAt.getValue(open.state.value.version ?: 3).getValue(path)
            else -> "mine ${count++}\n"
        }
        log += "type $path: ${text.trim()}"
        // Text that was there before may equal what is out, which leaves nothing to keep.
        if ("mine" in text && path to text !in known) typed[path] = text else typed -= path
        known += path to text
        wanted[path] = text
        open.field.setTextAndPlaceCursorAtEnd(text)
    }

    /** What happens while the server takes its time. */
    private fun meanwhile() {
        if (chance(if (isBadLine) 5 else 25)) colleague()
        if (chance(20)) editor?.let(::type)
        if (chance(10)) isOnline = false
    }

    private fun elsewhere() {
        val waiting = late
        if (waiting == null || chance(50)) return colleague()
        late = null
        log += "the late one arrives at ${versions.lastKey()}, made from ${waiting.baseVersion}"
        if (waiting.baseVersion == versions.lastKey()) make(waiting)
    }

    private fun colleague() {
        val files = paths.filter { chance(40) }.ifEmpty { listOf(paths.random(random)) }.associateWith { path ->
            val same = sent.lastOrNull()?.files?.find { it.path == path }?.content
            if (same != null && chance(50)) same else "theirs ${count++}\n"
        }
        colleaguePublishes(*files.toList().toTypedArray())
        files.forEach { (path, text) -> everOut += path to text }
        log += "colleague ${versions.lastKey()}: $files"
    }

    private fun TestScope.publishOrAnswer(open: LibraryArtifactEditorViewModel) {
        if (open.state.value.publishing) return
        nextAnswer = { answer() }
        val conflict = open.notice as? LibraryEditorNotice.Conflict
        when {
            conflict == null || chance(20) -> publish(open)
            conflict.paths.isEmpty() -> open.publishOnTop()
            else -> {
                open.requestReplace()
                val asked = open.state.value.question as LibraryEditorQuestion.Replace
                asked.paths.forEach { path -> outAt[asked.version]?.get(path)?.let { known += path to it } }
                log += "agree to replace ${asked.paths} of ${asked.version}"
                open.replace()
            }
        }
        advanceUntilIdle()
        nextAnswer = null
        log += "publish: ${open.notice}, ${open.exit.value}"
        val isTold = open.notice != null || open.exit.value != null || open.state.value.publishing || open.state.value.changed.isEmpty()
        assertWithMessage("silent: $log").that(isTold).isTrue()
        checkClaim(open)
        if (open.exit.value != null) close(open) else see(open)
    }

    private fun checkClaim(open: LibraryArtifactEditorViewModel) {
        val isPublished = open.exit.value is LibraryEditorExit.Published
        if (!isPublished && open.notice !is LibraryEditorNotice.Arrived) return
        val live = versions.getValue(versions.lastKey())
        val silent = wanted.filter { (path, text) -> path in isOurs && live[path] != text && path !in open.state.value.changed }
        assertWithMessage("said to be out, but $silent is wanted: $log").that(silent).isEmpty()
        if (isPublished) wanted.clear()
    }

    private suspend fun answer(): Answer {
        meanwhile()
        if (chance(if (isBadLine) 70 else 20)) nextLook = { lost }
        return when (random.nextInt(if (isBadLine) 5 else 9)) {
            0 -> Answer(lost)
            1, 2 -> Answer(lost, arrives = true)
            3, 4 -> Answer(Result.Error(ApiException(504, "Gateway Timeout"))).also { late = sent.last() }
            5 -> Answer(refused(listOf(422, 429, 503).random(random), listOf("build_failed", "build_unavailable").random(random)))
            6 -> {
                late = sent.last()
                CompletableDeferred<Answer>().await()
            }
            else -> Answer(null)
        }
    }

    /** The versions as they were made, also those cleared out since. */
    private val outAt = mutableMapOf<Int, Map<String, String>>()

    override fun colleaguePublishes(vararg files: Pair<String, String>) {
        super.colleaguePublishes(*files)
        isOurs -= files.map { it.first }.toSet()
        outAt[versions.lastKey()] = versions.getValue(versions.lastKey())
    }

    override fun make(request: PublishLibraryArtifactRequest) {
        val before = versions.getValue(versions.lastKey())
        for (file in request.files) {
            val replaced = before.getValue(file.path)
            assertWithMessage("${file.path} of ${versions.lastKey()} replaced unasked: $log")
                .that(replaced == file.content || file.path to replaced in known).isTrue()
            everOut += file.path to file.content
        }
        super.make(request)
        isOurs += request.files.map { it.path }
        log += "ours is ${versions.lastKey()}: ${request.files}"
    }

    private fun check(seed: Int) {
        for ((path, text) in typed) {
            val isKept = path to text in everOut || stored?.files?.any { it.path == path && it.text == text } == true
            assertWithMessage("seed $seed: $path '$text' is gone, stored is $stored: $log").that(isKept).isTrue()
        }
    }

    private companion object {
        const val SESSIONS = 1000
        const val STEPS = 40
    }
}
