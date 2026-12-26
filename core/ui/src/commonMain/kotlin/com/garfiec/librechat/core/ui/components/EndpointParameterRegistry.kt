package com.garfiec.librechat.core.ui.components

import com.garfiec.librechat.core.model.ParameterDefinition
import com.garfiec.librechat.core.model.ParameterType
import com.garfiec.librechat.core.model.gpt6Release

/**
 * Registry of parameter definitions per endpoint, matching the official LibreChat web app's
 * parameterSettings.ts. Each endpoint maps to an ordered list of ParameterDefinition that
 * drives the dynamic ModelParameterContent rendering.
 */
// TooManyFunctions: registry of per-endpoint/provider/variant param builders mirroring upstream parameterSettings.ts.
// debt — LargeClass: 1186-line file
@Suppress("TooManyFunctions", "LargeClass")
object EndpointParameterRegistry {

    /**
     * @param extendedEffortSupported when false, the `xhigh` and `max` values are filtered
     *   out of the reasoning-effort and effort dropdowns. Those values were added in
     *   upstream v0.8.5; on older servers they are rejected at request time. Per
     *   `VERSION_GATES.md`, default to the older-server behavior when the server version
     *   is unknown.
     * @param thinkingDisplayUpdatesSupported when false, the `updates` value is filtered out of
     *   the `thinkingDisplay` dropdown. Upstream added it to the `ThinkingDisplay` enum in v0.8.8;
     *   an older server's `anthropicSchema` rejects it, and its `.catch(() => ({}))` then discards
     *   every endpoint param on the conversation, not just this one.
     * @param thinkingLevelXhighSupported when false, a Gemini 4 Hydrogen or Neon model keeps Google's
     *   shared `thinkingLevel` list rather than its own, which offers `xhigh`: upstream added
     *   `ThinkingLevel.xhigh` in v0.8.9, and an older server rejects it.
     * @param firstPartyEndpoint the endpoint is OpenAI's or Azure's own for [model]
     *   (`/api/endpoints` `responsesApiRouting`, read through `EndpointConfig.isFirstPartyFor`), where
     *   GPT-6.2 Sol takes no sampling controls.
     * @param provider required for the `agents` endpoint to route to the underlying
     *   provider's parameter set. Ignored for other endpoints.
     * @param model required for the `bedrock` endpoint to dispatch on the model-prefix
     *   provider variant (anthropic.*, mistral.*, cohere.*, etc.). Cross-region inference
     *   IDs like `us.anthropic.claude-…` are also handled. Also used by the `agents`
     *   endpoint when its underlying provider is `bedrock` (for the same sub-variant
     *   dispatch). Ignored for other endpoints.
     */
    fun getDefinitions(
        endpoint: String,
        extendedEffortSupported: Boolean = false,
        provider: String? = null,
        model: String? = null,
        dropParams: List<String> = emptyList(),
        thinkingDisplayUpdatesSupported: Boolean = false,
        thinkingLevelXhighSupported: Boolean = false,
        firstPartyEndpoint: Boolean = false,
    ): List<ParameterDefinition> {
        val settingsKey = settingsKeyFor(endpoint, provider)
        val filtered = baseDefinitions(endpoint, extendedEffortSupported, provider, model, dropParams)
        val modelAware =
            applyModelAwareDefaults(filtered, settingsKey, model, thinkingLevelXhighSupported, firstPartyEndpoint)
        if (extendedEffortSupported && thinkingDisplayUpdatesSupported) return modelAware
        return modelAware.map { def ->
            val gated = when {
                !extendedEffortSupported && def.key in EFFORT_KEYS -> EXTENDED_EFFORT_VALUES
                !thinkingDisplayUpdatesSupported && def.key == THINKING_DISPLAY_KEY -> THINKING_DISPLAY_GATED_VALUES
                else -> emptySet()
            }
            val options = def.options
            if (options != null && options.any { it in gated }) {
                def.copy(options = options.filterNot { it in gated })
            } else {
                def
            }
        }
    }

    /**
     * The option values a per-model rule takes away from [model], by parameter key: what the
     * provider's list offers minus what [getDefinitions] offers for this model — effort `minimal`
     * on gpt-6-sol/terra/luna (and `none` on a first-party GPT-6.2 Sol), `none`/`minimal` on Grok 4.7.
     *
     * This, not "absent from the current options", is what a stored value may be dropped for. The
     * current options also lack values for reasons that say nothing about the model: `xhigh`/`max`
     * and thinkingDisplay `updates` are filtered while the server version is undetected (and
     * forever on a server whose version never is), and a value a newer backend added is in no list
     * this app knows. Dropping on
     * absence would delete those from the server on an agent save, and omit them from a chat send.
     * Computed with the version-gated values present on both sides, so a gate never shows up here.
     * Keys a rule removes entirely (Opus 5.5's sampling controls) are not option-level and are
     * not listed.
     */
    fun modelRemovedOptions(
        endpoint: String,
        provider: String? = null,
        model: String? = null,
        dropParams: List<String> = emptyList(),
        firstPartyEndpoint: Boolean = false,
    ): Map<String, Set<String>> {
        val base = baseDefinitions(endpoint, extendedEffortSupported = true, provider, model, dropParams)
        val offered = applyModelAwareDefaults(
            base,
            settingsKeyFor(endpoint, provider),
            model,
            thinkingLevelXhighSupported = true,
            firstPartyEndpoint = firstPartyEndpoint,
        ).associateBy { it.key }
        return base.mapNotNull { def ->
            val before = def.options ?: return@mapNotNull null
            val after = offered[def.key]?.options ?: return@mapNotNull null
            (before.toSet() - after.toSet()).takeIf { it.isNotEmpty() }?.let { def.key to it }
        }.toMap()
    }

    /**
     * Whether a per-model rule hides any sampling control (temperature, Top P, Top K) the provider's
     * list offers for [model], as fixed-sampling models do. `dropParams` doesn't count: the server
     * strips those, the model doesn't fix them.
     */
    fun modelFixesSampling(
        endpoint: String,
        provider: String? = null,
        model: String? = null,
        dropParams: List<String> = emptyList(),
        firstPartyEndpoint: Boolean = false,
    ): Boolean {
        val base = baseDefinitions(endpoint, extendedEffortSupported = true, provider, model, dropParams)
        val sampling = base.map { it.key }.filter { it in SAMPLING_KEYS }
        if (sampling.isEmpty()) return false
        val offered = applyModelAwareDefaults(
            base,
            settingsKeyFor(endpoint, provider),
            model,
            thinkingLevelXhighSupported = true,
            firstPartyEndpoint = firstPartyEndpoint,
        ).map { it.key }.toSet()
        return sampling.any { it !in offered }
    }

    /**
     * Which of [spellings] (one value's per-provider keys, [TOP_P_KEYS] or [MAX_OUTPUT_TOKENS_KEYS])
     * the parameter set for [endpoint] / [provider] / [model] uses, or null when it has none of them.
     * [endpoint] and [provider] are settings keys, as [getDefinitions] takes them.
     *
     * Read from the provider's whole list, before `dropParams` and the per-model rules: a preset saved
     * on a model that hides Top P (Opus 5.5) still keeps its Top P under the provider's spelling.
     */
    fun wireKeyFor(endpoint: String, provider: String?, model: String?, spellings: List<String>): String? =
        baseDefinitions(endpoint, extendedEffortSupported = true, provider, model, dropParams = emptyList())
            .firstOrNull { it.key in spellings }?.key

