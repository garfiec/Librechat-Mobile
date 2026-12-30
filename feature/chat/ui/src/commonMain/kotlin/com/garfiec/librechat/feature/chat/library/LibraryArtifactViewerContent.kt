package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarMenuItem
import com.garfiec.librechat.core.ui.components.topbar.BarMenuSection
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cancel
import com.garfiec.librechat.feature.chat.resources.cd_back
import com.garfiec.librechat.feature.chat.resources.delete
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.exhibit_version
import com.garfiec.librechat.feature.chat.resources.library_share_title
import com.garfiec.librechat.feature.chat.resources.library_unarchive
import com.garfiec.librechat.feature.chat.resources.library_viewer_archived
import com.garfiec.librechat.feature.chat.resources.library_viewer_delete_body
import com.garfiec.librechat.feature.chat.resources.library_viewer_delete_named
import com.garfiec.librechat.feature.chat.resources.library_viewer_delete_title
import com.garfiec.librechat.feature.chat.resources.library_viewer_files
import com.garfiec.librechat.feature.chat.resources.library_viewer_frame_failed
import com.garfiec.librechat.feature.chat.resources.library_viewer_live_off
import com.garfiec.librechat.feature.chat.resources.library_viewer_load_failed
import com.garfiec.librechat.feature.chat.resources.library_viewer_more
import com.garfiec.librechat.feature.chat.resources.library_viewer_open
import com.garfiec.librechat.feature.chat.resources.library_viewer_open_link_body
import com.garfiec.librechat.feature.chat.resources.library_viewer_open_link_title
import com.garfiec.librechat.feature.chat.resources.library_viewer_open_web
import com.garfiec.librechat.feature.chat.resources.library_viewer_outdated
import com.garfiec.librechat.feature.chat.resources.library_viewer_rename_title
import com.garfiec.librechat.feature.chat.resources.library_viewer_restore
import com.garfiec.librechat.feature.chat.resources.library_viewer_save
import com.garfiec.librechat.feature.chat.resources.library_viewer_show_newest
import com.garfiec.librechat.feature.chat.resources.library_viewer_version_files
import com.garfiec.librechat.feature.chat.resources.library_viewer_versions
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

class LibraryArtifactViewerActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onShowVersion: (Int?) -> Unit,
    val onRestore: () -> Unit,
    val onOpenVersions: () -> Unit,
    val onCloseVersions: () -> Unit,
    val onRename: (String) -> Unit,
    val onDelete: () -> Unit,
    val sharing: LibrarySharingActions,
    val links: LibraryPageLinkActions,
    val manage: LibraryManageActions = LibraryManageActions(),
)

/** The entries of the viewer's menu that ask nothing first. */
class LibraryManageActions(
    val onCopyLink: () -> Unit = {},
    /** Copies the version on screen. */
    val onMakeCopy: () -> Unit = {},
    val onSetArchived: (Boolean) -> Unit = {},
    /** Opens the files of the version on screen. */
    val onViewCode: () -> Unit = {},
)

/** Links out of the page. */
class LibraryPageLinkActions(
    val onOpen: (String) -> Unit,
    val onDismiss: () -> Unit,
    /** Opens the artifact's own address in the browser, never in this viewer. */
    val onOpenWeb: (String) -> Unit,
)

/**
 * One library artifact. [frame] draws the artifact's page; it is composed only while there is an
 * address to load.
 */
@Composable
fun LibraryArtifactViewerContent(
    state: LibraryArtifactViewerUiState,
    actions: LibraryArtifactViewerActions,
    frame: @Composable (url: String, modifier: Modifier) -> Unit,
    modifier: Modifier = Modifier,
    /** Null for a page without live data, or that this device can't serve. */
    live: LiveDataUi? = null,
    liveActions: LiveDataActions = LiveDataActions(),
    sharing: LibrarySharingUi? = null,
    snackbarHost: @Composable () -> Unit = {},
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    AdaptiveScaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), actions.onBack),
                    title = BarTitle(
                        text = state.title ?: stringResource(Res.string.exhibit_untitled),
                        subtitle = state.kind?.let { kind ->
                            val label = libraryKindLabel(kind)
                            // The version first, as a narrow bar cuts the end off.
                            state.version?.let { "${stringResource(Res.string.exhibit_version, it)} · $label" } ?: label
                        },
                    ),
                    actions = viewerActions(state, actions, onRename = { renaming = true }, onDelete = { deleting = true }),
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.archived) ArchivedNotice(state, onUnarchive = { actions.manage.onSetArchived(false) })
            if (state.outdated) OutdatedNotice(state, actions)
            state.liveDataWebUrl?.let { url -> LiveDataNotice(onOpenWeb = { actions.links.onOpenWeb(url) }) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val url = state.url
                when {
                    state.failed -> ErrorBanner(
                        message = stringResource(Res.string.library_viewer_load_failed),
                        modifier = Modifier.padding(16.dp),
                        onRetry = actions.onRetry,
                    )
                    state.frameFailed -> ErrorBanner(
                        message = stringResource(Res.string.library_viewer_frame_failed),
                        modifier = Modifier.padding(16.dp),
                        onRetry = actions.onRetry,
                    )
                    url == null -> LoadingIndicator()
                    else -> frame(url, Modifier.fillMaxSize())
                }
            }
            live?.let { LiveDataBar(it, liveActions) }
        }
    }
    if (renaming) {
        RenameDialog(state.title.orEmpty(), onDismiss = { renaming = false }, onSave = {
            renaming = false
            actions.onRename(it)
        })
    }
    if (deleting) {
        DeleteDialog(state.title, onDismiss = { deleting = false }, onDelete = {
            deleting = false
            actions.onDelete()
        })
    }
    state.pendingLink?.let { link ->
        OpenLinkDialog(
            link = link,
            onOpen = {
                actions.links.onDismiss()
                actions.links.onOpen(link)
            },
            onDismiss = actions.links.onDismiss,
        )
    }
    live?.consent?.takeIf { state.pendingLink == null }?.let { LiveConsentSheet(it, liveActions) }
    state.versions?.let { versions -> VersionsSheet(versions, state.version, actions) }
    sharing?.let { LibrarySharingSheet(it, actions.sharing) }
}

