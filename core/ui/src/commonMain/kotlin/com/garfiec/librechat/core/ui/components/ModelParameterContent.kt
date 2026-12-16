package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ParameterDefinition
import com.garfiec.librechat.core.model.ParameterType
import com.garfiec.librechat.core.ui.resources.*
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.param_fixed_sampling
import org.jetbrains.compose.resources.stringResource

@Stable
data class ModelParameters(
    val temperature: Float = 1.0f,
    val maxOutputTokens: Int? = null,
    val topP: Float = 1.0f,
    val frequencyPenalty: Float = 0.0f,
    val presencePenalty: Float = 0.0f,
    val customName: String = "",
    val customInstructions: String = "",
    val maxContextTokens: Int? = null,
    val topK: Int? = null,
    val resendFiles: Boolean = true,
    /**
     * Null until set: the providers that offer thinking default it to on (Anthropic, Bedrock), so a
     * `false` default would show the switch off over a run that thinks, and an explicit off would
     * match it and never be sent.
     */
    val thinking: Boolean? = null,
    val thinkingBudget: String = "Auto",
    val webSearch: Boolean = false,
    val urlContext: Boolean = false,
    val fileTokenLimit: Int? = null,
    val dynamicValues: Map<String, String> = emptyMap(),
) {
    companion object {
        val DEFAULT = ModelParameters()
    }

    /**
     * Reads a parameter value by its registry key, bridging between the typed fields
     * in ModelParameters and the dynamic string-based system.
     */
    @Suppress("CyclomaticComplexMethod") // debt: complexity 26
    fun getValueForKey(key: String): String = when (key) {
        "chatGptLabel", "modelLabel" -> customName
        "promptPrefix", "system" -> customInstructions
        "maxContextTokens" -> maxContextTokens?.toString() ?: ""
        "max_tokens", "maxOutputTokens", "maxTokens" -> maxOutputTokens?.toString() ?: ""
        "temperature" -> temperature.toString()
        "top_p", "topP" -> topP.toString()
        "frequency_penalty" -> frequencyPenalty.toString()
        "presence_penalty" -> presencePenalty.toString()
        // null means "unset" — return "" so valueDiffersFromDefault doesn't
        // light up the per-field reset icon on a fresh, untouched state.
        "topK" -> topK?.toString() ?: ""
        "resendFiles" -> resendFiles.toString()
        "thinking" -> thinking?.toString().orEmpty()
        "thinkingBudget" -> thinkingBudget
        "web_search" -> webSearch.toString()
        "url_context" -> urlContext.toString()
        "fileTokenLimit" -> fileTokenLimit?.toString() ?: ""
        "stop" -> dynamicValues["stop"] ?: ""
        "reasoning_effort", "effort" -> dynamicValues[key] ?: ""
        else -> dynamicValues[key] ?: ""
    }

    /**
     * Returns a copy of ModelParameters with the given key updated to the new value.
     * Maps dynamic registry keys back to the typed fields.
     */
    @Suppress("CyclomaticComplexMethod") // debt: complexity 27
    fun withUpdatedKey(key: String, value: String): ModelParameters = when (key) {
        "chatGptLabel", "modelLabel" -> copy(customName = value)
        "promptPrefix", "system" -> copy(customInstructions = value)
        "maxContextTokens" -> copy(maxContextTokens = value.toIntOrNull())
        "max_tokens", "maxOutputTokens", "maxTokens" -> copy(maxOutputTokens = value.toIntOrNull())
        "temperature" -> copy(temperature = value.toFloatOrNull() ?: temperature)
        "top_p", "topP" -> copy(topP = value.toFloatOrNull() ?: topP)
        "frequency_penalty" -> copy(frequencyPenalty = value.toFloatOrNull() ?: frequencyPenalty)
        "presence_penalty" -> copy(presencePenalty = value.toFloatOrNull() ?: presencePenalty)
        "topK" -> {
            val intVal = value.toIntOrNull()
            copy(topK = if (intVal == 0) null else intVal)
        }
        "resendFiles" -> copy(resendFiles = value.toBooleanStrictOrNull() ?: resendFiles)
        "thinking" -> copy(thinking = value.toBooleanStrictOrNull())
        "thinkingBudget" -> copy(thinkingBudget = value)
        "web_search" -> copy(webSearch = value.toBooleanStrictOrNull() ?: webSearch)
        "url_context" -> copy(urlContext = value.toBooleanStrictOrNull() ?: urlContext)
        "fileTokenLimit" -> copy(fileTokenLimit = value.toIntOrNull())
        else -> copy(dynamicValues = dynamicValues.toMutableMap().apply { this[key] = value })
    }

    /**
     * Resets a single registry-keyed value back to its definition default.
     * Other typed fields and unrelated [dynamicValues] entries are preserved.
     * For dynamic-only keys, the entry is removed from the map (so reading
     * falls back to the registry default via [getValueForKey]).
     */
    fun resetKeyToDefault(definition: ParameterDefinition): ModelParameters {
        val typedKeys = setOf(
            "chatGptLabel", "modelLabel",
            "promptPrefix", "system",
            "maxContextTokens",
            "max_tokens", "maxOutputTokens", "maxTokens",
            "temperature", "top_p", "topP",
            "frequency_penalty", "presence_penalty",
            "topK",
            "resendFiles", "thinking", "thinkingBudget",
            "web_search", "url_context", "fileTokenLimit",
        )
        return if (definition.key in typedKeys) {
            withUpdatedKey(definition.key, definition.default.orEmpty())
        } else {
            copy(dynamicValues = dynamicValues - definition.key)
        }
    }

    /** True when the value rendered for [definition] differs from its definition default. */
    fun valueDiffersFromDefault(definition: ParameterDefinition): Boolean {
        val current = getValueForKey(definition.key)
        // Unset means the server's default, which is what the definition's default stands for.
        if (current.isEmpty()) return false
        val default = definition.default.orEmpty()
        // For numeric fields, compare as numbers so "1.0" == "1" doesn't show as differing.
        val currentNum = current.toDoubleOrNull()
        val defaultNum = default.toDoubleOrNull()
        if (currentNum != null && defaultNum != null) return currentNum != defaultNum
        return current != default
    }
}