    /**
     * Keys the provider's input schema keeps but its panel leaves out, sent without being shown. The
     * server unsets every stored field a request omits, so a key missing from both [getDefinitions] and
     * here is erased from what web set. Bedrock only: `bedrockInputSchema` (mirror
     * `bedrock-input-schema-keys`) keeps `stop`, `maxTokens` and `topK` for every model.
     */
    fun wireOnlyDefinitions(
        endpoint: String,
        provider: String?,
        model: String?,
        dropParams: List<String> = emptyList(),
    ): List<ParameterDefinition> {
        val settingsKey = settingsKeyFor(endpoint, provider)
        if (settingsKey != "bedrock") return emptyList()
        val shown = bedrockParamsForModel(model, extendedEffortSupported = true).mapTo(mutableSetOf()) { it.key }
        val dropped = resolveDropParamsUIKeys(dropParams, settingsKey)
        return listOf(bedrockStop(), bedrockMaxOutputTokens(), bedrockTopK())
            .filter { it.key !in shown && it.key !in dropped }
    }

    /** Top P's spellings: openAI-like sets use `top_p`, the native providers `topP`. */
    val TOP_P_KEYS = listOf("top_p", "topP")

    /** Max output tokens' spellings: openAI-like `max_tokens`, Bedrock `maxTokens`, Anthropic/Google `maxOutputTokens`. */
    val MAX_OUTPUT_TOKENS_KEYS = listOf("max_tokens", "maxTokens", "maxOutputTokens")

    // Upstream resolves the settings key from `endpointType ?? provider`, which for the agents
    // endpoint is the agent's own provider — so an Anthropic agent is subject to the same
    // per-model rules as the Anthropic endpoint.
    private fun settingsKeyFor(endpoint: String, provider: String?): String {
        val key = endpoint.lowercase()
        return if (key == "agents") provider?.lowercase() ?: key else key
    }

    /** The provider's parameter list for [endpoint], after `dropParams`, before any per-model rule. */
    private fun baseDefinitions(
        endpoint: String,
        extendedEffortSupported: Boolean,
        provider: String?,
        model: String?,
        dropParams: List<String>,
    ): List<ParameterDefinition> {
        val key = endpoint.lowercase()
        val base = when (key) {
            "bedrock" -> bedrockParamsForModel(model, extendedEffortSupported)
            "agents" -> agentsParamsForProvider(provider, model, extendedEffortSupported)
            else -> ENDPOINT_PARAMS[key] ?: ENDPOINT_PARAMS["default"]!!
        }
        val dropped = resolveDropParamsUIKeys(dropParams, settingsKeyFor(endpoint, provider))
        return if (dropped.isEmpty()) base else base.filterNot { it.key in dropped }
    }

    /**
     * Narrows a definition list to what the selected model actually accepts. Mirrors upstream
     * `applyModelAwareDefaults`, which runs after the `dropParams` filter and before rendering.
     *
     * [settingsKey] is the resolved parameter-set key (the agent's provider for agents), not the
     * raw endpoint name.
     */
    @Suppress("ReturnCount") // one early return per per-model rule, as upstream's read
    private fun applyModelAwareDefaults(
        definitions: List<ParameterDefinition>,
        settingsKey: String,
        model: String?,
        thinkingLevelXhighSupported: Boolean,
        firstPartyEndpoint: Boolean,
    ): List<ParameterDefinition> {
        if (model.isNullOrBlank()) return definitions
        // The per-model rules below return early, as upstream's do: each replaces the whole
        // model-aware pass for its model rather than composing with the provider rules after it.
        if (GROK_4_7.containsMatchIn(model.substringAfterLast('/'))) {
            return definitions.map { def ->
                if (def.key == "reasoning_effort") def.copy(options = GROK_4_7_EFFORT) else def
            }
        }
        if (isGpt6Cyber(settingsKey, model)) {
            // Its `useResponsesApi` routed default is display-only upstream and not mirrored, as below.
            return definitions
                .filterNot { it.key in GPT_6_CYBER_HIDDEN_KEYS }
                .map { def -> if (def.key == "max_tokens") def.copy(min = 1.0, max = GPT_6_CYBER_MAX_TOKENS, step = 1.0) else def }
        }
        if (GPT_6_NO_MINIMAL.containsMatchIn(model) || (firstPartyEndpoint && alwaysReasons(model))) {
            return gpt6TierDefaults(definitions, model, firstPartyEndpoint)
        }
        // Opus 5.5+, Sonnet 5.6+ and the Mythos class run thinking always on with no sampling controls; the
        // server drops these values, so offering the controls lets the user set values that do nothing.
        if (hasAlwaysOnThinking(model)) return definitions.filterNot { it.key in ALWAYS_ON_THINKING_HIDDEN_KEYS }
        // Sonnet 5.5 keeps the toggle: "off" maps to its `between_tools` floor.
        if (hasBetweenToolsThinkingFloor(model)) {
            return definitions
                .filterNot { it.key in BETWEEN_TOOLS_HIDDEN_KEYS }
                .map { def ->
                    if (def.key == "thinking") def.copy(description = BETWEEN_TOOLS_THINKING_DESCRIPTION) else def
                }
        }
        // Haiku 5.5+ keeps the toggle ("off" sends `disabled`) but rejects budgets and sampling.
        if (hasAdaptiveHaikuThinking(model)) return definitions.filterNot { it.key in BETWEEN_TOOLS_HIDDEN_KEYS }
        val adjusted = if (settingsKey == "google") {
            val bounds = googleThinkingBudgetBounds(model)
            if (geminiLevelsOnly(model) || isGeminiLongDecodeModel(model)) {
                definitions.filterNot { geminiLevelsOnly(model) && it.key in BETWEEN_TOOLS_HIDDEN_KEYS }
                    .map { it.forGeminiModel(model, thinkingLevelXhighSupported) }
            } else if (bounds == null) {
                definitions
            } else {
                definitions.map { def ->
                    if (def.key == "thinkingBudget") def.withGoogleThinkingBudget(bounds) else def
                }
            }
        } else {
            definitions
        }
        if (settingsKey != "anthropic" || supportsPromptCache(model)) return adjusted
        return adjusted.filterNot { it.key in PROMPT_CACHE_KEYS }
    }

    /**
     * gpt-6-sol/terra/luna take no `minimal` effort. GPT-6.2 Sol and Astra and GPT-6.3 Astra
     * (`alwaysReasons`) on OpenAI's or Azure's own endpoint also take no `minimal`, run fixed sampling,
     * take no `none` effort and cap output at 128k, and 6.3 Astra has no `pro` mode; the server drops
     * what it can't take. Upstream also renders a server-routed `useResponsesApi` default for these models
     * from `/api/endpoints` `responsesApiRouting`; that display-only half is not mirrored.
     */
    private fun gpt6TierDefaults(
        definitions: List<ParameterDefinition>,
        model: String,
        firstPartyEndpoint: Boolean,
    ): List<ParameterDefinition> {
        val reasoningOnly = firstPartyEndpoint && alwaysReasons(model)
        return definitions
            .filterNot { reasoningOnly && it.key in GPT_6_2_SOL_HIDDEN_KEYS }
            .map { def ->
                when {
                    def.key == "reasoning_effort" -> def.copy(
                        options = def.options?.filterNot { it == "minimal" || (reasoningOnly && it == "none") },
                    )
                    reasoningOnly && def.key == "max_tokens" -> def.copy(min = 1.0, max = GPT_6_2_SOL_MAX_TOKENS, step = 1.0)
                    reasoningOnly && def.key == "reasoning_mode" && !supportsProMode(model) ->
                        def.copy(options = def.options?.filterNot { it == "pro" })
                    else -> def
                }
            }
    }

    private val PROMPT_CACHE_KEYS = setOf("promptCache", "promptCacheTtl")

