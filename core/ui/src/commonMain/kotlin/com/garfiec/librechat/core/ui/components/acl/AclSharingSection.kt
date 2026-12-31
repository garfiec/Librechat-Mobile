package com.garfiec.librechat.core.ui.components.acl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.acl.AclEntry
import com.garfiec.librechat.core.model.acl.AclError
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.acl.PermissionUpdateFailure
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveFilledTonalButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.acl_add
import com.garfiec.librechat.core.ui.resources.acl_error_audit_unavailable
import com.garfiec.librechat.core.ui.resources.acl_error_busy
import com.garfiec.librechat.core.ui.resources.acl_error_directory_unavailable
import com.garfiec.librechat.core.ui.resources.acl_error_forbidden
import com.garfiec.librechat.core.ui.resources.acl_error_generic
import com.garfiec.librechat.core.ui.resources.acl_error_load
import com.garfiec.librechat.core.ui.resources.acl_error_not_found
import com.garfiec.librechat.core.ui.resources.acl_error_not_granted
import com.garfiec.librechat.core.ui.resources.acl_error_owner_protected
import com.garfiec.librechat.core.ui.resources.acl_error_principal_preparation_failed
import com.garfiec.librechat.core.ui.resources.acl_error_unavailable
import com.garfiec.librechat.core.ui.resources.acl_insights
import com.garfiec.librechat.core.ui.resources.acl_people_and_groups
import com.garfiec.librechat.core.ui.resources.acl_people_empty
import com.garfiec.librechat.core.ui.resources.acl_people_title
import com.garfiec.librechat.core.ui.resources.acl_public_off_hint
import com.garfiec.librechat.core.ui.resources.acl_public_only_owner
import com.garfiec.librechat.core.ui.resources.acl_remove
import com.garfiec.librechat.core.ui.resources.acl_role_label
import com.garfiec.librechat.core.ui.resources.acl_search_failed
import com.garfiec.librechat.core.ui.resources.acl_search_label
import com.garfiec.librechat.core.ui.resources.acl_search_no_matches
import com.garfiec.librechat.core.ui.resources.acl_search_unavailable
import com.garfiec.librechat.core.ui.resources.acl_type_group
import com.garfiec.librechat.core.ui.resources.acl_type_role
import com.garfiec.librechat.core.ui.resources.acl_type_user
import com.garfiec.librechat.core.ui.resources.acl_you
import com.garfiec.librechat.core.ui.resources.cd_loading
import com.garfiec.librechat.core.ui.resources.error_banner_retry
import com.garfiec.librechat.core.ui.resources.share_sheet_error_network
import org.jetbrains.compose.resources.stringResource

/** What the access section reports; the host's controller does the reads and writes. */
@Immutable
class AclSharingActions(
    val onPublicChange: (Boolean) -> Unit = {},
    val onPublicRoleChange: (String) -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onGrant: (Principal) -> Unit = {},
    val onRevoke: (Principal) -> Unit = {},
    val onRoleChange: (principal: Principal, accessRoleId: String) -> Unit = { _, _ -> },
    val onGrantRoleChange: (String) -> Unit = {},
    /** Lets someone read the resource's Insights; null where the server has none to read. */
    val onInsightsChange: ((principal: Principal, enabled: Boolean) -> Unit)? = null,
    val onRetry: () -> Unit = {},
) {
    companion object {
        val None = AclSharingActions()
    }
}

/**
 * Who can open one resource: a public switch, the people and groups with access, and a search to
 * add more. Stateless: it renders [state] and reports taps through [actions].
 *
 * The owner's row is locked; a role picker for new grants shows only when the resource offers more
 * than one role. [publicLabel] names who the public switch lets in, which depends on the resource
 * and the server's policy, and [publicHint] what the switch does. Where a resource lets a role change in place ([AclState.Ready.changesRoles])
 * each grant's role is a menu, and the new grant's role sits in the search field. [selfId] is the
 * signed-in user, whose own row says so and who is asked before it changes.
 */
@Composable
fun AclSharingSection(
    state: AclState,
    publicLabel: String,
    actions: AclSharingActions,
    modifier: Modifier = Modifier,
    selfId: String? = null,
    publicHint: String = stringResource(Res.string.acl_public_off_hint),
) {
    Column(modifier = modifier.fillMaxWidth()) {
        when (state) {
            AclState.Closed -> Unit
            AclState.Loading -> LoadingBody()
            is AclState.Failed -> FailedBody(state.error, actions.onRetry)
            is AclState.Ready -> ReadyBody(state, publicLabel, publicHint, actions, selfId)
        }
    }
}

