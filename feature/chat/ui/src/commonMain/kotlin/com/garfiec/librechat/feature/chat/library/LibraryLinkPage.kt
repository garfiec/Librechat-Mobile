package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.share.ShareUrlField
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.core.ui.media.rememberShareText
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ColumnScope.LinkPage(link: LibraryLinkUi, actions: LibrarySharingActions) {
    link.error?.let { ErrorNote(it, link.maxDays) }
    when (link.phase) {
        LibraryLinkPhase.LOADING -> Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) {
            AdaptiveCircularProgressIndicator()
        }
        LibraryLinkPhase.FAILED -> {
            Note(stringResource(Res.string.library_link_load_failed))
            AdaptiveOutlinedButton(
                onClick = actions.onRetryLink,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp),
            ) { Text(stringResource(Res.string.retry)) }
        }
        LibraryLinkPhase.OFF ->
            if (link.canPublish) NewLinkForm(link, actions) else Note(stringResource(Res.string.library_link_no_role_off))
        LibraryLinkPhase.ENDED -> EndedLink(link, actions)
        LibraryLinkPhase.ON -> ActiveLink(link, actions)
    }
}

@Composable
private fun ColumnScope.NewLinkForm(link: LibraryLinkUi, actions: LibrarySharingActions) {
    val enabled = !link.busy
    Note(stringResource(Res.string.library_link_audience))
    WhatVisitorsGet(link)
    SectionTitle(stringResource(Res.string.library_link_shows_title))
    Column(Modifier.selectableGroup()) {
        ChoiceRow(
            title = stringResource(Res.string.library_link_version, link.shownVersion),
            subtitle = stringResource(Res.string.library_link_version_shown),
            selected = link.draftVersion != null,
            enabled = enabled,
            onClick = { actions.onDraftVersionChange(link.shownVersion) },
        )
        ChoiceRow(
            title = stringResource(Res.string.library_link_newest),
            subtitle = stringResource(Res.string.library_link_newest_info),
            selected = link.draftVersion == null,
            enabled = enabled,
            onClick = { actions.onDraftVersionChange(null) },
        )
    }
    RowDivider()
    EndMenu(link, selected = link.draftEnd, onSelect = actions.onDraftEndChange) { open ->
        SheetRow(
            title = stringResource(Res.string.library_link_ends_label),
            subtitle = endLabel(link.draftEnd, link.defaultLimit),
            onClick = open.takeIf { enabled },
            trailing = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        )
    }
    HiddenPlaces(link)
    LiveReads(link)
    AdaptiveButton(
        onClick = actions.onCreateLink,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp),
    ) { Text(stringResource(Res.string.library_link_create)) }
}

/** A link past its end opens nothing, so its address is not offered. */
@Composable
private fun ColumnScope.EndedLink(link: LibraryLinkUi, actions: LibrarySharingActions) {
    Note(stringResource(Res.string.library_link_ended, link.endsAt?.let { rememberAbsoluteDate(it) }.orEmpty()))
    if (link.canPublish) {
        Note(stringResource(if (link.keepsAddress) Res.string.library_link_ended_again else Res.string.library_link_ended_new))
        NewLinkForm(link, actions)
    } else {
        Note(stringResource(Res.string.library_link_no_role))
    }
    TurnOffRow(link, actions)
}

@Composable
private fun ColumnScope.ActiveLink(link: LibraryLinkUi, actions: LibrarySharingActions) {
    val url = link.url ?: return
    val shareText = rememberShareText()
    ShareUrlField(url = url, enabled = !link.busy, onCopy = { actions.onCopy(url) })
    val shows = link.version?.let { stringResource(Res.string.library_link_shows_version, it) }
        ?: stringResource(Res.string.library_link_shows_newest)
    val ends = link.endsAt?.let { stringResource(Res.string.library_link_ends_on, rememberAbsoluteDate(it)) }
        ?: stringResource(Res.string.library_link_no_end)
    if (!link.canPublish) {
        SheetRow(icon = Icons.Outlined.Layers, title = shows, subtitle = ends)
        WhatVisitorsGet(link)
        Note(stringResource(Res.string.library_link_no_role))
        TurnOffRow(link, actions)
        return
    }
    AdaptiveButton(
        onClick = { shareText(url, null) },
        enabled = !link.busy,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp),
    ) {
        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.library_link_share))
    }
    VersionMenu(link, actions.onVersionChange) { open ->
        SheetRow(
            icon = Icons.Outlined.Layers,
            title = shows,
            subtitle = link.version?.takeIf { it < link.newestVersion }
                ?.let { stringResource(Res.string.library_link_newer, link.newestVersion) },
            onClick = open.takeIf { !link.busy },
            trailing = { ChangeLabel() },
        )
    }
    EndMenu(link, selected = null, onSelect = { end -> end?.let(actions.onEndChange) }) { open ->
        SheetRow(
            icon = Icons.Outlined.Event,
            title = ends,
            onClick = open.takeIf { !link.busy },
            trailing = { ChangeLabel() },
        )
    }
    WhatVisitorsGet(link)
    HiddenPlaces(link)
    LiveReads(link)
    RowDivider()
    SheetRow(
        icon = Icons.Outlined.Refresh,
        title = stringResource(Res.string.library_link_replace),
        subtitle = stringResource(Res.string.library_link_replace_info),
        onClick = actions.onReplaceAddress.takeIf { !link.busy },
    )
    TurnOffRow(link, actions)
}