    // MIRRORED from upstream `applyModelAwareDefaults` (`packages/data-provider/src/parameterSettings.ts`).
    // Grok is matched on the last `/` segment so a gateway-prefixed id (`xai/grok-4.7`) still hits.
    private val GROK_4_7 = Regex("""^grok-4[.-]7(?:$|[-:])""")
    private val GROK_4_7_EFFORT = listOf("", "low", "medium", "high", "xhigh")

    // MIRRORED from upstream `GPT6_TIER` (`packages/data-provider/src/families.ts`): the tiers
    // `applyModelAwareDefaults` withholds `minimal` from. A point release (`gpt-6.1-sol`) resolves to its family's tier.
    private val GPT_6_NO_MINIMAL = Regex("""^gpt-6(?:\.\d+)?-(?:sol|terra|luna)(?=-|$)""", RegexOption.IGNORE_CASE)
    private val SAMPLING_KEYS = setOf("temperature", "top_p", "topP", "top_k", "topK")

    private val GPT_6_2_SOL_HIDDEN_KEYS = setOf("temperature", "top_p")
    private const val GPT_6_2_SOL_MAX_TOKENS = 128_000.0
    private val GPT_6_CYBER_HIDDEN_KEYS =
        setOf("reasoning_effort", "reasoning_summary", "reasoning_mode", "reasoning_context")
    private const val GPT_6_CYBER_MAX_TOKENS = 128_000.0
    private val ALWAYS_ON_THINKING_HIDDEN_KEYS = setOf("thinking", "thinkingBudget", "temperature", "topP", "topK")
    private val BETWEEN_TOOLS_HIDDEN_KEYS = setOf("thinkingBudget", "temperature", "topP", "topK")

    /** English source of `param_thinking_between_tools_description`; see [localizedDescription]. */
    internal const val BETWEEN_TOOLS_THINKING_DESCRIPTION =
        "Enables adaptive thinking controlled by the Effort parameter. This model cannot turn thinking off " +
            "entirely: switching this off uses its lowest setting, which skips extended thinking and keeps only " +
            "brief notes between tool calls. Effort is capped at High while off."

    /**
     * MIRRORED from upstream `hasAlwaysOnThinking` (`packages/data-provider/src/bedrock.ts`): Opus 5.5
     * and later, Sonnet 5.6 and later, and the Mythos class reject both `disabled` and `between_tools`.
     */
    private fun hasAlwaysOnThinking(model: String): Boolean =
        isAtLeast(claudeVersion(model, OPUS_NAME_FIRST, OPUS_NUMBER_FIRST), 5, 5) ||
            isAtLeast(claudeVersion(model, SONNET_NAME_FIRST, SONNET_NUMBER_FIRST), 5, 6) ||
            MYTHOS_CLASS.containsMatchIn(model)

    /** MIRRORED from upstream `hasBetweenToolsThinkingFloor`: Sonnet 5.5, whose successors never turn thinking off. */
    private fun hasBetweenToolsThinkingFloor(model: String): Boolean =
        isAtLeast(claudeVersion(model, SONNET_NAME_FIRST, SONNET_NUMBER_FIRST), 5, 5) && !hasAlwaysOnThinking(model)

    /**
     * MIRRORED from upstream `hasAdaptiveHaikuThinking` (v0.8.9-rc1): Haiku 5.5 and later run adaptive
     * thinking and reject budgets and sampling, but still accept an explicit `disabled`.
     */
    private fun hasAdaptiveHaikuThinking(model: String): Boolean =
        isAtLeast(claudeVersion(model, HAIKU_NAME_FIRST, HAIKU_NUMBER_FIRST), 5, 5)

    /**
     * MIRRORED from upstream `parseOpusVersion` / `parseSonnetVersion` / `parseHaikuVersion`. Both spellings: name-first
     * (`claude-opus-5-5`, `claude-opus-5.5`) and number-first (`claude-5-5-opus`). A missing minor
     * reads as 0, and the lookahead keeps a date suffix (`claude-opus-5-20260101`) from being read
     * as a minor.
     */
    private fun claudeVersion(model: String, nameFirst: Regex, numberFirst: Regex): Pair<Int, Int>? {
        val match = nameFirst.find(model) ?: numberFirst.find(model) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        return major to minor
    }

    private fun isAtLeast(version: Pair<Int, Int>?, major: Int, minor: Int): Boolean =
        version != null && (version.first > major || (version.first == major && version.second >= minor))

    private val OPUS_NAME_FIRST = Regex("""claude-opus[-.]?(\d+)(?:[-.](\d{1,2})(?!\d))?""")
    private val OPUS_NUMBER_FIRST = Regex("""claude-(\d+)(?:[-.](\d{1,2})(?!\d))?-opus""")
    private val SONNET_NAME_FIRST = Regex("""claude-sonnet[-.]?(\d+)(?:[-.](\d{1,2})(?!\d))?""")
    private val SONNET_NUMBER_FIRST = Regex("""claude-(\d+)(?:[-.](\d{1,2})(?!\d))?-sonnet""")
    private val HAIKU_NAME_FIRST = Regex("""claude-haiku[-.]?(\d+)(?:[-.](\d{1,2})(?!\d))?""")
    private val HAIKU_NUMBER_FIRST = Regex("""claude-(\d+)(?:[-.](\d{1,2})(?!\d))?-haiku""")

    // MYTHOS_CLASS_FAMILIES — new top-level Claude classes, peers of opus/sonnet/haiku.
    private val MYTHOS_CLASS = Regex("""claude-(?:fable|mythos)[-.]?\d""")

    private fun ParameterDefinition.withGoogleThinkingBudget(bounds: ThinkingBudgetBounds) = copy(
        max = bounds.max.toDouble(),
        // `min` stays -1: that is the "decide automatically" sentinel, and it is not subject to the
        // positive floor. The floor only applies once a real budget is typed, so it lives in the
        // description, which is the only part of a TEXT definition this app renders.
        description = "Max tokens for thinking (-1 = dynamic, or ${bounds.min}-${bounds.max}).",
    )

    private data class ThinkingBudgetBounds(val min: Int, val max: Int)

    /**
     * MIRRORED from upstream `alwaysReasons` (`packages/data-provider/src/families.ts`): releases that
     * can't turn reasoning off, a snapshot included.
     */
    internal fun alwaysReasons(model: String): Boolean = gpt6Release(model)?.lowercase() in ALWAYS_REASONING

    private val ALWAYS_REASONING = setOf("gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.3-astra")

    /** MIRRORED from upstream `supportsProMode`: GPT-6.3 Astra runs in standard mode only. */
    private fun supportsProMode(model: String): Boolean = !gpt6Release(model).equals("gpt-6.3-astra", ignoreCase = true)

    /**
     * MIRRORED from upstream `supportsGeminiXHighThinking` (`packages/data-provider/src/gemini.ts`): Gemini
     * Helium, or Gemini 4 Hydrogen or Neon, the bare or provider-prefixed id, or a versioned alias. They
     * take `xhigh`, reject `minimal` and `thinkingBudget`, run fixed sampling and reserve a 64k
     * foreground output segment (`getGeminiForegroundLimits`, the same three models).
     */
    internal fun supportsGeminiXHighThinking(model: String): Boolean {
        val id = model.lowercase().substringAfterLast('/')
        return GEMINI_FOREGROUND_MODELS.any { id == it || id.startsWith("$it-") }
    }

    /** MIRRORED from upstream `isGeminiCarbon`. */
    private fun isGeminiCarbon(model: String): Boolean {
        val id = model.lowercase().substringAfterLast('/')
        return id == "gemini-4-carbon" || id.startsWith("gemini-4-carbon-")
    }

