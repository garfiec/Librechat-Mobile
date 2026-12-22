package com.garfiec.librechat.feature.agents.marketplace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.marketplace.InstallState
import com.garfiec.librechat.core.model.marketplace.ListingState
import com.garfiec.librechat.core.model.marketplace.RequirementState
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.marketplace.MarketplaceCapabilities
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.resources.agents_retry
import com.garfiec.librechat.feature.agents.resources.cd_back
import com.garfiec.librechat.feature.agents.resources.listing_blocked
import com.garfiec.librechat.feature.agents.resources.listing_cancel
import com.garfiec.librechat.feature.agents.resources.listing_capabilities
import com.garfiec.librechat.feature.agents.resources.listing_check_status
import com.garfiec.librechat.feature.agents.resources.listing_delete_copy
import com.garfiec.librechat.feature.agents.resources.listing_dep_installable
import com.garfiec.librechat.feature.agents.resources.listing_dep_installed
import com.garfiec.librechat.feature.agents.resources.listing_dep_min
import com.garfiec.librechat.feature.agents.resources.listing_dep_unavailable
import com.garfiec.librechat.feature.agents.resources.listing_error_conflict
import com.garfiec.librechat.feature.agents.resources.listing_error_dependency
import com.garfiec.librechat.feature.agents.resources.listing_error_disabled
import com.garfiec.librechat.feature.agents.resources.listing_error_forbidden
import com.garfiec.librechat.feature.agents.resources.listing_error_generic
import com.garfiec.librechat.feature.agents.resources.listing_error_name_conflict
import com.garfiec.librechat.feature.agents.resources.listing_error_not_published
import com.garfiec.librechat.feature.agents.resources.listing_error_removed
import com.garfiec.librechat.feature.agents.resources.listing_error_server
import com.garfiec.librechat.feature.agents.resources.listing_error_version_changed
import com.garfiec.librechat.feature.agents.resources.listing_install
import com.garfiec.librechat.feature.agents.resources.listing_install_slow
import com.garfiec.librechat.feature.agents.resources.listing_install_state_disabled
import com.garfiec.librechat.feature.agents.resources.listing_install_state_failed
import com.garfiec.librechat.feature.agents.resources.listing_install_state_orphaned
import com.garfiec.librechat.feature.agents.resources.listing_install_state_pending
import com.garfiec.librechat.feature.agents.resources.listing_installed_version
import com.garfiec.librechat.feature.agents.resources.listing_needs_auth
import com.garfiec.librechat.feature.agents.resources.listing_no_version
import com.garfiec.librechat.feature.agents.resources.listing_not_found
import com.garfiec.librechat.feature.agents.resources.listing_relist
import com.garfiec.librechat.feature.agents.resources.listing_relisted
import com.garfiec.librechat.feature.agents.resources.listing_removed_reason
import com.garfiec.librechat.feature.agents.resources.listing_requires
import com.garfiec.librechat.feature.agents.resources.listing_tags
import com.garfiec.librechat.feature.agents.resources.listing_third_party
import com.garfiec.librechat.feature.agents.resources.listing_title_install
import com.garfiec.librechat.feature.agents.resources.listing_title_uninstall
import com.garfiec.librechat.feature.agents.resources.listing_title_unlist
import com.garfiec.librechat.feature.agents.resources.listing_title_update
import com.garfiec.librechat.feature.agents.resources.listing_uninstall
import com.garfiec.librechat.feature.agents.resources.listing_uninstall_copy
import com.garfiec.librechat.feature.agents.resources.listing_uninstall_kept
import com.garfiec.librechat.feature.agents.resources.listing_uninstalled
import com.garfiec.librechat.feature.agents.resources.listing_unlist
import com.garfiec.librechat.feature.agents.resources.listing_unlist_body
import com.garfiec.librechat.feature.agents.resources.listing_unlisted
import com.garfiec.librechat.feature.agents.resources.listing_update
import com.garfiec.librechat.feature.agents.resources.listing_version_n
import com.garfiec.librechat.feature.agents.resources.listing_versions
import com.garfiec.librechat.feature.agents.resources.listings_by
import com.garfiec.librechat.feature.agents.resources.listings_installs
import com.garfiec.librechat.feature.agents.resources.listings_load_failed
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One Marketplace v2 listing: its card, what it can do, its versions, and install actions. */
@Composable
fun ListingDetailContent(state: ListingDetailUiState, actions: ListingDetailActions, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val currentActions by rememberUpdatedState(actions)
    val noticeText = state.notice?.let { stringResource(noticeLabel(it)) }
    LaunchedEffect(state.notice) {
        val text = noticeText ?: return@LaunchedEffect
        currentActions.onNoticeShown()
        snackbar.showSnackbar(text)
    }
    AdaptiveScaffold(
        modifier = modifier,
        snackbarHost = { AdaptiveSnackbarHost(snackbar) },
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), actions.onBack),
                    title = BarTitle(state.name),
                ),
            )
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                state.loading && state.name.isEmpty() -> AdaptiveCircularProgressIndicator(Modifier.align(Alignment.Center))
                state.failed -> EmptyState(
                    title = stringResource(if (state.notFound) Res.string.listing_not_found else Res.string.listings_load_failed),
                    icon = Icons.Default.CloudOff,
                    action = if (state.notFound) {
                        null
                    } else {
                        { AdaptiveButton(onClick = actions.onRetry) { Text(stringResource(Res.string.agents_retry)) } }
                    },
                )
                else -> Body(state, actions)
            }
        }
    }
    state.confirm?.let { ConfirmDialog(it, state, actions) }
}

