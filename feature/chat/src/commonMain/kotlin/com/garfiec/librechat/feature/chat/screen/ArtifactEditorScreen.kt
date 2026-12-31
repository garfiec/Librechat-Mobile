package com.garfiec.librechat.feature.chat.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorActions
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactEditorContent
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.chat.viewmodel.ArtifactEditorViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ArtifactEditorScreen(place: ArtifactPlace, title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // Outlives the process, unlike the text it stands for: a new ViewModel that finds this alone says what was lost.
    var isUnstored by rememberSaveable { mutableStateOf(false) }
    val viewModel = koinViewModel<ArtifactEditorViewModel> { parametersOf(place, isUnstored) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isDone by viewModel.isDone.collectAsStateWithLifecycle()
    val currentOnBack by rememberUpdatedState(onBack)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.keep() }
    LaunchedEffect(state.isUnstored) { isUnstored = state.isUnstored }
    LaunchedEffect(isDone) { if (isDone) currentOnBack() }
    val actions = remember(viewModel) {
        ArtifactEditorActions(
            onBack = viewModel::requestBack,
            onRetry = viewModel::retry,
            onSave = viewModel::save,
            onSaveMine = viewModel::saveMine,
            onShowChange = viewModel::showChange,
            onDiscard = viewModel::discard,
            onKeepEditing = viewModel::keepEditing,
        )
    }
    ArtifactEditorContent(title, state, actions, modifier)
}
