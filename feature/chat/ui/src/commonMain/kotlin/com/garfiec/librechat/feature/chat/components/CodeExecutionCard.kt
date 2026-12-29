package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A code-execution call's code, language and result, from its args and output. */
data class CodeExecutionResult(
    val language: String?,
    val code: String?,
    val output: String?,
    val error: String?,
    val exitCode: Int?,
    /** The model-authored label from the args, which upstream shows in place of "Analyzing". */
    val intent: String? = null,
    /**
     * The attached-workspace command's own verdict, read from its exit trailer (`parseCommandOutput`)
     * when the server stamped the call `attached_workspace`. When set it alone decides failure:
     * stderr from a command that exited 0 is not an error.
     */
    val command: CommandOutputParts? = null,
)

/**
 * Where a code-execution card is in its life. The live card walks STARTING (only when the server
 * says the sandbox is cold-booting) → RUNNING → a terminal phase; a reloaded call is always
 * terminal. Code and output exist only once the step completes: the wire carries no args at step
 * start and no progressive output.
 */
enum class CodeExecutionPhase { STARTING, RUNNING, FINISHED, ERROR, CANCELLED }

/**
 * The phase for a call whose step resolved to [verdict]. A step that completed still reads as an
 * error when its result says so — a non-zero exit, stderr, or a traceback in stdout (upstream
 * `ERROR_PATTERNS`) — because the run step only reports whether the tool returned.
 */
internal fun codeExecutionPhase(
    verdict: ToolCallVerdict,
    sandboxStarting: Boolean,
    result: CodeExecutionResult?,
): CodeExecutionPhase = when (verdict) {
    ToolCallVerdict.RUNNING -> if (sandboxStarting) CodeExecutionPhase.STARTING else CodeExecutionPhase.RUNNING
    ToolCallVerdict.CANCELLED -> CodeExecutionPhase.CANCELLED
    ToolCallVerdict.FAILED -> CodeExecutionPhase.ERROR
    ToolCallVerdict.COMPLETED -> if (result?.indicatesError() == true) CodeExecutionPhase.ERROR else CodeExecutionPhase.FINISHED
}

internal fun CodeExecutionResult.indicatesError(): Boolean = command?.failed
    ?: (!error.isNullOrBlank() || (exitCode != null && exitCode != 0) || output.looksLikeError())

private fun String?.looksLikeError(): Boolean = this != null && ERROR_PATTERN.containsMatchIn(this)

private val ERROR_PATTERN = Regex("^(Traceback|Error:|Exception:|.*Error:)", RegexOption.MULTILINE)

/** The line that says why a failed run failed: the end of stderr, or the error line in stdout. */
internal fun CodeExecutionResult.errorLine(): String? =
    error?.lineSequence()?.lastOrNull(String::isNotBlank)?.trim()
        ?: output?.lineSequence()?.lastOrNull { ERROR_LINE.containsMatchIn(it) }?.trim()

private val ERROR_LINE = Regex("(Error|Exception):")

/**
 * A code-execution call: the model's own label for it or its first line of code, how long it took
 * and why it failed, with the code, the calls it made and its output behind one tap. The call's
 * files render outside the row, so folding it never hides them.
 */
