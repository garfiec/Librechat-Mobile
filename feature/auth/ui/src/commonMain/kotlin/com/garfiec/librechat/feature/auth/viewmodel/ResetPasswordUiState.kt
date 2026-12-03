package com.garfiec.librechat.feature.auth.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.Banner

@Immutable
data class ResetPasswordUiState(
    val password: String = "",
    val confirmPassword: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    /** The failure shown is one the diagnostic log can help with; see `offersDiagnosticLog`. */
    val offerDiagnosticLog: Boolean = false,
    /** A coded refusal ([AuthRefusal]) the screen words itself, in place of [error] or [resetError]. */
    val refusal: AuthRefusal? = null,
    /** A problem the screen words itself; [error] carries the server's own text instead. */
    val resetError: ResetPasswordError? = null,
    val minPasswordLength: Int = DEFAULT_MIN_PASSWORD_LENGTH,
    val isReset: Boolean = false,
    /** The new password is active, but some earlier sessions may stay signed in until they expire. */
    val sessionsNotRetired: Boolean = false,
    /** The server's published policy links, as the sign-in footer shows them; null hides each. */
    val policyLinks: PolicyLinks = PolicyLinks(),
    val banner: Banner? = null,
)

enum class ResetPasswordError { MissingPassword, PasswordTooShort, PasswordMismatch, InvalidLink, Failed }
