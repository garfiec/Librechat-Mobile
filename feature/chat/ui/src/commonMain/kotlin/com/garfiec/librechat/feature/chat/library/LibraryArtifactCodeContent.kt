package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.visible
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveFilledTonalButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.media.FileAction
import com.garfiec.librechat.core.ui.media.FileActionsMenu
import com.garfiec.librechat.core.ui.platform.formatFileSize
import com.garfiec.librechat.feature.chat.components.CodeView
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_back
import com.garfiec.librechat.feature.chat.resources.cd_copied
import com.garfiec.librechat.feature.chat.resources.cd_copy_code
import com.garfiec.librechat.feature.chat.resources.cd_save_to_device
import com.garfiec.librechat.feature.chat.resources.edit
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.file_updated
import com.garfiec.librechat.feature.chat.resources.label_code
import com.garfiec.librechat.feature.chat.resources.library_code_choose
import com.garfiec.librechat.feature.chat.resources.library_code_load_failed
import com.garfiec.librechat.feature.chat.resources.library_code_not_text
import com.garfiec.librechat.feature.chat.resources.library_code_too_large
import com.garfiec.librechat.feature.chat.resources.library_row_meta
import com.garfiec.librechat.feature.chat.resources.library_viewer_load_failed
import com.garfiec.librechat.feature.chat.resources.shared_artifact_gone
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

class LibraryArtifactCodeActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onChoose: (LibraryCodeFile) -> Unit = {},
    val onEdit: () -> Unit = {},
    /** Whether the text was copied. */
    val onCopy: () -> Boolean = { true },
    val onFileAction: (FileAction) -> Unit = {},
)

/** The files of an artifact's version. [busy] is the action whose file is being fetched. */
@Composable
fun LibraryArtifactCodeContent(
    state: LibraryArtifactCodeUiState,
    actions: LibraryArtifactCodeActions,
    modifier: Modifier = Modifier,
    busy: FileAction? = null,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            val title = state.title ?: stringResource(Res.string.exhibit_untitled)
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), actions.onBack),
                    title = BarTitle(
                        text = stringResource(Res.string.label_code),
                        subtitle = stringResource(Res.string.library_row_meta, title, state.version),
                    ),
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            state.file?.let { file ->
                FileRow(file, state, actions, busy)
                AdaptiveDivider()
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CodeBody(state, actions, busy)
            }
        }
    }
}

@Composable
private fun CodeBody(state: LibraryArtifactCodeUiState, actions: LibraryArtifactCodeActions, busy: FileAction?) {
    when (val content = state.content) {
        LibraryCodeContent.Loading -> LoadingIndicator()
        LibraryCodeContent.Failed -> ErrorBanner(
            message = stringResource(
                if (state.file == null) Res.string.library_viewer_load_failed else Res.string.library_code_load_failed,
            ),
            onRetry = actions.onRetry,
        )
        LibraryCodeContent.Gone -> ErrorBanner(message = stringResource(Res.string.shared_artifact_gone))
        LibraryCodeContent.NotText, LibraryCodeContent.TooLarge -> state.file?.let { file ->
            val isTooLarge = content == LibraryCodeContent.TooLarge
            val message = if (isTooLarge) Res.string.library_code_too_large else Res.string.library_code_not_text
            BoxWithConstraints {
                EmptyState(
                    title = stringResource(message, isolated(file.path.substringAfterLast('/'))),
                    // A long name in a large font can be higher than the screen.
                    modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(16.dp),
                    description = formatFileSize(file.size),
                    icon = Icons.Outlined.Description,
                    action = {
                        AdaptiveFilledTonalButton(onClick = { actions.onFileAction(FileAction.SAVE) }, enabled = busy == null) {
                            Text(stringResource(Res.string.cd_save_to_device))
                        }
                    },
                )
            }
        }
        // Another file starts at its top, a newer version of the same one where that was scrolled to.
        is LibraryCodeContent.Text -> key(state.file?.path) { CodeView(content.rows, content.language, Modifier.fillMaxSize()) }
    }
}

@Composable
private fun FileRow(file: LibraryCodeFile, state: LibraryArtifactCodeUiState, actions: LibraryArtifactCodeActions, busy: FileAction?) {
    val content = state.content
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        LibraryFileChooser(file, state.files, actions.onChoose, Modifier.weight(1f))
        if (state.canEdit && content is LibraryCodeContent.Text) {
            AdaptiveIconButton(onClick = actions.onEdit) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = stringResource(Res.string.edit),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (content is LibraryCodeContent.Text) CopyButton(content, actions.onCopy)
        FileActionsMenu(
            onAction = actions.onFileAction,
            busy = busy != null,
            enabled = content is LibraryCodeContent.Text || content == LibraryCodeContent.NotText || content == LibraryCodeContent.TooLarge,
            icon = Icons.Outlined.Download,
        )
    }
}

@Composable
internal fun LibraryFileChooser(
    file: LibraryCodeFile,
    files: List<LibraryCodeFile>,
    onChoose: (LibraryCodeFile) -> Unit,
    modifier: Modifier = Modifier,
    /** Paths of the files marked as changed. */
    changed: Set<String> = emptySet(),
) {
    var expanded by remember { mutableStateOf(false) }
    val opens = if (files.size > 1) {
        Modifier.clickable(onClickLabel = stringResource(Res.string.library_code_choose), role = Role.DropdownList) { expanded = true }
    } else {
        Modifier
    }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().then(opens).heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = visible(file.path),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                // On one line, as a longer name is only cut in its middle there.
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (files.size > 1) {
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, offset = DpOffset(16.dp, 0.dp)) {
            FileChoices(file, files, changed) { choice ->
                expanded = false
                onChoose(choice)
            }
        }
    }
}

/** The menu's rows, apart so that a preview can draw them without a popup. */
@Composable
internal fun FileChoices(
    file: LibraryCodeFile,
    files: List<LibraryCodeFile>,
    changed: Set<String> = emptySet(),
    onChoose: (LibraryCodeFile) -> Unit,
) {
    Column {
        files.forEach { choice ->
            val isShown = choice.path == file.path
            val mark = if (choice.path in changed) stringResource(Res.string.file_updated) else null
            AdaptiveDropdownMenuItem(
                text = {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(visible(choice.path), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull(formatFileSize(choice.size), mark).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                trailingIcon = { if (isShown) Icon(Icons.Default.Check, contentDescription = null) },
                onClick = { onChoose(choice) },
                modifier = Modifier.semantics { selected = isShown },
            )
        }
    }
}

@Composable
private fun CopyButton(content: LibraryCodeContent.Text, onCopy: () -> Boolean) {
    var copied by remember(content) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(COPIED_SHOWS_MS)
        copied = false
    }
    AdaptiveIconButton(onClick = { copied = onCopy() }) {
        Icon(
            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
            contentDescription = stringResource(if (copied) Res.string.cd_copied else Res.string.cd_copy_code),
            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val COPIED_SHOWS_MS = 3000L
