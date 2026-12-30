package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.components.LocalFileNotice
import com.garfiec.librechat.feature.chat.components.NamedFile
import com.garfiec.librechat.feature.chat.components.rememberAttachmentFileActions
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.library_code_copy_failed
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun LibraryArtifactCodeScreen(
    artifactId: String,
    version: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryArtifactCodeViewModel = koinViewModel(key = "libraryCode:$artifactId:$version") {
        parametersOf(artifactId, version)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = rememberClipboardWriter()
    val files = rememberAttachmentFileActions()
    val notice by rememberUpdatedState(LocalFileNotice.current)
    val copyFailed by rememberUpdatedState(stringResource(Res.string.library_code_copy_failed))
    val actions = remember(viewModel, onBack, clipboard, files) {
        LibraryArtifactCodeActions(
            onBack = onBack,
            onRetry = viewModel::retry,
            onChoose = viewModel::choose,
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
    LibraryArtifactCodeContent(state, actions, modifier, busy = state.file?.let { files.busyAction(it.path) })
}
