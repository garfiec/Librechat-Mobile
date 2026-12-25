package com.garfiec.librechat.core.model.integration

import kotlinx.serialization.Serializable

/**
 * `GET /api/integrations` (0.8.10-rc1): the providers this user may sign in with, and the accounts
 * they connected. MIRRORED from upstream `TIntegrationList` (`packages/data-provider/src/types/integrations.ts`).
 * The route is absent on older servers and without `JWT_SECRET`; callers treat a failure as "none".
 */
@Serializable
data class IntegrationList(
    val providers: List<IntegrationProviderInfo> = emptyList(),
    val accounts: List<IntegrationAccount> = emptyList(),
)

@Serializable
data class IntegrationProviderInfo(
    val provider: String,
    val host: String? = null,
    /** `pulls` | `events` | `tools`. */
    val features: List<String> = emptyList(),
)

@Serializable
data class IntegrationAccount(
    val id: String,
    val provider: String,
    val host: String? = null,
    val account: IntegrationProviderAccount = IntegrationProviderAccount(),
    val features: Map<String, Boolean> = emptyMap(),
    val defaults: Map<String, Boolean> = emptyMap(),
    /** `active` | `missing_permission` | `expired` | `reconnect`. */
    val status: String = IntegrationAccountStatuses.ACTIVE,
) {
    /** Upstream `accountName`: `@login`, else the name, else the id. */
    val displayName: String
        get() = account.login?.let { "@$it" } ?: account.name ?: account.id ?: id
}

@Serializable
data class IntegrationProviderAccount(
    val id: String? = null,
    val login: String? = null,
    val name: String? = null,
)

/** `GET /api/integrations/:provider/connect`: the provider page, and when the flow lapses. */
@Serializable
data class IntegrationConnectStart(
    val url: String,
    val flowId: String? = null,
    val expiresInSeconds: Long? = null,
)

object IntegrationProviders {
    const val GITHUB = "github"
}

object IntegrationFeatures {
    const val PULLS = "pulls"
    const val EVENTS = "events"
}

object IntegrationAccountStatuses {
    const val ACTIVE = "active"
    const val MISSING_PERMISSION = "missing_permission"
    const val EXPIRED = "expired"
    const val RECONNECT = "reconnect"
}
