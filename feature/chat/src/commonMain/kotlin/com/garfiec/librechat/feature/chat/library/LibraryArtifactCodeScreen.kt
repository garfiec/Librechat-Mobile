package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.components.LocalFileNotice
import com.garfiec.librechat.feature.chat.components.NamedFile
import com.garfiec.librechat.feature.chat.components.rememberAttachmentFileActions
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.library_code_copy_failed
import com.garfiec.librechat.feature.chat.resources.library_updated
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun LibraryArtifactCodeScreen(
    artifactId: String,
    version: Int,
    onBack: () -> Unit,
    /** Opens the editor on a file. Null offers none. */
    onEdit: ((path: String) -> Unit)?,
    modifier: Modifier = Modifier,
    path: String? = null,
    viewModel: LibraryArtifactCodeViewModel = koinViewModel(key = "libraryCode:$artifactId:$version") {
        parametersOf(artifactId, version, path)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = rememberClipboardWriter()
    val files = rememberAttachmentFileActions()
    val notice by rememberUpdatedState(LocalFileNotice.current)
    val copyFailed by rememberUpdatedState(stringResource(Res.string.library_code_copy_failed))
    val currentOnEdit by rememberUpdatedState(onEdit)
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.catchUp() }
    LaunchedEffect(state.updatedTo) {
        val version = state.updatedTo ?: return@LaunchedEffect
        notice(getString(Res.string.library_updated, version))
        viewModel.endUpdate(version)
    }
    val actions = remember(viewModel, onBack, clipboard, files) {
        LibraryArtifactCodeActions(
            onBack = onBack,
            onRetry = viewModel::retry,
            onChoose = viewModel::choose,
            onEdit = { viewModel.state.value.file?.let { currentOnEdit?.invoke(it.path) } },
            onCopy = {
                // Android's clipboard refuses a text over about half a million characters by throwing.
                val isCopied = runCatching { clipboard.copy(viewModel.text.orEmpty(), "Code") }.isSuccess
                if (!isCopied) notice(copyFailed)
                isCopied
            },
            onFileAction = { action ->
                val current = viewModel.state.value
                current.file?.let { file ->
                    val name = libraryFileName(file.path)
                    val mime = libraryFileMime(name, current.content)
                    files.run(NamedFile(file.path, name, mime), action) { viewModel.download(file) }
                }
            },
        )
    }
    LibraryArtifactCodeContent(
        state = state.copy(canEdit = state.canEdit && onEdit != null),
        actions = actions,
        modifier = modifier,
        busy = state.file?.let { files.busyAction(it.path) },
    )
}
