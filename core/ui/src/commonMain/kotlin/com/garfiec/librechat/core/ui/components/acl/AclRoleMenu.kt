package com.garfiec.librechat.core.ui.components.acl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.acl.AclEntry
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveMenuGroupDivider
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.acl_artifact_editor_hint
import com.garfiec.librechat.core.ui.resources.acl_artifact_owner_hint
import com.garfiec.librechat.core.ui.resources.acl_artifact_viewer_hint
import com.garfiec.librechat.core.ui.resources.acl_grant_as
import com.garfiec.librechat.core.ui.resources.acl_insights
import com.garfiec.librechat.core.ui.resources.acl_insights_admin
import com.garfiec.librechat.core.ui.resources.acl_own_remove_body
import com.garfiec.librechat.core.ui.resources.acl_own_role_body
import com.garfiec.librechat.core.ui.resources.acl_own_role_confirm
import com.garfiec.librechat.core.ui.resources.acl_own_title
import com.garfiec.librechat.core.ui.resources.acl_public_with_role
import com.garfiec.librechat.core.ui.resources.acl_remove_access
import com.garfiec.librechat.core.ui.resources.acl_role_editor
import com.garfiec.librechat.core.ui.resources.acl_role_for
import com.garfiec.librechat.core.ui.resources.acl_role_owner
import com.garfiec.librechat.core.ui.resources.acl_role_viewer
import com.garfiec.librechat.core.ui.resources.share_sheet_cancel
import org.jetbrains.compose.resources.stringResource

/**
 * A grant's role as a button: its menu changes the role, lets them read Insights ([onInsightsChange]
 * is null where that isn't offered) or takes the access away.
 */
@Composable
internal fun RoleMenu(
    entry: AclEntry,
    name: String,
    enabled: Boolean,
    onRoleChange: (String) -> Unit,
    onRevoke: () -> Unit,
    onInsightsChange: ((Boolean) -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val role = entry.principal.accessRoleId?.let { roleLabel(it) }.orEmpty()
    val description = stringResource(Res.string.acl_role_for, name, role)
    Box {
        AdaptiveTextButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Text(role)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            entry.roles.forEach { option ->
                RoleMenuItem(option.accessRoleId, selected = option.accessRoleId == entry.principal.accessRoleId) {
                    expanded = false
                    onRoleChange(option.accessRoleId)
                }
            }
            if (entry.roles.isNotEmpty()) AdaptiveMenuGroupDivider()
            if (onInsightsChange != null) {
                InsightsMenuItem(entry.principal) {
                    expanded = false
                    onInsightsChange(!entry.principal.readsInsights)
                }
            }
            if (entry.locked) return@AdaptiveDropdownMenu
            if (onInsightsChange != null) AdaptiveMenuGroupDivider()
            AdaptiveDropdownMenuItem(
                text = { Text(stringResource(Res.string.acl_remove_access), color = MaterialTheme.colorScheme.error) },
                onClick = {
                    expanded = false
                    onRevoke()
                },
            )
        }
    }
}

/** Administrators read every agent's Insights, so theirs is on for good. */
@Composable
private fun InsightsMenuItem(principal: Principal, onClick: () -> Unit) {
    val checked = principal.readsInsights
    AdaptiveDropdownMenuItem(
        text = {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(stringResource(Res.string.acl_insights))
                if (principal.isAdmin == true) {
                    Text(stringResource(Res.string.acl_insights_admin), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        trailingIcon = if (checked) {
            { Icon(Icons.Filled.Check, contentDescription = null) }
        } else {
            null
        },
        enabled = principal.isAdmin != true,
        onClick = onClick,
        modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
    )
}

internal val Principal.readsInsights: Boolean get() = isAdmin == true || viewInsights == true

@Composable
private fun RoleMenuItem(accessRoleId: String, selected: Boolean?, onClick: () -> Unit) {
    AdaptiveDropdownMenuItem(
        text = {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(roleLabel(accessRoleId))
                roleHint(accessRoleId)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        trailingIcon = if (selected == true) {
            { Icon(Icons.Filled.Check, contentDescription = null) }
        } else {
            null
        },
        onClick = onClick,
        modifier = if (selected != null) Modifier.semantics { this.selected = selected } else Modifier,
    )
}

/** The role a new grant takes. [inField], beside what is typed, it reads "as Viewer"; on its own row, "Viewer". */
@Composable
internal fun GrantRoleMenu(state: AclState.Ready, enabled: Boolean, onChange: (String) -> Unit, inField: Boolean = false) =
    RolePicker(state.grantRoleId, state.roles, enabled, onChange, inField, marksCurrent = state.changesRoles)

/** [current], as a button that opens [roles]. */
@Composable
internal fun RolePicker(
    current: String?,
    roles: List<AccessRole>,
    enabled: Boolean,
    onChange: (String) -> Unit,
    inField: Boolean = false,
    marksCurrent: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val role = current?.let { roleLabel(it) }.orEmpty()
    Box {
        AdaptiveTextButton(onClick = { expanded = true }, enabled = enabled) {
            Text(if (inField) stringResource(Res.string.acl_grant_as, role) else role)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            roles.forEach { option ->
                RoleMenuItem(option.accessRoleId, selected = (option.accessRoleId == current).takeIf { marksCurrent }) {
                    expanded = false
                    onChange(option.accessRoleId)
                }
            }
        }
    }
}

/**
 * A role's name by its id's suffix (`sharedLink_viewer`, `agent_editor`, …): the roles route sends
 * i18n keys, not text, as names. An unknown role shows its id.
 */
@Composable
internal fun roleLabel(accessRoleId: String): String = when {
    accessRoleId.endsWith("_owner") -> stringResource(Res.string.acl_role_owner)
    accessRoleId.endsWith("_editor") -> stringResource(Res.string.acl_role_editor)
    accessRoleId.endsWith("_viewer") -> stringResource(Res.string.acl_role_viewer)
    else -> accessRoleId
}

/** A change of the signed-in user's own access; [accessRoleId] is null when it goes away. */
internal class OwnAccessChange(val principal: Principal, val accessRoleId: String?)

/** Asks first: with less access, the user may not be the one who can undo it. */
@Composable
internal fun OwnAccessDialog(change: OwnAccessChange, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val role = change.accessRoleId?.let { roleLabel(it) }
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.acl_own_title)) },
        text = {
            Text(if (role != null) stringResource(Res.string.acl_own_role_body, role) else stringResource(Res.string.acl_own_remove_body))
        },
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(if (role != null) Res.string.acl_own_role_confirm else Res.string.acl_remove_access),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.share_sheet_cancel)) } },
    )
}

/** Who public access lets in, naming their [accessRoleId] when it lets them do more than view. */
@Composable
fun aclPublicLabel(label: String, accessRoleId: String?): String =
    if (accessRoleId == null || accessRoleId.endsWith("_viewer")) {
        label
    } else {
        stringResource(Res.string.acl_public_with_role, label, roleLabel(accessRoleId))
    }

@Composable
private fun roleHint(accessRoleId: String): String? = when (accessRoleId) {
    "${ResourceType.ARTIFACT}_viewer" -> stringResource(Res.string.acl_artifact_viewer_hint)
    "${ResourceType.ARTIFACT}_editor" -> stringResource(Res.string.acl_artifact_editor_hint)
    "${ResourceType.ARTIFACT}_owner" -> stringResource(Res.string.acl_artifact_owner_hint)
    else -> null
}
