package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.ConversationImportJob

/** Why an import could not start or go on, as the page words it. */
enum class ConversationImportError { READ_FAILED, PREVIEWS, BUSY, LIMIT, INVALID, UPDATE_FAILED, FAILED }

/** A one-shot message for the page's snackbar. */
sealed interface ConversationImportNotice {
    /** The legacy route wrote the file at once. */
    data class Imported(val imported: Int, val skipped: Int) : ConversationImportNotice

    data class Failed(val error: ConversationImportError) : ConversationImportNotice
}

/** Settings › Privacy & data's conversation import (web Settings › Data › Import). */
@Immutable
data class ConversationImportUiState(
    /** The file is being read or sent. */
    val uploading: Boolean = false,
    /** The background import, on servers that run one; null when there is none. */
    val job: ConversationImportJob? = null,
    /** A confirm, cancel or dismiss is on its way. */
    val updating: Boolean = false,
    val notice: ConversationImportNotice? = null,
)
