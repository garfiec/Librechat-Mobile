package com.garfiec.librechat.feature.settings.viewmodel.delegate

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.user.validDisplayNameOrNull

/** The "Edit display name" dialog while it is open. [current] is the name it opened on. */
@Immutable
data class DisplayNameDialogState(
    val current: String,
    val draft: String = current,
    val isSaving: Boolean = false,
    val error: DisplayNameError? = null,
) {
    /** The draft as it would be sent, when the server's rule takes it. */
    val valid: String? get() = validDisplayNameOrNull(draft)

    /** Shown under the field: a draft the rule refuses, once it differs from the name it opened on. */
    val showsInvalid: Boolean get() = valid == null && draft != current

    val canSave: Boolean get() = !isSaving && valid.let { it != null && it != current }
}

/** Why `PATCH /api/user/name` failed, from its status (the route sends no body). */
enum class DisplayNameError { Invalid, NotAllowed, AccountGone, Network, Unknown }
