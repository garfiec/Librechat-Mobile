package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.config.displayLabel
import kotlinx.serialization.Serializable

/**
 * A concrete endpoint + model (or bare agent) pair the user can start a chat on. Used by the
 * most-used ranking that backs the home-screen app shortcuts (Android) / quick actions (iOS).
 *
 * [spec] is the model spec the sends were made through, null for a raw model or bare agent;
 * [label] is that spec's or agent's display label when known, for the shortcut's title.
 */
@Serializable
data class ModelRef(
    val endpoint: String,
    val model: String,
    val spec: String? = null,
    val label: String? = null,
    val avatarUrl: String? = null,
) {
    /** True when this ref addresses a bare LibreChat agent (not wrapped in a model spec). */
    val isBareAgent: Boolean
        get() = spec == null && endpoint == EndpointConstants.AGENTS

    /** Stable identity key used to deduplicate shortcut candidates. */
    val shortcutDedupKey: String
        get() = spec?.let { "spec:$it" } ?: "$endpoint:$model"
}

/**
 * How many ranked models to read per shortcut slot before [reconciledWith], so removed or duplicate
 * specs leave no gaps. Shared by Android's launcher shortcuts and iOS's quick actions.
 */
const val SHORTCUT_CANDIDATE_FACTOR = 2

/**
 * Checks recorded spec and agent entries against the server's current [specs] and [agents]: a spec
 * the server no longer offers is dropped, a kept one takes its current label resolved for [locales]
 * (see `localeCandidates`), and a spec recorded under several models keeps only its highest-ranked
 * entry. A bare agent refreshes its label and avatar from [agents] when loaded and drops out if no
 * human-readable name is known. A raw model takes its endpoint's display name from
 * [endpointConfigs] (`modelLabels`). A null [specs] means the config isn't known yet, not that it
 * has no specs, so spec entries are kept as recorded.
 */
fun List<ModelRef>.reconciledWith(
    specs: ModelSpecs?,
    locales: List<String> = emptyList(),
    endpointConfigs: Map<String, EndpointConfig> = emptyMap(),
    agents: List<CachedAgentSummary>? = null,
): List<ModelRef> {
    val offered = specs?.list?.associateBy { it.name }
    val agentsById = agents?.associateBy { it.id }
    return mapNotNull { ref ->
        val name = ref.spec
        if (name == null) {
            if (ref.isBareAgent) {
                val summary = agentsById?.get(ref.model)
                val resolvedLabel = summary?.name?.takeIf { it.isNotBlank() }
                    ?: ref.label?.takeIf { it.isNotBlank() && it != ref.model }
                    ?: return@mapNotNull null
                return@mapNotNull ref.copy(label = resolvedLabel, avatarUrl = summary?.avatarUrl ?: ref.avatarUrl)
            }
            return@mapNotNull ref.copy(label = endpointConfigs[ref.endpoint]?.modelLabel(ref.model))
        }
        if (offered == null) return@mapNotNull ref
        val spec = offered[name] ?: return@mapNotNull null
        ref.copy(label = spec.localized(locales).displayLabel)
    }.distinctBy { it.spec ?: it }
}

/**
 * The specs a loaded config offers, for [reconciledWith]: a config without `modelSpecs` offers none,
 * so spec entries recorded before the server dropped them all are removed. Null while the config
 * isn't loaded.
 */
val StartupConfig?.offeredSpecs: ModelSpecs?
    get() = this?.let { it.modelSpecs ?: ModelSpecs() }