@Composable
fun CodeExecutionCard(
    result: CodeExecutionResult,
    phase: CodeExecutionPhase,
    modifier: Modifier = Modifier,
    durationMs: Long? = null,
    // Keys the expand state: the tool call's id, which the live and the saved card share, so an
    // open card stays open as the reply finishes and when it scrolls away.
    stateKey: String = "",
    // Part of the reply still streaming: hands its state to the saved card when the reply ends.
    live: Boolean = false,
    // Finds this call's programmatic tool-calling trace in [LocalPtcTraces].
    toolCallId: String? = null,
) {
    var isExpanded by rememberCarriedExpansion("codeexec", stateKey, live, initial = LocalActionsOpenByDefault.current)
    val code = result.code?.takeIf { it.isNotBlank() }
    val settled = phase != CodeExecutionPhase.STARTING && phase != CodeExecutionPhase.RUNNING
    val hasOutput = settled && (!result.output.isNullOrBlank() || !result.error.isNullOrBlank())
    val ptcTrace = toolCallId?.let { LocalPtcTraces.current[it] }?.takeIf { it.entries.isNotEmpty() }
    val localeTag = LocalDateTimeFormat.current.localeTag
    val named = result.intent ?: remember(code) { codePreviewLine(code) }

    ActivityRow(
        icon = Icons.Default.Terminal,
        label = when (phase) {
            CodeExecutionPhase.STARTING -> stringResource(Res.string.sandbox_starting)
            CodeExecutionPhase.RUNNING -> named ?: stringResource(Res.string.analyzing)
            CodeExecutionPhase.CANCELLED -> stringResource(Res.string.cd_tool_cancelled)
            CodeExecutionPhase.FINISHED, CodeExecutionPhase.ERROR -> named
                ?: stringResource(if (result.command != null) Res.string.command_finished else Res.string.analyzing_finished)
        },
        modifier = modifier,
        verdict = when (phase) {
            CodeExecutionPhase.STARTING, CodeExecutionPhase.RUNNING -> ToolCallVerdict.RUNNING
            CodeExecutionPhase.FINISHED -> ToolCallVerdict.COMPLETED
            CodeExecutionPhase.ERROR -> ToolCallVerdict.FAILED
            CodeExecutionPhase.CANCELLED -> ToolCallVerdict.CANCELLED
        },
        iconDescription = stringResource(Res.string.cd_code_execution_result),
        detail = if (phase == CodeExecutionPhase.ERROR) codeFailure(result) else null,
        time = durationMs?.let { formatTraceDuration(it, localeTag) },
        describesVerdict = phase != CodeExecutionPhase.CANCELLED,
        expanded = isExpanded,
        onToggle = if (code != null || hasOutput || ptcTrace != null) ({ isExpanded = !isExpanded }) else null,
    ) {
        ToolContentDisclosure(open = isExpanded)
        if (code != null) CodeBlock(code = code, language = result.language)
        if (ptcTrace != null) PtcToolTrace(trace = ptcTrace, modifier = Modifier.padding(top = 8.dp))
        if (hasOutput) CodeExecutionOutput(result = result, stateKey = stateKey, live = live)
    }
}

/** Why a run failed: an attached command's own verdict ("exit code 1", "timed out"), else its error line. */
@Composable
private fun codeFailure(result: CodeExecutionResult): String? {
    val command = result.command?.takeIf { it.failed }
    return when {
        command?.timedOut == true -> stringResource(Res.string.command_timed_out)
        command?.signal != null -> stringResource(Res.string.command_terminated, command.signal)
        command?.exitCode != null -> stringResource(Res.string.command_exit_code, command.exitCode)
        else -> remember(result) { result.errorLine() }
            ?: result.exitCode?.takeIf { it != 0 }?.let { stringResource(Res.string.command_exit_code, it) }
    }
}