@Composable
fun ModelParameterContent(
    parameters: ModelParameters,
    onParametersChange: (ModelParameters) -> Unit,
    modifier: Modifier = Modifier,
    selectedEndpoint: String = "",
    dynamicParameterDefinitions: List<ParameterDefinition>? = null,
    extendedEffortSupported: Boolean = false,
    /** See [EndpointParameterRegistry.getDefinitions]; offers thinkingDisplay `updates` (v0.8.8+). */
    thinkingDisplayUpdatesSupported: Boolean = false,
    /** See [EndpointParameterRegistry.getDefinitions]; offers Gemini 4 Hydrogen's and Neon's `xhigh` (v0.8.9+). */
    thinkingLevelXhighSupported: Boolean = false,
    /** See [EndpointParameterRegistry.getDefinitions]; GPT-6.2 Sol's first-party rules. */
    firstPartyEndpoint: Boolean = false,
    selectedProvider: String? = null,
    selectedModel: String? = null,
    /** Resolved `/api/config.endpointsDropParamsMap` entry: controls for parameters this server
     *  strips are not rendered, so the user cannot set something that is discarded in silence. */
    dropParams: List<String> = emptyList(),
    onSaveAsPreset: () -> Unit = {},
    showHeader: Boolean = true,
    showSaveAsPreset: Boolean = true,
    /** When false, skips the internal `verticalScroll` modifier — required when
     *  the host already provides scrolling (e.g. embedded inside another
     *  scrollable Column on the agent editor screen). Default true preserves
     *  the bottom-sheet use case. */
    applyVerticalScroll: Boolean = true,
    /**
     * Set when something other than this sheet decides the parameters (a server enforcing a model
     * spec's preset): shown above the controls, which are dimmed and take no input, and the reset
     * buttons are hidden. Null for an editable sheet.
     */
    readOnlyNote: String? = null,
    /** Parameter keys this host drives elsewhere, so the sheet leaves their controls out. */
    hiddenKeys: Set<String> = emptySet(),
) {
    val readOnly = readOnlyNote != null
    val onChange: (ModelParameters) -> Unit = if (readOnly) ({}) else onParametersChange
    val definitions = remember(
        selectedEndpoint,
        dynamicParameterDefinitions,
        extendedEffortSupported,
        thinkingDisplayUpdatesSupported,
        thinkingLevelXhighSupported,
        selectedProvider,
        selectedModel,
        dropParams,
        firstPartyEndpoint,
        hiddenKeys,
    ) {
        if (!dynamicParameterDefinitions.isNullOrEmpty()) {
            dynamicParameterDefinitions
        } else {
            EndpointParameterRegistry.getDefinitions(
                endpoint = selectedEndpoint,
                extendedEffortSupported = extendedEffortSupported,
                provider = selectedProvider,
                model = selectedModel,
                dropParams = dropParams,
                thinkingDisplayUpdatesSupported = thinkingDisplayUpdatesSupported,
                thinkingLevelXhighSupported = thinkingLevelXhighSupported,
                firstPartyEndpoint = firstPartyEndpoint,
            )
        }.filter { it.key !in hiddenKeys }
    }

    // Which out-of-list values are not sent, so the slider can say "Unset" for those alone. Unknown
    // for caller-supplied definitions, which then name every out-of-list value as itself.
    val modelRemoved = remember(
        selectedEndpoint,
        dynamicParameterDefinitions,
        selectedProvider,
        selectedModel,
        dropParams,
        firstPartyEndpoint,
    ) {
        if (!dynamicParameterDefinitions.isNullOrEmpty()) {
            emptyMap()
        } else {
            EndpointParameterRegistry.modelRemovedOptions(
                endpoint = selectedEndpoint,
                provider = selectedProvider,
                model = selectedModel,
                dropParams = dropParams,
                firstPartyEndpoint = firstPartyEndpoint,
            )
        }
    }

    val fixedSampling = remember(
        selectedEndpoint,
        dynamicParameterDefinitions,
        selectedProvider,
        selectedModel,
        dropParams,
        firstPartyEndpoint,
    ) {
        dynamicParameterDefinitions.isNullOrEmpty() &&
            EndpointParameterRegistry.modelFixesSampling(
                endpoint = selectedEndpoint,
                provider = selectedProvider,
                model = selectedModel,
                dropParams = dropParams,
                firstPartyEndpoint = firstPartyEndpoint,
            )
    }

    val scrollableModifier = if (applyVerticalScroll) {
        modifier.fillMaxWidth().verticalScroll(rememberScrollState())
    } else {
        modifier.fillMaxWidth()
    }

    Column(
        modifier = scrollableModifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (showHeader) {
            Text(
                text = stringResource(Res.string.param_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )

            Spacer(modifier = Modifier.height(4.dp))
        }

        if (readOnlyNote != null) {
            Text(
                text = readOnlyNote,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (fixedSampling) {
            Text(
                text = stringResource(Res.string.param_fixed_sampling),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        definitions.forEach { definition ->
            val currentValue = parameters.getValueForKey(definition.key)
            val differs = parameters.valueDiffersFromDefault(definition)

            ReadOnlyGate(
                readOnly = readOnly,
                label = definition.localizedLabel(),
                value = if (readOnly) definition.readOnlyValue(currentValue) else "",
                isToggle = definition.type == ParameterType.SWITCH || definition.type == ParameterType.CHECKBOX,
            ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
            when (definition.type) {
                ParameterType.TEXT -> {
                    DynamicInput(
                        label = definition.localizedLabel(),
                        value = currentValue,
                        onValueChange = { newValue ->
                            onChange(parameters.withUpdatedKey(definition.key, newValue))
                        },
                        placeholder = definition.localizedPlaceholder()
                            ?: definition.default?.ifEmpty { null }
                            ?: stringResource(Res.string.param_default),
                        description = definition.localizedDescription(),
                        min = definition.min,
                        max = definition.max,
                    )
                }

                ParameterType.TEXTAREA -> {
                    DynamicTextarea(
                        label = definition.localizedLabel(),
                        value = currentValue,
                        onValueChange = { newValue ->
                            onChange(parameters.withUpdatedKey(definition.key, newValue))
                        },
                        placeholder = definition.localizedPlaceholder()
                            ?: definition.default?.ifEmpty { null },
                        description = definition.localizedDescription(),
                    )
                }

                ParameterType.SLIDER -> {
                    val min = definition.min?.toFloat() ?: 0f
                    val max = definition.max?.toFloat() ?: 1f
                    val step = definition.step?.toFloat() ?: 0.01f
                    val floatValue = currentValue.toFloatOrNull() ?: (definition.default?.toFloatOrNull() ?: min)

                    DynamicSlider(
                        label = definition.localizedLabel(),
                        value = floatValue.coerceIn(min, max),
                        onValueChange = { newValue ->
                            onChange(parameters.withUpdatedKey(definition.key, newValue.toString()))
                        },
                        min = min,
                        max = max,
                        step = step,
                        description = definition.localizedDescription(),
                    )
                }

                ParameterType.SWITCH, ParameterType.CHECKBOX -> {
                    val checked = currentValue.toBooleanStrictOrNull()
                        ?: (definition.default?.toBooleanStrictOrNull() ?: false)

                    DynamicCheckbox(
                        label = definition.localizedLabel(),
                        checked = checked,
                        onCheckedChange = { newChecked ->
                            onChange(parameters.withUpdatedKey(definition.key, newChecked.toString()))
                        },
                        description = definition.localizedDescription(),
                    )
                }

                ParameterType.DROPDOWN -> {
                    val displayValue = if (currentValue.isEmpty()) {
                        definition.default ?: definition.options?.firstOrNull() ?: ""
                    } else {
                        currentValue
                    }

                    DynamicDropdown(
                        label = definition.localizedLabel(),
                        selectedValue = displayValue,
                        options = definition.options ?: emptyList(),
                        onValueChange = { newValue ->
                            onChange(parameters.withUpdatedKey(definition.key, newValue))
                        },
                        description = definition.localizedDescription(),
                        optionLabels = definition.localizedOptionLabels(),
                    )
                }

                ParameterType.ENUM_SLIDER -> {
                    val opts = definition.options ?: emptyList()
                    val displayValue = if (currentValue.isEmpty()) {
                        definition.default ?: opts.firstOrNull() ?: ""
                    } else {
                        currentValue
                    }
                    DynamicEnumSlider(
                        label = definition.localizedLabel(),
                        selectedValue = displayValue,
                        options = opts,
                        onValueChange = { newValue ->
                            onChange(parameters.withUpdatedKey(definition.key, newValue))
                        },
                        description = definition.localizedDescription(),
                        optionLabels = definition.localizedOptionLabels(),
                        removedValues = modelRemoved[definition.key].orEmpty(),
                    )
                }

                ParameterType.TAGS -> {
                    val tags = if (currentValue.isBlank()) {
                        emptyList()
                    } else {
                        currentValue.split("\n").filter { it.isNotBlank() }
                    }

                    DynamicTagsInput(
                        label = definition.localizedLabel(),
                        tags = tags,
                        onTagsChange = { newTags ->
                            onChange(
                                parameters.withUpdatedKey(definition.key, newTags.joinToString("\n")),
                            )
                        },
                        description = definition.localizedDescription(),
                        maxTags = definition.max?.toInt() ?: 4,
                        placeholder = definition.tagsPlaceholder(),
                    )
                }
            }

                if (differs && !readOnly) {
                    AdaptiveTextButton(
                        onClick = {
                            onChange(parameters.resetKeyToDefault(definition))
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(stringResource(Res.string.param_restore_default))
                    }
                }
            }
            }
        }

        // Reset visible definitions to their defaults; dynamicValues for keys
        // not in the current schema are preserved (other endpoints' state stays
        // intact when the user is just resetting the active endpoint's view).
        if (!readOnly) {
            AdaptiveOutlinedButton(
                onClick = {
                    val reset = definitions.fold(parameters) { acc, def -> acc.resetKeyToDefault(def) }
                    onChange(reset)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.param_reset_to_defaults))
            }
        }

        // Save As Preset
        if (showSaveAsPreset) {
            AdaptiveFilledTonalButton(
                onClick = onSaveAsPreset,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.param_save_as_preset))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

private const val READ_ONLY_ALPHA = 0.38f

/** What a read-only control reads out as its value: the option label or tags the control shows, not the wire value. */
@Composable
private fun ParameterDefinition.readOnlyValue(currentValue: String): String = when (type) {
    ParameterType.DROPDOWN, ParameterType.ENUM_SLIDER -> {
        val selected = currentValue.ifEmpty { default ?: options?.firstOrNull().orEmpty() }
        localizedOptionLabels()[selected] ?: selected
    }
    ParameterType.TAGS -> currentValue.split("\n").filter(String::isNotBlank).joinToString(", ")
    else -> currentValue.ifEmpty { default.orEmpty() }
}

/**
 * Dims [content] and covers it with a layer that takes its touches, so the controls never see one.
 * The layer consumes nothing, so a drag that starts on it still scrolls the sheet. Its semantics
 * replace the controls', so a screen reader hears the label, the value and "disabled", with no action.
 */
@Composable
private fun ReadOnlyGate(
    readOnly: Boolean,
    label: String,
    value: String,
    isToggle: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = if (readOnly) {
            Modifier.alpha(READ_ONLY_ALPHA).clearAndSetSemantics {
                contentDescription = label
                if (isToggle) {
                    toggleableState = ToggleableState(value.toBooleanStrictOrNull() == true)
                } else if (value.isNotEmpty()) {
                    stateDescription = value
                }
                disabled()
            }
        } else {
            Modifier
        },
    ) {
        content()
        if (readOnly) {
            Box(
                modifier = Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                },
            )
        }
    }
}
