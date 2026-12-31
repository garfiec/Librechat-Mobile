package com.garfiec.librechat.core.ui.grant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduledMcpCredentialMode
import com.garfiec.librechat.core.model.schedule.ScheduledMcpTarget
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.run_grant_active
import com.garfiec.librechat.core.ui.resources.run_grant_audience
import com.garfiec.librechat.core.ui.resources.run_grant_changed
import com.garfiec.librechat.core.ui.resources.run_grant_confirm
import com.garfiec.librechat.core.ui.resources.run_grant_confirmed
import com.garfiec.librechat.core.ui.resources.run_grant_deadline
import com.garfiec.librechat.core.ui.resources.run_grant_error
import com.garfiec.librechat.core.ui.resources.run_grant_expired
import com.garfiec.librechat.core.ui.resources.run_grant_hours
import com.garfiec.librechat.core.ui.resources.run_grant_hours_range
import com.garfiec.librechat.core.ui.resources.run_grant_issuer
import com.garfiec.librechat.core.ui.resources.run_grant_load_error
import com.garfiec.librechat.core.ui.resources.run_grant_missing
import com.garfiec.librechat.core.ui.resources.run_grant_mode_anonymous
import com.garfiec.librechat.core.ui.resources.run_grant_mode_browser_bearer
import com.garfiec.librechat.core.ui.resources.run_grant_mode_renewable_obo
import com.garfiec.librechat.core.ui.resources.run_grant_mode_resource_bearer
import com.garfiec.librechat.core.ui.resources.run_grant_mode_static
import com.garfiec.librechat.core.ui.resources.run_grant_mode_stored_oauth
import com.garfiec.librechat.core.ui.resources.run_grant_retry
import com.garfiec.librechat.core.ui.resources.run_grant_revoke
import com.garfiec.librechat.core.ui.resources.run_grant_revoked
import com.garfiec.librechat.core.ui.resources.run_grant_scopes
import com.garfiec.librechat.core.ui.resources.run_grant_tools
import com.garfiec.librechat.core.ui.resources.run_grant_unsupported
import com.garfiec.librechat.core.ui.theme.statusColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** What the grant sheet can ask of its owner. */
class RunGrantActions(
    val onDismiss: () -> Unit = {},
    val onHoursChange: (String) -> Unit = {},
    val onChoiceChange: (GrantChoice) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onRevoke: () -> Unit = {},
    val onReload: () -> Unit = {},
)

/**
 * The words that depend on what holds a run grant (web `GrantCopy`): a schedule, or an API key for one
 * agent. Each null keeps the generic wording; [requiredAfter] takes the formatted deadline.
 */
@Immutable
class RunGrantCopy(
    val title: String,
    val boundary: String,
    val changed: String? = null,
    val unsupported: String? = null,
    val confirmed: String? = null,
    val required: String? = null,
    val requiredAfter: (@Composable (deadline: String) -> String)? = null,
    /** Offered while nothing has to be allowed now, as after creating the subject; it closes the sheet. */
    val skip: String? = null,
)

