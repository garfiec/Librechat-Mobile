package com.garfiec.librechat.core.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.model.mcp.McpUserVar
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.SecretTextField
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.mcp_vars_body
import com.garfiec.librechat.core.ui.resources.mcp_vars_body_optional
import com.garfiec.librechat.core.ui.resources.mcp_vars_cancel
import com.garfiec.librechat.core.ui.resources.mcp_vars_clear
import com.garfiec.librechat.core.ui.resources.mcp_vars_clear_var
import com.garfiec.librechat.core.ui.resources.mcp_vars_clearing
import com.garfiec.librechat.core.ui.resources.mcp_vars_connect
import com.garfiec.librechat.core.ui.resources.mcp_vars_keep
import com.garfiec.librechat.core.ui.resources.mcp_vars_keep_hint
import com.garfiec.librechat.core.ui.resources.mcp_vars_load_failed
import com.garfiec.librechat.core.ui.resources.mcp_vars_not_set
import com.garfiec.librechat.core.ui.resources.mcp_vars_optional
import com.garfiec.librechat.core.ui.resources.mcp_vars_remove
import com.garfiec.librechat.core.ui.resources.mcp_vars_remove_confirm
import com.garfiec.librechat.core.ui.resources.mcp_vars_remove_failed
import com.garfiec.librechat.core.ui.resources.mcp_vars_remove_sign_in_confirm
import com.garfiec.librechat.core.ui.resources.mcp_vars_remove_values_confirm
import com.garfiec.librechat.core.ui.resources.mcp_vars_retry
import com.garfiec.librechat.core.ui.resources.mcp_vars_save_connect
import com.garfiec.librechat.core.ui.resources.mcp_vars_save_failed
import com.garfiec.librechat.core.ui.resources.mcp_vars_set
import com.garfiec.librechat.core.ui.resources.mcp_vars_signed_in
import com.garfiec.librechat.core.ui.resources.mcp_vars_title
import com.garfiec.librechat.core.ui.resources.mcp_vars_undo
import com.garfiec.librechat.core.ui.resources.mcp_vars_undo_clear_var
import com.garfiec.librechat.core.ui.text.configHtmlToAnnotatedString
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The values an MCP server needs from the user ([vars], its `customUserVars`), in web's form. A field
 * starts from the saved value where the server returns it, else empty with whether it is set
 * ([loadFlags]; null when that read failed, which offers only a retry, so nothing saved is overwritten
 * unseen). An empty secret keeps what's saved; where the server allows it, a saved one can be marked to
 * clear on save. [onSave] gets the typed values and a null for each one to clear (empty when the user
 * only connects) and closes the sheet on true; it then reconnects.
 * [onRemove] follows an in-place confirm, since the server's remove also revokes the server's OAuth
 * tokens. While a save or removal is out nothing closes the sheet; while a secret is shown the sheet is
 * `secure`, and ON_PAUSE re-masks (ON_STOP is too late for the iOS app-switcher snapshot).
 */
