package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.model.code.StatefulCodeSessionsConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class EndpointConfig(
    val type: String? = null,
    val order: Int? = null,
    val iconURL: String? = null,
    /**
     * The brand a custom endpoint draws as, resolved by the server from its `iconURL`, `baseURL` host,
     * `provider` and name (a [com.garfiec.librechat.core.model.media.ProviderId] id). Kept a string so
     * an id this client doesn't know still decodes; older servers omit it.
     */
    val providerId: String? = null,
    val modelDisplayLabel: String? = null,
    /**
     * A custom endpoint's display names by model id. Display only: the id is what is selected, stored
     * and sent. Read through [modelLabel].
     */
    val modelLabels: Map<String, String>? = null,
    val name: String? = null,
    /**
     * A custom endpoint whose address this server does not allow: listed, but every send to it is
     * refused. Only ever `true`; other endpoints and older servers omit it.
     */
    val addressBlocked: Boolean? = null,
    val userProvide: Boolean? = null,
    val userProvideURL: Boolean? = null,
    val capabilities: List<String>? = null,
    val disableBuilder: Boolean? = null,
    val azure: Boolean? = null,
    /**
     * The providers an agent may run on, sent on the `agents` entry only. Empty means
     * unrestricted, which is also what a server that omits the field means.
     */
    val allowedProviders: List<String> = emptyList(),
    /**
     * Bedrock's per-credential flags: which of the AWS credentials the user supplies. The server
     * sets each from its `BEDROCK_AWS_*` env var being `user_provided`; older servers omit them.
     */
    val userProvideAccessKeyId: Boolean? = null,
    val userProvideSecretAccessKey: Boolean? = null,
    val userProvideSessionToken: Boolean? = null,
    val userProvideBearerToken: Boolean? = null,
    /**
     * A custom endpoint's parameter settings: the endpoint whose parameter set it follows
     * (`defaultParamsEndpoint`) and the controls an administrator declared (`paramDefinitions`).
     * Absent on other endpoints.
     */
    val customParams: CustomParams? = null,
    /**
     * The agents entry's tool-approval policy (v0.8.9-rc1). The server already ANDs `agentModes`
     * with `enabled`. The glob lists are for display only (which modes the editor may offer); the
     * server enforces the real policy.
     */
    val toolApproval: EndpointToolApproval? = null,
    /** The agents entry's linked-instructions switches (v0.8.9); absent on older servers. */
    val linkedInstructions: EndpointLinkedInstructions? = null,
    /**
     * The agents entry's attached code machines (`environments`, already scoped to the caller)
     * and whether a chat may pick among an agent's allowed machines.
     */
    val statefulCodeSessions: StatefulCodeSessionsConfig? = null,
    /**
     * An OpenAI or Azure entry's Responses API routing by model id, or by a release pattern
     * (`gpt-6.2-sol-*`). Only `firstPartyEndpoint` is read, through [isFirstPartyFor].
     */
    val responsesApiRouting: Map<String, ResponsesApiRoute>? = null,
    /** An Azure entry's per-deployment reasoning efforts, by model name ([reasoningCustomParams]). */
    val modelReasoningEfforts: Map<String, List<String>>? = null,
    /** The agents entry's cap on an agent's listed subagents; absent on servers before v0.8.8-rc2. */
    val maxSubagents: Int? = null,
    /** `false`: the endpoint's models can't read images (a model spec's own `vision` outranks it). */
    val vision: Boolean? = null,
    /** The agents entry's skill settings (0.9.0-rc1): only learning's switch and ceiling. */
    val skills: EndpointSkills? = null,
    /** The agents entry: MCP tools added to an agent start with `defer_loading` on. Only ever `true`. */
    val defaultDeferLoading: Boolean? = null,
    /** The agents entry: the remote A2A agents this user may pick (0.9.0-rc1); absent when there are none. */
    val a2aAgents: List<A2aAgentOption>? = null,
    /** The agents entry: other apps can call this server's agents over A2A. Only ever `true`. */
    val a2aServing: Boolean? = null,
) {
    /**
     * Whether this endpoint is OpenAI's or Azure's own for [model], as the server routes it: the
     * model's [responsesApiRouting] entry, else its GPT-6 release's (`<release>-*`), as upstream's
     * `applyModelFamilyDefaults` reads it. False when the server sent no routing.
     */
    fun isFirstPartyFor(model: String?): Boolean {
        val routing = responsesApiRouting ?: return false
        val id = model ?: return false
        val release = gpt6Release(id)
        return routing[id]?.firstPartyEndpoint ?: release?.let { routing["$it-*"]?.firstPartyEndpoint } ?: false
    }

    /** [modelId]'s display name, or null when it has none and shows its id (upstream `getModelLabel`). */
    fun modelLabel(modelId: String?): String? =
        modelId?.let { modelLabels?.get(it) }?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The [customParams] a reasoning control for [model] resolves against: the endpoint's own, plus a
     * `reasoning_effort` definition offering unset and the efforts [model]'s deployment declares.
     * MIRRORED from upstream `getReasoningParamDefinitions` (scripts/mirrors.json).
     */
    fun reasoningCustomParams(model: String?): CustomParams? {
        val efforts = model?.let { modelReasoningEfforts?.get(it) } ?: return customParams
        val definition = buildJsonObject {
            put("key", "reasoning_effort")
            put("options", JsonArray((listOf("") + efforts.filter { it.isNotEmpty() }).map(::JsonPrimitive)))
        }
        val base = customParams ?: CustomParams()
        return base.copy(paramDefinitions = base.paramDefinitions.orEmpty() + definition)
    }
}

