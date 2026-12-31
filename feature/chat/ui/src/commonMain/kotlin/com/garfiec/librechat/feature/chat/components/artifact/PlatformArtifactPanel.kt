package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.media.FileActionItems
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.components.ChatArtifactLibraryGate
import com.garfiec.librechat.feature.chat.components.CodeBlock
import com.garfiec.librechat.feature.chat.components.LocalArtifactFileActions
import com.garfiec.librechat.feature.chat.components.LocalChatContentRenderers
import com.garfiec.librechat.feature.chat.components.previewContent
import com.garfiec.librechat.feature.chat.components.rememberAttachmentFileActions
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_share
import com.garfiec.librechat.feature.chat.resources.artifact_restart
import com.garfiec.librechat.feature.chat.resources.artifact_save_png
import com.garfiec.librechat.feature.chat.resources.artifact_save_svg
import com.garfiec.librechat.feature.chat.resources.artifact_share_source
import com.garfiec.librechat.feature.chat.resources.artifact_view_preview
import com.garfiec.librechat.feature.chat.resources.cd_add_artifact_to_home_screen
import com.garfiec.librechat.feature.chat.resources.cd_close
import com.garfiec.librechat.feature.chat.resources.cd_exit_fullscreen
import com.garfiec.librechat.feature.chat.resources.cd_fullscreen
import com.garfiec.librechat.feature.chat.resources.cd_more_options
import com.garfiec.librechat.feature.chat.resources.edit
import com.garfiec.librechat.feature.chat.resources.library_view_code
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class ArtifactTab { CODE, PREVIEW }

fun isPreviewableType(type: String): Boolean =
    when (ArtifactType.from(type)) {
        ArtifactType.MERMAID,
        ArtifactType.REACT,
        ArtifactType.SVG,
        ArtifactType.MARKDOWN,
        ArtifactType.HTML,
        ArtifactType.PLAIN,
        -> true
        ArtifactType.CODE -> false
    }

/**
 * Stateful artifact viewer, in whatever shape it is shown. Holds the selected version and
 * Code/Preview tab; renders [ArtifactViewerBody].
 *
 * [inSheet]: it sits in a sheet dragged by its handle, so it shows no Close button and keeps
 * scrolls inside from dragging the sheet. [onExpand] is null where it already fills the window;
 * [onCollapse] (null unless expanded) puts it back in the shape it was expanded from.
 */
@Composable
fun ArtifactViewer(
    artifact: Artifact,
    versions: List<Artifact>,
    inSheet: Boolean,
    onClose: () -> Unit,
    onExpand: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onCollapse: (() -> Unit)? = null,
) {
    // Found as the instance tapped, never by number: models rarely write one, so versions share it.
    // An equal one stands in when the message was parsed again since.
    var currentVersionIndex by remember(artifact, versions) {
        val tapped = versions.indexOfFirst { it === artifact }
        mutableIntStateOf(if (tapped >= 0) tapped else versions.indexOf(artifact).coerceAtLeast(0))
    }
    val currentArtifact = versions.getOrElse(currentVersionIndex) { artifact }
    val renderers = LocalChatContentRenderers.current
    val isPreviewable = isPreviewableType(currentArtifact.type) && renderers.artifactPreview != null

    // Previewable artifacts open on Preview; code-only artifacts have nothing else to show.
    var selectedTab by remember {
        mutableStateOf(if (isPreviewable) ArtifactTab.PREVIEW else ArtifactTab.CODE)
    }

    var restarts by remember { mutableIntStateOf(0) }

    val isDarkTheme = isSurfaceDark()
    val shareArtifact = renderers.shareArtifact
    // Null unless a home-screen-pin provider is in scope (Android chat/media entries). The shortcut
    // viewer itself doesn't provide it, so a pinned artifact can't be re-pinned from its own screen.
    val addToHomeScreen = LocalAddArtifactToHomeScreen.current
    val editArtifact = LocalEditArtifact.current.takeIf { currentArtifact.place != null }

    ArtifactViewerBody(
        artifact = currentArtifact,
        versionCount = versions.size,
        currentVersionIndex = currentVersionIndex,
        onPreviousVersion = { if (currentVersionIndex > 0) currentVersionIndex-- },
        onNextVersion = { if (currentVersionIndex < versions.size - 1) currentVersionIndex++ },
        isPreviewable = isPreviewable,
        selectedTab = selectedTab,
        onSelectTab = { selectedTab = it },
        restarts = restarts,
        onRestart = { restarts++ },
        isDarkTheme = isDarkTheme,
        inSheet = inSheet,
        canExpand = onExpand != null,
        onExpand = { onExpand?.invoke() },
        onCollapse = onCollapse,
        onClose = onClose,
        onShare = shareArtifact?.let { share -> { share(currentArtifact) } },
        onAddToHomeScreen = addToHomeScreen?.let { add -> { add(currentArtifact) } },
        onEdit = editArtifact?.let { edit -> { edit(currentArtifact, versions) } },
        modifier = modifier,
    )
}

