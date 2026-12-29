package com.garfiec.librechat.core.ui.components.marketplace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishError
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishState
import com.garfiec.librechat.core.model.marketplace.PublishDraft
import com.garfiec.librechat.core.model.marketplace.PublishOutcome
import com.garfiec.librechat.core.model.marketplace.PublishSharing
import com.garfiec.librechat.core.model.marketplace.PublishStep
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarMenuItem
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.marketplace_already_listed
import com.garfiec.librechat.core.ui.resources.marketplace_audience_timing
import com.garfiec.librechat.core.ui.resources.marketplace_back
import com.garfiec.librechat.core.ui.resources.marketplace_capabilities
import com.garfiec.librechat.core.ui.resources.marketplace_category
import com.garfiec.librechat.core.ui.resources.marketplace_changelog_optional
import com.garfiec.librechat.core.ui.resources.marketplace_close
import com.garfiec.librechat.core.ui.resources.marketplace_error_blocked
import com.garfiec.librechat.core.ui.resources.marketplace_error_generic
import com.garfiec.librechat.core.ui.resources.marketplace_error_kind
import com.garfiec.librechat.core.ui.resources.marketplace_error_name
import com.garfiec.librechat.core.ui.resources.marketplace_error_no_access
import com.garfiec.librechat.core.ui.resources.marketplace_error_preview_changed
import com.garfiec.librechat.core.ui.resources.marketplace_error_publish_limit
import com.garfiec.librechat.core.ui.resources.marketplace_error_secret
import com.garfiec.librechat.core.ui.resources.marketplace_error_server_check
import com.garfiec.librechat.core.ui.resources.marketplace_error_source
import com.garfiec.librechat.core.ui.resources.marketplace_field_name
import com.garfiec.librechat.core.ui.resources.marketplace_files_preview
import com.garfiec.librechat.core.ui.resources.marketplace_next
import com.garfiec.librechat.core.ui.resources.marketplace_publish
import com.garfiec.librechat.core.ui.resources.marketplace_publish_info
import com.garfiec.librechat.core.ui.resources.marketplace_publish_version
import com.garfiec.librechat.core.ui.resources.marketplace_result_pending
import com.garfiec.librechat.core.ui.resources.marketplace_result_private
import com.garfiec.librechat.core.ui.resources.marketplace_result_published
import com.garfiec.librechat.core.ui.resources.marketplace_result_version_pending
import com.garfiec.librechat.core.ui.resources.marketplace_result_version_published
import com.garfiec.librechat.core.ui.resources.marketplace_retry_preview
import com.garfiec.librechat.core.ui.resources.marketplace_share_failed
import com.garfiec.librechat.core.ui.resources.marketplace_shared_tenant
import com.garfiec.librechat.core.ui.resources.marketplace_step_audience
import com.garfiec.librechat.core.ui.resources.marketplace_step_details
import com.garfiec.librechat.core.ui.resources.marketplace_step_review
import com.garfiec.librechat.core.ui.resources.marketplace_step_review_version
import com.garfiec.librechat.core.ui.resources.marketplace_submit_listing
import com.garfiec.librechat.core.ui.resources.marketplace_submit_version
import com.garfiec.librechat.core.ui.resources.marketplace_summary
import com.garfiec.librechat.core.ui.resources.marketplace_tags
import com.garfiec.librechat.core.ui.resources.marketplace_tags_hint
import com.garfiec.librechat.core.ui.resources.marketplace_tags_invalid
import com.garfiec.librechat.core.ui.resources.marketplace_tenant_after_approval
import com.garfiec.librechat.core.ui.resources.marketplace_visibility_label
import com.garfiec.librechat.core.ui.resources.marketplace_visibility_private
import com.garfiec.librechat.core.ui.resources.marketplace_visibility_private_desc
import com.garfiec.librechat.core.ui.resources.marketplace_visibility_tenant
import com.garfiec.librechat.core.ui.resources.marketplace_visibility_tenant_desc
import com.garfiec.librechat.core.ui.resources.marketplace_warnings_ack
import com.garfiec.librechat.core.ui.resources.marketplace_warnings_body
import com.garfiec.librechat.core.ui.resources.marketplace_warnings_title
import com.garfiec.librechat.core.ui.theme.statusColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the publish sheet reports; each call goes to `:core:data` `MarketplacePublishController`. */
@Immutable
class MarketplacePublishActions(
    val onDraftChange: (PublishDraft) -> Unit,
    val onNext: () -> Unit,
    val onBack: () -> Unit,
    val onAcknowledge: (Boolean) -> Unit,
    val onEveryone: (Boolean) -> Unit,
    val onRetryPreview: () -> Unit,
    val onDismiss: () -> Unit,
) {
    companion object {
        val None = MarketplacePublishActions({}, {}, {}, {}, {}, {}, {})
    }
}