@Composable
internal fun OpenLinkDialog(link: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.library_viewer_open_link_title)) },
        text = { Text(stringResource(Res.string.library_viewer_open_link_body, link)) },
        confirmButton = { AdaptiveTextButton(onClick = onOpen) { Text(stringResource(Res.string.library_viewer_open)) } },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun viewerActions(
    state: LibraryArtifactViewerUiState,
    actions: LibraryArtifactViewerActions,
    onRename: () -> Unit,
    onDelete: () -> Unit,
): List<BarAction> {
    if (state.title == null && state.kind == null) return emptyList()
    val menu = state.menu.map { item ->
        BarMenuItem(
            id = item.name.lowercase(),
            label = item.label(),
            icon = item.icon,
            onClick = when (item) {
                LibraryMenuItem.COPY_LINK -> actions.manage.onCopyLink
                LibraryMenuItem.SHARE -> actions.sharing.onOpen
                LibraryMenuItem.MAKE_COPY -> actions.manage.onMakeCopy
                LibraryMenuItem.RENAME -> onRename
                LibraryMenuItem.VIEW_CODE -> actions.manage.onViewCode
                LibraryMenuItem.ARCHIVE -> { { actions.manage.onSetArchived(true) } }
                LibraryMenuItem.UNARCHIVE -> { { actions.manage.onSetArchived(false) } }
                LibraryMenuItem.DELETE -> onDelete
            },
            destructive = item == LibraryMenuItem.DELETE,
            enabled = !state.busy || item == LibraryMenuItem.COPY_LINK || item == LibraryMenuItem.VIEW_CODE,
        )
    }
    return buildList {
        val versions = stringResource(Res.string.library_viewer_versions)
        add(BarAction.Icon("versions", BarIcons.History, versions, onClick = actions.onOpenVersions))
        if (state.canShare) {
            add(BarAction.Icon("share", BarIcons.Share, stringResource(Res.string.library_share_title), onClick = actions.sharing.onOpen))
        }
        add(BarAction.Menu("more", BarIcons.More, stringResource(Res.string.library_viewer_more), listOf(BarMenuSection(menu))))
    }
}

@Composable
private fun ArchivedNotice(state: LibraryArtifactViewerUiState, onUnarchive: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.library_viewer_archived),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        if (state.canDelete) {
            AdaptiveTextButton(onClick = onUnarchive, enabled = !state.busy) { Text(stringResource(Res.string.library_unarchive)) }
        }
    }
    AdaptiveDivider()
}

@Composable
private fun OutdatedNotice(state: LibraryArtifactViewerUiState, actions: LibraryArtifactViewerActions) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.library_viewer_outdated, state.version ?: 0, state.currentVersion ?: 0),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (state.canRestore) {
            AdaptiveTextButton(onClick = actions.onRestore, enabled = !state.busy) {
                Text(stringResource(Res.string.library_viewer_restore))
            }
        }
        AdaptiveTextButton(onClick = { actions.onShowVersion(null) }) {
            Text(stringResource(Res.string.library_viewer_show_newest))
        }
    }
    AdaptiveDivider()
}

@Composable
private fun LiveDataNotice(onOpenWeb: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.library_viewer_live_off),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        AdaptiveTextButton(onClick = onOpenWeb) { Text(stringResource(Res.string.library_viewer_open_web)) }
    }
    AdaptiveDivider()
}

@Composable
internal fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.library_viewer_rename_title)) },
        text = {
            AdaptiveOutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            AdaptiveTextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(Res.string.library_viewer_save))
            }
        },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** Names the artifact: in Liquid Glass the question may open beside another row. */
@Composable
internal fun DeleteDialog(name: String?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AdaptiveConfirmation(
        title = name?.let { stringResource(Res.string.library_viewer_delete_named, it) }
            ?: stringResource(Res.string.library_viewer_delete_title),
        confirmLabel = stringResource(Res.string.delete),
        cancelLabel = stringResource(Res.string.cancel),
        onConfirm = onDelete,
        onDismiss = onDismiss,
        text = { Text(stringResource(Res.string.library_viewer_delete_body)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VersionsSheet(versions: List<LibraryVersionRow>, shown: Int?, actions: LibraryArtifactViewerActions) {
    AdaptiveModalBottomSheet(onDismissRequest = actions.onCloseVersions) {
        Text(
            text = stringResource(Res.string.library_viewer_versions),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn {
            items(versions, key = { it.number }) { version ->
                val files = pluralStringResource(Res.plurals.library_viewer_files, version.fileCount, version.fileCount)
                Column(
                    Modifier.fillMaxWidth()
                        .clickable {
                            actions.onCloseVersions()
                            actions.onShowVersion(version.number)
                        }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.library_viewer_version_files, version.number, files),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (version.number == shown) FontWeight.SemiBold else null,
                    )
                    version.label?.takeIf(String::isNotBlank)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