@Composable
private fun LoadingBody() {
    val description = stringResource(Res.string.cd_loading)
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        AdaptiveCircularProgressIndicator()
    }
}

@Composable
private fun FailedBody(error: AclError, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            text = if (error == AclError.GENERIC) stringResource(Res.string.acl_error_load) else errorText(error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(16.dp))
        AdaptiveOutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.error_banner_retry))
        }
    }
}

@Composable
private fun ReadyBody(
    state: AclState.Ready,
    publicLabel: String,
    publicHint: String,
    actions: AclSharingActions,
    selfId: String?,
) {
    val enabled = !state.busy
    Column(modifier = Modifier.fillMaxWidth()) {
        state.error?.let { ErrorLine(it) }
        if (state.canSharePublic) {
            PublicRow(
                label = aclPublicLabel(
                    publicLabel,
                    state.publicRoleId.takeIf { state.changesRoles && state.isPublic && state.publicRoles.isEmpty() },
                ),
                hint = if (state.publicLocked) stringResource(Res.string.acl_public_only_owner) else publicHint,
                checked = state.isPublic,
                enabled = enabled && !state.publicLocked,
                onChange = actions.onPublicChange,
            )
            if (state.publicRoles.isNotEmpty()) {
                RoleRow {
                    RolePicker(state.publicRoleId, state.publicRoles, enabled, actions.onPublicRoleChange)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(if (state.changesRoles) Res.string.acl_people_and_groups else Res.string.acl_people_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (state.busy) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
        var ownChange by remember { mutableStateOf<OwnAccessChange?>(null) }
        state.entries.forEach { entry ->
            val principal = entry.principal
            val isSelf = principal.type == PrincipalType.USER && principal.id != null && principal.id == selfId
            EntryRow(
                entry = entry,
                enabled = enabled,
                isSelf = isSelf,
                onRevoke = { if (isSelf) ownChange = OwnAccessChange(principal, null) else actions.onRevoke(principal) },
                onRoleChange = { role ->
                    when {
                        role == principal.accessRoleId -> Unit
                        isSelf -> ownChange = OwnAccessChange(principal, role)
                        else -> actions.onRoleChange(principal, role)
                    }
                },
                onInsightsChange = actions.onInsightsChange?.takeIf { principal.viewInsights != null }
                    ?.let { change -> { enabled -> change(principal, enabled) } },
            )
        }
        ownChange?.let { change ->
            OwnAccessDialog(
                change = change,
                onConfirm = {
                    ownChange = null
                    if (change.accessRoleId == null) {
                        actions.onRevoke(change.principal)
                    } else {
                        actions.onRoleChange(change.principal, change.accessRoleId)
                    }
                },
                onDismiss = { ownChange = null },
            )
        }
        if (state.entries.none { !it.locked }) {
            Text(
                text = stringResource(Res.string.acl_people_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (state.canSearch) {
            SearchBlock(state = state, enabled = enabled, actions = actions)
        } else if (state.changesRoles || state.search.refused) {
            SearchNote(stringResource(Res.string.acl_search_unavailable), isError = false)
        }
    }
}

@Composable
private fun PublicRow(label: String, hint: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Public,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        AdaptiveSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun EntryRow(
    entry: AclEntry,
    enabled: Boolean,
    isSelf: Boolean,
    onRevoke: () -> Unit,
    onRoleChange: (String) -> Unit,
    onInsightsChange: ((Boolean) -> Unit)?,
) {
    val principal = entry.principal
    val name = principal.displayName()
    val hasMenu = entry.roles.isNotEmpty() || onInsightsChange != null
    PrincipalRow(
        principal = principal,
        subtitle = listOfNotNull(
            when {
                isSelf -> stringResource(Res.string.acl_you)
                hasMenu -> principal.emailOrType()
                else -> principalTypeLabel(principal.type)
            },
            principal.accessRoleId?.takeIf { !isSelf && !hasMenu }?.let { roleLabel(it) },
            stringResource(Res.string.acl_insights).takeIf { onInsightsChange != null && principal.readsInsights },
        ).joinToString(" · "),
    ) {
        when {
            hasMenu -> RoleMenu(entry, name, enabled, onRoleChange, onRevoke, onInsightsChange)
            entry.locked -> Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = principal.accessRoleId?.let { roleLabel(it) },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(12.dp).size(20.dp),
            )
            else -> AdaptiveIconButton(onClick = onRevoke, enabled = enabled) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(Res.string.acl_remove, name),
                )
            }
        }
    }
}

private const val LARGE_TEXT = 1.3f

@Composable
private fun SearchBlock(state: AclState.Ready, enabled: Boolean, actions: AclSharingActions) {
    val search = state.search
    val focusManager = LocalFocusManager.current
    // Large text leaves no room to type beside the role.
    val rolesInField = state.changesRoles && LocalDensity.current.fontScale < LARGE_TEXT
    Column(modifier = Modifier.fillMaxWidth()) {
        AdaptiveOutlinedTextField(
            value = search.query,
            onValueChange = actions.onSearchQueryChange,
            label = { Text(stringResource(Res.string.acl_search_label)) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = if (rolesInField && state.roles.size > 1) {
                { GrantRoleMenu(state, enabled, actions.onGrantRoleChange, inField = true) }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            // Search runs as you type; the key only closes the keyboard (iOS has no Back to do it).
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        if (!rolesInField && state.roles.size > 1) {
            RoleRow { GrantRoleMenu(state, enabled, actions.onGrantRoleChange) }
        }
        when {
            !search.isSendable -> Unit
            search.searching -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            search.failed -> SearchNote(stringResource(Res.string.acl_search_failed), isError = true)
            search.results.isEmpty() -> SearchNote(stringResource(Res.string.acl_search_no_matches), isError = false)
            else -> Column(modifier = Modifier.padding(top = 8.dp)) {
                search.results.forEach { principal ->
                    val grant = { actions.onGrant(principal) }
                    PrincipalRow(
                        principal = principal,
                        subtitle = principal.emailOrType(),
                        onClick = grant.takeIf { !state.changesRoles },
                        enabled = enabled,
                    ) {
                        if (state.changesRoles) {
                            AdaptiveFilledTonalButton(onClick = grant, enabled = enabled) {
                                Text(stringResource(Res.string.acl_add))
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleRow(menu: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.acl_role_label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        menu()
    }
}

@Composable
private fun PrincipalRow(
    principal: Principal,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit,
) {
    val name = principal.displayName()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InitialTile(seed = principal.type + ":" + (principal.id ?: name), label = name)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Addresses that start alike are told apart by their ends.
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
private fun SearchNote(text: String, isError: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ErrorLine(error: AclError) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(text = errorText(error), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun errorText(error: AclError): String = stringResource(
    when (error) {
        AclError.NETWORK -> Res.string.share_sheet_error_network
        AclError.FORBIDDEN -> Res.string.acl_error_forbidden
        AclError.NOT_FOUND -> Res.string.acl_error_not_found
        AclError.OWNER_PROTECTED -> Res.string.acl_error_owner_protected
        AclError.BUSY -> Res.string.acl_error_busy
        AclError.UNAVAILABLE -> Res.string.acl_error_unavailable
        AclError.AUDIT_UNAVAILABLE -> Res.string.acl_error_audit_unavailable
        AclError.PRINCIPAL_PREPARATION_FAILED -> Res.string.acl_error_principal_preparation_failed
        AclError.DIRECTORY_VERIFICATION_UNAVAILABLE -> Res.string.acl_error_directory_unavailable
        AclError.NOT_GRANTED -> Res.string.acl_error_not_granted
        AclError.GENERIC -> Res.string.acl_error_generic
    },
)

/** The sentence for a known permission-update refusal, for editors that keep their own copy. */
@Composable
fun permissionUpdateFailureText(failure: PermissionUpdateFailure): String = stringResource(
    when (failure) {
        PermissionUpdateFailure.BUSY -> Res.string.acl_error_busy
        PermissionUpdateFailure.UNAVAILABLE -> Res.string.acl_error_unavailable
        PermissionUpdateFailure.AUDIT_UNAVAILABLE -> Res.string.acl_error_audit_unavailable
        PermissionUpdateFailure.PRINCIPAL_PREPARATION_FAILED -> Res.string.acl_error_principal_preparation_failed
        PermissionUpdateFailure.DIRECTORY_VERIFICATION_UNAVAILABLE -> Res.string.acl_error_directory_unavailable
        PermissionUpdateFailure.NOT_GRANTED -> Res.string.acl_error_not_granted
    },
)

@Composable
private fun Principal.emailOrType(): String = email?.takeIf { it.isNotBlank() } ?: principalTypeLabel(type)

@Composable
private fun principalTypeLabel(type: String): String = stringResource(
    when (type) {
        PrincipalType.GROUP -> Res.string.acl_type_group
        PrincipalType.ROLE -> Res.string.acl_type_role
        else -> Res.string.acl_type_user
    },
)

private fun Principal.displayName(): String =
    name?.takeIf { it.isNotBlank() } ?: email?.takeIf { it.isNotBlank() } ?: id ?: idOnTheSource.orEmpty()
