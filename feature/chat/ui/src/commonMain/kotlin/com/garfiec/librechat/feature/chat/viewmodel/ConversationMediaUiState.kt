package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.media.MediaItem
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.chat.components.artifact.Artifact
import com.garfiec.librechat.feature.chat.util.ConversationFile
import com.garfiec.librechat.feature.chat.util.ConversationLink

/** Whether the gallery shows media from the whole conversation tree or only the active branch. */
enum class MediaScope { ENTIRE, ACTIVE_BRANCH }

data class ConversationMediaUiState(
    val isLoading: Boolean = true,
    val scope: MediaScope = MediaScope.ACTIVE_BRANCH,
    val media: List<MediaItem> = emptyList(),
    val files: List<ConversationFile> = emptyList(),
    val links: List<ConversationLink> = emptyList(),
    /** Each entry is one artifact's version history (sorted ascending); tile shows the latest. */
    val artifacts: List<List<Artifact>> = emptyList(),
    val mediaPreview: MediaPreviewState? = null,
    val error: String? = null,
    /** Which files the chat leaves out of later turns (0.8.10-rc1); null where the server has none to say. */
    val exclusion: FileExclusionView? = null,
)

/**
 * The Files tab's include switches. [excluded] is the conversation's left-out list once read;
 * [pending] are files whose change is being saved. [loadFailed]: the list could not be read, so
 * no switch shows (one would guess). [notice] is a refused change, shown once.
 */
@Immutable
data class FileExclusionView(
    val excluded: Set<String>? = null,
    val pending: Set<String> = emptySet(),
    val loadFailed: Boolean = false,
    val notice: FileExclusionNotice? = null,
)

enum class FileExclusionNotice { LIMIT, FAILED }