/**
 * One run grant (web `MCP/GrantDialog.tsx`): its status, the servers and tools it covers, and Confirm /
 * Revoke. [header] sits above the grant, for whatever picks its subject (an API key's agent).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunGrantSheet(
    state: RunGrantSheetState?,
    actions: RunGrantActions,
    copy: RunGrantCopy,
    header: @Composable () -> Unit = {},
) {
    AdaptiveModalBottomSheet(onDismissRequest = actions.onDismiss, modifier = Modifier.clearFocusOnTap()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(copy.title, style = MaterialTheme.typography.titleLarge)
                state?.subjectName?.let { name ->
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = copy.boundary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            header()
            if (state != null) {
                ConsentBody(state, actions, copy)
                state.message?.let { ConsentMessageText(it, copy) }
                copy.skip?.let {
                    AdaptiveTextButton(onClick = actions.onDismiss, enabled = !state.isWriting, modifier = Modifier.fillMaxWidth()) {
                        Text(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsentBody(state: RunGrantSheetState, actions: RunGrantActions, copy: RunGrantCopy) {
    val view = state.view
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            view == null && state.isLoading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                AdaptiveCircularProgressIndicator()
            }
            view == null -> {
                Text(
                    text = stringResource(
                        if (state.loadFailed) Res.string.run_grant_load_error else Res.string.run_grant_error,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                AdaptiveOutlinedButton(onClick = actions.onReload) { Text(stringResource(Res.string.run_grant_retry)) }
            }
            else -> {
                ConsentStatusRow(view.state, copy)
                view.expiresAtMs?.let { ms ->
                    Text(
                        text = stringResource(Res.string.run_grant_deadline, ms.asConsentDeadline(LocalDateTimeFormat.current)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (view.revision == null) RequiredNotice(view, copy)
                val choice = state.choice
                when {
                    !state.grantChoices -> view.targets.forEach { ConsentTargetCard(it) }
                    state.showsConfirm && choice != null -> GrantToolsChoice(
                        view = view,
                        choice = choice,
                        enabled = !state.isWriting,
                        onChange = actions.onChoiceChange,
                    )
                    else -> GrantToolsSummary(view)
                }
                if (state.showsConfirm) {
                    AdaptiveOutlinedTextField(
                        value = state.hoursShown,
                        onValueChange = actions.onHoursChange,
                        label = { Text(stringResource(Res.string.run_grant_hours)) },
                        supportingText = state.maxLifetimeHours?.let { max ->
                            { Text(stringResource(Res.string.run_grant_hours_range, max)) }
                        },
                        isError = state.validHours == null,
                        singleLine = true,
                        enabled = !state.isWriting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AdaptiveButton(
                        onClick = actions.onConfirm,
                        enabled = state.canSubmitConfirm,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(Res.string.run_grant_confirm)) }
                }
                if (state.showsRevoke) {
                    AdaptiveOutlinedButton(
                        onClick = actions.onRevoke,
                        enabled = !state.isWriting && !state.isLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(Res.string.run_grant_revoke)) }
                }
            }
        }
    }
}

@Composable
private fun ConsentStatusRow(consentState: String, copy: RunGrantCopy) {
    val colors = statusColors()
    val (label, color) = when (consentState) {
        ScheduleMcpConsentState.ACTIVE -> stringResource(Res.string.run_grant_active) to colors.success
        ScheduleMcpConsentState.EXPIRED -> stringResource(Res.string.run_grant_expired) to colors.warning
        ScheduleMcpConsentState.REVOKED -> stringResource(Res.string.run_grant_revoked) to colors.neutral
        ScheduleMcpConsentState.CHANGED -> (copy.changed ?: stringResource(Res.string.run_grant_changed)) to colors.warning
        ScheduleMcpConsentState.UNSUPPORTED ->
            (copy.unsupported ?: stringResource(Res.string.run_grant_unsupported)) to colors.error
        // MISSING, and any state a newer server adds: the safe reading is "not authorized".
        else -> stringResource(Res.string.run_grant_missing) to colors.warning
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusDot(color)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(8.dp).background(color, CircleShape))
}

/** Without a grant: whether the subject's MCP tools are refused now, or from when. */
@Composable
private fun RequiredNotice(view: ScheduleMcpConsentView, copy: RunGrantCopy) {
    val after = view.requireAfterMs
    val text = when {
        view.required -> copy.required ?: return
        after != null -> copy.requiredAfter?.invoke(after.asConsentDeadline(LocalDateTimeFormat.current)) ?: return
        else -> return
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = statusColors().warning)
}

/**
 * One server the offer covers: where it is and how it signs in. [showsSelections] lists which
 * agent selected which tools (the offer before 0.9.0-rc1); [content] follows, for a choice.
 */
