package com.garfiec.librechat.feature.skills.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.response.SkillImportFailedResponse
import com.garfiec.librechat.core.model.skills.GitHubSkillChoices

/** Why an install from GitHub failed, as the dialog words it. */
enum class GitHubSkillImportError { INVALID_SOURCE, NOT_FOUND, DOWNLOAD_FAILED, BUSY, DUPLICATE, FAILED }

/** The skills list's Install from GitHub dialog (web `GitHubSkillDialog`). */
@Immutable
data class GitHubSkillImportUiState(
    /** The server takes installs from GitHub and allows them. */
    val available: Boolean = false,
    val open: Boolean = false,
    val source: String = "",
    /** The repository holds several skills: the user picks one by [selectedPath]. */
    val choices: GitHubSkillChoices? = null,
    val selectedPath: String = "",
    val installing: Boolean = false,
    val error: GitHubSkillImportError? = null,
    /** An archive the server could not store whole, reported per file. */
    val failure: SkillImportFailedResponse? = null,
    /** The installed skill to open, once. */
    val installedSkillId: String? = null,
)
