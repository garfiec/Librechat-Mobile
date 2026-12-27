package com.garfiec.librechat.core.data.skills

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.model.skills.SkillSource
import com.garfiec.librechat.core.model.skills.isSkillOwner

/**
 * Whether a skill the user never toggled is active for them: deployment and owned skills are on,
 * shared ones follow `interface.skills.defaultActiveOnShare`. Without a [userId] only deployment
 * skills are on, because the server fails closed when it has lost the user.
 *
 * Mirrors web `resolveSkillDefaultActive` (`useSkillActiveState.ts`) and the server's
 * `resolveSkillActive` (`packages/api/src/agents/skills.ts`) after its override step.
 */
fun resolveSkillDefaultActive(
    author: String?,
    source: String?,
    userId: String?,
    defaultActiveOnShare: Boolean,
): Boolean = when {
    source == SkillSource.DEPLOYMENT -> true
    userId.isNullOrBlank() -> false
    isSkillOwner(author, userId) -> true
    else -> defaultActiveOnShare
}

/** First server version where an agent selecting a skill turns it on for that agent's users. */
private const val AGENT_SELECTION_MIN_VERSION = "0.9.0-rc1"

/**
 * The day after b1e9bf54b landed: read as having it, a same-day build without it would drop the skills
 * the picker offers.
 */
private const val AGENT_SELECTION_LANDED = "2026-12-25"

/** Whether [detected] runs a skill its agent's creator selected, for [resolveSkillActive]'s `selectedByAgent`. */
fun agentSelectionActivatesSkills(detected: DetectedBackend?): Boolean =
    BackendVersion.supportsFeature(detected, AGENT_SELECTION_MIN_VERSION, AGENT_SELECTION_LANDED)

/**
 * Whether [skillId] is active for the user: an explicit override in [states] wins, otherwise
 * [resolveSkillDefaultActive]. The same rule the server applies when it builds a run's catalog.
 *
 * [selectedByAgent] asks for a chat with an agent whose creator selected the skill, where it defaults
 * on; pass it only for a server that [agentSelectionActivatesSkills].
 */
fun resolveSkillActive(
    skillId: String,
    author: String?,
    source: String?,
    states: Map<String, Boolean>,
    userId: String?,
    defaultActiveOnShare: Boolean,
    selectedByAgent: Boolean = false,
): Boolean = states[skillId]
    ?: resolveSkillDefaultActive(author, source, userId, defaultActiveOnShare || selectedByAgent)

/**
 * The full states map to POST after setting [skillId] to [active]. A value equal to the default
 * removes the key instead of storing it, so the map stays a list of exceptions: the server caps it
 * at 200 entries, and round-trip toggles would otherwise fill it.
 */
fun nextSkillStates(
    states: Map<String, Boolean>,
    skillId: String,
    active: Boolean,
    defaultActive: Boolean,
): Map<String, Boolean> =
    if (active == defaultActive) states - skillId else states + (skillId to active)
