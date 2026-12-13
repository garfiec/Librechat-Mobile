package com.garfiec.librechat.feature.settings.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.feature.settings.viewmodel.AccountSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.SettingsStateHandle
import kotlinx.coroutines.launch

/**
 * `PATCH /api/user/name`. Errors stay inside the dialog; a saved name replaces the profile's at once
 * (the repository relabels the drawer's account too).
 */
class DisplayNameDelegate(
    private val stateHandle: SettingsStateHandle<AccountSettingsUiState>,
    private val userRepository: UserRepository,
) {
    fun open() {
        val name = stateHandle.state.user?.name ?: return
        stateHandle.update { if (displayNameEdit == null) copy(displayNameEdit = DisplayNameDialogState(current = name)) else this }
    }

    /** Cancel, back and scrim. Ignored while saving: the answer belongs to this dialog. */
    fun dismiss() {
        stateHandle.update { if (displayNameEdit?.isSaving == true) this else copy(displayNameEdit = null) }
    }

    fun onDraftChanged(value: String) {
        stateHandle.update {
            val edit = displayNameEdit
            if (edit == null || edit.isSaving) this else copy(displayNameEdit = edit.copy(draft = value, error = null))
        }
    }

    fun save() {
        val edit = stateHandle.state.displayNameEdit ?: return
        if (!edit.canSave) return
        val name = edit.valid ?: return
        stateHandle.update { copy(displayNameEdit = edit.copy(isSaving = true, error = null)) }
        stateHandle.scope.launch {
            val result = userRepository.updateDisplayName(name)
            if (stateHandle.state.displayNameEdit == null) return@launch
            stateHandle.update {
                when (result) {
                    is Result.Success -> copy(displayNameEdit = null, user = user?.copy(name = result.data))
                    is Result.Error -> copy(
                        displayNameEdit = displayNameEdit?.copy(isSaving = false, error = result.toDisplayNameError()),
                    )
                    is Result.Loading -> this
                }
            }
        }
    }
}

internal fun Result.Error.toDisplayNameError(): DisplayNameError {
    val status = (exception as? ApiException)?.statusCode
    return when {
        status == HTTP_BAD_REQUEST -> DisplayNameError.Invalid
        status == HTTP_FORBIDDEN -> DisplayNameError.NotAllowed
        status == HTTP_NOT_FOUND -> DisplayNameError.AccountGone
        kind == FailureKind.Network || kind == FailureKind.Timeout || kind == FailureKind.Tls -> DisplayNameError.Network
        else -> DisplayNameError.Unknown
    }
}

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
