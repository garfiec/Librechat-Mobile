package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.data.datastore.LastUsedSelection
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NewChatStartTest {

    private val prioritized = SpecSeed(endpoint = "openAI", model = "gpt-4.1", prioritized = true, spec = "marked")
    private val raw = ModelChoice.Raw("openAI", "gpt-4o")

    private fun demote(
        seed: SpecSeed? = prioritized,
        preferLastUsed: Boolean = true,
        modelSelect: Boolean = true,
        lastUsed: ModelChoice? = raw,
    ) = seed.demotedForLastUsed(preferLastUsed, modelSelect, lastUsed)

    @Test
    fun setting_on_demotes_a_prioritized_spec() {
        assertEquals(prioritized.copy(prioritized = false), demote())
    }

    @Test
    fun setting_off_leaves_the_spec_prioritized() {
        assertEquals(prioritized, demote(preferLastUsed = false))
    }

    @Test
    fun hidden_selector_leaves_the_spec_prioritized() {
        assertEquals(prioritized, demote(modelSelect = false))
    }

    @Test
    fun no_last_used_leaves_the_spec_prioritized() {
        assertEquals(prioritized, demote(lastUsed = null))
    }

    @Test
    fun a_spec_last_used_demotes() {
        val lastSpec = ModelChoice.restore("openAI", "gpt-4o", "picked")
        assertEquals(prioritized.copy(prioritized = false), demote(lastUsed = lastSpec))
    }

    @Test
    fun an_unprioritized_default_spec_opens_new_chats_as_on_web() {
        val marked =
            ModelSpec(name = "marked", preset = Preset(endpoint = "openAI", model = "gpt-4.1"), isDefault = true)
        val other = ModelSpec(name = "other", preset = Preset(endpoint = "openAI", model = "gpt-4o"))
        val specs = ModelSpecs(list = listOf(other, marked), prioritize = false)

        assertEquals(prioritized, (null as SpecSeed?).withUngatedDefault(specs))
        // An answer the resolver gave stands.
        val soft = prioritized.copy(spec = "soft", prioritized = false)
        assertEquals(soft, soft.withUngatedDefault(specs))
        assertNull((null as SpecSeed?).withUngatedDefault(ModelSpecs(list = listOf(other), prioritize = false)))
    }

    @Test
    fun a_soft_or_missing_seed_is_unchanged() {
        val soft = prioritized.copy(prioritized = false)
        assertEquals(soft, demote(seed = soft))
        assertNull(demote(seed = null))
    }

    private fun spec(name: String, model: String, isDefault: Boolean = false, softDefault: Boolean = false) =
        ModelSpec(name = name, preset = Preset(endpoint = "openAI", model = model), isDefault = isDefault, softDefault = softDefault)

    @Test
    fun a_raw_last_used_never_seeds_under_enforce() {
        val added =
            ModelSpecs(list = listOf(spec("fast", "gpt-4.1")), enforce = true, addedEndpoints = listOf("openAI"))

        assertNull(added.seedableLastUsed(LastUsedSelection("openAI", "gpt-4o", null)))
        assertEquals(raw, added.copy(enforce = false).seedableLastUsed(LastUsedSelection("openAI", "gpt-4o", null)))
    }

    @Test
    fun a_last_spec_seeds_under_enforce() {
        val enforcedFast = ModelSpecs(list = listOf(spec("fast", "gpt-4.1")), enforce = true)

        assertEquals(
            ModelChoice.Spec("fast", "openAI", "gpt-4.1"),
            enforcedFast.seedableLastUsed(LastUsedSelection("openAI", "gpt-4.1", "fast")),
        )
    }

    @Test
    fun without_enforce_only_a_soft_seed_is_a_fallback() {
        val soft = prioritized.copy(prioritized = false)
        val open = ModelSpecs(list = listOf(spec("fast", "gpt-4.1")))

        assertEquals(listOf(soft), open.fallbackSpecSeeds(soft))
        assertEquals(emptyList(), open.fallbackSpecSeeds(prioritized))
    }

    @Test
    fun under_enforce_the_fallbacks_are_the_soft_seed_then_the_default_then_list_order() {
        val soft = SpecSeed(endpoint = "openAI", model = "gpt-5", prioritized = false, spec = "soft")
        val specs = ModelSpecs(
            list = listOf(ModelSpec(name = "unpaired"), spec("first", "gpt-4o"), spec("marked", "gpt-4.1", isDefault = true)),
            enforce = true,
        )

        assertEquals(listOf("soft", "marked", "first"), specs.fallbackSpecSeeds(soft).map { it.spec })
    }

    // --- A saved preset's spec and the pinned preset (`resolvePresetSpec`, `getPinnedNewChatPreset`) ---

    private val fastSpecs = ModelSpecs(list = listOf(spec("fast", "gpt-4.1")), prioritize = false)
    private val pin =
        Preset(presetId = "p1", defaultPreset = true, endpoint = "openAI", model = "gpt-4.1", spec = "fast")

    @Test
    fun a_preset_keeps_a_spec_served_on_its_endpoint_and_model() {
        assertEquals("fast", fastSpecs.resolvePresetSpec(pin))
    }

    @Test
    fun a_preset_drops_a_spec_now_serving_another_model() {
        assertNull(fastSpecs.resolvePresetSpec(pin.copy(model = "gpt-4o")))
    }

    @Test
    fun a_preset_drops_a_spec_the_list_does_not_serve() {
        assertNull(ModelSpecs(list = emptyList()).resolvePresetSpec(pin))
        assertNull(null.resolvePresetSpec(pin))
    }

    @Test
    fun an_agent_preset_keeps_a_spec_serving_its_agent() {
        val helper = ModelSpec(name = "helper", preset = Preset(endpoint = "agents", agentId = "agent_a"))
        val specs = ModelSpecs(list = listOf(helper))
        val preset = Preset(endpoint = "agents", agentId = "agent_a", model = "gpt-4o", spec = "helper")

        assertEquals("helper", specs.resolvePresetSpec(preset))
        assertNull(specs.resolvePresetSpec(preset.copy(agentId = "agent_b")))
    }

    @Test
    fun only_a_saved_preset_is_a_pin() {
        assertNull(fastSpecs.pinnedNewChatPreset(pin.copy(presetId = null), modelSelect = true, agentIds = null))
        assertEquals(pin, fastSpecs.pinnedNewChatPreset(pin, modelSelect = true, agentIds = null))
    }

    @Test
    fun a_pin_on_a_retired_assistants_endpoint_never_starts_a_chat() {
        val assistants = Preset(presetId = "p1", defaultPreset = true, endpoint = "assistants", model = "gpt-4o")
        assertNull(null.pinnedNewChatPreset(assistants, modelSelect = true, agentIds = null))
        val custom = assistants.copy(endpoint = "openAI", endpointType = "azureAssistants")
        assertNull(null.pinnedNewChatPreset(custom, modelSelect = true, agentIds = null))
    }

    @Test
    fun a_pin_whose_spec_moved_starts_raw_where_specs_are_optional() {
        val moved = pin.copy(model = "gpt-4o")

        assertEquals(moved.copy(spec = null), fastSpecs.pinnedNewChatPreset(moved, modelSelect = true, agentIds = null))
    }

    @Test
    fun a_pin_without_a_served_spec_yields_where_a_spec_is_required() {
        val raw = pin.copy(spec = null)

        assertNull(fastSpecs.copy(prioritize = true).pinnedNewChatPreset(raw, modelSelect = true, agentIds = null))
        assertNull(fastSpecs.copy(enforce = true).pinnedNewChatPreset(raw, modelSelect = true, agentIds = null))
        assertNull(fastSpecs.pinnedNewChatPreset(raw, modelSelect = false, agentIds = null))
        assertEquals(pin, fastSpecs.copy(prioritize = true).pinnedNewChatPreset(pin, modelSelect = true, agentIds = null))
    }

    @Test
    fun a_pinned_agent_is_dropped_only_once_the_loaded_list_lacks_it() {
        val agentPin = Preset(presetId = "p1", endpoint = "agents", agentId = "agent_a")

        assertEquals(agentPin, null.pinnedNewChatPreset(agentPin, modelSelect = true, agentIds = null))
        assertEquals(agentPin, null.pinnedNewChatPreset(agentPin, modelSelect = true, agentIds = setOf("agent_a")))
        assertNull(null.pinnedNewChatPreset(agentPin, modelSelect = true, agentIds = setOf("agent_b")))
    }
}
