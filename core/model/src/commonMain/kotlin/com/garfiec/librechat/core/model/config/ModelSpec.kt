package com.garfiec.librechat.core.model.config

import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.Preset
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * One entry of the server's `modelSpecs.list`, as `GET /api/config` serves it (upstream `TModelSpec`,
 * `packages/data-provider/src/models.ts`). Which field is honoured where is the "Model spec fields"
 * table in `feature/chat/CLAUDE.md`.
 *
 * Served but deliberately not decoded. Don't add these in a sync without something that reads them:
 * - `runInBackground`, `describeIntent`: the server resolves both from its own config by spec name
 *   when it builds the run, and web reads neither. What they produce already renders here (tool
 *   intent labels, the background-task cards).
 * - `subagents`: applied by the server (`enabled`, `allowSelf`; `sanitizeModelSpecs` strips
 *   `agent_ids` and `shareFiles`). Web reads it nowhere.
 * - `authType`: dead upstream. Only the schema and web's fake picker data mention it.
 */
@Serializable
data class ModelSpec(
    val name: String,
    /** The `label` as served: plain text or a language-keyed map. Read [label] or [displayLabel]. */
    @SerialName("label") val localizedLabel: LocalizedString? = null,
    /** The `description` as served, like [localizedLabel]. Read [description]. */
    @SerialName("description") val localizedDescription: LocalizedString? = null,
    /**
     * [localizedLabel] as text. A decode resolves a map to its `en` or first entry; [localized]
     * re-resolves it for the reader's languages, which `ConfigRepository` does on every config it
     * publishes.
     */
    @Transient val label: String? = localizedLabel?.resolve(emptyList())?.ifEmpty { null },
    val preset: Preset? = null,
    val iconURL: String? = null,
    /** [localizedDescription] as text, resolved like [label]. */
    @Transient val description: String? = localizedDescription?.resolve(emptyList())?.ifEmpty { null },
    /**
     * Whether the spec is offered in the model picker. The server drops `showInMenu: false` specs
     * from `/api/config` (`excludeHiddenModelSpecs`), so v0.8.8 never sends one; `visibleSpecs`
     * filters on it anyway, in case one arrives. A hidden spec stays resolvable by name
     * (`spec: "<name>"`) on a conversation.
     */
    val showInMenu: Boolean? = null,
    /** The spec new chats open on when the server prioritizes specs. */
    @SerialName("default") val isDefault: Boolean = false,
    /** A default that yields to the user's own prior selection. */
    val softDefault: Boolean = false,
    /**
     * Picker position, ascending; specs without one follow, in list order. A `Double` because the
     * server's schema is `z.number()`: a fractional value would fail an `Int` decode, and with it
     * the whole `/api/config`.
     */
    val order: Double? = null,
    /**
     * Raw `skills` key; read it through [skillsSetting]. `GET /api/config` sends it as a boolean from
     * v0.8.9 (`sanitizeModelSpecs` narrows a list to `true`; registered in `scripts/mirrors.json`
     * as `model-spec-skills-sanitized`) and not at all before.
     */
    val skills: JsonElement? = null,
    /** Shown on the new-chat screen when the spec's agent, if it has one, has none of its own. */
    @SerialName("conversation_starters") val conversationStarters: List<String> = emptyList(),
    /**
     * Raw `artifacts` key: `true` or an artifacts mode (`"default"`, `"shadcnui"`, `"custom"`). Kept
     * as a [JsonElement] because the key is a union; read it through [artifactsMode].
     */
    val artifacts: JsonElement? = null,
    /**
     * Hides the composer's tool controls (web's badge row) while this spec is selected; the server then
     * keeps the spec's own tool values whatever the request says.
     */
    val hideBadgeRow: Boolean? = null,
    /**
     * Tools this spec turns on. From v0.8.9 they are the spec chat's starting values, which an
     * explicit request flag overrides; an older server ORs each with the request's, so they can't be
     * turned off there.
     */
    val webSearch: Boolean? = null,
    val fileSearch: Boolean? = null,
    val executeCode: Boolean? = null,
    val memory: Boolean? = null,
    /** `false`: the spec's model can't read images, so the server sends it a note in their place. */
    val vision: Boolean? = null,
    /** Applied by the server alone: the composer has no ask-user control, and web sends none. */
    val askUserQuestion: Boolean? = null,
    /**
     * MCP servers the spec chat starts with. From v0.8.9 a request's MCP list, empty included,
     * replaces them except for those the chat picker can't offer; an older server adds them to it.
     */
    val mcpServers: List<String>? = null,
    /**
     * The picker section this spec sits in: an endpoint's key nests it in that endpoint's section,
     * any other name heads a group of its own, as web's `CustomGroup`. Exact and case-sensitive.
     */
    val group: String? = null,
    /** The custom group's icon: the first spec in the group that has one sets it. */
    val groupIcon: String? = null,
    /** False hides the spec's icon in the picker. */
    val showIconInMenu: Boolean? = null,
    /** False hides the spec's icon in web's header. Decoded only: the header chip here has no icon. */
    val showIconInHeader: Boolean? = null,
    /** The new chat's title and description become the spec's label and description. */
    val showOnLanding: Boolean? = null,
    /**
     * Offered as an agent's handoff target (0.8.10-rc1), whether or not it shows in the picker. Its
     * graph id is server-derived (`model_spec__<hash>`), so names come from `GET /api/agents/handoff-targets`;
     * this only says whether there is anything to ask for.
     */
    val handoff: Boolean? = null,
) {
    /** This spec with [label] and [description] resolved for [locales] (see [localeCandidates]). */
    fun localized(locales: List<String>): ModelSpec = copy(
        label = localizedLabel?.resolve(locales)?.ifEmpty { null } ?: label,
        description = localizedDescription?.resolve(locales)?.ifEmpty { null } ?: description,
    )

    /**
     * The `ephemeralAgent.artifacts` this spec turns on, or null for none. As web's
     * `applyModelSpecEphemeralAgent` (`client/src/utils/endpoints.ts`, registered in
     * `scripts/mirrors.json` as `model-spec-artifacts-web`): `true` is the default mode
     * and a string is sent as is. A server before v0.8.9 reads artifacts from the request only,
     * so a client that doesn't send it gets none there.
     */
    val artifactsMode: String?
        get() {
            val value = artifacts as? JsonPrimitive ?: return null
            if (value.booleanOrNull == true) return ArtifactsMode.DEFAULT.wire
            return value.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }
        }

    /**
     * What this spec says about skills, or null when it configures none. MIRRORED from upstream
     * `resolveSpecSkillsEnabled` (`packages/data-provider/src/models.ts`, registered in
     * `scripts/mirrors.json` as `model-spec-skills`): `false` turns skills off for good; `true` (or a
     * list, which the config route sends as `true`) only starts the chat's Skills toggle on, and the
     * server may still limit the catalog to names the client can't see. Any other shape is ignored,
     * as the server's checks would ignore it.
     */
    val skillsSetting: ModelSpecSkills?
        get() = when (val raw = skills) {
            null -> null
            is JsonArray -> ModelSpecSkills.On
            is JsonPrimitive -> when (raw.takeUnless { it.isString }?.booleanOrNull) {
                true -> ModelSpecSkills.On
                false -> ModelSpecSkills.Off
                null -> null
            }
            else -> null
        }
}

/** A model spec's `skills` setting. See [ModelSpec.skillsSetting]. */
enum class ModelSpecSkills {
    /** `skills: true`: the chat's Skills toggle starts on, and the user may turn it off. */
    On,

    /** `skills: false`: no skills, manual picks included. */
    Off,
}