    /** MIRRORED from upstream `isGeminiLongDecodeModel`: Gemini 4 text models, up to 8 output segments. */
    private fun isGeminiLongDecodeModel(model: String): Boolean {
        val id = model.lowercase().substringAfterLast('/')
        return id.startsWith("gemini-4-") && !GEMINI_NON_TEXT_MODALITY.containsMatchIn(id)
    }

    /** Gemini models that take `thinkingLevel` only: no budget, no sampling controls. */
    internal fun geminiLevelsOnly(model: String): Boolean = supportsGeminiXHighThinking(model) || isGeminiCarbon(model)

    /**
     * The `thinkingLevel` options of a [geminiLevelsOnly] model, or null for Google's shared list. Before
     * the server's `ThinkingLevel` had `xhigh` an xhigh model keeps the shared list.
     */
    internal fun geminiThinkingLevels(model: String, xhighSupported: Boolean): List<String>? {
        val xhigh = supportsGeminiXHighThinking(model)
        if (!geminiLevelsOnly(model) || (xhigh && !xhighSupported)) return null
        return buildList {
            add("")
            if (isGeminiHelium(model)) add("minimal")
            addAll(listOf("low", "medium", "high"))
            if (xhigh) add("xhigh")
        }
    }

    private fun ParameterDefinition.forGeminiModel(model: String, xhighSupported: Boolean) = when (key) {
        "maxOutputTokens" -> {
            val foreground = supportsGeminiXHighThinking(model)
            val max = if (isGeminiLongDecodeModel(model)) GEMINI_LONG_DECODE_MAX_OUTPUT_TOKENS else GEMINI_FOREGROUND_OUTPUT_TOKENS
            copy(
                max = max.toDouble(),
                default = if (foreground) GEMINI_FOREGROUND_OUTPUT_TOKENS.toString() else default,
                description = "Max tokens in the response (1-$max).",
            )
        }
        "thinkingLevel" -> geminiThinkingLevels(model, xhighSupported)?.let { copy(options = it) } ?: this
        else -> this
    }

    /** MIRRORED from upstream `isGeminiHelium`: the bare or provider-prefixed id, or a versioned alias. */
    internal fun isGeminiHelium(model: String): Boolean {
        val id = model.lowercase().substringAfterLast('/')
        return id == GEMINI_HELIUM || id.startsWith("$GEMINI_HELIUM-")
    }

    private const val GEMINI_HELIUM = "gemini-helium"
    private val GEMINI_FOREGROUND_MODELS = listOf(GEMINI_HELIUM, "gemini-4-hydrogen", "gemini-4-neon")
    private const val GEMINI_FOREGROUND_OUTPUT_TOKENS = 65_536
    private const val GEMINI_LONG_DECODE_MAX_OUTPUT_TOKENS = 8 * GEMINI_FOREGROUND_OUTPUT_TOKENS
    private val GEMINI_NON_TEXT_MODALITY = Regex("""(?:^|-)(?:image|live|tts|audio)(?:-|$)""")

    /**
     * MIRRORED from upstream `supportsAdaptiveThinking` (`packages/data-provider/src/bedrock.ts`): Opus
     * and Sonnet 4.6+, Haiku 5.5+ and the Mythos class take `effort` rather than a token budget.
     */
    internal fun supportsAdaptiveThinking(model: String): Boolean =
        isAtLeast(claudeVersion(model, OPUS_NAME_FIRST, OPUS_NUMBER_FIRST), 4, 6) ||
            isAtLeast(claudeVersion(model, SONNET_NAME_FIRST, SONNET_NUMBER_FIRST), 4, 6) ||
            hasAdaptiveHaikuThinking(model) ||
            MYTHOS_CLASS.containsMatchIn(model)

    /** Whether a Gemini model takes a token budget (upstream `getGoogleThinkingBudgetBounds != null`). */
    internal fun hasGoogleThinkingBudget(model: String): Boolean = googleThinkingBudgetBounds(model) != null

    /** The Grok 4.7 per-model effort list, matched as [applyModelAwareDefaults] does; null for other models. */
    internal fun grok47Efforts(model: String): List<String>? =
        GROK_4_7_EFFORT.takeIf { GROK_4_7.containsMatchIn(model.substringAfterLast('/')) }

    /** gpt-6-sol / gpt-6-terra / gpt-6-luna, which take no `minimal` effort. */
    internal fun isGpt6NoMinimalTier(model: String): Boolean = GPT_6_NO_MINIMAL.containsMatchIn(model)

    /** MIRRORED from upstream `GPT6_CYBER` (`packages/data-provider/src/families.ts`). */
    private val GPT_6_CYBER = setOf("gpt-6-cyber", "gpt-6.2-cyber")

    /**
     * A [GPT_6_CYBER] model on the openAI parameter set, which takes no reasoning keys. Exact and
     * case-sensitive, and only where [settingsKey] (any casing) is `openAI`, as upstream matches it.
     */
    internal fun isGpt6Cyber(settingsKey: String, model: String): Boolean =
        model in GPT_6_CYBER && settingsKey.equals("openAI", ignoreCase = true)

    /**
     * MIRRORED from upstream `getGoogleThinkingBudgetBounds` (`packages/data-provider/src/schemas.ts`).
     * The shared 32,000 bound under-limits Pro and accepts Flash values the provider rejects.
     */
    private fun googleThinkingBudgetBounds(model: String): ThinkingBudgetBounds? = when {
        !GEMINI_25.containsMatchIn(model) -> null
        GEMINI_FLASH_LITE.containsMatchIn(model) -> ThinkingBudgetBounds(min = 512, max = 24576)
        GEMINI_FLASH.containsMatchIn(model) -> ThinkingBudgetBounds(min = 0, max = 24576)
        GEMINI_PRO.containsMatchIn(model) -> ThinkingBudgetBounds(min = 128, max = 32768)
        else -> null
    }

    /**
     * MIRRORED from upstream `supportsPromptCache` (`packages/data-provider/src/bedrock.ts`).
     * Matched against the configured model id, not a token-map resolution: collapsing a new Claude
     * model to the generic `claude-` fallback would wrongly hide the cache controls.
     */
    private fun supportsPromptCache(model: String): Boolean {
        if (model.contains("claude-3-5-sonnet-latest") || model.contains("claude-3.5-sonnet-latest")) {
            return false
        }
        return PROMPT_CACHE_PATTERNS.any { it.containsMatchIn(model) }
    }

    // No `\b` anywhere: Android's Regex is ICU, and a pattern that compiles on the JVM can still
    // behave differently there.
    private val GEMINI_25 = Regex("""gemini-2\.5""", RegexOption.IGNORE_CASE)
    private val GEMINI_FLASH_LITE = Regex("""flash[-_.]?lite""", RegexOption.IGNORE_CASE)
    private val GEMINI_FLASH = Regex("flash", RegexOption.IGNORE_CASE)
    private val GEMINI_PRO = Regex("pro", RegexOption.IGNORE_CASE)

    private val PROMPT_CACHE_PATTERNS = listOf(
        Regex("""claude-3[-.]7"""),
        Regex("""claude-3[-.]5-(?:sonnet|haiku)"""),
        Regex("""claude-3-(?:sonnet|haiku|opus)?"""),
        Regex("""claude-(?:sonnet|opus|haiku)[-.]?(?:[4-9]|\d{2,})"""),
        Regex("""claude-(?:[4-9]|\d{2,})(?:[-.](?:sonnet|opus|haiku))?"""),
        MYTHOS_CLASS,
    )

