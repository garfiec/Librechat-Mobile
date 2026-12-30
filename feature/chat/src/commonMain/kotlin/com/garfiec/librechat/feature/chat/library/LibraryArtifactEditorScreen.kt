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
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun LibraryArtifactEditorScreen(
    artifactId: String,
    /** The file to start with. */
    path: String,
    onBack: () -> Unit,
    /** The changes are in the version. */
    onPublish: (version: Int, path: String?) -> Unit,
    onSeeVersion: (version: Int, path: String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryArtifactEditorViewModel = koinViewModel(key = "libraryEditor:$artifactId") {
        parametersOf(artifactId, path)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exit by viewModel.exit.collectAsStateWithLifecycle()
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnPublish by rememberUpdatedState(onPublish)
    val currentOnSeeVersion by rememberUpdatedState(onSeeVersion)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.save() }
    LaunchedEffect(exit) {
        when (val end = exit) {
            LibraryEditorExit.Back -> currentOnBack()
            is LibraryEditorExit.Published -> currentOnPublish(end.version, end.path)
            null -> Unit
        }
    }
    val actions = remember(viewModel) {
        LibraryArtifactEditorActions(
            onBack = viewModel::requestBack,
            onRetry = viewModel::retry,
            onChoose = viewModel::choose,
            onPublish = viewModel::requestPublish,
            onPublishOnTop = viewModel::publishOnTop,
            onSeeVersion = { currentOnSeeVersion(it, viewModel.state.value.file?.path) },
            onReplace = viewModel::requestReplace,
            onCheckAgain = viewModel::checkAgain,
            onProblem = viewModel::goToProblem,
            question = LibraryEditorQuestionActions(
                onDismiss = viewModel::dismissQuestion,
                onResume = viewModel::resumeDraft,
                onDiscardDraft = viewModel::discardDraft,
                onDiscard = viewModel::discard,
                onPublish = viewModel::publish,
                onReplace = viewModel::replace,
            ),
        )
    }
    LibraryArtifactEditorContent(state, actions, modifier)
}
