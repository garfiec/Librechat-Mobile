package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.a2a_step_from
import com.garfiec.librechat.feature.chat.resources.a2a_step_no_result
import com.garfiec.librechat.feature.chat.resources.a2a_step_shortened
import com.garfiec.librechat.feature.chat.resources.tool_name_a2a_step
import org.jetbrains.compose.resources.stringResource

/**
 * What a remote (A2A) agent says it did (upstream `readA2AStep`, `packages/chat/src/core/parts/steps.ts`).
 * The names and the input are the remote agent's own words: only ever drawn as text.
 */
internal data class A2aStep(
    /** The remote agent's name for the step; blank when it gave none. */
    val tool: String,
    val host: String,
    val input: String,
    /** The server cut the input or the output to its size limit. */
    val shortened: Boolean,
    val unreported: Boolean,
)

/** [name]'s call read as a remote step, or null for any other tool. */
internal fun a2aStep(name: String?, args: String?, output: String?, status: RunStepStatus?): A2aStep? {
    if (name != ToolConstants.A2A_STEP) return null
    return A2aStep(
        tool = parseJsonField(args, "tool"),
        host = parseJsonField(args, "host"),
        input = parseJsonField(args, "input"),
        shortened = parseJsonField(args, "cut").isNotEmpty(),
        unreported = isUnreportedStep(name, output, status),
    )
}

/** Whether a remote step ended and its result never came. An empty result is one. */
internal fun isUnreportedStep(name: String?, output: String?, status: RunStepStatus?): Boolean =
    name == ToolConstants.A2A_STEP && status == RunStepStatus.COMPLETED && output == null

@Composable
internal fun A2aStep.title(): String = tool.ifBlank { stringResource(Res.string.tool_name_a2a_step) }

/** "from host · No result reported · Shortened", whichever apply; null when none do. */
@Composable
internal fun A2aStep.subtitle(): String? = listOfNotNull(
    host.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.a2a_step_from, it) },
    if (unreported) stringResource(Res.string.a2a_step_no_result) else null,
    if (shortened) stringResource(Res.string.a2a_step_shortened) else null,
).takeIf { it.isNotEmpty() }?.joinToString(" · ")