@Composable
fun McpVariablesSheet(
    serverLabel: String,
    vars: List<McpUserVar>,
    loadFlags: suspend () -> McpUserVarFlags?,
    onSave: suspend (Map<String, String?>) -> Boolean,
    onRemove: suspend () -> Boolean,
    onDismiss: () -> Unit,
) {
    var revealed by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var flags by remember { mutableStateOf<McpUserVarFlags?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val currentLoadFlags by rememberUpdatedState(loadFlags)
    LaunchedEffect(attempt) {
        loadFailed = false
        flags = currentLoadFlags()
        loadFailed = flags == null
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { revealed = emptySet() }
    AdaptiveModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        interceptDismiss = busy,
        modifier = Modifier.clearFocusOnTap(),
        skipPartiallyExpanded = true,
        dragHandle = { LowProfileDragHandle() },
        secure = revealed.isNotEmpty(),
    ) {
        McpVariablesSheetContent(
            serverLabel = serverLabel,
            vars = vars,
            flags = flags,
            loadFailed = loadFailed,
            onRetryLoad = { attempt++ },
            revealed = revealed,
            onRevealedChange = { key, show -> revealed = if (show) revealed + key else revealed - key },
            onBusyChange = { busy = it },
            onSave = onSave,
            onRemove = onRemove,
            onDismiss = onDismiss,
        )
    }
}

/** The sheet's body, apart from the sheet so previews can render it. */
@Composable
fun McpVariablesSheetContent(
    serverLabel: String,
    vars: List<McpUserVar>,
    /** Null until it is read. */
    flags: McpUserVarFlags?,
    revealed: Set<String>,
    onRevealedChange: (String, Boolean) -> Unit,
    onBusyChange: (Boolean) -> Unit,
    onSave: suspend (Map<String, String?>) -> Boolean,
    onRemove: suspend () -> Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** The read of [flags] failed. */
    loadFailed: Boolean = false,
    onRetryLoad: () -> Unit = {},
) {
    val typed = remember { mutableStateMapOf<String, String>() }
    var clearing by remember { mutableStateOf(emptySet<String>()) }
    var saving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val scope = rememberCoroutineScope()
    val busy = saving || removing
    val changes = flags?.changes(vars, typed, clearing)
    val anySet = flags?.flags?.values?.any { it } == true
    val signedIn = flags?.signedIn
    val keepsUnseen = vars.any { flags?.flags?.get(it.key) == true && flags.values[it.key] == null }

    fun run(onFlag: (Boolean) -> Unit, failure: StringResource, action: suspend () -> Boolean) {
        scope.launch {
            onFlag(true)
            onBusyChange(true)
            error = null
            val ok = action()
            onFlag(false)
            onBusyChange(false)
            if (ok) onDismiss() else error = failure
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(Res.string.mcp_vars_title, serverLabel),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(
                if (vars.all { it.optional }) Res.string.mcp_vars_body_optional else Res.string.mcp_vars_body,
                serverLabel,
            ) + if (keepsUnseen) " " + stringResource(Res.string.mcp_vars_keep_hint) else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (signedIn == true) {
            Text(
                text = stringResource(Res.string.mcp_vars_signed_in, serverLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (loadFailed) {
            LoadFailed(onRetryLoad)
        } else {
            vars.forEach { variable ->
                VariableField(
                    variable = variable,
                    isSet = flags?.let { it.flags[variable.key] == true },
                    value = if (variable.key in clearing) "" else typed[variable.key] ?: flags?.values?.get(variable.key).orEmpty(),
                    revealed = variable.key in revealed,
                    enabled = !busy && flags != null,
                    onValueChange = { typed[variable.key] = it },
                    onRevealedChange = { onRevealedChange(variable.key, it) },
                    clearing = variable.key in clearing,
                    onClearingChange = if (flags?.canClear(variable) == true) {
                        { clear ->
                            typed.remove(variable.key)
                            clearing = if (clear) clearing + variable.key else clearing - variable.key
                        }
                    } else {
                        null
                    },
                )
            }
        }
        error?.let {
            Text(
                text = stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (confirmRemove) {
            Text(
                text = stringResource(
                    when {
                        !anySet -> Res.string.mcp_vars_remove_sign_in_confirm
                        signedIn == false -> Res.string.mcp_vars_remove_values_confirm
                        else -> Res.string.mcp_vars_remove_confirm
                    },
                    serverLabel,
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // Each button is its own flow item, so on a narrow screen the primary one drops to a line of its own.
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (confirmRemove) {
                AdaptiveOutlinedButton(onClick = { confirmRemove = false }, enabled = !busy) {
                    Text(stringResource(Res.string.mcp_vars_keep))
                }
                AdaptiveButton(
                    onClick = { run({ removing = it }, Res.string.mcp_vars_remove_failed, onRemove) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    if (removing) ButtonProgress()
                    Text(stringResource(Res.string.mcp_vars_remove))
                }
            } else {
                if (anySet || signedIn == true) {
                    AdaptiveTextButton(
                        onClick = { confirmRemove = true },
                        enabled = !busy,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(stringResource(Res.string.mcp_vars_remove))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
                AdaptiveOutlinedButton(onClick = onDismiss, enabled = !busy) {
                    Text(stringResource(Res.string.mcp_vars_cancel))
                }
                if (!loadFailed) {
                    val send = changes?.send.orEmpty()
                    AdaptiveButton(
                        onClick = { run({ saving = it }, Res.string.mcp_vars_save_failed) { onSave(send) } },
                        enabled = !busy && changes?.owed?.isEmpty() == true,
                    ) {
                        if (saving) ButtonProgress()
                        Text(stringResource(if (send.isEmpty()) Res.string.mcp_vars_connect else Res.string.mcp_vars_save_connect))
                    }
                }
            }
        }
    }
}

@Composable
private fun VariableField(
    variable: McpUserVar,
    isSet: Boolean?,
    value: String,
    revealed: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onRevealedChange: (Boolean) -> Unit,
    /** Marked to clear on save: the field is off and says so. */
    clearing: Boolean,
    /** Null offers no Clear (nothing saved, or a server that can't clear one value). */
    onClearingChange: ((Boolean) -> Unit)?,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val description = remember(variable.description, linkColor) {
        variable.description.takeIf { it.isNotBlank() }?.let {
            configHtmlToAnnotatedString(
                it,
                linkStyles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (variable.optional) stringResource(Res.string.mcp_vars_optional, variable.title) else variable.title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onClearingChange != null) {
                val action = stringResource(
                    if (clearing) Res.string.mcp_vars_undo_clear_var else Res.string.mcp_vars_clear_var,
                    variable.title,
                )
                AdaptiveTextButton(
                    onClick = { onClearingChange(!clearing) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = action },
                ) {
                    Text(stringResource(if (clearing) Res.string.mcp_vars_undo else Res.string.mcp_vars_clear))
                }
            }
            if (isSet != null) {
                val filled = isSet && !clearing
                Text(
                    text = stringResource(
                        when {
                            clearing -> Res.string.mcp_vars_clearing
                            isSet -> Res.string.mcp_vars_set
                            else -> Res.string.mcp_vars_not_set
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (variable.sensitive) {
            SecretTextField(
                value = value,
                onValueChange = onValueChange,
                revealed = revealed,
                onRevealedChange = onRevealedChange,
                enabled = enabled && !clearing,
                label = { Text(variable.title) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        } else {
            AdaptiveOutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled && !clearing,
                label = { Text(variable.title) },
                singleLine = true,
                keyboardOptions = VerbatimKeyboardOptions,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

/** What's saved couldn't be read: the fields stay away, as a save could replace a value nobody saw. */
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.mcp_vars_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        AdaptiveOutlinedButton(onClick = onRetry) { Text(stringResource(Res.string.mcp_vars_retry)) }
    }
}

@Composable
private fun ButtonProgress() {
    AdaptiveCircularProgressIndicator(modifier = Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
}