@Composable
internal fun ConsentTargetCard(
    target: ScheduledMcpTarget,
    showsSelections: Boolean = true,
    content: @Composable () -> Unit = {},
) {
    val resource = target.resource
    val detail = MaterialTheme.typography.bodySmall
    val detailColor = MaterialTheme.colorScheme.onSurfaceVariant
    AdaptiveCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(resource.serverName, style = MaterialTheme.typography.titleSmall)
            Text(resource.url, style = detail, color = detailColor)
            Text(credentialModeLabel(resource.credentialMode), style = detail, color = detailColor)
            resource.issuer?.let { Text(stringResource(Res.string.run_grant_issuer, it), style = detail, color = detailColor) }
            resource.audience?.let {
                Text(stringResource(Res.string.run_grant_audience, it), style = detail, color = detailColor)
            }
            if (resource.scopes.isNotEmpty()) {
                Text(
                    stringResource(Res.string.run_grant_scopes, resource.scopes.joinToString(", ")),
                    style = detail,
                    color = detailColor,
                )
            }
            if (showsSelections) {
                target.permittedTools.forEach { selection ->
                    Text(
                        stringResource(Res.string.run_grant_tools, selection.agentId, selection.tools.joinToString(", ")),
                        style = detail,
                        color = detailColor,
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun ConsentMessageText(message: ConsentMessage, copy: RunGrantCopy) {
    val (text, color) = when (message) {
        ConsentMessage.CONFIRMED ->
            (copy.confirmed ?: stringResource(Res.string.run_grant_confirmed)) to MaterialTheme.colorScheme.onSurface
        ConsentMessage.REVOKED -> stringResource(Res.string.run_grant_revoked) to MaterialTheme.colorScheme.onSurface
        ConsentMessage.FAILED -> stringResource(Res.string.run_grant_error) to MaterialTheme.colorScheme.error
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}

/** A wire `credentialMode` in words; one a newer server adds shows as itself. */
@Composable
private fun credentialModeLabel(mode: String): String =
    credentialModeResource(mode)?.let { stringResource(it) } ?: mode

private fun credentialModeResource(mode: String): StringResource? = when (mode) {
    ScheduledMcpCredentialMode.STORED_OAUTH -> Res.string.run_grant_mode_stored_oauth
    ScheduledMcpCredentialMode.BROWSER_BEARER -> Res.string.run_grant_mode_browser_bearer
    ScheduledMcpCredentialMode.RENEWABLE_OBO -> Res.string.run_grant_mode_renewable_obo
    ScheduledMcpCredentialMode.RESOURCE_BEARER -> Res.string.run_grant_mode_resource_bearer
    ScheduledMcpCredentialMode.STATIC -> Res.string.run_grant_mode_static
    ScheduledMcpCredentialMode.ANONYMOUS -> Res.string.run_grant_mode_anonymous
    else -> null
}

/**
 * The consent view's `expiresAtMs` is epoch MILLISECONDS, unlike the schedule's ISO stamps that
 * the ISO parser reads, so it goes through an [Instant] rather than the ISO parser.
 */
fun Long.asConsentDeadline(format: ResolvedDateTimeFormat): String =
    format.formatAbsolute(Instant.fromEpochMilliseconds(this))

/** What the last grant write did, shown in the sheet under the controls. */
enum class ConsentMessage { CONFIRMED, REVOKED, FAILED }

/** The open grant sheet for one subject: a schedule, or one agent of an API key. */
@Immutable
data class RunGrantSheetState(
    /** The schedule's id, or the API key and agent the grant is for: a late answer for another is dropped. */
    val subjectId: String,
    val subjectName: String,
    /** USE + CREATE for a schedule, as the confirm route requires; inspecting and revoking need neither. */
    val canConfirm: Boolean,
    /** The server takes the owner's choice of tools (0.9.0-rc1); before, Confirm takes the offer whole. */
    val grantChoices: Boolean = false,
    /**
     * Start the lifetime at the longest the operator allows (web `longest`): for a grant whose subject
     * runs for as long as it exists, like a schedule. Otherwise it starts at one hour.
     */
    val startsAtLongest: Boolean = true,
    /** A new or revoked grant starts with nothing ticked, not the whole agent. */
    val startsEmpty: Boolean = false,
    val view: ScheduleMcpConsentView? = null,
    /** The owner's ticks, from [view]'s offer; set with every view read under [grantChoices]. */
    val choice: GrantChoice? = null,
    val isLoading: Boolean = true,
    /** The view could not be read: the sheet offers Retry. */
    val loadFailed: Boolean = false,
    /** A confirm or revoke is in flight. */
    val isWriting: Boolean = false,
    /** As typed; null until the owner types, which shows [defaultHours]. */
    val hoursText: String? = null,
    val message: ConsentMessage? = null,
) {
    val maxLifetimeHours: Int? get() = view?.offer?.maxLifetimeHours

    val defaultHours: Int
        get() = if (grantChoices && startsAtLongest) maxLifetimeHours ?: DEFAULT_CONSENT_HOURS else DEFAULT_CONSENT_HOURS

    val hoursShown: String get() = hoursText ?: defaultHours.toString()

    /** The typed hours, when they are a whole number the offer allows. */
    val validHours: Int?
        get() {
            val max = maxLifetimeHours ?: return null
            return hoursShown.trim().toIntOrNull()?.takeIf { it in 1..max }
        }

    val showsConfirm: Boolean get() = canConfirm && view?.offer != null

    val canSubmitConfirm: Boolean
        get() = showsConfirm && validHours != null && !isWriting && !isLoading &&
            (!grantChoices || (choice != null && choice.allowsSomething && view != null && !choice.lacksCode(view)))

    /** Web parity: any viewer may revoke a recorded authorization that isn't already revoked. */
    val showsRevoke: Boolean
        get() = view?.revision != null && view.state != ScheduleMcpConsentState.REVOKED

    companion object {
        const val DEFAULT_CONSENT_HOURS = 1
    }
}
