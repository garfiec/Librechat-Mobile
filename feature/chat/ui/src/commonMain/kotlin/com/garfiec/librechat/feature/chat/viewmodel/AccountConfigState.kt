package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.response.FileUploadConfig

/**
 * Per-account server-derived config: the signed-in user's display fields (for message avatars)
 * and the server upload config. Written by `ChatConfigDelegate` on config/user load;
 * [ChatViewModel] only rebuilds it on the new-chat reset and resolves the avatar URL in the
 * exposed `uiState` combine.
 */
@Immutable
data class AccountConfigState(
    val userName: String? = null,
    /** The profile's own name, null when it has none: what `{{user.name}}` in a description stands for. */
    val profileName: String? = null,
    val userAvatarUrl: String? = null,
    /**
     * Server upload config (`GET /api/files/config`).
     * Null before fetch or on fetch failure; treated as no constraint (controls fail open).
     */
    val fileUploadConfig: FileUploadConfig? = null,
    /**
     * The user switched memories off for themselves (`user.personalization.memories == false`).
     * Distinct from the MEMORIES role permission: this is the user's own opt-out and it hides the
     * composer memory toggle even for a role that may use memory. False until the profile loads,
     * and on servers with no `personalization` block (the server default is opted IN). Follows
     * `MemoryRepository.memoriesEnabled` once that is known, so a change on the Memories page
     * reaches a chat that is already open.
     */
    val memoriesOptedOut: Boolean = false,
)
