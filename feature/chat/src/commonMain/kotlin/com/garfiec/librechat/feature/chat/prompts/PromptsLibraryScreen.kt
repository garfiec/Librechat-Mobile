package com.garfiec.librechat.feature.chat.prompts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.ui.components.acl.AclSharingSheet
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.dialog_title_share_prompt
import com.garfiec.librechat.feature.chat.resources.library_share_everyone
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PromptsLibraryScreen(
    onNavigateBack: () -> Unit,
    onUseInChat: (text: String, groupId: String?) -> Unit,
    onNavigateToEditor: (groupId: String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PromptsViewModel = koinViewModel(),
    shareViewModel: PromptShareViewModel = koinViewModel(),
    usageViewModel: PromptUsageViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions: PromptsLibraryActions = viewModel

    // Keyed on the revision from inside the composition, so the reload happens when this list is on
    // screen: a user who saves three prompts in a row pays one reload on return, and a screen that
    // stays composed still reloads as soon as one lands.
    val promptLibraryRevision by viewModel.promptLibraryRevision.collectAsStateWithLifecycle()
    LaunchedEffect(promptLibraryRevision) {
        viewModel.refreshIfStale()
        shareViewModel.load()
    }
    val share by shareViewModel.uiState.collectAsStateWithLifecycle()
    val usage by usageViewModel.usage.state.collectAsStateWithLifecycle()
    val openGroupId = uiState.selectedGroup?.id
    LaunchedEffect(openGroupId) { usageViewModel.usage.follow(openGroupId?.let { UsageItem(UsageKind.PROMPT, it) }) }
    val access by shareViewModel.access.state.collectAsStateWithLifecycle()

    PromptsLibraryContent(
        uiState = uiState,
        actions = actions,
        share = share,
        onShare = shareViewModel.access::open,
        onNavigateBack = onNavigateBack,
        onUseInChat = onUseInChat,
        onNavigateToEditor = onNavigateToEditor,
        modifier = modifier,
        usage = usage,
        onUsagePeriodChange = usageViewModel.usage::setPeriod,
        onRetryUsage = usageViewModel.usage::retry,
    )
    AclSharingSheet(
        state = access,
        title = stringResource(Res.string.dialog_title_share_prompt),
        publicLabel = stringResource(Res.string.library_share_everyone),
        actions = shareViewModel.actions,
        onDismiss = shareViewModel.access::close,
        selfId = share.viewerId,
    )
}
