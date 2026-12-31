package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.sha256Hex
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactDraftRepository
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.EditDraftStore
import com.garfiec.librechat.core.data.repository.MessageArtifactDraft
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.ArtifactMessage
import com.garfiec.librechat.core.model.EditArtifactRequest
import com.garfiec.librechat.core.model.MessageTexts
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorNotice
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorText
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorUiState
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.components.artifact.StoredArtifact
import com.garfiec.librechat.feature.chat.components.artifact.asRequestText
import com.garfiec.librechat.feature.chat.components.artifact.isEditableArtifact
import com.garfiec.librechat.feature.chat.components.artifact.isStoredAsTyped
import com.garfiec.librechat.feature.chat.library.LibraryEditorNotice
import com.garfiec.librechat.feature.chat.library.LibraryEditorRefusal
import com.garfiec.librechat.feature.chat.library.refusal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The artifact's stored [text] that the user's changes follow, and the message's [texts] it is in, once read. */
private class EditBase(val text: String, val revision: Int, val texts: MessageTexts?)

/**
 * The code of the artifact at [place], saved into its message. What is typed is kept in the app's private
 * storage until it is saved or discarded, or its account leaves the app.
 */
@Suppress("TooManyFunctions") // one entry point per user action, and the text they share
class ArtifactEditorViewModel(
    private val messages: MessageRepository,
    private val chats: ChatRepository,
    private val handoff: ArtifactViewerHandoff,
    private val accounts: ActiveAccountProvider,
    private val drafts: ArtifactDraftRepository,
    private val place: ArtifactPlace,
    /** The app was closed with text in this editor that wasn't stored. */
    private val hadChanges: Boolean,
    /** Outlives the editor: what was sent is followed to its end, and the chat shows it. */
    private val scope: CoroutineScope,
    private val mainDispatcher: CoroutineDispatcher,
    private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {
    private val _state = MutableStateFlow(ArtifactEditorUiState())
    val state: StateFlow<ArtifactEditorUiState> = _state.asStateFlow()

    private val _isDone = MutableStateFlow(false)

    /** The editor has nothing left to do. */
    val isDone: StateFlow<Boolean> = _isDone.asStateFlow()

    private var account: AccountId? = null
    private val field = TextFieldState()
    private var base: EditBase? = null

    /** What the message had instead when a conflict was found. */
    private var theirs: EditBase? = null

    /** The SHA-256 of texts sent to be saved that got no answer: each may have been. */
    private var unanswered = emptySet<String>()
    private var loading: Job? = null

    private var store: EditDraftStore<List<MessageArtifactDraft>>? = null

    /** The drafts of the message's other artifacts, which are stored with this one's. */
    private var others = emptyList<MessageArtifactDraft>()

    /** What [store] has of this artifact. */
    private var kept: MessageArtifactDraft? = null
    private var keeping: Job? = null
    private var lastPut: Deferred<Boolean>? = null

    /** The text the device is known to have. */
    private var storedText: String? = null
    private var isDiscarded = false
    private var isCleared = false

    /** The save going on may have arrived: something was sent, and not clearly refused. */
    private var mayHaveArrived = false

    private val token = Any()

    init {
        handoff.lastEditor = place to token
        retry()
        viewModelScope.launch { handoff.edits.collect(::onEdited) }
    }

    fun retry() {
        loading?.cancel()
        loading = viewModelScope.launch {
            _state.update { it.copy(content = ArtifactEditorText.Loading) }
            account = accounts.awaitResolvedAccount()
            val stored = store ?: drafts.openMessage(place.conversationId, place.messageId, place.isTemporary).also { store = it }
            val found = when (val read = stored.load()) {
                is Result.Success -> read.data.orEmpty()
                // A draft that can't be read now is not written over: it may be readable later.
                else -> return@launch _state.update { it.copy(content = ArtifactEditorText.Failed) }
            }
            kept = found.of(place)
            others = found - setOfNotNull(kept)
            val draft = kept ?: return@launch loadStored()
            unanswered = draft.unanswered
            storedText = draft.text
            show(EditBase(draft.base, draft.revision, texts = null), draft.text, ArtifactEditorNotice.Restored)
        }
    }

    private suspend fun loadStored() {
        val content = when (val read = read()) {
            is Read.Failed -> ArtifactEditorText.Failed
            Read.Gone -> ArtifactEditorText.Gone
            is Read.Found -> when (val writing = chats.getActiveJobIds()) {
                is Result.Success -> when {
                    place.conversationId in writing.data -> ArtifactEditorText.Writing
                    !isEditableArtifact(read.now.text) -> ArtifactEditorText.NotEditable
                    else -> {
                        val notice = ArtifactEditorNotice.Lost.takeIf { hadChanges }
                        return show(read.now, read.now.text.removeSuffix("\n"), notice)
                    }
                }
                else -> ArtifactEditorText.Failed
            }
        }
        _state.update { it.copy(content = content) }
    }

    private fun show(base: EditBase, text: String, notice: ArtifactEditorNotice?) {
        this.base = base
        field.edit {
            replace(0, length, text)
            selection = TextRange.Zero
        }
        _state.update { it.copy(content = ArtifactEditorText.Text(field), notice = notice) }
        viewModelScope.launch {
            snapshotFlow { field.text }.collect {
                follow()
                keepSoon()
            }
        }
    }

    private fun keepSoon() {
        if (keeping?.isActive == true) return
        keeping = viewModelScope.launch {
            delay(KEEP_INTERVAL_MS)
            keep()
        }
    }

    /** Stores what is on screen now, without waiting for a pause in typing. */
    fun keep() {
        if (base == null || _isDone.value || (draft() == kept && !_state.value.notKept)) return
        val stored = put()
        viewModelScope.launch { isKept(stored) }
    }

    /** Whether the device took what [put] gave it, which the user is told when it didn't. */
    private suspend fun isKept(stored: Deferred<Boolean>?): Boolean {
        val mine = kept?.text
        val isKept = stored?.await() == true
        // An answer to an earlier text says nothing of the last one.
        if (isKept && stored === lastPut) storedText = mine
        _state.update { it.copy(notKept = !isKept) }
        follow()
        return isKept
    }

    private fun put(): Deferred<Boolean>? {
        val mine = draft()
        val all = others + listOfNotNull(mine)
        kept = mine
        return store?.put { all.ifEmpty { null } }.also { lastPut = it }
    }

    /** What closing would lose, or null when there is nothing. */
    private fun draft(): MessageArtifactDraft? {
        val base = base ?: return null
        val text = text()
        if (isDiscarded || (base.text.isSameText(text) && unanswered.isEmpty())) return null
        return MessageArtifactDraft(place.index, place.openings, base.text, base.revision, text, unanswered)
    }

    private fun text() = field.text.toString().replace("\r\n", "\n").replace('\r', '\n')

    private fun follow() {
        val text = text()
        val isChanged = base?.text?.isSameText(text) == false || unanswered.isNotEmpty()
        val isUnstored = isChanged && (place.isTemporary || text != storedText)
        _state.update {
            it.copy(isChanged = isChanged, isUnstored = isUnstored, canSave = isChanged && !it.saving && text.isNotBlank())
        }
    }

    /** An editor this one took over from has saved [edit], so what it sent is no draft any more. */
    private suspend fun onEdited(edit: ArtifactViewerHandoff.Edit) {
        fun isBusy() = _isDone.value || _state.value.saving
        if (isBusy() || base == null) return
        if (edit.place == place) {
            val now = (read() as? Read.Found)?.now ?: return
            if (isBusy() || now.text.sha() !in unanswered) return
            base = now
            unanswered = emptySet()
            _state.update { it.copy(notice = null) }
        } else {
            if (edit.place.messageId != place.messageId) return
            others = others - (others.of(edit.place)?.takeIf { it.text.trimEnd() == edit.text } ?: return)
        }
        isKept(put())
    }

    fun save() = send { base }

    /** Saves over what the conflict on screen is about. In any other text, a new conflict is found. */
    fun saveMine() = send { theirs }

    private fun send(from: () -> EditBase?) {
        if (!_state.value.canSave) return
        base = from() ?: return
        val text = text()
        val before = unanswered
        // Stored before anything is sent: an editor opened meanwhile, or a new app, knows the text as the user's own.
        unanswered = before + text.sha()
        mayHaveArrived = false
        val stored = put()
        _state.update { it.copy(saving = true, canSave = false, notice = null, showsChange = false) }
        scope.launch(mainDispatcher) {
            isKept(stored)
            val notice = store(text)
            if (notice == null) {
                handoff.edited(place, text.trimEnd())
                discard()
            } else {
                if (!mayHaveArrived) unanswered = before
                isKept(put())
                tellInChat()
            }
            _state.update { it.copy(saving = false, notice = notice) }
            follow()
        }
    }

    /** The save failed, which this editor can't show when it is closed. One that has its text since shows that instead. */
    private fun tellInChat() {
        val isTakenOver = handoff.lastEditor?.let { (at, editor) -> at == place && editor !== token } == true
        if (isDiscarded || isTakenOver || !(_isDone.value || isCleared)) return
        handoff.unsaved = ArtifactViewerHandoff.Unsaved(place, isKept = storedText == text())
    }

    /** Stores [text] in place of [base]. Null once the message has it. */
    private suspend fun store(text: String): ArtifactEditorNotice? {
        repeat(MAX_TRIES) {
            val from = base ?: return null
            val step = hindrance(from, text)?.let(Step::Stop)
                ?: if (from.texts == null) look(from, text, answer = null) else attempt(from, text)
            when (step) {
                Step.Saved -> return null
                Step.Again -> Unit
                is Step.Stop -> return step.notice
            }
        }
        return ArtifactEditorNotice.Refused(LibraryEditorRefusal.OTHER)
    }

    /** Why [text] isn't even sent. */
    private suspend fun hindrance(from: EditBase, text: String): ArtifactEditorNotice? {
        val problem = withContext(defaultDispatcher) {
            when {
                !text.isStoredAsTyped() -> ArtifactEditorNotice.FormulaRewritten
                from.texts != null && !StoredArtifact.canStore(from.texts, place.index, text) -> ArtifactEditorNotice.EndsEarly
                else -> null
            }
        }
        if (problem != null) return problem
        return when (val writing = chats.getActiveJobIds()) {
            is Result.Success -> ArtifactEditorNotice.Writing.takeIf { place.conversationId in writing.data }
            is Result.Error -> writing.notice()
            Result.Loading -> null
        }
    }

    private suspend fun attempt(from: EditBase, text: String): Step {
        val request = EditArtifactRequest(
            index = place.index,
            original = from.text.asRequestText(),
            updated = text.asRequestText(),
            revision = from.revision,
        )
        val answer = messages.editArtifact(place.messageId, request, account)
        if ((answer as? Result.Error)?.status !in CLIENT_ERRORS) mayHaveArrived = true
        return when (answer) {
            is Result.Success -> {
                val now = locate(answer.data)
                if (now == null) Step.Stop(GONE) else if (now.text.isSameText(text)) Step.Saved else conflict(from, now)
            }
            is Result.Error -> look(from, text, answer)
            Result.Loading -> Step.Again
        }
    }

    /** Reads what the message has by now, after [answer] to saving [text], or before the first try when that is null. */
    private suspend fun look(from: EditBase, text: String, answer: Result.Error?): Step = when (val read = read()) {
        is Read.Failed -> {
            // A connection that broke may have made the app send twice: the conflict can be with its own text.
            if (answer?.status == HTTP_CONFLICT) mayHaveArrived = true
            val isUnclear = answer != null && (answer.status !in CLIENT_ERRORS || answer.status == HTTP_CONFLICT)
            Step.Stop(if (isUnclear) ArtifactEditorNotice.Unclear else (answer ?: read.error).notice())
        }
        Read.Gone -> Step.Stop(GONE)
        is Read.Found -> settle(from, text, answer, read.now)
    }

    private fun settle(from: EditBase, text: String, answer: Result.Error?, now: EditBase): Step {
        val isUnchanged = now.text == from.text
        // Without an answer the user's own text may be there, sent now or before.
        val isTheirs = !isUnchanged && now.text.sha() !in unanswered
        if (now.text.isSameText(text)) return Step.Saved
        if (isTheirs) return conflict(from, now)
        base = now
        return when {
            !isUnchanged || answer == null || answer.status == HTTP_CONFLICT -> Step.Again
            answer.status == null -> Step.Stop(ArtifactEditorNotice.Unclear)
            else -> Step.Stop(answer.notice())
        }
    }

    private fun conflict(from: EditBase, now: EditBase): Step {
        theirs = now
        return Step.Stop(ArtifactEditorNotice.Conflict(from.text, now.text))
    }

    private suspend fun read(): Read = when (val read = messages.getArtifactMessage(place.conversationId, place.messageId, account)) {
        is Result.Success -> read.data?.let { locate(it) }?.let(Read::Found) ?: Read.Gone
        is Result.Error -> if (read.status == HTTP_NOT_FOUND) Read.Gone else Read.Failed(read)
        Result.Loading -> Read.Failed(Result.Error(IllegalStateException("No answer")))
    }

    /** The artifact in [message], or null when the message's artifacts are others than when the editor was opened. */
    private suspend fun locate(message: ArtifactMessage): EditBase? = withContext(defaultDispatcher) {
        val stored = StoredArtifact.of(message.texts)
        stored.getOrNull(place.index)?.text?.takeIf { stored.map { it.opening } == place.openings }
            ?.let { EditBase(it, message.revisions[place.index] ?: 0, message.texts) }
    }

    fun showChange(shown: Boolean) = _state.update { it.copy(showsChange = shown) }

    fun requestBack() {
        follow()
        when {
            // What was sent goes on without the editor, so the draft has to stay and know about it.
            _state.value.saving -> viewModelScope.launch {
                val isKept = isKept(put())
                // A save that failed meanwhile says so here.
                if (!isKept) askDiscard() else if (_state.value.saving) close()
            }
            _state.value.isChanged -> askDiscard()
            else -> discard()
        }
    }

    private fun askDiscard() = _state.update { it.copy(asksDiscard = true) }

    fun keepEditing() = _state.update { it.copy(asksDiscard = false) }

    fun discard() {
        isDiscarded = true
        if (base != null) put()
        val from = base
        if (from != null && unanswered.isNotEmpty() && !_state.value.saving) scope.launch(mainDispatcher) { showArrived(from) }
        close()
    }

    /** One of the [unanswered] texts may be in the message after all, which the chat then has to show. */
    private suspend fun showArrived(from: EditBase) {
        val now = (read() as? Read.Found)?.now ?: return
        if (now.text != from.text) handoff.edited(place, now.text.trimEnd())
    }

    private fun close() {
        _isDone.value = true
        keepEditing()
    }

    override fun onCleared() {
        isCleared = true
        keep()
    }

    private sealed interface Step {
        data object Saved : Step
        data object Again : Step
        class Stop(val notice: ArtifactEditorNotice) : Step
    }

    private sealed interface Read {
        class Found(val now: EditBase) : Read
        data object Gone : Read
        class Failed(val error: Result.Error) : Read
    }

    private companion object {
        const val KEEP_INTERVAL_MS = 500L
        const val MAX_TRIES = 3
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409
        val CLIENT_ERRORS = 400..499
        val GONE = ArtifactEditorNotice.Refused(LibraryEditorRefusal.GONE)

        val Result.Error.status: Int? get() = (exception as? ApiException)?.statusCode

        fun Result.Error.notice() =
            ArtifactEditorNotice.Refused((refusal() as? LibraryEditorNotice.Refused)?.reason ?: LibraryEditorRefusal.OTHER)

        /** The server drops line breaks at the end. */
        fun String.isSameText(other: String) = trimEnd('\n') == other.trimEnd('\n')
        fun String.sha() = sha256Hex(trimEnd('\n'))

        /**
         * The draft of the artifact at [place]. Its opening line tells it from the others wherever it moved to,
         * and its index does when that line was changed. Whether its code is still the same is found on saving.
         */
        fun List<MessageArtifactDraft>.of(place: ArtifactPlace): MessageArtifactDraft? {
            fun nameOf(openings: List<String>, index: Int) = openings[index] to openings.take(index).count { it == openings[index] }
            val name = nameOf(place.openings, place.index)
            return find { nameOf(it.openings, it.index) == name }
                ?: find { it.index == place.index && it.openings[it.index] !in place.openings }
        }
    }
}
