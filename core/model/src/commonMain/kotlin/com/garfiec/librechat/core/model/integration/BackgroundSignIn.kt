package com.garfiec.librechat.core.model.integration

import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import kotlinx.serialization.Serializable

/**
 * `GET /api/background-sign-in` (0.9.0-rc1): the single sign-on kept for runs that act for the user
 * while they are away. Upstream `TBackgroundSignInStatus`.
 */
@Serializable
data class BackgroundSignInStatus(
    /** This user may store one here. */
    val enabled: Boolean = false,
    val connected: Boolean = false,
    /** What uses it, from [BackgroundSignInRuns]. */
    val runs: List<String> = emptyList(),
    /** Epoch milliseconds, as is [expiresAt]. */
    val connectedAt: Long? = null,
    /** When it ends if nothing uses it before then; the provider can end it sooner. */
    val expiresAt: Long? = null,
)

/** `POST /api/background-sign-in`: the provider page. */
@Serializable
data class BackgroundSignInStart(val url: String)

object BackgroundSignInRuns {
    const val CHANNELS = "channels"
    const val AUTOMATIONS = "automations"
    const val API_KEYS = "apiKeys"
}

/** Why a try stored nothing. */
enum class BackgroundSignInFailure {
    /** The server refused it: another account, or a provider that allows no long-lived sign-in. */
    NOT_STORED,

    /** The attempt lapsed or was cut short. */
    INTERRUPTED,
    TOO_MANY_TRIES,
    PAGE_NOT_LOADED,
    START_FAILED,
}

/** Signing in for background runs, on whichever screen offers it. */
data class BackgroundSignInFlowState(
    /** The server's config advertises it; [status] says whether this user may store one. */
    val offered: Boolean = false,
    val status: BackgroundSignInStatus? = null,
    /** The last read of [status] failed, so it may be out of date. */
    val statusFailed: Boolean = false,
    /** A start, or the check after one, is out. */
    val busy: Boolean = false,
    /** The server refused another try for now. */
    val coolingDown: Boolean = false,
    /** The provider page to show. */
    val signIn: McpOAuthLaunch.InApp? = null,
    val failure: BackgroundSignInFailure? = null,
    /** The web page to offer beside [failure]; null while trying again in the app is the better advice. */
    val browserUrl: String? = null,
    /** One-shot: a sign-in was just stored. */
    val justSignedIn: Boolean = false,
)