    /**
     * MIRRORED from upstream `resolveDropParamsUIKeys` (`packages/data-provider/src/parameterSettings.ts`).
     *
     * An admin's `dropParams` names the backend field (`maxTokens`), which is also the UI key for
     * the native providers but not for the OpenAI-compatible sets, where the control is
     * `max_tokens`. Aliasing unconditionally would hide `top_p` on Anthropic, which spells its
     * own control `topP` and drops nothing.
     */
    private fun resolveDropParamsUIKeys(dropParams: List<String>, settingsKey: String): Set<String> {
        if (dropParams.isEmpty()) return emptySet()
        if (settingsKey !in OPENAI_LIKE_PARAM_KEYS) return dropParams.toSet()
        return dropParams.mapTo(mutableSetOf()) { DROP_PARAM_UI_KEYS[it] ?: it }
    }

    private val DROP_PARAM_UI_KEYS = mapOf(
        "maxTokens" to "max_tokens",
        "topP" to "top_p",
        "frequencyPenalty" to "frequency_penalty",
        "presencePenalty" to "presence_penalty",
    )

    private val OPENAI_LIKE_PARAM_KEYS = setOf("openai", "azureopenai", "custom", "openrouter")

    /**
     * Agents endpoint dispatch — mirrors upstream `agentParamSettings`
     * (derived from `presetSettings.col2` at parameterSettings.ts:1128-1135).
     * Routes to the underlying provider's parameter set so agent-mode chats
     * expose the same provider-specific knobs (thinking for Anthropic agents,
     * reasoning_effort for OpenAI agents, region for Bedrock agents, etc.).
     */
    private fun agentsParamsForProvider(
        provider: String?,
        model: String?,
        extendedEffortSupported: Boolean,
    ): List<ParameterDefinition> {
        val key = provider?.lowercase()
        val base = when (key) {
            "openai", "azureopenai", "custom" -> openAiParams()
            "anthropic" -> anthropicParams()
            "google" -> googleParams()
            "bedrock" -> bedrockParamsForModel(model, extendedEffortSupported)
            null -> defaultParams()
            else -> ENDPOINT_PARAMS[key] ?: defaultParams()
        }
        // Strip chat-level conversation overrides — the agent editor already
        // surfaces Name and Instructions as top-level fields, and upstream's
        // `agentParamSettings` (derived from `presetSettings.col2`) omits these.
        return base.filterNot { it.key in AGENT_EXCLUDED_KEYS }
    }

    private val AGENT_EXCLUDED_KEYS = setOf(
        "chatGptLabel", // OpenAI "Custom Name" — duplicates Agent.name
        "modelLabel", // Anthropic/Google/Bedrock equivalent
        "promptPrefix", // "Custom Instructions" — duplicates Agent.instructions
        // NOTE: `system` is intentionally NOT excluded. Bedrock-Anthropic and
        // Bedrock-Moonshot use `bedrock.system` (a distinct wire field, not
        // an alias of promptPrefix) and upstream `agentParamSettings`
        // (`bedrockAnthropicCol2` / `bedrockMoonshotCol2`) surfaces it in the
        // agent editor.
    )

    private val EFFORT_KEYS = setOf("reasoning_effort", "effort")

    /** English sources of `param_desc_reasoning_mode` / `param_desc_reasoning_context`. */
    internal const val REASONING_MODE_DESCRIPTION =
        "Responses API only: selects the reasoning mode. Pro turns on extended reasoning on models that support it."
    internal const val REASONING_CONTEXT_DESCRIPTION =
        "Responses API only: how much earlier reasoning the model reuses."
    private val EXTENDED_EFFORT_VALUES = setOf("xhigh", "max")
    private const val THINKING_DISPLAY_KEY = "thinkingDisplay"
    private val THINKING_DISPLAY_GATED_VALUES = setOf("updates")

    // Defaults mirrored from upstream `parameterSettings.ts` / `schemas.ts`. Centralized
    // here so the registry doesn't sprinkle magic numbers across each provider's params.
    private object AnthropicDefaults {
        const val TOP_P = "0.7" // upstream parameterSettings.ts (anthropic.topP)
        const val THINKING_BUDGET = "2000" // upstream schemas.ts anthropicSettings.thinkingBudget.default
    }

    private object BedrockAnthropicDefaults {
        const val TOP_P = "0.999" // upstream parameterSettings.ts:538 (bedrockAnthropic.topP)
        const val THINKING_BUDGET = "2000" // upstream parameterSettings.ts thinkingBudget.default
    }

    private val ENDPOINT_PARAMS: Map<String, List<ParameterDefinition>> = mapOf(
        "openai" to openAiParams(),
        "azureopenai" to openAiParams(),
        "custom" to openAiParams(),
        "openrouter" to openRouterParams(),
        "anthropic" to anthropicParams(),
        "google" to googleParams(),
        "default" to defaultParams(),
    )

    // ---------------------------------------------------------------------------
    // Bedrock — client-side per-provider variant dispatch.
    // Mirrors upstream `parameterSettings.ts:859-1066`: the Bedrock endpoint's
    // settings depend on the underlying provider, derived from the model id.
    // Examples:
    //   anthropic.claude-3-7-sonnet-…     → bedrockAnthropic
    //   us.anthropic.claude-3-7-sonnet-…  → bedrockAnthropic (cross-region inference)
    //   mistral.mistral-large-…           → bedrockMistral
    //   amazon.nova-lite-…                → bedrockAmazon (general)
    // ---------------------------------------------------------------------------

    private val BEDROCK_REGION_PREFIXES = listOf("us.", "eu.", "apac.", "ap.", "sa.", "ca.")

    private fun stripBedrockRegionPrefix(model: String): String {
        for (prefix in BEDROCK_REGION_PREFIXES) {
            if (model.startsWith(prefix)) return model.removePrefix(prefix)
        }
        return model
    }

    private fun bedrockParamsForModel(
        model: String?,
        extendedEffortSupported: Boolean,
    ): List<ParameterDefinition> {
        val core = model?.let(::stripBedrockRegionPrefix)
            ?: return bedrockAnthropic(extendedEffortSupported)
        return when {
            core.startsWith("anthropic.") -> bedrockAnthropic(extendedEffortSupported)
            core.startsWith("mistral.") -> bedrockMistral()
            core.startsWith("cohere.") -> bedrockCohere()
            core.startsWith("meta.") -> bedrockMeta()
            core.startsWith("ai21.") -> bedrockAi21()
            core.startsWith("amazon.") -> bedrockAmazon()
            core.startsWith("deepseek.") -> bedrockDeepseek()
            core.startsWith("moonshot.") || core.startsWith("moonshotai.") -> bedrockMoonshot()
            core.contains("zai") -> bedrockZai()
            else -> bedrockAnthropic(extendedEffortSupported)
        }
    }

    // Shared Bedrock building blocks, factored from upstream parameterSettings.ts.

    private fun bedrockModelLabel() = ParameterDefinition(
        key = "modelLabel",
        label = "Custom Name",
        type = ParameterType.TEXT,
        default = "",
        description = "Set a custom name for the AI.",
    )

    // Bedrock-Anthropic / Bedrock-Moonshot use the distinct `bedrock.system` wire
    // key (upstream `parameterSettings.ts:493-503`). Other Bedrock variants (Mistral,
    // Cohere, Meta, AI21, Amazon, DeepSeek, ZAI) use `librechat.promptPrefix`.
    // Keep the UX slot identical (textarea wired to ModelParameters.customInstructions
    // via the system|promptPrefix alias in withUpdatedKey/getValueForKey) — the
    // difference is purely the wire payload.
    private fun bedrockAnthropicSystem() = ParameterDefinition(
        key = "system",
        label = "Custom Instructions",
        type = ParameterType.TEXTAREA,
        default = "",
        description = "Set custom instructions to include in System Message.",
    )

