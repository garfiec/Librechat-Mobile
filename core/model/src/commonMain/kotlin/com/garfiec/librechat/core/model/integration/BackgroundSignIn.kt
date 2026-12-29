package com.garfiec.librechat.core.model.integration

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