@Composable
private fun Body(state: ListingDetailUiState, actions: ListingDetailActions) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(state)
        InstallSection(state, actions)
        state.error?.let {
            Text(stringResource(errorLabel(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (state.version == null) {
            Text(stringResource(Res.string.listing_no_version), style = MaterialTheme.typography.bodyMedium)
        } else {
            SectionTitle(Res.string.listing_capabilities)
            MarketplaceCapabilities(state.capabilities)
        }
        if (state.requirements.isNotEmpty()) {
            SectionTitle(Res.string.listing_requires)
            state.requirements.forEach { req ->
                Text(
                    "${req.name} · ${stringResource(Res.string.listing_dep_min, req.minVersion)} · " +
                        stringResource(requirementLabel(req.state)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (state.tags.isNotEmpty()) {
            SectionTitle(Res.string.listing_tags)
            Text(state.tags.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.versions.isNotEmpty()) {
            SectionTitle(Res.string.listing_versions)
            state.versions.forEach { version ->
                Column {
                    Text(stringResource(Res.string.listing_version_n, version.version), style = MaterialTheme.typography.labelLarge)
                    version.changelog?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

@Composable
private fun Header(state: ListingDetailUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.summary.isNotBlank()) Text(state.summary, style = MaterialTheme.typography.bodyLarge)
        val meta = buildList {
            state.kind?.let { add(stringResource(kindLabel(it))) }
            state.author?.takeIf { it.isNotBlank() }?.let { add(stringResource(Res.string.listings_by, it)) }
            add(pluralStringResource(Res.plurals.listings_installs, state.installs, state.installs))
            state.version?.let { add(stringResource(Res.string.listing_version_n, it)) }
            if (state.mine) stateLabel(state.state)?.let { add(stringResource(it)) }
        }
        Text(
            meta.joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.removalReason?.let {
            Text(stringResource(Res.string.listing_removed_reason, it), color = MaterialTheme.colorScheme.error)
        }
        if (!state.mine) {
            Text(
                stringResource(Res.string.listing_third_party),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InstallSection(state: ListingDetailUiState, actions: ListingDetailActions) {
    val install = state.install
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        installStatus(install)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        if (install.installed && install.version != null && install.state == InstallState.ACTIVE) {
            Text(stringResource(Res.string.listing_installed_version, install.version), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.blocked && !install.installed) {
            Text(stringResource(Res.string.listing_blocked), color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pending = install.state == InstallState.PENDING
            if (!install.installed && state.version != null) {
                AdaptiveButton(
                    onClick = { actions.onConfirm(ListingConfirm.INSTALL) },
                    enabled = !state.busy && !state.blocked && !pending,
                    loading = state.busy || (pending && !install.slow),
                ) { Text(stringResource(Res.string.listing_install)) }
            }
            if (install.installed && install.updateAvailable && state.version != null) {
                AdaptiveButton(
                    onClick = { actions.onConfirm(ListingConfirm.UPDATE) },
                    enabled = !state.busy && !state.blocked,
                ) { Text(stringResource(Res.string.listing_update)) }
            }
            if (install.installed || pending) {
                AdaptiveOutlinedButton(onClick = { actions.onConfirm(ListingConfirm.UNINSTALL) }, enabled = !state.busy) {
                    Text(stringResource(Res.string.listing_uninstall))
                }
            }
            if (pending && install.slow) {
                AdaptiveTextButton(onClick = actions.onCheckStatus) { Text(stringResource(Res.string.listing_check_status)) }
            }
        }
        OwnerActions(state, actions)
    }
}

@Composable
private fun OwnerActions(state: ListingDetailUiState, actions: ListingDetailActions) {
    if (!state.mine) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.state == ListingState.PUBLISHED) {
            AdaptiveOutlinedButton(onClick = { actions.onConfirm(ListingConfirm.UNLIST) }, enabled = !state.busy) {
                Text(stringResource(Res.string.listing_unlist))
            }
        }
        if (state.canRelist) {
            AdaptiveOutlinedButton(onClick = actions.onRelist, enabled = !state.busy) {
                Text(stringResource(Res.string.listing_relist))
            }
        }
    }
}

@Composable
private fun ConfirmDialog(which: ListingConfirm, state: ListingDetailUiState, actions: ListingDetailActions) {
    val version = state.version ?: 0
    val title = when (which) {
        ListingConfirm.INSTALL -> stringResource(Res.string.listing_title_install, state.name, version)
        ListingConfirm.UPDATE -> stringResource(Res.string.listing_title_update, state.name, version)
        ListingConfirm.UNINSTALL -> stringResource(Res.string.listing_title_uninstall, state.name)
        ListingConfirm.UNLIST -> stringResource(Res.string.listing_title_unlist, state.name)
    }
    val confirmLabel = when (which) {
        ListingConfirm.INSTALL -> Res.string.listing_install
        ListingConfirm.UPDATE -> Res.string.listing_update
        ListingConfirm.UNINSTALL -> Res.string.listing_uninstall
        ListingConfirm.UNLIST -> Res.string.listing_unlist
    }
    AdaptiveAlertDialog(
        onDismissRequest = actions.onDismissConfirm,
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        text = { ConfirmBody(which, state, actions) },
        confirmButton = { AdaptiveTextButton(onClick = actions.onRun) { Text(stringResource(confirmLabel)) } },
        dismissButton = {
            AdaptiveTextButton(onClick = actions.onDismissConfirm) { Text(stringResource(Res.string.listing_cancel)) }
        },
    )
}

@Composable
private fun ConfirmBody(which: ListingConfirm, state: ListingDetailUiState, actions: ListingDetailActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (which) {
            ListingConfirm.INSTALL, ListingConfirm.UPDATE -> {
                Text(stringResource(Res.string.listing_third_party))
                MarketplaceCapabilities(state.capabilities)
            }
            ListingConfirm.UNINSTALL -> {
                Text(stringResource(Res.string.listing_uninstall_copy))
                if (state.keepsCopy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(
                            value = state.deleteCopy,
                            role = Role.Checkbox,
                            onValueChange = actions.onDeleteCopy,
                        ),
                    ) {
                        AdaptiveCheckbox(checked = state.deleteCopy, onCheckedChange = null)
                        Text(stringResource(Res.string.listing_delete_copy))
                    }
                }
            }
            ListingConfirm.UNLIST -> Text(stringResource(Res.string.listing_unlist_body))
        }
    }
}

@Composable
private fun SectionTitle(label: StringResource) {
    Text(stringResource(label), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
}

private fun installStatus(install: InstallView): StringResource? = when (install.state) {
    InstallState.PENDING -> if (install.slow) Res.string.listing_install_slow else Res.string.listing_install_state_pending
    InstallState.FAILED -> Res.string.listing_install_state_failed
    InstallState.ORPHANED -> Res.string.listing_install_state_orphaned
    InstallState.DISABLED -> Res.string.listing_install_state_disabled
    InstallState.NEEDS_AUTH -> Res.string.listing_needs_auth
    else -> null
}

private fun requirementLabel(state: String): StringResource = when (state) {
    RequirementState.INSTALLED -> Res.string.listing_dep_installed
    RequirementState.INSTALLABLE -> Res.string.listing_dep_installable
    else -> Res.string.listing_dep_unavailable
}

private fun noticeLabel(notice: ListingNotice): StringResource = when (notice) {
    ListingNotice.UNINSTALLED -> Res.string.listing_uninstalled
    ListingNotice.COPY_KEPT -> Res.string.listing_uninstall_kept
    ListingNotice.UNLISTED -> Res.string.listing_unlisted
    ListingNotice.RELISTED -> Res.string.listing_relisted
}

private fun errorLabel(error: ListingActionError): StringResource = when (error) {
    ListingActionError.GENERIC -> Res.string.listing_error_generic
    ListingActionError.CONFLICT -> Res.string.listing_error_conflict
    ListingActionError.DEPENDENCY -> Res.string.listing_error_dependency
    ListingActionError.NAME_CONFLICT -> Res.string.listing_error_name_conflict
    ListingActionError.VERSION_CHANGED -> Res.string.listing_error_version_changed
    ListingActionError.FORBIDDEN -> Res.string.listing_error_forbidden
    ListingActionError.NOT_PUBLISHED -> Res.string.listing_error_not_published
    ListingActionError.REMOVED -> Res.string.listing_error_removed
    ListingActionError.DISABLED -> Res.string.listing_error_disabled
    ListingActionError.SERVER -> Res.string.listing_error_server
}
