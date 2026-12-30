package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.schedule.ScheduleFrequency
import com.garfiec.librechat.core.ui.components.AdaptiveAssistChip
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.DiscardChangesDialog
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.grant.GrantChoice
import com.garfiec.librechat.core.ui.grant.GrantToolsChoice
import com.garfiec.librechat.feature.schedules.components.frequencyLabel
import com.garfiec.librechat.feature.schedules.components.problemLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_authorize_title
import com.garfiec.librechat.feature.schedules.resources.schedule_authorize_unavailable
import com.garfiec.librechat.feature.schedules.resources.schedule_cadence_preview
import com.garfiec.librechat.feature.schedules.resources.schedule_conflict
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_choose_boundary
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_hours
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_hours_range
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_retry
import com.garfiec.librechat.feature.schedules.resources.schedule_cron_expression
import com.garfiec.librechat.feature.schedules.resources.schedule_cron_hint
import com.garfiec.librechat.feature.schedules.resources.schedule_days
import com.garfiec.librechat.feature.schedules.resources.schedule_editor_edit_title
import com.garfiec.librechat.feature.schedules.resources.schedule_editor_new_title
import com.garfiec.librechat.feature.schedules.resources.schedule_enable
import com.garfiec.librechat.feature.schedules.resources.schedule_load_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_mcp_strict
import com.garfiec.librechat.feature.schedules.resources.schedule_mcp_strict_note
import com.garfiec.librechat.feature.schedules.resources.schedule_minute
import com.garfiec.librechat.feature.schedules.resources.schedule_name
import com.garfiec.librechat.feature.schedules.resources.schedule_project
import com.garfiec.librechat.feature.schedules.resources.schedule_project_needed
import com.garfiec.librechat.feature.schedules.resources.schedule_project_pinned
import com.garfiec.librechat.feature.schedules.resources.schedule_prompt
import com.garfiec.librechat.feature.schedules.resources.schedule_reload
import com.garfiec.librechat.feature.schedules.resources.schedule_repeats
import com.garfiec.librechat.feature.schedules.resources.schedule_save
import com.garfiec.librechat.feature.schedules.resources.schedule_target_cannot
import com.garfiec.librechat.feature.schedules.resources.schedule_target_locked
import com.garfiec.librechat.feature.schedules.resources.schedule_target_this_chat
import com.garfiec.librechat.feature.schedules.resources.schedule_target_this_chat_untitled
import com.garfiec.librechat.feature.schedules.resources.schedule_time
import com.garfiec.librechat.feature.schedules.resources.schedule_timezone
import com.garfiec.librechat.feature.schedules.resources.schedule_tool_access
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_fri
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_mon
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_sat
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_sun
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_thu
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_tue
import com.garfiec.librechat.feature.schedules.resources.schedule_weekday_wed
import com.garfiec.librechat.feature.schedules.viewmodel.EditorAuthorization
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleDraft
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorUiState
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInNeed
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleEditorScreenContent(
    uiState: ScheduleEditorUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onDiscardChanges: () -> Unit,
    onDismissDiscard: () -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onChange: ((ScheduleDraft) -> ScheduleDraft) -> Unit,
    modifier: Modifier = Modifier,
    authorizationActions: AuthorizationActions = AuthorizationActions(),
    /** The schedule's recent runs, under the form of a saved schedule; filled by the stateful screen. */
    recentRuns: @Composable () -> Unit = {},
    signIn: ScheduleSignInUiState = ScheduleSignInUiState(),
    signInActions: ScheduleSignInActions = ScheduleSignInActions(),
) {
    ScheduleSignInDialogs(signIn, signInActions)
    // Only while dirty or saving, so a clean form keeps the predictive-back preview.
    PlatformBackHandler(enabled = uiState.hasUnsavedChanges || uiState.isSaving, onBack = onBack)
    if (uiState.showDiscardConfirm) {
        DiscardChangesDialog(
            onDiscard = onDiscardChanges,
            onDismiss = onDismissDiscard,
        )
    }

    AdaptiveScaffold(
        // The form ends where the keyboard begins, so a focused field low on it scrolls into view.
        modifier = modifier.imePadding(),
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, onBack),
                    title = BarTitle(
                        stringResource(
                            if (uiState.isEditing) {
                                Res.string.schedule_editor_edit_title
                            } else {
                                Res.string.schedule_editor_new_title
                            },
                        ),
                    ),
                    actions = listOf(
                        BarAction.Text(
                            id = "save",
                            label = stringResource(Res.string.schedule_save),
                            compactIcon = BarIcons.Confirm,
                            enabled = uiState.canSave,
                            onClick = onSave,
                        ),
                    ),
                ),
            )
        },
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
    ) { padding ->
        if (uiState.isLoading) {
            LoadingIndicator(Modifier.fillMaxSize().padding(padding))
            return@AdaptiveScaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Both states freeze Save and both are recovered the same way — by re-reading the
            // server's copy, never by re-sending what is on screen.
            if (uiState.hasConflict) {
                BlockedNotice(Res.string.schedule_conflict, onReload = onReload)
            } else if (uiState.loadFailed) {
                BlockedNotice(Res.string.schedule_load_failed, onReload = onReload)
            } else if (signIn.need == ScheduleSignInNeed.MISSING) {
                ScheduleSignInBanner(busy = signIn.busy, onSignIn = { signInActions.signIn(null) })
            }
            EditorBody(
                uiState = uiState,
                onChange = onChange,
                authorizationActions = authorizationActions,
                recentRuns = recentRuns,
            )
            uiState.problem?.let {
                Text(
                    text = problemLabel(it, uiState.limits.minIntervalMinutes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun BlockedNotice(message: StringResource, onReload: () -> Unit) {
    Column {
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        AdaptiveTextButton(onClick = onReload) { Text(stringResource(Res.string.schedule_reload)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorBody(
    uiState: ScheduleEditorUiState,
    onChange: ((ScheduleDraft) -> ScheduleDraft) -> Unit,
    authorizationActions: AuthorizationActions,
    recentRuns: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = uiState.draft
    // Both frozen states, matching `canSave`. With only `hasConflict` here, a failed read leaves
    // every field live over a blank draft and the user fills in the whole form before discovering
    // Save was never going to enable.
    val enabled = !uiState.hasConflict && !uiState.loadFailed

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    AdaptiveOutlinedTextField(
        value = draft.name,
        onValueChange = { value -> onChange { it.copy(name = value) } },
        label = { Text(stringResource(Res.string.schedule_name)) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
    AdaptiveOutlinedTextField(
        value = draft.prompt,
        onValueChange = { value -> onChange { it.copy(prompt = value) } },
        label = { Text(stringResource(Res.string.schedule_prompt)) },
        minLines = 3,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )

    LabelledPicker(
        label = stringResource(Res.string.schedule_agent),
        selectedLabel = uiState.agents.firstOrNull { it.id == draft.agentId }?.name ?: draft.agentId,
        options = uiState.agents.map { it.id to it.name },
        enabled = enabled && !uiState.isFixedTarget,
        onSelect = { id -> onChange { it.copy(agentId = id) } },
    )
    val inConversation = uiState.inConversation
    when {
        inConversation != null && !inConversation.available -> Text(
            text = stringResource(Res.string.schedule_target_cannot),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        inConversation != null -> Text(
            text = inConversation.title?.takeIf { it.isNotBlank() }
                ?.let { stringResource(Res.string.schedule_target_this_chat, it) }
                ?: stringResource(Res.string.schedule_target_this_chat_untitled),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        uiState.isFixedTarget -> Text(
            text = stringResource(Res.string.schedule_target_locked),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Text(stringResource(Res.string.schedule_repeats), style = MaterialTheme.typography.labelLarge)
    // FlowRow, not Row: the five labels need roughly 450dp and a Row measures the overflow — here
    // the last chip, "Custom (cron)" — at zero width, which took the whole cron cadence off every
    // phone-sized screen without rendering anything to notice.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        (ScheduleFrequency.STRUCTURED + ScheduleFrequency.CRON).forEach { frequency ->
            AdaptiveFilterChip(
                selected = draft.frequency == frequency,
                onClick = { onChange { it.copy(frequency = frequency) } },
                label = { Text(frequencyLabel(frequency)) },
                enabled = enabled,
            )
        }
    }

    if (draft.isCron) {
        AdaptiveOutlinedTextField(
            value = draft.cronExpression,
            onValueChange = { value -> onChange { it.copy(cronExpression = value) } },
            label = { Text(stringResource(Res.string.schedule_cron_expression)) },
            supportingText = { Text(stringResource(Res.string.schedule_cron_hint)) },
            singleLine = true,
            keyboardOptions = VerbatimKeyboardOptions,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Raw text, so the field can be cleared and retyped. The draft turns an
            // unparseable value into a problem rather than substituting a default.
            AdaptiveOutlinedTextField(
                value = draft.hourText,
                onValueChange = { value -> onChange { it.copy(hourText = value) } },
                label = { Text(stringResource(Res.string.schedule_time)) },
                singleLine = true,
                enabled = enabled && draft.frequency != ScheduleFrequency.HOURLY,
                modifier = Modifier.weight(1f),
            )
            AdaptiveOutlinedTextField(
                value = draft.minuteText,
                onValueChange = { value -> onChange { it.copy(minuteText = value) } },
                label = { Text(stringResource(Res.string.schedule_minute)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f),
            )
        }
        if (draft.frequency == ScheduleFrequency.WEEKLY) {
            Text(stringResource(Res.string.schedule_days), style = MaterialTheme.typography.labelLarge)
            WeekdayChips(
                selected = draft.daysOfWeek,
                enabled = enabled,
                onToggle = { index ->
                    onChange {
                        val next = if (index in it.daysOfWeek) {
                            it.daysOfWeek - index
                        } else {
                            it.daysOfWeek + index
                        }
                        it.copy(daysOfWeek = next)
                    }
                },
            )
        }
    }

    Text(
        text = stringResource(Res.string.schedule_cadence_preview, uiState.cadencePreview),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    AdaptiveOutlinedTextField(
        value = draft.timezone,
        onValueChange = { value -> onChange { it.copy(timezone = value) } },
        label = { Text(stringResource(Res.string.schedule_timezone)) },
        singleLine = true,
        keyboardOptions = VerbatimKeyboardOptions,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )

    when {
        !uiState.showsProjectField -> Unit
        // The operator pins the destination and the server ignores any choice sent, so no picker
        // is offered — showing one would imply a decision the user does not have.
        uiState.isProjectPinned -> Text(
            text = stringResource(Res.string.schedule_project_pinned),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        uiState.needsAProjectToExist -> Text(
            text = stringResource(Res.string.schedule_project_needed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        else -> LabelledPicker(
            label = stringResource(Res.string.schedule_project),
            selectedLabel = uiState.projects.firstOrNull { it.id == draft.chatProjectId }?.name.orEmpty(),
            options = uiState.projects.map { it.id to it.name },
            enabled = enabled && !uiState.isFixedTarget,
            onSelect = { id -> onChange { it.copy(chatProjectId = id) } },
        )
    }

    if (uiState.offersMcpStrict || uiState.authorization != null) {
        Text(stringResource(Res.string.schedule_tool_access), style = MaterialTheme.typography.labelLarge)
    }
    if (uiState.offersMcpStrict) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(stringResource(Res.string.schedule_mcp_strict))
                Text(
                    text = stringResource(Res.string.schedule_mcp_strict_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AdaptiveSwitch(
                checked = draft.mcpStrict,
                onCheckedChange = { value -> onChange { it.copy(mcpStrict = value) } },
                enabled = enabled,
            )
        }
    }
    uiState.authorization?.let { AuthorizeSection(it, enabled = enabled && !uiState.isSaving, actions = authorizationActions) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.schedule_enable), modifier = Modifier.weight(1f))
        AdaptiveSwitch(
            checked = draft.enabled,
            onCheckedChange = { value -> onChange { it.copy(enabled = value) } },
            enabled = enabled,
        )
    }
    recentRuns()
    Spacer(Modifier.height(24.dp))
    }
}

/** What the editor's authorization section asks of its owner. */
class AuthorizationActions(
    val onChoiceChange: (GrantChoice) -> Unit = {},
    val onHoursChange: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** What the schedule may use while its owner is away, chosen with the save (web `Authorize`). */
@Composable
private fun AuthorizeSection(authorization: EditorAuthorization, enabled: Boolean, actions: AuthorizationActions) {
    val view = authorization.view
    val choice = authorization.choice
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            authorization.isLoading -> AdaptiveCircularProgressIndicator()
            authorization.loadFailed -> {
                Text(
                    text = stringResource(Res.string.schedule_authorize_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AdaptiveTextButton(onClick = actions.onRetry) { Text(stringResource(Res.string.schedule_consent_retry)) }
            }
            view?.offer != null && choice != null -> {
                Text(stringResource(Res.string.schedule_authorize_title), style = MaterialTheme.typography.labelLarge)
                Text(
                    text = stringResource(Res.string.schedule_consent_choose_boundary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GrantToolsChoice(view = view, choice = choice, enabled = enabled, onChange = actions.onChoiceChange)
                AdaptiveOutlinedTextField(
                    value = authorization.hoursShown,
                    onValueChange = actions.onHoursChange,
                    label = { Text(stringResource(Res.string.schedule_consent_hours)) },
                    supportingText = authorization.maxLifetimeHours?.let { max ->
                        { Text(stringResource(Res.string.schedule_consent_hours_range, max)) }
                    },
                    isError = authorization.validHours == null,
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun LabelledPicker(
    label: String,
    selectedLabel: String,
    options: List<Pair<String, String>>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            AdaptiveAssistChip(
                onClick = { expanded = true },
                label = { Text(selectedLabel.ifBlank { "—" }) },
                enabled = enabled && options.isNotEmpty(),
            )
            AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (id, name) ->
                    AdaptiveDropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            expanded = false
                            onSelect(id)
                        },
                    )
                }
            }
        }
    }
}

/** One chip per weekday; [selected] and [onToggle] use cron's day numbers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeekdayChips(
    selected: Set<Int>,
    enabled: Boolean,
    onToggle: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        WEEKDAY_LABELS.forEachIndexed { index, label ->
            AdaptiveFilterChip(
                selected = index in selected,
                onClick = { onToggle(index) },
                label = { Text(stringResource(label)) },
                enabled = enabled,
            )
        }
    }
}

/** Sunday-first, matching cron's own day numbering (0 = Sunday). */
private val WEEKDAY_LABELS = listOf(
    Res.string.schedule_weekday_sun,
    Res.string.schedule_weekday_mon,
    Res.string.schedule_weekday_tue,
    Res.string.schedule_weekday_wed,
    Res.string.schedule_weekday_thu,
    Res.string.schedule_weekday_fri,
    Res.string.schedule_weekday_sat,
)