@Composable
private fun CodeExecutionOutput(result: CodeExecutionResult, stateKey: String, live: Boolean) {
    val colors = MaterialTheme.colorScheme
    val clipboard = rememberClipboardWriter()
    var showCopied by remember { mutableStateOf(false) }
    LaunchedEffect(showCopied) {
        if (showCopied) {
            delay(COPIED_FEEDBACK_MS)
            showCopied = false
        }
    }
    var showAll by rememberCarriedExpansion("codeexec-out", stateKey, live)
    val stdout = result.output?.takeIf { it.isNotBlank() }
    val stderr = result.error?.takeIf { it.isNotBlank() }
    var stdoutClipped by remember(stdout) { mutableStateOf(false) }
    var stderrClipped by remember(stderr) { mutableStateOf(false) }
    // An attached command's `[exit code: N]…` trailer: shown dimmed after the output, except after a
    // timeout, where it sits behind Details (upstream BashCall) under the "Time limit reached" note.
    val command = result.command
    val trailer = command?.trailer?.trim()?.ifEmpty { null }
    var showTimeoutDetails by rememberCarriedExpansion("codeexec-trailer", stateKey, live)
    val copyText = listOfNotNull(stdout, stderr, trailer).joinToString("\n")
    val outputLabel = stringResource(Res.string.label_output)

    // Opening the row asks for the full output, so Copy waits for it rather than copying a preview.
    val isPreview = toolContentIsPreview()

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = outputLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            AdaptiveIconButton(
                onClick = {
                    clipboard.copy(copyText, outputLabel)
                    showCopied = true
                },
                enabled = !isPreview,
            ) {
                Icon(
                    imageVector = if (showCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = stringResource(if (showCopied) Res.string.cd_copied else Res.string.cd_copy_output),
                    modifier = Modifier.size(18.dp),
                    tint = if (showCopied) colors.primary else colors.onSurfaceVariant,
                )
            }
        }
        val maxLines = if (showAll) Int.MAX_VALUE else OUTPUT_PREVIEW_LINES
        Column {
            if (stdout != null) {
                OutputText(
                    text = stdout,
                    maxLines = maxLines,
                    textColor = if (stdout.looksLikeError()) colors.error else colors.onSurface,
                    background = colors.surfaceContainerLow,
                    onClipChange = { stdoutClipped = it },
                )
            }
            if (stderr != null) {
                if (stdout != null) Spacer(modifier = Modifier.size(4.dp))
                // An attached command's stderr is an error only when the command failed (upstream BashCall).
                val stderrIsError = result.command?.failed ?: true
                OutputText(
                    text = stderr,
                    maxLines = maxLines,
                    textColor = if (stderrIsError) colors.onErrorContainer else colors.onSurfaceVariant,
                    background = if (stderrIsError) colors.errorContainer else colors.surfaceContainerLow,
                    onClipChange = { stderrClipped = it },
                )
            }
            if (trailer != null && (!command.timedOut || showTimeoutDetails)) {
                Text(
                    text = trailer,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (command?.timedOut == true) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.command_timeout_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (trailer != null) {
                        val detailsState =
                            stringResource(if (showTimeoutDetails) Res.string.state_expanded else Res.string.state_collapsed)
                        AdaptiveTextButton(
                            onClick = { showTimeoutDetails = !showTimeoutDetails },
                            modifier = Modifier.semantics { stateDescription = detailsState },
                        ) {
                            Text(
                                stringResource(
                                    if (showTimeoutDetails) Res.string.command_timeout_hide else Res.string.command_timeout_details,
                                ),
                            )
                        }
                    }
                }
            }
        }
        if (!showAll && (stdoutClipped || stderrClipped)) {
            AdaptiveTextButton(onClick = { showAll = true }) {
                val count = remember(copyText, isPreview) { outputLineCount(copyText, isPreview) }
                Text(
                    if (count == null) {
                        stringResource(Res.string.show_full_output)
                    } else {
                        pluralStringResource(Res.plurals.show_all_n_lines, count, count)
                    },
                )
            }
        }
    }
}

@Composable
private fun OutputText(
    text: String,
    maxLines: Int,
    textColor: Color,
    background: Color,
    onClipChange: (Boolean) -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = textColor,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { onClipChange(it.hasVisualOverflow) },
        modifier = Modifier
            .fillMaxWidth()
            .background(background, OUTPUT_SHAPE)
            .padding(8.dp),
    )
}

/**
 * The line count "Show all" may name, or null for a server preview: its cut drops a middle that
 * can hold any number of lines and adds the marker's own, so its count is not the output's.
 */
internal fun outputLineCount(shownText: String, isPreview: Boolean): Int? = if (isPreview) null else shownText.lines().size

private const val OUTPUT_PREVIEW_LINES = 6
private val OUTPUT_SHAPE = RoundedCornerShape(4.dp)
private const val COPIED_FEEDBACK_MS = 3000L