    private fun bedrockPromptPrefix() = ParameterDefinition(
        key = "promptPrefix",
        label = "Custom Instructions",
        type = ParameterType.TEXTAREA,
        default = "",
        description = "Set custom instructions to include in System Message.",
    )

    private fun bedrockMaxContextTokens() = ParameterDefinition(
        key = "maxContextTokens",
        label = "Max Context Tokens",
        type = ParameterType.TEXT,
        default = "",
        description = "Max context tokens for this conversation.",
    )

    private fun bedrockMaxOutputTokens(defaultValue: String = "") = ParameterDefinition(
        key = "maxTokens",
        label = "Max Output Tokens",
        type = ParameterType.TEXT,
        default = defaultValue,
        description = "Max tokens in the response.",
    )

    private fun bedrockTemperature(default: String) = ParameterDefinition(
        key = "temperature",
        label = "Temperature",
        type = ParameterType.SLIDER,
        min = 0.0,
        max = 1.0,
        step = 0.01,
        default = default,
        description = "Controls randomness. Lower values are more focused and deterministic.",
    )

    private fun bedrockTopP(
        default: String,
        min: Double = 0.0,
        max: Double = 1.0,
    ) = ParameterDefinition(
        key = "topP",
        label = "Top P",
        type = ParameterType.SLIDER,
        min = min,
        max = max,
        step = 0.01,
        default = default,
        description = "Nucleus sampling. Controls diversity via cumulative probability cutoff.",
    )

    private fun bedrockTopK() = ParameterDefinition(
        key = "topK",
        label = "Top K",
        type = ParameterType.SLIDER,
        min = 0.0,
        max = 500.0,
        step = 1.0,
        default = "0",
        description = "Limits token selection to the top K most likely tokens.",
    )

    private fun bedrockStop() = ParameterDefinition(
        key = "stop",
        label = "Stop Sequences",
        type = ParameterType.TAGS,
        max = 4.0,
        default = "",
        description = "Up to 4 sequences where the model will stop generating.",
    )

    private fun bedrockRegion() = ParameterDefinition(
        key = "region",
        label = "Region",
        type = ParameterType.TEXT,
        default = "",
        description = "AWS region used for this conversation.",
    )

    private fun resendFiles() = ParameterDefinition(
        key = "resendFiles",
        label = "Resend Files",
        type = ParameterType.SWITCH,
        default = "true",
        description = "Resend previously attached files with every message.",
    )

    private fun bedrockPromptCache(default: String) = ParameterDefinition(
        key = "promptCache",
        label = "Prompt Caching",
        type = ParameterType.SWITCH,
        default = default,
        description = "Enable prompt caching to reduce latency and cost.",
    )

    private fun bedrockFileTokenLimit() = ParameterDefinition(
        key = "fileTokenLimit",
        label = "File Token Limit",
        type = ParameterType.TEXT,
        default = "",
        description = "Maximum number of tokens from attached files.",
    )

    // Upstream `bedrock.promptCacheTtl`: no default, so unset leaves the provider's.
    private fun bedrockPromptCacheTtl() = ParameterDefinition(
        key = "promptCacheTtl",
        label = "Prompt Cache Duration",
        type = ParameterType.ENUM_SLIDER,
        options = listOf("", "5m", "1h"),
        default = "",
        description = "How long prompt caches persist (Anthropic). Applies when prompt caching is on.",
    )

    // The variant lists below hold only the keys upstream lists. `bedrockInputParser` moves any key it
    // doesn't know (`imageDetail`, `tags`, …) into `additionalModelRequestFields`, which goes to AWS.

    /**
     * Bedrock — Anthropic variant. Mirrors upstream `bedrockAnthropic`.
     *
     * Effort is Anthropic's `effort` (sent as `output_config.effort`): for Claude the server deletes
     * `reasoning_effort` (`packages/data-provider/src/bedrock.ts`).
     */
    @Suppress("UnusedParameter")
    private fun bedrockAnthropic(extendedEffortSupported: Boolean) = listOf(
        bedrockModelLabel(),
        bedrockAnthropicSystem(),
        bedrockMaxContextTokens(),
        bedrockMaxOutputTokens(),
        bedrockTemperature(default = "1.0"),
        bedrockTopP(default = BedrockAnthropicDefaults.TOP_P),
        bedrockTopK(),
        bedrockStop(),
        resendFiles(),
        bedrockRegion(),
        bedrockPromptCache(default = "true"),
        bedrockPromptCacheTtl(),
        ParameterDefinition(
            key = "thinking",
            label = "Thinking",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Enable extended thinking.",
        ),
        ParameterDefinition(
            key = "thinkingBudget",
            label = "Thinking Budget",
            type = ParameterType.TEXT,
            min = 1024.0,
            max = 200000.0,
            default = BedrockAnthropicDefaults.THINKING_BUDGET,
            description = "Max tokens for thinking (1024-200000).",
        ),
        anthropicEffort(),
        ParameterDefinition(
            key = "thinkingDisplay",
            label = "Reasoning Visibility",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("auto", "summarized", "omitted", "updates"),
            default = "auto",
            description = "Controls whether reasoning tokens are streamed to the client (Claude Opus 4.7+).",
        ),
        bedrockFileTokenLimit(),
    )

    // Bedrock — Mistral variant. Mirrors upstream `bedrockMistral`.
    private fun bedrockMistral() = listOf(
        bedrockModelLabel(),
        bedrockPromptPrefix(),
        bedrockMaxContextTokens(),
        bedrockMaxOutputTokens(),
        bedrockTemperature(default = "0.7"),
        bedrockTopP(default = "1.0"),
        resendFiles(),
        bedrockRegion(),
        bedrockFileTokenLimit(),
    )

    // Bedrock — Cohere variant. Mirrors upstream `bedrockCohere`.
    private fun bedrockCohere() = listOf(
        bedrockModelLabel(),
        bedrockPromptPrefix(),
        bedrockMaxContextTokens(),
        bedrockMaxOutputTokens(),
        bedrockTemperature(default = "0.3"),
        bedrockTopP(default = "0.75", min = 0.01, max = 0.99),
        resendFiles(),
        bedrockRegion(),
        bedrockFileTokenLimit(),
    )

    // Bedrock — Meta / general (also used for AI21, Amazon, DeepSeek upstream).
    private fun bedrockGeneral() = listOf(
        bedrockModelLabel(),
        bedrockPromptPrefix(),
        bedrockMaxContextTokens(),
        bedrockTemperature(default = "0.5"),
        bedrockTopP(default = "0.9"),
        resendFiles(),
        bedrockRegion(),
        bedrockPromptCache(default = "false"),
        bedrockPromptCacheTtl(),
        bedrockFileTokenLimit(),
    )

    private fun bedrockMeta() = bedrockGeneral()
    private fun bedrockAi21() = bedrockGeneral()
    private fun bedrockAmazon() = bedrockGeneral()
    private fun bedrockDeepseek() = bedrockGeneral()

    // Bedrock — Moonshot variant. Mirrors upstream `bedrockMoonshot`.
    private fun bedrockMoonshot() = listOf(
        bedrockModelLabel(),
        bedrockAnthropicSystem(),
        bedrockMaxContextTokens(),
        bedrockMaxOutputTokens(defaultValue = "16384"),
        bedrockTemperature(default = "1.0"),
        bedrockTopP(default = BedrockAnthropicDefaults.TOP_P),
        bedrockStop(),
        resendFiles(),
        bedrockRegion(),
        ParameterDefinition(
            key = "reasoning_effort",
            label = "Reasoning Effort",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("", "low", "medium", "high"),
            default = "",
            description = "Controls the overall effort level of the response.",
        ),
        bedrockFileTokenLimit(),
    )

