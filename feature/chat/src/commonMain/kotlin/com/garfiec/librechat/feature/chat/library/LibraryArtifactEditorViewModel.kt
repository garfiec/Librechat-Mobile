package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactDraft
import com.garfiec.librechat.core.data.repository.ArtifactDraftFile
import com.garfiec.librechat.core.data.repository.ArtifactDraftStore
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.SentVersion
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.feature.chat.components.MAX_EDITED_BYTES
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the editor goes when it is done. */
sealed interface LibraryEditorExit {
    data object Back : LibraryEditorExit
    data class Published(val version: Int, val path: String?) : LibraryEditorExit
}

/**
 * Changes to text files of an artifact's newest version, published together as the next one. What is typed
 * is kept in the app's private storage until it is published or discarded, or its account leaves the app.
 */
@Suppress("TooManyFunctions") // one entry point per user action, and the draft they share
class LibraryArtifactEditorViewModel internal constructor(
    private val repository: ArtifactsRepository,
    private val openDraft: suspend (artifactId: String) -> ArtifactDraftStore,
    private val artifactId: String,
    path: String?,
    private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {
    private val publisher = LibraryArtifactPublisher(repository, artifactId, defaultDispatcher)
    private val _state = MutableStateFlow(LibraryArtifactEditorUiState())
    val state: StateFlow<LibraryArtifactEditorUiState> = _state.asStateFlow()

    private val _exit = MutableStateFlow<LibraryEditorExit?>(null)
    val exit: StateFlow<LibraryEditorExit?> = _exit.asStateFlow()

    private var store: ArtifactDraftStore? = null

    /** The files opened so far, by path. */
    private val opened = LinkedHashMap<String, OpenFile>()
    private var base = 0

    /** The file to show once it is listed, unless the user has begun in another. */
    private var wanted = path

    private var unanswered = emptyList<SentVersion>()
    private val note = TextFieldState()

    /** The newest version, when the last look found it. A conflict is about this one. */
    private var newest: LibraryArtifactVersion? = null

    /** The highest version number any look has found. */
    private var highest = 0
    private var loading: Job? = null
    private var saving: Job? = null

    /** The look at the server for a draft that was taken up again, or what the user asked for since. */
    private var working: Job? = null

    /** The version of the user's that the other screens were told about last. */
    private var announced: Int? = null

    /** The store doesn't have what is on screen. */
    private var isDirty = false
    private var storedNote = ""

    /** The stored draft may be written over: it is on screen, or there was none. */
    private var ownsDraft = false

    /** A draft found on opening, and what a look for its unanswered versions said. */
    private var found: Pair<ArtifactDraft, DraftOutcome?>? = null

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        _state.update { it.copy(content = LibraryEditorContent.Loading) }
        val drafts = store ?: openDraft(artifactId).also { store = it }
        val draft = when (val read = drafts.load()) {
            is Result.Success -> read.data?.takeIf { it.files.isNotEmpty() }
            // A draft that can't be read now is not written over: it may be readable later.
            else -> return _state.update { it.copy(content = LibraryEditorContent.Failed) }
        }
        if (draft == null) {
            ownsDraft = true
            return loadNewest()
        }
        val looked = if (draft.unanswered.isEmpty()) null else publisher.check(draft)
        looked?.version?.let(::announce)
        val left = looked?.draft ?: draft
        val changed = withContext(defaultDispatcher) { left.changed }.map { it.path }
        if (changed.isEmpty() && left.unanswered.isEmpty()) return startOver(looked?.version)
        found = draft to looked
        if (changed.isEmpty()) resumeDraft() else ask(LibraryEditorQuestion.Resume(left.base, changed))
    }

    /** Starts again from the newest version, with nothing left to publish. [version] is where the changes went. */
    private suspend fun startOver(version: Int?) {
        ownsDraft = true
        saving?.cancel()
        store?.put { null }
        isDirty = false
        opened.values.forEach { it.watch?.cancel() }
        opened.clear()
        unanswered = emptyList()
        newest = null
        note.clearText()
        storedNote = ""
        _state.update { it.copy(changed = emptySet(), notice = version?.let(LibraryEditorNotice::Arrived)) }
        loadNewest()
    }

    fun resumeDraft() {
        val (draft, looked) = found ?: return
        found = null
        ownsDraft = true
        note.edit { replace(0, length, draft.note) }
        storedNote = draft.note
        ask(null)
        follow(looked?.draft ?: draft, looked?.newest)
        working = viewModelScope.launch {
            settleChanges()
            val outcome = looked ?: publisher.check(draft)
            show(outcome) { version -> startOver(version) }
        }
    }

    fun discardDraft() {
        found = null
        ask(null)
        viewModelScope.launch { startOver(version = null) }
    }

    fun retry() {
        val file = _state.value.file
        when {
            file != null -> open(file)
            ownsDraft -> viewModelScope.launch { loadNewest() }
            else -> viewModelScope.launch { start() }
        }
    }

    fun choose(file: LibraryCodeFile) {
        wanted = null
        if (file.path != _state.value.file?.path) open(file)
    }

    private suspend fun loadNewest() {
        _state.update { it.copy(content = LibraryEditorContent.Loading) }
        when (val result = repository.get(artifactId)) {
            is Result.Success -> {
                val version = result.data.version
                if (version == null || !PermissionBits.has(result.data.artifact.permissions, PermissionBits.EDIT)) {
                    _state.update { it.copy(content = LibraryEditorContent.Gone) }
                    return
                }
                base = version.number
                val files = version.files.map { LibraryCodeFile(it.path, it.size) }
                _state.update { it.copy(version = base, files = files) }
                val shown = wanted ?: _state.value.file?.path
                val first = files.find { it.path == shown } ?: files.find { it.path == version.entry } ?: files.firstOrNull()
                if (first != null) open(first) else _state.update { it.copy(file = null, content = LibraryEditorContent.Failed) }
            }
            is Result.Error -> _state.update {
                it.copy(content = if (result.isGone) LibraryEditorContent.Gone else LibraryEditorContent.Failed)
            }
            Result.Loading -> Unit
        }
    }

    private fun open(file: LibraryCodeFile, line: LibraryBuildProblem? = null) {
        loading?.cancel()
        val held = opened[file.path]
        _state.update { it.copy(file = file, content = held?.content ?: LibraryEditorContent.Loading) }
        if (held != null) {
            line?.let(::goTo)
            return
        }
        loading = viewModelScope.launch {
            val read = withContext(defaultDispatcher) { read(ArtifactVersionRef(artifactId, base), file) }
            val content = when (read) {
                is Read.Editable -> hold(read.file).content
                is Read.Not -> read.content
            }
            _state.update { it.copy(content = content) }
            line?.let(::goTo)
        }
    }

    private suspend fun read(ref: ArtifactVersionRef, file: LibraryCodeFile): Read {
        if (file.size > MAX_EDITED_BYTES) return Read.Not(LibraryEditorContent.TooLarge)
        return when (val read = repository.readText(ref, file)) {
            is LibraryFileText.Text -> read.editable(file.path)?.let(Read::Editable) ?: Read.Not(LibraryEditorContent.MixedLineEndings)
            is LibraryFileText.NotText -> Read.Not(LibraryEditorContent.NotText)
            LibraryFileText.TooLarge -> Read.Not(LibraryEditorContent.TooLarge)
            LibraryFileText.Gone -> Read.Not(LibraryEditorContent.Gone)
            LibraryFileText.Failed -> Read.Not(LibraryEditorContent.Failed)
        }
    }

    private fun hold(file: ArtifactDraftFile): OpenFile {
        val field = TextFieldState(file.text, TextRange.Zero)
        val held = OpenFile(file, field, LibraryEditorContent.Text(field))
        held.watch = viewModelScope.launch {
            // A moved cursor is a new value of the field too.
            var last: CharSequence = file.text
            snapshotFlow { field.text }.collect { text ->
                if (!text.contentEquals(last)) onTyped(file.path)
                last = text
            }
        }
        opened[file.path] = held
        return held
    }

    private fun onTyped(path: String) {
        // Counted as changed at once, so that Back asks; whether it really is takes reading the whole text.
        _state.update { it.copy(changed = it.changed + path, mark = it.mark?.takeIf { mark -> mark.path != path }) }
        isDirty = true
        wanted = null
        if (!ownsDraft || saving?.isActive == true) return
        saving = viewModelScope.launch {
            while (isDirty) {
                delay(SAVE_INTERVAL_MS)
                settleChanges()
                save()
            }
        }
    }

    /** What the editor holds at one moment, on the main thread, where nothing can be typed meanwhile. */
    private inner class Screen {
        private val base = this@LibraryArtifactEditorViewModel.base
        private val unanswered = this@LibraryArtifactEditorViewModel.unanswered
        private val note = this@LibraryArtifactEditorViewModel.note.text.toString()
        private val files = opened.values.map { it.file to it.field.text }

        /** Changed files, and those in a version that may still turn out to be published. */
        fun draft(): ArtifactDraft {
            val awaited = unanswered.flatMapTo(HashSet()) { it.files.keys }
            val kept = files.map { (file, text) -> file.copy(text = text.toString()) }
                .filter { it.path in awaited || it.sha() != it.baseSha }
            return ArtifactDraft(base, kept, note, unanswered)
        }

        fun isSameAs(other: Screen) = base == other.base && unanswered == other.unanswered && files.size == other.files.size &&
            files.zip(other.files).all { (mine, its) -> mine.first === its.first && mine.second.contentEquals(its.second) }
    }

    /**
     * Finds which files really differ from what they started as. The draft returned is what is on screen, also
     * after a key typed while it was worked out, until the caller lets go of the main thread.
     */
    private suspend fun settleChanges(): ArtifactDraft {
        while (true) {
            val screen = Screen()
            val notice = _state.value.notice
            val conflictWith = newest?.takeIf { notice is LibraryEditorNotice.Conflict }
            val (draft, changed, conflict) = withContext(defaultDispatcher) {
                val draft = screen.draft()
                Triple(draft, draft.changed.mapTo(LinkedHashSet()) { it.path }, conflictWith?.let { publisher.conflict(draft, it) })
            }
            if (!screen.isSameAs(Screen()) || notice != _state.value.notice) continue
            _state.update { it.copy(changed = changed, notice = if (notice is LibraryEditorNotice.Conflict) conflict else notice) }
            return draft
        }
    }

    /** Stores what is on screen now, without waiting for a pause in typing. */
    fun save() {
        // A key typed just now may not have been told yet.
        val isStored = !isDirty && note.text.contentEquals(storedNote) &&
            opened.values.all { it.field.text.contentEquals(it.storedText) }
        if (!ownsDraft || isStored) return
        val stored = store()
        viewModelScope.launch { isKept(stored) }
    }

    /** Whether the device took what [store] gave it, which the user is told when it didn't. */
    private suspend fun isKept(stored: Deferred<Boolean>?): Boolean {
        val isKept = stored?.await() == true
        if (!isKept) isDirty = true
        _state.update { it.copy(notKept = !isKept) }
        return isKept
    }

    private fun store(): Deferred<Boolean>? {
        val screen = Screen()
        isDirty = false
        storedNote = note.text.toString()
        opened.values.forEach { it.storedText = it.field.text }
        return store?.put { screen.draft().takeIf { it.files.isNotEmpty() } }
    }

    fun requestBack() {
        viewModelScope.launch {
            val isPublishing = _state.value.publishing
            if (ownsDraft && !isPublishing) {
                settleChanges()
                if (_state.value.changed.isNotEmpty()) return@launch ask(LibraryEditorQuestion.Discard)
                save()
            }
            // What was sent goes on without the editor, so the draft has to stay and know about it.
            val isAwaited = ownsDraft && (isPublishing || unanswered.isNotEmpty())
            if (isAwaited && !isKept(store())) return@launch ask(LibraryEditorQuestion.Discard)
            if (_exit.value == null) close(LibraryEditorExit.Back)
        }
    }

    fun discard() {
        ownsDraft = false
        store?.put { null }
        close(LibraryEditorExit.Back)
    }

    /** The question on screen is answered with no. Without an answer about a found draft there is nothing to edit. */
    fun dismissQuestion() {
        if (_state.value.question is LibraryEditorQuestion.Resume) close(LibraryEditorExit.Back)
        ask(null)
    }

    private fun ask(question: LibraryEditorQuestion?) = _state.update { it.copy(question = question) }

    fun requestPublish() {
        if (_state.value.publishing) return
        viewModelScope.launch {
            settleChanges()
            val paths = _state.value.changed.toList()
            if (paths.isNotEmpty()) ask(LibraryEditorQuestion.Publish(maxOf(base, highest) + 1, paths, note))
        }
    }

    fun publish() {
        ask(null)
        send()
    }

    /** Publishes after the version that appeared meanwhile, unless that turns out to have the same files. */
    fun publishOnTop() {
        viewModelScope.launch { publishAfterNewest(agreed = emptyList()) }
    }

    fun requestReplace() {
        val conflict = _state.value.notice as? LibraryEditorNotice.Conflict ?: return
        ask(LibraryEditorQuestion.Replace(conflict.version, conflict.paths))
    }

    /** The user agreed to put their text in place of the other version's, in the files the question named. */
    fun replace() {
        val asked = _state.value.question as? LibraryEditorQuestion.Replace ?: return
        ask(null)
        if (newest?.number == asked.version) viewModelScope.launch { publishAfterNewest(asked.paths) }
    }

    /** Publishes after [newest], also over its text in the files at [agreed]. In any other, [send] finds the conflict. */
    private suspend fun publishAfterNewest(agreed: List<String>) {
        val draft = settleChanges()
        val next = newest ?: return
        follow(publisher.rebase(draft, next, agreed), next)
        send()
    }

    /** Looks again whether a version that got no answer was made. */
    fun checkAgain() = work(publisher::check)

    private fun send() = work { draft -> publisher.publish(draft, ::keepSent) }

    private suspend fun keepSent(pending: ArtifactDraft) {
        adopt(pending)
        isKept(store())
    }

    private fun work(block: suspend (ArtifactDraft) -> DraftOutcome) {
        if (_state.value.publishing) return
        working?.cancel()
        _state.update { it.copy(publishing = true, notice = null, mark = null) }
        working = viewModelScope.launch {
            try {
                val outcome = block(settleChanges())
                show(outcome, isAsked = true) { version ->
                    store()
                    close(LibraryEditorExit.Published(version, _state.value.file?.path))
                }
            } finally {
                _state.update { it.copy(publishing = false) }
            }
        }
    }

    /**
     * Takes over what [outcome] found, and says so. [onOut] is called when everything on screen is published,
     * which leaves out what was typed since the draft it is about. With [isAsked] the user waits for an answer.
     */
    private suspend fun show(outcome: DraftOutcome, isAsked: Boolean = false, onOut: suspend (version: Int) -> Unit) {
        outcome.version?.let(::announce)
        follow(outcome.draft, outcome.newest)
        val draft = settleChanges()
        if (outcome.version != null && _state.value.changed.isEmpty()) return onOut(outcome.version)
        // The note went with what is out.
        if (outcome.version != null && outcome.notice == null) note.clearText()
        val conflict = outcome.newest?.let { withContext(defaultDispatcher) { publisher.conflict(draft, it) } }
        val notice = outcome.notice?.takeUnless { it is LibraryEditorNotice.Conflict }
            ?: conflict
            ?: outcome.version?.let(LibraryEditorNotice::Arrived)
            ?: LibraryEditorNotice.Refused(LibraryEditorRefusal.OTHER).takeIf { isAsked && draft.changed.isNotEmpty() }
        _state.update { it.copy(notice = notice) }
        save()
        val isListed = _state.value.files.any { it.path !in opened }
        if (!isListed && newest != null && newest?.number != base) viewModelScope.launch { listFiles() }
    }

    /** Lists all files of the version the changes follow, as a draft names only its own, and opens the wanted one. */
    private suspend fun listFiles() {
        val ref = ArtifactVersionRef(artifactId, base)
        val version = (repository.version(ref) as? Result.Success)?.data?.version ?: return
        if (ref.version != base) return
        val files = version.files.map { LibraryCodeFile(it.path, it.size) }
        _state.update { it.copy(files = files + it.files.filter { file -> files.none { it.path == file.path } }) }
        files.find { it.path == wanted && it.path != _state.value.file?.path }?.let(::open)
    }

    private fun announce(version: Int) {
        if (version == announced) return
        announced = version
        repository.announce(ArtifactVersionRef(artifactId, version))
    }

    /** Takes over what [draft] says about the version and the files, whose texts are those on screen. */
    private fun adopt(draft: ArtifactDraft) {
        isDirty = isDirty || unanswered != draft.unanswered || base != draft.base ||
            draft.files.any { opened[it.path]?.file?.baseSha != it.baseSha }
        unanswered = draft.unanswered
        base = draft.base
        draft.files.forEach { file -> opened[file.path]?.let { it.file = file } ?: hold(file) }
    }

    /** [adopt]s [draft], and shows the rest from [newest] once the draft follows that. */
    private fun follow(draft: ArtifactDraft, newest: LibraryArtifactVersion?) {
        this.newest = newest
        highest = maxOf(highest, newest?.number ?: 0)
        adopt(draft)
        val current = newest?.takeIf { it.number == base }
        if (current != null) {
            val shas = current.files.associate { it.path to it.sha256 }
            opened.values.filter { held -> held.file.baseSha != shas[held.file.path] && held.current().sha() == held.file.baseSha }
                .forEach { held ->
                    held.watch?.cancel()
                    opened -= held.file.path
                }
        }
        val listed = current?.files?.map { LibraryCodeFile(it.path, it.size) } ?: _state.value.files
        val files = listed + draft.files.filter { file -> listed.none { it.path == file.path } }
            .map { LibraryCodeFile(it.path, it.text.length.toLong()) }
        _state.update { it.copy(version = base, files = files) }
        val file = files.find { it.path == wanted } ?: files.find { it.path == _state.value.file?.path }
            ?: files.find { it.path in opened } ?: return
        if (_state.value.content !is LibraryEditorContent.Text || opened[file.path]?.content != _state.value.content) open(file)
    }

    /** Opens the file a build failed in, at the place it failed. */
    fun goToProblem(problem: LibraryBuildProblem) {
        val file = _state.value.files.find { it.path == problem.path } ?: return
        wanted = null
        if (file.path == _state.value.file?.path) goTo(problem) else open(file, problem)
    }

    private fun goTo(problem: LibraryBuildProblem) {
        val field = (_state.value.content as? LibraryEditorContent.Text)?.field ?: return
        val line = problem.line ?: return
        val start = field.text.lineSequence().take(line - 1).sumOf { it.length + 1 }.coerceAtMost(field.text.length)
        val end = field.text.indexOf('\n', start).let { if (it < 0) field.text.length else it }
        val offset = (start + (problem.column ?: 1) - 1).coerceIn(start, end)
        field.edit { selection = TextRange(offset) }
        // Null first, as the same place may be asked for twice.
        _state.update { it.copy(mark = null) }
        _state.update { it.copy(mark = LibraryEditorMark(problem.path.orEmpty(), line)) }
    }

    /** Leaves the stored draft as it is. A key that still arrives while the screen goes is stored, except after [discard]. */
    private fun close(exit: LibraryEditorExit) {
        listOf(saving, working).forEach { it?.cancel() }
        ask(null)
        _exit.value = exit
    }

    override fun onCleared() = save()

    private class OpenFile(var file: ArtifactDraftFile, val field: TextFieldState, val content: LibraryEditorContent.Text) {
        var watch: Job? = null
        var storedText: CharSequence = file.text

        fun current() = file.copy(text = field.text.toString())
    }

    private sealed interface Read {
        class Editable(val file: ArtifactDraftFile) : Read
        class Not(val content: LibraryEditorContent) : Read
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 500L
    }
}
