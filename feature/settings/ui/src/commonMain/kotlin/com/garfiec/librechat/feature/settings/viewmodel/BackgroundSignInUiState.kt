package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch

enum class BackgroundSignInRowStatus { NOT_SIGNED_IN, ACTIVE, LOAD_FAILED }

/** What a stored sign-in is used for on this server, as the texts list it. */
enum class BackgroundSignInUse { AUTOMATIONS, CHANNELS, API_KEYS }

enum class BackgroundSignInFailure {
    /** The server refused it: another account, or a provider that allows no long-lived sign-in. */
    NOT_STORED,

    /** The attempt lapsed or was cut short. */
    INTERRUPTED,
    TOO_MANY_TRIES,
    PAGE_NOT_LOADED,
    START_FAILED,
}

/** Settings › Account's "Background sign-in" row (`/api/background-sign-in`). */
@Immutable
data class BackgroundSignInUiState(
    val visible: Boolean = false,
    val status: BackgroundSignInRowStatus = BackgroundSignInRowStatus.NOT_SIGNED_IN,
    val uses: List<BackgroundSignInUse> = emptyList(),
    /** ISO-8601. When it ends if nothing uses it before then. */
    val expiresAt: String? = null,
    /** A start, or the check after one, is out. */
    val busy: Boolean = false,
    /** The server refused another try for now. */
    val coolingDown: Boolean = false,
    val signIn: McpOAuthLaunch.InApp? = null,
    val failure: BackgroundSignInFailure? = null,
    /** The web page to offer beside [failure]; null while trying again in the app is the better advice. */
    val browserUrl: String? = null,
    val confirmingRemove: Boolean = false,
    val removing: Boolean = false,
    val removeFailed: Boolean = false,
    /** One-shot: a sign-in was just stored. */
    val justSignedIn: Boolean = false,
)