@Composable
private fun ArtifactViewerBody(
    artifact: Artifact,
    versionCount: Int,
    currentVersionIndex: Int,
    onPreviousVersion: () -> Unit,
    onNextVersion: () -> Unit,
    isPreviewable: Boolean,
    selectedTab: ArtifactTab,
    onSelectTab: (ArtifactTab) -> Unit,
    restarts: Int,
    onRestart: () -> Unit,
    isDarkTheme: Boolean,
    inSheet: Boolean,
    canExpand: Boolean,
    onExpand: () -> Unit,
    onCollapse: (() -> Unit)?,
    onClose: () -> Unit,
    onShare: (() -> Unit)?,
    onAddToHomeScreen: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Compact header: [close] title  [version nav]  [menu] [full screen]
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // On a narrow phone the version nav takes a row of its own, or the title is squeezed out.
            val narrow = maxWidth < NARROW_HEADER_BELOW
            val versionNav: @Composable (Modifier) -> Unit = { navModifier ->
                ArtifactVersionNav(
                    currentIndex = currentVersionIndex,
                    totalVersions = versionCount,
                    onPrevious = onPreviousVersion,
                    onNext = onNextVersion,
                    modifier = navModifier,
                )
            }
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (inSheet) 16.dp else 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!inSheet) {
                        AdaptiveIconButton(onClick = onClose) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(Res.string.cd_close),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Text(
                        text = artifact.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (versionCount > 1 && !narrow) versionNav(Modifier)
                    ArtifactMenu(
                        artifact = artifact,
                        isPreviewable = isPreviewable,
                        selectedTab = selectedTab,
                        onSelectTab = onSelectTab,
                        onRestart = onRestart,
                        onShare = onShare,
                        onAddToHomeScreen = onAddToHomeScreen,
                    )
                    FullScreenButton(onExpand.takeIf { canExpand }, onCollapse)
                }
                if (versionCount > 1 && narrow) versionNav(Modifier.padding(start = if (inSheet) 12.dp else 8.dp))
            }
        }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            // Keep the preview surface mounted across toggles; swapping it out would
            // recreate the WebView and reload it (a full-panel flash). Code layers on top.
            if (isPreviewable) {
                val preview = LocalChatContentRenderers.current.artifactPreview
                val previewContent = remember(artifact) { artifact.previewContent }
                ChatArtifactLibraryGate(
                    content = previewContent,
                    type = artifact.type,
                    modifier = Modifier.fillMaxSize(),
                    fillHeight = true,
                    blockSheetDrag = inSheet,
                ) { allowed, previewModifier ->
                    // A new page of the same origin: what it saved stays, what it only held in memory is gone.
                    key(restarts) { preview?.invoke(artifact, previewContent, isDarkTheme, previewModifier, allowed) }
                }
            }
            if (!isPreviewable || selectedTab == ArtifactTab.CODE) {
                val codeScrollState = rememberScrollState()
                // Edge-to-edge preview, but keep horizontal padding on code for readability.
                var codeModifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                if (inSheet) {
                    // Isolate code scrolling from the bottom sheet's drag gesture.
                    codeModifier = codeModifier.nestedScroll(remember { SheetScrollBlocker(codeScrollState) })
                }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    if (onEdit != null) {
                        AdaptiveIconButton(onClick = onEdit, modifier = Modifier.align(Alignment.End).padding(end = 4.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(Res.string.edit),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Box(modifier = codeModifier.verticalScroll(codeScrollState)) {
                        CodeBlock(
                            code = artifact.content,
                            language = artifact.language,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FullScreenButton(onExpand: (() -> Unit)?, onCollapse: (() -> Unit)?) {
    val onClick = onCollapse ?: onExpand ?: return
    AdaptiveIconButton(onClick = onClick) {
        Icon(
            imageVector = if (onCollapse != null) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
            contentDescription = stringResource(if (onCollapse != null) Res.string.cd_exit_fullscreen else Res.string.cd_fullscreen),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What can be done with the artifact, behind one button. */
@Composable
private fun ArtifactMenu(
    artifact: Artifact,
    isPreviewable: Boolean,
    selectedTab: ArtifactTab,
    onSelectTab: (ArtifactTab) -> Unit,
    onRestart: () -> Unit,
    onShare: (() -> Unit)?,
    onAddToHomeScreen: (() -> Unit)?,
) {
    val source = artifact.source
    if (!isPreviewable && source == null && onShare == null && onAddToHomeScreen == null) return
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val fileActions = if (source == null) null else LocalArtifactFileActions.current ?: rememberAttachmentFileActions()
    val attachment = remember(source) {
        source?.let { Attachment(fileId = it.fileId, filepath = it.filepath, filename = it.filename, type = it.mime) }
    }
    val isBusy = attachment != null && fileActions?.busyAction(attachment) != null
    val isDiagram = ArtifactType.from(artifact.type) == ArtifactType.MERMAID
    val diagram = LocalDiagramExport.current.takeIf { isDiagram && isPreviewable }
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun Item(label: StringResource, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) = AdaptiveDropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = {
            expanded = false
            onClick()
        },
    )

    Box {
        val label = stringResource(Res.string.cd_more_options)
        AdaptiveIconButton(onClick = { expanded = true }, modifier = Modifier.semantics { contentDescription = label }) {
            if (isBusy) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(20.dp), color = tint, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.MoreVert, contentDescription = null, tint = tint)
            }
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (diagram != null) {
                val save = diagram.save
                Item(Res.string.artifact_save_png, Icons.Outlined.Image, enabled = save != null) {
                    save?.invoke(DiagramFormat.PNG, artifact.title)
                }
                Item(Res.string.artifact_save_svg, Icons.Outlined.SaveAlt, enabled = save != null) {
                    save?.invoke(DiagramFormat.SVG, artifact.title)
                }
            } else if (isPreviewable && !isDiagram && selectedTab == ArtifactTab.PREVIEW) {
                Item(Res.string.artifact_restart, Icons.Default.RestartAlt, onClick = onRestart)
            }
            // A generated file: Open in, Save and Share act on the original file, not the text shown.
            if (fileActions != null && attachment != null) {
                FileActionItems(enabled = !isBusy) { action ->
                    expanded = false
                    fileActions.run(attachment, action)
                }
            } else if (onShare != null) {
                Item(if (isDiagram) Res.string.artifact_share_source else Res.string.action_share, Icons.Default.Share, onClick = onShare)
            }
            if (onAddToHomeScreen != null) {
                Item(Res.string.cd_add_artifact_to_home_screen, Icons.AutoMirrored.Filled.AddToHomeScreen, onClick = onAddToHomeScreen)
            }
            if (isPreviewable) {
                if (selectedTab == ArtifactTab.PREVIEW) {
                    Item(Res.string.library_view_code, Icons.Default.Code) { onSelectTab(ArtifactTab.CODE) }
                } else {
                    Item(Res.string.artifact_view_preview, Icons.Default.Visibility) { onSelectTab(ArtifactTab.PREVIEW) }
                }
            }
        }
    }
}

private val NARROW_HEADER_BELOW = 360.dp

/**
 * Intercepts all vertical scroll and manually dispatches it to the given [ScrollState],
 * then reports it all as consumed so the parent ModalBottomSheet never receives it.
 * This isolates the content's scrolling from the sheet's drag gesture.
 */
class SheetScrollBlocker(private val scrollState: ScrollState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y != 0f) {
            scrollState.dispatchRawDelta(-available.y)
        }
        return Offset(0f, available.y)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        return Offset(0f, available.y)
    }
}
