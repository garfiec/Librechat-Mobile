package com.garfiec.librechat.feature.chat.prompts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.ui.components.marketplace.MarketplacePublishSheet
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun PromptEditorScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    groupId: String? = null,
    viewModel: PromptEditorViewModel = koinViewModel { parametersOf(groupId) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions: PromptEditorActions = viewModel
    val publishViewModel: PromptPublishViewModel = koinViewModel()
    val publish = publishViewModel.publish
    val canPublish by publish.available.collectAsStateWithLifecycle()
    val publishState by publish.state.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.groupId) { publish.bind(ListingKind.PROMPT, uiState.groupId) }

    PromptEditorContent(
        uiState = uiState,
        commandState = viewModel.commandState,
        actions = actions,
        onBack = onBack,
        modifier = modifier,
        onPublish = uiState.groupId?.takeIf { canPublish }?.let { id ->
            { publish.open(ListingKind.PROMPT, id, uiState.name, uiState.oneliner) }
        },
    )
    MarketplacePublishSheet(publishState, publishViewModel.actions)
}
