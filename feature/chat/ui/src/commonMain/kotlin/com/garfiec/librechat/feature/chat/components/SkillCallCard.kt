package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_tool_cancelled
import com.garfiec.librechat.feature.chat.resources.skill_call_fallback_name
import com.garfiec.librechat.feature.chat.resources.skill_call_finished
import com.garfiec.librechat.feature.chat.resources.skill_call_open
import com.garfiec.librechat.feature.chat.resources.skill_call_running
import org.jetbrains.compose.resources.stringResource

/**
 * The tool name of a skill invocation, matched exactly (upstream `Part.tsx`: `toolCall.name ===
 * 'skill'`). Registered in `scripts/mirrors.json` as `skill-tool-call-name`. A manual pick's card
 * and a model-invoked skill both arrive under it.
 */
const val SKILL_TOOL_NAME = "skill"

/**
 * Whether a tool call named [name] is a skill invocation: the exact [SKILL_TOOL_NAME], never a
 * tool whose name merely contains it (an MCP tool named `find_skill`) or differs in case.
 */
internal fun isSkillToolCall(name: String?): Boolean = name == SKILL_TOOL_NAME

/**
 * A `skill` tool call (upstream `Parts/SkillCall.tsx`): "Running X" while it runs, "Ran X" once
 * done, "Stopped" when the run cancelled it, with the step's duration, and the skill's output
 * behind a chevron. The model's own one-line intent replaces the label when the call carries one.
 *
 * [skillName] comes from the call's `args.skillName`; a call without one reads as "skill".
 * [output] null or blank leaves the card without a chevron, which is also how the pending rows
 * draw (see [PendingSkillCallRow]).
 */
@Suppress("LongParameterList")
@Composable
fun SkillCallCard(
    skillName: String?,
    verdict: ToolCallVerdict,
    modifier: Modifier = Modifier,
    intent: String? = null,
    durationMs: Long? = null,
    output: String? = null,
    // Scopes the saveable expand state: the tool call's id, so it survives the card scrolling away.
    stateKey: String = "",
    /** Opens the skill the call loaded; null for a call saved without its skill's id. */
    onOpenSkill: (() -> Unit)? = null,
    live: Boolean = false,
) {
    var isExpanded by rememberCarriedExpansion("skillcall", stateKey, live, initial = LocalActionsOpenByDefault.current)
    val name = skillName ?: stringResource(Res.string.skill_call_fallback_name)
    val running = verdict == ToolCallVerdict.RUNNING
    val localeTag = LocalDateTimeFormat.current.localeTag

    ActivityRow(
        icon = SkillGlyph,
        label = when (verdict) {
            ToolCallVerdict.RUNNING -> intent ?: stringResource(Res.string.skill_call_running, name)
            ToolCallVerdict.CANCELLED -> stringResource(Res.string.cd_tool_cancelled)
            ToolCallVerdict.COMPLETED, ToolCallVerdict.FAILED -> intent ?: stringResource(Res.string.skill_call_finished, name)
        },
        modifier = modifier,
        verdict = verdict,
        time = durationMs?.takeIf { !running }?.let { formatTraceDuration(it, localeTag) },
        describesVerdict = verdict != ToolCallVerdict.CANCELLED,
        expanded = isExpanded,
        onToggle = if (!running && !output.isNullOrBlank()) ({ isExpanded = !isExpanded }) else null,
        trailing = {
            if (onOpenSkill != null) {
                AdaptiveIconButton(onClick = onOpenSkill, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource(Res.string.skill_call_open),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) {
        ToolContentDisclosure(open = isExpanded)
        Text(
            text = output.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = OUTPUT_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The row a picked skill shows while its turn streams. The server primes manual skills before the
 * run and does not stream their cards: it prepends the completed `skill` parts to the reply's
 * content after the run (`api/server/controllers/agents/client.js`), so they appear only with the
 * final message. Until that FINAL event this "Running X" row stands in; the finalized message's
 * own card replaces it. Web flips its stand-in to "Ran X" once any reply content streams; this
 * row keeps "Running X" until the card itself arrives.
 */
@Composable
fun PendingSkillCallRow(
    skillName: String,
    modifier: Modifier = Modifier,
) {
    SkillCallCard(
        skillName = skillName,
        verdict = ToolCallVerdict.RUNNING,
        modifier = modifier,
    )
}

/**
 * The picked skills a streaming reply still owes a card for: the turn's [manualSkills] minus any
 * whose `skill` card the stream has already delivered (a resync after the run can carry the
 * prepended parts). Deduped, in pick order.
 */
fun pendingSkillRows(manualSkills: List<String>?, liveSkillNames: Collection<String>): List<String> =
    manualSkills.orEmpty().filter { it.isNotEmpty() && it !in liveSkillNames }.distinct()

private const val OUTPUT_MAX_LINES = 40