/** Turning a link off can't be undone (a new one has another address), so it asks first. */
@Composable
private fun TurnOffRow(link: LibraryLinkUi, actions: LibrarySharingActions) {
    var confirming by remember { mutableStateOf(false) }
    SheetRow(
        icon = Icons.Outlined.LinkOff,
        title = stringResource(Res.string.library_link_turn_off),
        color = MaterialTheme.colorScheme.error,
        onClick = { confirming = true }.takeIf { !link.busy },
        trailing = { if (link.busy) AdaptiveCircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) },
    )
    if (confirming) {
        AdaptiveAlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(Res.string.library_link_turn_off_title)) },
            text = { Text(stringResource(Res.string.library_link_turn_off_body)) },
            confirmButton = {
                AdaptiveTextButton(onClick = {
                    confirming = false
                    actions.onTurnOffLink()
                }) { Text(stringResource(Res.string.library_link_turn_off_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                AdaptiveTextButton(onClick = { confirming = false }) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }
}

/** [anchor] gets the call that opens the menu. */
@Composable
private fun VersionMenu(link: LibraryLinkUi, onSelect: (Int?) -> Unit, anchor: @Composable (open: () -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val pick = { version: Int? ->
        expanded = false
        onSelect(version)
    }
    Box {
        anchor { expanded = true }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            link.versions.forEach { version ->
                MenuChoice(
                    title = stringResource(Res.string.library_link_version, version),
                    subtitle = stringResource(Res.string.library_link_version_shown).takeIf { version == link.shownVersion },
                    selected = version == link.version,
                    onClick = { pick(version) },
                )
            }
            MenuChoice(
                title = stringResource(Res.string.library_link_newest),
                subtitle = stringResource(Res.string.library_link_newest_info),
                selected = link.version == null,
                onClick = { pick(null) },
            )
        }
    }
}

/** [anchor] gets the call that opens the menu. A link that is on has a date, not one of the choices: none is [selected]. */
@Composable
private fun EndMenu(
    link: LibraryLinkUi,
    selected: LibraryLinkEnd?,
    onSelect: (LibraryLinkEnd?) -> Unit,
    anchor: @Composable (open: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        anchor { expanded = true }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            link.ends.forEach { end ->
                MenuChoice(
                    title = endLabel(end, link.defaultLimit),
                    selected = link.phase != LibraryLinkPhase.ON && end == selected,
                    onClick = {
                        expanded = false
                        onSelect(end)
                    },
                )
            }
        }
    }
}

@Composable
private fun ChangeLabel() = Text(
    text = stringResource(Res.string.library_link_change),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun WhatVisitorsGet(link: LibraryLinkUi) =
    Note(stringResource(if (link.isBuilt) Res.string.library_link_visitors_built else Res.string.library_link_visitors_files))

@Composable
private fun HiddenPlaces(link: LibraryLinkUi) {
    if (link.hiddenFailed) {
        Note(stringResource(Res.string.library_viewer_hidden_failed))
    } else if (link.hidden.isNotEmpty()) {
        SectionTitle(stringResource(Res.string.library_link_hidden_title))
        link.hidden.forEach { Note(stringResource(it.reason.label(), it.name)) }
    }
}

@Composable
private fun LiveReads(link: LibraryLinkUi) {
    if (link.readsFailed) {
        Note(stringResource(Res.string.library_viewer_reads_failed))
    } else if (link.reads.isNotEmpty()) {
        Note(stringResource(Res.string.library_viewer_reads), Modifier.padding(top = 8.dp))
        link.reads.forEach { Note("•\u00A0$it") }
    }
}

@Composable
private fun ErrorNote(error: LibraryLinkError, maxDays: Int?) = Text(
    text = when (error) {
        LibraryLinkError.CONFLICT -> stringResource(Res.string.library_link_error_conflict)
        LibraryLinkError.ENDED -> stringResource(Res.string.library_link_error_ended)
        LibraryLinkError.TOO_MANY -> stringResource(Res.string.library_link_error_too_many)
        LibraryLinkError.TOO_LONG -> pluralStringResource(Res.plurals.library_link_error_too_long, maxDays ?: 0, maxDays ?: 0)
        LibraryLinkError.SWITCHED_OFF -> stringResource(Res.string.library_link_error_switched_off)
        LibraryLinkError.FORBIDDEN -> stringResource(Res.string.library_link_error_forbidden)
        LibraryLinkError.FAILED -> stringResource(Res.string.library_error_link)
    },
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = Gutter, vertical = 8.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
private fun endLabel(end: LibraryLinkEnd?, defaultLimit: Int?): String {
    if (end == null) {
        return defaultLimit?.let { pluralStringResource(Res.plurals.library_link_end_default_max, it, it) }
            ?: stringResource(Res.string.library_link_end_default)
    }
    val days = end.days ?: return stringResource(Res.string.library_link_no_end)
    return pluralStringResource(Res.plurals.library_link_end_days, days, days)
}

private fun LibraryHiddenReason.label() = when (this) {
    LibraryHiddenReason.NO_LINK -> Res.string.library_viewer_hidden_no_link
    LibraryHiddenReason.NOT_SHARED -> Res.string.library_viewer_hidden_not_shared
    LibraryHiddenReason.OTHER_VERSION -> Res.string.library_viewer_hidden_other_version
}