/** The "Publish to marketplace" item of a resource's ⋮ menu; it opens [MarketplacePublishSheet]. */
@Composable
fun marketplacePublishMenuItem(onClick: () -> Unit): BarMenuItem = BarMenuItem(
    id = "publish_marketplace",
    label = stringResource(Res.string.marketplace_publish),
    icon = BarIcons.Publish,
    onClick = onClick,
)

/** The "Publish to marketplace" sheet; draws nothing while [state] is hidden. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketplacePublishSheet(state: MarketplacePublishState, actions: MarketplacePublishActions) {
    val open = state as? MarketplacePublishState.Open ?: return
    AdaptiveModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.clearFocusOnTap(),
        dragHandle = { LowProfileDragHandle() },
    ) {
        MarketplacePublishContent(open, actions)
    }
}

@Composable
internal fun MarketplacePublishContent(state: MarketplacePublishState.Open, actions: MarketplacePublishActions) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(stepTitle(state)),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when (state.step) {
            PublishStep.DETAILS -> DetailsStep(state.draft, actions)
            PublishStep.REVIEW -> ReviewStep(state, actions)
            PublishStep.AUDIENCE -> AudienceStep(state.everyone, actions)
            PublishStep.DONE -> DoneStep(state)
        }
        state.error?.let { ErrorText(stringResource(errorText(it))) }
        Buttons(state, actions)
    }
}

@Composable
private fun DetailsStep(draft: PublishDraft, actions: MarketplacePublishActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(Res.string.marketplace_publish_info),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AdaptiveOutlinedTextField(
            value = draft.name,
            onValueChange = { actions.onDraftChange(draft.copy(name = it.take(MAX_NAME))) },
            label = { Text(stringResource(Res.string.marketplace_field_name)) },
            singleLine = true,
            isError = draft.nameInvalid,
            modifier = Modifier.fillMaxWidth(),
        )
        AdaptiveOutlinedTextField(
            value = draft.summary,
            onValueChange = { actions.onDraftChange(draft.copy(summary = it.take(MAX_SUMMARY))) },
            label = { Text(stringResource(Res.string.marketplace_summary)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        AdaptiveOutlinedTextField(
            value = draft.category,
            onValueChange = { actions.onDraftChange(draft.copy(category = it.take(MAX_CATEGORY))) },
            label = { Text(stringResource(Res.string.marketplace_category)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        AdaptiveOutlinedTextField(
            value = draft.tags,
            onValueChange = { actions.onDraftChange(draft.copy(tags = it)) },
            label = { Text(stringResource(Res.string.marketplace_tags)) },
            singleLine = true,
            isError = draft.tagsInvalid,
            supportingText = {
                Text(
                    stringResource(
                        if (draft.tagsInvalid) Res.string.marketplace_tags_invalid else Res.string.marketplace_tags_hint,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ReviewStep(state: MarketplacePublishState.Open, actions: MarketplacePublishActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.versionMode) {
            Text(stringResource(Res.string.marketplace_already_listed), style = MaterialTheme.typography.bodyMedium)
            AdaptiveOutlinedTextField(
                value = state.draft.changelog,
                onValueChange = { actions.onDraftChange(state.draft.copy(changelog = it.take(MAX_CHANGELOG))) },
                label = { Text(stringResource(Res.string.marketplace_changelog_optional)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val preview = state.preview
        val previewError = state.previewError
        when {
            previewError != null -> {
                ErrorText(stringResource(errorText(previewError)))
                state.findings.forEach { Text("${it.path} (${it.rule})", style = MaterialTheme.typography.bodySmall) }
                AdaptiveOutlinedButton(onClick = actions.onRetryPreview) {
                    Text(stringResource(Res.string.marketplace_retry_preview))
                }
            }
            preview == null -> AdaptiveCircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            else -> {
                Text(stringResource(Res.string.marketplace_capabilities), style = MaterialTheme.typography.titleSmall)
                MarketplaceCapabilities(preview.capabilities)
                if (preview.files.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.marketplace_files_preview, preview.files.size),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    preview.files.forEach { Text(it.path, style = MaterialTheme.typography.bodySmall) }
                }
                if (state.warned) Warnings(state, actions)
            }
        }
    }
}

@Composable
private fun Warnings(state: MarketplacePublishState.Open, actions: MarketplacePublishActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Res.string.marketplace_warnings_title),
            style = MaterialTheme.typography.titleSmall,
            color = statusColors().warning,
        )
        Text(stringResource(Res.string.marketplace_warnings_body), style = MaterialTheme.typography.bodyMedium)
        state.preview?.warnings?.forEach { Text("${it.path} (${it.rule})", style = MaterialTheme.typography.bodySmall) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = state.acknowledged,
                role = Role.Checkbox,
                onValueChange = actions.onAcknowledge,
            ),
        ) {
            AdaptiveCheckbox(checked = state.acknowledged, onCheckedChange = null)
            Text(stringResource(Res.string.marketplace_warnings_ack), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AudienceStep(everyone: Boolean, actions: MarketplacePublishActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.marketplace_visibility_label), style = MaterialTheme.typography.titleSmall)
        AudienceOption(
            selected = !everyone,
            title = Res.string.marketplace_visibility_private,
            description = Res.string.marketplace_visibility_private_desc,
            onClick = { actions.onEveryone(false) },
        )
        AudienceOption(
            selected = everyone,
            title = Res.string.marketplace_visibility_tenant,
            description = Res.string.marketplace_visibility_tenant_desc,
            onClick = { actions.onEveryone(true) },
        )
        Text(
            stringResource(Res.string.marketplace_audience_timing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AudienceOption(selected: Boolean, title: StringResource, description: StringResource, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        AdaptiveRadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DoneStep(state: MarketplacePublishState.Open) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        state.outcome?.let { Text(stringResource(outcomeText(it)), style = MaterialTheme.typography.bodyLarge) }
        when (state.sharing) {
            PublishSharing.PENDING -> AdaptiveCircularProgressIndicator()
            PublishSharing.APPLIED -> Text(stringResource(Res.string.marketplace_shared_tenant))
            PublishSharing.FAILED -> ErrorText(stringResource(Res.string.marketplace_share_failed))
            PublishSharing.AFTER_APPROVAL -> Text(stringResource(Res.string.marketplace_tenant_after_approval))
            PublishSharing.NONE -> Unit
        }
    }
}

@Composable
private fun Buttons(state: MarketplacePublishState.Open, actions: MarketplacePublishActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (state.step == PublishStep.DONE) {
            AdaptiveButton(onClick = actions.onDismiss) { Text(stringResource(Res.string.marketplace_close)) }
            return@Row
        }
        if (state.step != PublishStep.DETAILS) {
            AdaptiveTextButton(onClick = actions.onBack, enabled = !state.busy) {
                Text(stringResource(Res.string.marketplace_back))
            }
        }
        val submits = state.step == PublishStep.AUDIENCE || (state.step == PublishStep.REVIEW && state.reviewPublishes)
        val label = when {
            !submits -> Res.string.marketplace_next
            state.versionMode -> Res.string.marketplace_submit_version
            else -> Res.string.marketplace_submit_listing
        }
        AdaptiveButton(onClick = actions.onNext, enabled = state.canContinue, loading = state.busy) {
            Text(stringResource(label))
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun stepTitle(state: MarketplacePublishState.Open): StringResource = when (state.step) {
    PublishStep.DETAILS -> Res.string.marketplace_step_details
    PublishStep.REVIEW -> if (state.versionMode) Res.string.marketplace_step_review_version else Res.string.marketplace_step_review
    PublishStep.AUDIENCE -> Res.string.marketplace_step_audience
    PublishStep.DONE -> if (state.versionMode) Res.string.marketplace_publish_version else Res.string.marketplace_publish
}

private fun outcomeText(outcome: PublishOutcome): StringResource = when (outcome) {
    PublishOutcome.PENDING_REVIEW -> Res.string.marketplace_result_pending
    PublishOutcome.PUBLISHED -> Res.string.marketplace_result_published
    PublishOutcome.PUBLISHED_PRIVATE -> Res.string.marketplace_result_private
    PublishOutcome.VERSION_PUBLISHED -> Res.string.marketplace_result_version_published
    PublishOutcome.VERSION_PENDING -> Res.string.marketplace_result_version_pending
}

private fun errorText(error: MarketplacePublishError): StringResource = when (error) {
    MarketplacePublishError.GENERIC -> Res.string.marketplace_error_generic
    MarketplacePublishError.SECRET -> Res.string.marketplace_error_secret
    MarketplacePublishError.BLOCKED -> Res.string.marketplace_error_blocked
    MarketplacePublishError.LIMIT -> Res.string.marketplace_error_publish_limit
    MarketplacePublishError.NAME_RESERVED -> Res.string.marketplace_error_name
    MarketplacePublishError.KIND_DISABLED -> Res.string.marketplace_error_kind
    MarketplacePublishError.SOURCE_UNAVAILABLE -> Res.string.marketplace_error_source
    MarketplacePublishError.NO_ACCESS -> Res.string.marketplace_error_no_access
    MarketplacePublishError.PREVIEW_CHANGED -> Res.string.marketplace_error_preview_changed
    MarketplacePublishError.SERVER_CHECK -> Res.string.marketplace_error_server_check
}

private const val MAX_NAME = 128
private const val MAX_SUMMARY = 512
private const val MAX_CATEGORY = 64
private const val MAX_CHANGELOG = 4000
