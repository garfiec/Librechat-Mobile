package com.garfiec.librechat.feature.auth.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.Banner

@Immutable
data class ForgotPasswordUiState(
    val email: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    /** [error] came from a failure the diagnostic log can help with; see `offersDiagnosticLog`. */
    val offerDiagnosticLog: Boolean = false,
    /** A coded refusal ([AuthRefusal]) the screen words itself, in place of [error] or [forgotError]. */
    val refusal: AuthRefusal? = null,
    /** A problem the screen words itself; [error] carries the server's own text instead. */
    val forgotError: ForgotPasswordError? = null,
    val isSent: Boolean = false,
    /** The reset link the user pasted from the email, once [isSent]. */
    val resetLink: String = "",
    val resetLinkInvalid: Boolean = false,
    /** The access gateway refused the request: the screen goes back to the server screen's gate sign-in. */
    val gateBlocked: Boolean = false,
    /** The server has no mail transport, so it sends no reset link: the user asks an administrator. */
    val emailUnavailable: Boolean = false,
    /** The server's published policy links, as the sign-in footer shows them; null hides each. */
    val policyLinks: PolicyLinks = PolicyLinks(),
    val banner: Banner? = null,
)

enum class ForgotPasswordError { MissingEmail, Failed }
