package com.garfiec.librechat.feature.skills.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.skills.SkillDiff
import com.garfiec.librechat.core.model.skills.SkillLearningModes

/** One recorded edit or held suggestion, as its row shows it. */
@Immutable
data class SkillEditRow(
    val id: String,
    /** The agent's name for the change, already made safe; null falls back to [kind]'s label. */
    val title: String?,
    val kind: SkillEditKind,
    /** ISO time of the edit. */
    val createdAt: String,
    val conversationId: String?,
    /** A suggestion's fallback heading names the version it was written against. */
    val fromVersion: Int,
    /** The newest agent edit while the skill is still what it produced: Undo instead of Restore. */
    val undoable: Boolean = false,
)

enum class SkillEditKind { AGENT_EDIT, RESTORE, SUGGESTION }

/** An opened row's changes, read when it opens. */
sealed interface SkillEditChanges {
    data object Loading : SkillEditChanges
    data object Failed : SkillEditChanges
    data class Loaded(val diff: SkillDiff) : SkillEditChanges
}

/** What the section reports once, as a snackbar. */
enum class SkillLearningNotice {
    APPROVED, DISMISSED, RESTORED, UNDONE, DELETED,
    MODE_FAILED, MODE_CONFLICT,
    APPROVE_FAILED, SUGGESTION_STALE, NAME_TAKEN, DISMISS_FAILED,
    RESTORE_FAILED, RESTORE_STALE, DELETE_FAILED,
}

/**
 * A skill's adaptive-learning section (web skill page: Self-improve, Suggestions, History), for its
 * author alone, on servers from 0.8.10-rc1.
 */
@Immutable
data class SkillLearningUiState(
    /** The server keeps revisions and the viewer wrote the skill. */
    val available: Boolean = false,
    /** The admin turned learning on, so the mode can be chosen. */
    val modeOffered: Boolean = false,
    val mode: String = SkillLearningModes.OFF,
    /** The highest mode the admin allows; a higher one is listed but cannot be chosen. */
    val maxMode: String = SkillLearningModes.REVIEW,
    val savingMode: Boolean = false,
    /** Why recent automatic edits waited for review (upstream hold codes; null is the generic reason). */
    val heldReasons: List<String?> = emptyList(),
    val suggestions: List<SkillEditRow> = emptyList(),
    val suggestionsFailed: Boolean = false,
    val revisions: List<SkillEditRow> = emptyList(),
    val revisionsLoading: Boolean = false,
    val revisionsFailed: Boolean = false,
    /** Opened rows by id. */
    val opened: Map<String, SkillEditChanges> = emptyMap(),
    /** An approve, dismiss, restore or delete is on its way. */
    val busy: Boolean = false,
    /** The revision a delete asks about. */
    val confirmingDelete: String? = null,
    val notice: SkillLearningNotice? = null,
)