/** One `responsesApiRouting` entry: how the server routes a model. Only [firstPartyEndpoint] is decoded. */
@Serializable
data class ResponsesApiRoute(val firstPartyEndpoint: Boolean? = null)

/**
 * [model]'s GPT-6 release key without its snapshot suffix (`gpt-6.2-sol-2026-11-01` → `gpt-6.2-sol`), or
 * null for another model. MIRRORED from upstream `gpt6Release` (`packages/data-provider/src/families.ts`).
 */
fun gpt6Release(model: String): String? = GPT_6_RELEASE.find(model)?.value

private val GPT_6_RELEASE = Regex("""^gpt-6(?:\.\d+)?-(?:astra|sol|terra|luna)(?=-|$)""", RegexOption.IGNORE_CASE)

@Serializable
data class EndpointToolApproval(
    val enabled: Boolean? = null,
    val agentModes: Boolean? = null,
    /** `default`, `dontAsk` or `bypass`. */
    val mode: String? = null,
    val allow: List<String>? = null,
    val deny: List<String>? = null,
    val ask: List<String>? = null,
)

@Serializable
data class EndpointLinkedInstructions(
    /** Whether an agent's instructions may link a Langfuse prompt group; off unless the admin opted in. */
    val langfuse: EndpointSwitch? = null,
)

@Serializable
data class EndpointSwitch(val enabled: Boolean? = null)

/**
 * A custom endpoint's `customParams` as `/api/endpoints` serves them. The chat reads only
 * [defaultParamsEndpoint]; the agent editor also reads [declaredKeys] to keep `model_parameters` to
 * what the server accepts (v0.8.9-rc1).
 */
@Serializable
data class CustomParams(
    /**
     * The endpoint whose parameter set this one uses (`anthropic`, `google`, `openrouter`, …). The
     * server fills it from the endpoint's `provider` unless the admin chose one other than `custom`.
     */
    val defaultParamsEndpoint: String? = null,
    /** Read by key (and a reasoning key's `options`); the rest stays raw so a new field never fails the decode. */
    val paramDefinitions: List<JsonObject>? = null,
    /**
     * How the endpoint takes reasoning (v0.8.9-rc1): `disabled` means none, any other value marks it
     * as taking one. The server stamps `reasoning_effort` on an OpenRouter endpoint that declares none.
     */
    val reasoningFormat: String? = null,
) {
    val declaredKeys: Set<String>
        get() = paramDefinitions.orEmpty().mapNotNull { def ->
            (def["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        }.toSet()

    /** Each declared definition's key, and its `options` and `type` when it states them, in order. */
    val declaredParams: List<DeclaredParam>
        get() = paramDefinitions.orEmpty().mapNotNull { def ->
            val key = (def["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            DeclaredParam(
                key = key,
                options = (def["options"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content },
                type = (def["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            )
        }

    companion object {
        /** MIRRORED from upstream `ReasoningParameterFormat.disabled` (`schemas.ts`). */
        const val REASONING_FORMAT_DISABLED = "disabled"
    }
}

/** One administrator-declared parameter definition, as far as the client reads it. */
data class DeclaredParam(
    val key: String,
    /** The values it offers, or null when it states none (the built-in list applies). */
    val options: List<String>?,
    /** `enum`, `number`, … or null when it states none. */
    val type: String?,
)

@Serializable
data class EndpointSkills(val learning: EndpointSkillLearning? = null)

/** `endpoints.agents.skills.learning`: off unless [enabled]; [maxMode] defaults to `review`. */
@Serializable
data class EndpointSkillLearning(val enabled: Boolean? = null, val maxMode: String? = null)