    // Bedrock — ZAI variant. Mirrors upstream `bedrockZAI`.
    private fun bedrockZai() = listOf(
        bedrockModelLabel(),
        bedrockPromptPrefix(),
        bedrockMaxContextTokens(),
        bedrockTemperature(default = "0.5"),
        bedrockTopP(default = "0.9"),
        resendFiles(),
        bedrockRegion(),
        ParameterDefinition(
            key = "reasoning_effort",
            label = "Reasoning Effort",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("", "low", "medium", "high"),
            default = "",
            description = "Controls the overall effort level of the response.",
        ),
        bedrockFileTokenLimit(),
    )

    // Upstream `anthropic.effort`, shared by the Anthropic and Bedrock-Anthropic sets.
    private fun anthropicEffort() = ParameterDefinition(
        key = "effort",
        label = "Effort",
        type = ParameterType.ENUM_SLIDER,
        options = listOf("", "low", "medium", "high", "xhigh", "max"),
        default = "",
        description = "Controls the overall effort level of the response.",
    )

    /** Upstream `openRouter`: OpenAI's list plus Anthropic's prompt-cache controls. */
    private fun openRouterParams() = openAiParams() + anthropicParams().filter { it.key in PROMPT_CACHE_KEYS }

    @Suppress("LongMethod") // debt: 150 lines
    private fun openAiParams() = listOf(
        ParameterDefinition(
            key = "chatGptLabel",
            label = "Custom Name",
            type = ParameterType.TEXT,
            default = "",
            placeholder = "ChatGPT",
            description = "Set a custom name for the AI.",
        ),
        ParameterDefinition(
            key = "promptPrefix",
            label = "Custom Instructions",
            type = ParameterType.TEXTAREA,
            default = "",
            placeholder = "Add a custom instruction to include in every message...",
            description = "Set custom instructions to include in System Message.",
        ),
        ParameterDefinition(
            key = "maxContextTokens",
            label = "Max Context Tokens",
            type = ParameterType.TEXT,
            default = "",
            description = "Max context tokens for this conversation.",
        ),
        ParameterDefinition(
            key = "max_tokens",
            label = "Max Output Tokens",
            type = ParameterType.TEXT,
            default = "",
            description = "Max tokens in the response.",
        ),
        ParameterDefinition(
            key = "temperature",
            label = "Temperature",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 2.0,
            step = 0.01,
            default = "1.0",
            description = "Controls randomness. Lower values are more focused and deterministic.",
        ),
        ParameterDefinition(
            key = "top_p",
            label = "Top P",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 1.0,
            step = 0.01,
            default = "1.0",
            description = "Nucleus sampling. Controls diversity via cumulative probability cutoff.",
        ),
        ParameterDefinition(
            key = "frequency_penalty",
            label = "Frequency Penalty",
            type = ParameterType.SLIDER,
            min = -2.0,
            max = 2.0,
            step = 0.01,
            default = "0.0",
            description = "Penalizes tokens based on their frequency in the text so far.",
        ),
        ParameterDefinition(
            key = "presence_penalty",
            label = "Presence Penalty",
            type = ParameterType.SLIDER,
            min = -2.0,
            max = 2.0,
            step = 0.01,
            default = "0.0",
            description = "Penalizes tokens based on whether they appear in the text so far.",
        ),
        ParameterDefinition(
            key = "stop",
            label = "Stop Sequences",
            type = ParameterType.TAGS,
            max = 4.0,
            default = "",
            description = "Up to 4 sequences where the model will stop generating.",
        ),
        resendFiles(),
        ParameterDefinition(
            key = "reasoning_effort",
            label = "Reasoning Effort",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("", "none", "minimal", "low", "medium", "high", "xhigh"),
            default = "",
            description = "Controls how much reasoning the model performs.",
        ),
        ParameterDefinition(
            key = "reasoning_summary",
            label = "Reasoning Summary",
            type = ParameterType.ENUM_SLIDER,
            // Upstream's ReasoningSummary.none wire value is `""`; relabel as Unset.
            options = listOf("", "auto", "concise", "detailed"),
            default = "",
            description = "How reasoning summary is exposed in the response.",
        ),
        ParameterDefinition(
            key = "reasoning_mode",
            label = "Reasoning Mode",
            type = ParameterType.ENUM_SLIDER,
            // Upstream's ReasoningMode.unset wire value is `""`.
            options = listOf("", "standard", "pro"),
            default = "",
            description = REASONING_MODE_DESCRIPTION,
        ),
        ParameterDefinition(
            key = "reasoning_context",
            label = "Reasoning Context",
            type = ParameterType.ENUM_SLIDER,
            // Upstream's ReasoningContext.unset wire value is `""`.
            options = listOf("", "auto", "current_turn", "all_turns"),
            default = "",
            description = REASONING_CONTEXT_DESCRIPTION,
        ),
        ParameterDefinition(
            key = "verbosity",
            label = "Verbosity",
            type = ParameterType.ENUM_SLIDER,
            // Upstream's Verbosity.none wire value is `""`; relabel as Unset.
            options = listOf("", "low", "medium", "high"),
            default = "",
            description = "Controls how concise or verbose responses are.",
        ),
        // Unset, not upstream's `false`: an explicit off must go out (Chat Completions, so no OpenAI
        // search), and unset keeps the server's per-model routing.
        ParameterDefinition(
            key = "useResponsesApi",
            label = "Use Responses API",
            type = ParameterType.SWITCH,
            default = "",
            description = "Route requests through OpenAI's Responses API.",
        ),
        ParameterDefinition(
            key = "disableStreaming",
            label = "Disable Streaming",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Wait for the full response instead of streaming tokens.",
        ),
        ParameterDefinition(
            key = "imageDetail",
            label = "Image Detail",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("low", "auto", "high"),
            default = "auto",
            description = "Detail level for image inputs.",
        ),
        ParameterDefinition(
            key = "web_search",
            label = "Web Search",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Enable web search to get up-to-date information.",
        ),
        ParameterDefinition(
            key = "fileTokenLimit",
            label = "File Token Limit",
            type = ParameterType.TEXT,
            default = "",
            description = "Maximum number of tokens from attached files.",
        ),
        tagsDefinition(),
    )

