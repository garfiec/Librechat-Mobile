package com.garfiec.librechat.feature.skills.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.FeatureSupport
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.SkillLearningRepository
import com.garfiec.librechat.core.data.repository.SkillUpdateResult
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.request.UpdateSkillRequest
import com.garfiec.librechat.core.model.skills.SkillContent
import com.garfiec.librechat.core.model.skills.SkillLearningCodes
import com.garfiec.librechat.core.model.skills.SkillLearningModes
import com.garfiec.librechat.core.model.skills.SkillRevisionSummary
import com.garfiec.librechat.core.model.skills.SkillSuggestion
import com.garfiec.librechat.core.model.skills.content
import com.garfiec.librechat.core.model.skills.diffText
import com.garfiec.librechat.core.model.skills.skillDiff
import com.garfiec.librechat.core.model.skills.skillEditTitle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A skill's adaptive learning for its author (0.8.10-rc1): the mode, the edits an agent held for
 * review, and the history of agent edits and restores. An unplaceable server is asked once per
 * page; a 404 there hides the section for the page's life.
 */
class SkillLearningViewModel(
    private val skillsRepository: SkillsRepository,
    private val learningRepository: SkillLearningRepository,
    private val configRepository: ConfigRepository,
    private val skillId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkillLearningUiState())
    val uiState: StateFlow<SkillLearningUiState> = _uiState.asStateFlow()

    private val _skillChanged = Channel<Unit>(Channel.CONFLATED)

    /** The skill changed here (a mode, an approval, a restore): the page reloads it. */
    val skillChanged: Flow<Unit> = _skillChanged.receiveAsFlow()

    private var skill: Skill? = null
    private var revisions: List<SkillRevisionSummary> = emptyList()
    private var routesMissing = false
    private var loaded = false
    private var requested = false

    /** The page's skill and whether the viewer wrote it; the section is the author's alone. */
    fun bind(current: Skill?, isOwner: Boolean) {
        val previous = skill
        skill = current
        val support = BackendVersion.featureSupport(configRepository.detectedBackend.value, MIN_VERSION, LANDED)
        val available = current != null && isOwner && support != FeatureSupport.ABSENT && !routesMissing
        val learning = configRepository.endpointConfigs.value[AGENTS]?.skills?.learning
        _uiState.update {
            it.copy(
                available = available && loaded,
                modeOffered = learning?.enabled == true,
                mode = current?.learning ?: SkillLearningModes.OFF,
                maxMode = learning?.maxMode ?: SkillLearningModes.REVIEW,
                revisions = rows(revisions, current),
                // A diff compares against the skill as it is: a new version reads them again.
                opened = if (previous?.version != current?.version) emptyMap() else it.opened,
            )
        }
        if (available && !requested) {
            requested = true
            refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(revisionsLoading = revisions.isEmpty(), revisionsFailed = false) }
            when (val result = learningRepository.listRevisions(skillId)) {
                is Result.Success -> {
                    revisions = result.data
                    loaded = true
                    _uiState.update {
                        it.copy(
                            available = true,
                            revisions = rows(revisions, skill),
                            revisionsLoading = false,
                            heldReasons = revisions.filter { r -> r.held != null }.take(HELD_SHOWN).map { r -> r.held },
                        )
                    }
                    loadSuggestions()
                }
                is Result.Error -> {
                    if ((result.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND && !loaded) {
                        routesMissing = true
                        _uiState.update { it.copy(available = false, revisionsLoading = false) }
                    } else {
                        _uiState.update { it.copy(available = loaded, revisionsLoading = false, revisionsFailed = true) }
                    }
                }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun loadSuggestions() {
        when (val result = learningRepository.listSuggestions(skillId)) {
            is Result.Success -> _uiState.update {
                it.copy(suggestions = result.data.map(::suggestionRow), suggestionsFailed = false)
            }
            // A failed read must not pass for an empty queue: the author would never see the edits.
            is Result.Error -> _uiState.update { it.copy(suggestionsFailed = true) }
            Result.Loading -> Unit
        }
    }

    fun retrySuggestions() {
        viewModelScope.launch { loadSuggestions() }
    }

    fun setMode(mode: String) {
        val current = skill ?: return
        val state = _uiState.value
        if (state.savingMode || mode == state.mode || !modeAllowed(mode, state.maxMode)) return
        _uiState.update { it.copy(savingMode = true, mode = mode) }
        viewModelScope.launch {
            val request = UpdateSkillRequest(expectedVersion = current.version, learning = mode)
            val result = skillsRepository.updateSkill(skillId, request)
            val notice = when (result) {
                is SkillUpdateResult.Success -> null
                is SkillUpdateResult.Conflict, SkillUpdateResult.ConflictWithoutCurrent -> SkillLearningNotice.MODE_CONFLICT
                else -> SkillLearningNotice.MODE_FAILED
            }
            val saved = if (notice == null) mode else current.learning ?: SkillLearningModes.OFF
            _uiState.update { it.copy(savingMode = false, mode = saved, notice = notice) }
            if (notice != SkillLearningNotice.MODE_FAILED) _skillChanged.trySend(Unit)
        }
    }

    /** Opens or closes a row; an opened row reads what it changed against the skill now. */
    fun toggle(row: SkillEditRow) {
        if (_uiState.value.opened.containsKey(row.id)) {
            _uiState.update { it.copy(opened = it.opened - row.id) }
            return
        }
        loadChanges(row)
    }

    fun retryChanges(row: SkillEditRow) = loadChanges(row)

    private fun loadChanges(row: SkillEditRow) {
        val now = skill?.content() ?: return
        _uiState.update { it.copy(opened = it.opened + (row.id to SkillEditChanges.Loading)) }
        viewModelScope.launch {
            // A revision shows what restoring it would change; a suggestion, what approving it would.
            val other: SkillContent? = if (row.kind == SkillEditKind.SUGGESTION) {
                learningRepository.getSuggestion(skillId, row.id).getOrNull()?.proposed
            } else {
                learningRepository.getRevision(skillId, row.id).getOrNull()?.preImage
            }
            val changes = when {
                other == null -> SkillEditChanges.Failed
                row.kind == SkillEditKind.SUGGESTION -> SkillEditChanges.Loaded(skillDiff(now.diffText(), other.diffText()))
                else -> SkillEditChanges.Loaded(skillDiff(other.diffText(), now.diffText()))
            }
            _uiState.update { if (it.opened.containsKey(row.id)) it.copy(opened = it.opened + (row.id to changes)) else it }
        }
    }

    fun approve(row: SkillEditRow) = mutate {
        when (val result = learningRepository.approveSuggestion(skillId, row.id)) {
            is Result.Success -> SkillLearningNotice.APPROVED
            is Result.Error -> when (result.conflictCode()) {
                SkillLearningCodes.SUGGESTION_STALE -> SkillLearningNotice.SUGGESTION_STALE
                SkillLearningCodes.NAME_CONFLICT -> SkillLearningNotice.NAME_TAKEN
                else -> SkillLearningNotice.APPROVE_FAILED
            }
            Result.Loading -> null
        }
    }

    fun dismiss(row: SkillEditRow) = mutate {
        when (learningRepository.dismissSuggestion(skillId, row.id)) {
            is Result.Success -> SkillLearningNotice.DISMISSED
            else -> SkillLearningNotice.DISMISS_FAILED
        }
    }

    /** Restores the version before [row]; Undo on the newest edit guards on the version it made. */
    fun restore(row: SkillEditRow) {
        val current = skill ?: return
        val revision = revisions.firstOrNull { it.id == row.id } ?: return
        mutate {
            val expected = if (row.undoable) revision.toVersion else current.version
            when (val result = learningRepository.restoreRevision(skillId, row.id, expected)) {
                is Result.Success -> if (row.undoable) SkillLearningNotice.UNDONE else SkillLearningNotice.RESTORED
                is Result.Error -> when {
                    (result.exception as? ApiException)?.statusCode != HTTP_CONFLICT -> SkillLearningNotice.RESTORE_FAILED
                    result.conflictCode() == SkillLearningCodes.NAME_CONFLICT -> SkillLearningNotice.NAME_TAKEN
                    else -> SkillLearningNotice.RESTORE_STALE
                }
                Result.Loading -> null
            }
        }
    }

    fun requestDelete(row: SkillEditRow) {
        _uiState.update { it.copy(confirmingDelete = row.id) }
    }

    fun dismissDelete() {
        _uiState.update { it.copy(confirmingDelete = null) }
    }

    fun confirmDelete() {
        val id = _uiState.value.confirmingDelete ?: return
        _uiState.update { it.copy(confirmingDelete = null) }
        mutate {
            when (learningRepository.deleteRevision(skillId, id)) {
                is Result.Success -> SkillLearningNotice.DELETED
                else -> SkillLearningNotice.DELETE_FAILED
            }
        }
    }

    fun consumeNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    /** Runs one change at a time, then reads the skill and the lists again whatever it came to. */
    private fun mutate(block: suspend () -> SkillLearningNotice?) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            val notice = block()
            _uiState.update { it.copy(busy = false, notice = notice) }
            _skillChanged.trySend(Unit)
            refresh()
        }
    }

    private fun rows(list: List<SkillRevisionSummary>, current: Skill?): List<SkillEditRow> {
        val newest = list.firstOrNull()
        val undoId = newest?.takeIf { it.actor == ACTOR_AGENT && it.toVersion == current?.version }?.id
        return list.map {
            SkillEditRow(
                id = it.id,
                title = skillEditTitle(it.title),
                kind = if (it.actor == ACTOR_AGENT) SkillEditKind.AGENT_EDIT else SkillEditKind.RESTORE,
                createdAt = it.createdAt,
                conversationId = it.conversationId,
                fromVersion = it.fromVersion,
                undoable = it.id == undoId,
            )
        }
    }

    private fun suggestionRow(suggestion: SkillSuggestion) = SkillEditRow(
        id = suggestion.id,
        title = skillEditTitle(suggestion.title),
        kind = SkillEditKind.SUGGESTION,
        createdAt = suggestion.createdAt,
        conversationId = suggestion.conversationId,
        fromVersion = suggestion.fromVersion,
    )

    private companion object {
        const val MIN_VERSION = "0.8.10-rc1"
        const val LANDED = "2026-12-18"
        const val AGENTS = "agents"
        const val ACTOR_AGENT = "agent"
        const val HELD_SHOWN = 3
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409

        val bodyJson = Json { ignoreUnknownKeys = true }

        fun modeAllowed(mode: String, maxMode: String): Boolean =
            SkillLearningModes.all.indexOf(mode) in 0..SkillLearningModes.all.indexOf(maxMode)

        /** The `code` of a 409, or null for any other failure. */
        fun Result.Error.conflictCode(): String? {
            val api = exception as? ApiException ?: return null
            if (api.statusCode != HTTP_CONFLICT) return null
            val body = api.body?.let { runCatching { bodyJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject
            return (body?.get("code") as? JsonPrimitive)?.contentOrNull
        }
    }
}