    @Suppress("LongMethod") // debt: 133 lines
    private fun anthropicParams() = listOf(
        ParameterDefinition(
            key = "modelLabel",
            label = "Custom Name",
            type = ParameterType.TEXT,
            default = "",
            placeholder = "Claude",
            description = "Set a custom name for the AI.",
        ),
        ParameterDefinition(
            key = "promptPrefix",
            label = "Custom Instructions",
            type = ParameterType.TEXTAREA,
            default = "",
            placeholder = "Add a custom instruction to include in every message...",
            description = "Set custom instructions to include in System Message.",
        ),
        ParameterDefinition(
            key = "maxContextTokens",
            label = "Max Context Tokens",
            type = ParameterType.TEXT,
            default = "",
            description = "Max context tokens for this conversation.",
        ),
        ParameterDefinition(
            key = "maxOutputTokens",
            label = "Max Output Tokens",
            type = ParameterType.TEXT,
            min = 1.0,
            max = 128000.0,
            default = "",
            description = "Max tokens in the response (1-128000).",
        ),
        ParameterDefinition(
            key = "temperature",
            label = "Temperature",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 1.0,
            step = 0.01,
            default = "1.0",
            description = "Controls randomness. Lower values are more focused and deterministic.",
        ),
        ParameterDefinition(
            key = "topP",
            label = "Top P",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 1.0,
            step = 0.01,
            default = AnthropicDefaults.TOP_P,
            description = "Nucleus sampling. Controls diversity via cumulative probability cutoff.",
        ),
        ParameterDefinition(
            key = "topK",
            label = "Top K",
            type = ParameterType.SLIDER,
            min = 1.0,
            max = 40.0,
            step = 1.0,
            default = "5",
            description = "Limits token selection to the top K most likely tokens.",
        ),
        resendFiles(),
        ParameterDefinition(
            key = "promptCache",
            label = "Prompt Caching",
            type = ParameterType.SWITCH,
            default = "true",
            description = "Enable prompt caching to reduce latency and cost.",
        ),
        ParameterDefinition(
            key = "promptCacheTtl",
            label = "Prompt Cache Duration",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("5m", "1h"),
            default = "5m",
            description = "How long prompt caches persist (Anthropic). Applies when prompt caching is on.",
        ),
        ParameterDefinition(
            key = "thinking",
            label = "Thinking",
            type = ParameterType.SWITCH,
            default = "true",
            description = "Enable extended thinking.",
        ),
        ParameterDefinition(
            key = "thinkingBudget",
            label = "Thinking Budget",
            type = ParameterType.TEXT,
            min = 1024.0,
            max = 200000.0,
            default = AnthropicDefaults.THINKING_BUDGET,
            description = "Max tokens for thinking (1024-200000).",
        ),
        anthropicEffort(),
        ParameterDefinition(
            key = "thinkingDisplay",
            label = "Reasoning Visibility",
            type = ParameterType.ENUM_SLIDER,
            options = listOf("auto", "summarized", "omitted", "updates"),
            default = "auto",
            description = "Controls whether reasoning tokens are streamed to the client (Claude Opus 4.7+).",
        ),
        ParameterDefinition(
            key = "web_search",
            label = "Web Search",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Enable web search to get up-to-date information.",
        ),
        ParameterDefinition(
            key = "fileTokenLimit",
            label = "File Token Limit",
            type = ParameterType.TEXT,
            default = "",
            description = "Maximum number of tokens from attached files.",
        ),
        tagsDefinition(),
    )

    @Suppress("LongMethod") // debt: 120 lines
    private fun googleParams() = listOf(
        ParameterDefinition(
            key = "modelLabel",
            label = "Custom Name",
            type = ParameterType.TEXT,
            default = "",
            placeholder = "Gemini",
            description = "Set a custom name for the AI.",
        ),
        ParameterDefinition(
            key = "promptPrefix",
            label = "Custom Instructions",
            type = ParameterType.TEXTAREA,
            default = "",
            placeholder = "Add a custom instruction to include in every message...",
            description = "Set custom instructions to include in System Message.",
        ),
        ParameterDefinition(
            key = "maxContextTokens",
            // Upstream scopes this definition to the Google endpoint (googleSettings.maxContextTokens)
            // rather than sharing the unbounded one, whose other endpoints have smaller windows.
            label = "Max Context Tokens",
            type = ParameterType.TEXT,
            min = 10.0,
            max = 2000000.0,
            step = 1000.0,
            default = "",
            description = "Max context tokens for this conversation.",
        ),
        ParameterDefinition(
            key = "maxOutputTokens",
            label = "Max Output Tokens",
            type = ParameterType.TEXT,
            min = 1.0,
            max = 64000.0,
            default = "",
            description = "Max tokens in the response (1-64000).",
        ),
        ParameterDefinition(
            key = "temperature",
            label = "Temperature",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 2.0,
            step = 0.01,
            default = "1.0",
            description = "Controls randomness. Lower values are more focused and deterministic.",
        ),
        ParameterDefinition(
            key = "topP",
            label = "Top P",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 1.0,
            step = 0.01,
            default = "0.95",
            description = "Nucleus sampling. Controls diversity via cumulative probability cutoff.",
        ),
        ParameterDefinition(
            key = "topK",
            label = "Top K",
            type = ParameterType.SLIDER,
            min = 1.0,
            max = 40.0,
            step = 1.0,
            default = "40",
            description = "Limits token selection to the top K most likely tokens.",
        ),
        resendFiles(),
        ParameterDefinition(
            key = "thinking",
            label = "Thinking",
            type = ParameterType.SWITCH,
            default = "true",
            description = "Enable extended thinking.",
        ),
        ParameterDefinition(
            key = "thinkingBudget",
            label = "Thinking Budget",
            type = ParameterType.TEXT,
            min = -1.0,
            max = 32000.0,
            default = "",
            description = "Max tokens for thinking (-1 = dynamic, up to 32000).",
        ),
        ParameterDefinition(
            key = "thinkingLevel",
            label = "Thinking Level",
            type = ParameterType.ENUM_SLIDER,
            // Mirror upstream google.thinkingLevel options (parameterSettings.ts). "none" is NOT a
            // ThinkingLevel value: the server validates via z.nativeEnum and drops it. `xhigh` is
            // offered only to Gemini Hydrogen (applyModelAwareDefaults).
            options = listOf("", "minimal", "low", "medium", "high"),
            default = "",
            description = "Controls how much thinking the model performs.",
        ),
        ParameterDefinition(
            key = "web_search",
            label = "Grounding with Google Search",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Enable web search to get up-to-date information.",
        ),
        ParameterDefinition(
            key = "url_context",
            label = "Use URL Context",
            type = ParameterType.SWITCH,
            default = "false",
            description = "Let the model fetch and ground on URLs (and YouTube) you reference.",
        ),
        ParameterDefinition(
            key = "fileTokenLimit",
            label = "File Token Limit",
            type = ParameterType.TEXT,
            default = "",
            description = "Maximum number of tokens from attached files.",
        ),
        tagsDefinition(),
    )

    private fun defaultParams() = listOf(
        ParameterDefinition(
            key = "modelLabel",
            label = "Custom Name",
            type = ParameterType.TEXT,
            default = "",
            placeholder = "Assistant",
            description = "Set a custom name for the AI.",
        ),
        ParameterDefinition(
            key = "promptPrefix",
            label = "Custom Instructions",
            type = ParameterType.TEXTAREA,
            default = "",
            placeholder = "Add a custom instruction to include in every message...",
            description = "Set custom instructions to include in System Message.",
        ),
        ParameterDefinition(
            key = "maxContextTokens",
            label = "Max Context Tokens",
            type = ParameterType.TEXT,
            default = "",
            description = "Max context tokens for this conversation.",
        ),
        ParameterDefinition(
            key = "maxOutputTokens",
            label = "Max Output Tokens",
            type = ParameterType.TEXT,
            default = "",
            description = "Max tokens in the response.",
        ),
        ParameterDefinition(
            key = "temperature",
            label = "Temperature",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 2.0,
            step = 0.01,
            default = "1.0",
            description = "Controls randomness. Lower values are more focused and deterministic.",
        ),
        ParameterDefinition(
            key = "topP",
            label = "Top P",
            type = ParameterType.SLIDER,
            min = 0.0,
            max = 1.0,
            step = 0.01,
            default = "1.0",
            description = "Nucleus sampling. Controls diversity via cumulative probability cutoff.",
        ),
        resendFiles(),
        ParameterDefinition(
            key = "fileTokenLimit",
            label = "File Token Limit",
            type = ParameterType.TEXT,
            default = "",
            description = "Maximum number of tokens from attached files.",
        ),
        tagsDefinition(),
    )

    /** Conversation/preset tag list. Round-trips through ModelParameters.dynamicValues["tags"]
     *  as a newline-joined string; PresetPromptDelegate splits it into Preset.tags on save. */
    private fun tagsDefinition() = ParameterDefinition(
        key = "tags",
        label = "Tags",
        type = ParameterType.TAGS,
        default = "",
        description = "Tags for organizing presets and conversations.",
    )
}
