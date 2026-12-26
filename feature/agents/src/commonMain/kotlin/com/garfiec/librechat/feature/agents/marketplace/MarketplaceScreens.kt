package com.garfiec.librechat.feature.agents.marketplace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.agents.screen.AgentMarketplaceScreen
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * The marketplace entry: Marketplace v2 where the server serves `marketplaceV2` and the role has
 * MARKETPLACE USE, else the v1 agent marketplace. Nothing draws until that is known, so neither
 * flashes in first.
 */
@Composable
fun MarketplaceScreen(
    onOpenListing: (slug: String) -> Unit,
    onOpenAgents: () -> Unit,
    onAgentClick: (String) -> Unit,
    onCreateAgent: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onStartChat: (String) -> Unit = onAgentClick,
    viewModel: ListingsViewModel = koinViewModel(),
) {
    val available by viewModel.available.collectAsStateWithLifecycle()
    when (available) {
        true -> ListingsScreen(onOpenListing, onOpenAgents, onBack, modifier)
        false -> AgentMarketplaceScreen(
            onAgentClick = onAgentClick,
            onStartChat = onStartChat,
            onCreateAgent = onCreateAgent,
            onBack = onBack,
            modifier = modifier,
        )
        null -> Unit
    }
}

@Composable
private fun ListingsScreen(
    onOpenListing: (String) -> Unit,
    onOpenAgents: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    viewModel: ListingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshOnReturn() }
    ListingsContent(
        state = state,
        actions = ListingsActions(
            onBack = onBack,
            onOpenAgents = onOpenAgents,
            onKind = viewModel::onKind,
            onQuery = viewModel::onQuery,
            onPopular = viewModel::onPopular,
            onMine = viewModel::onMine,
            onOpen = onOpenListing,
            onRetry = viewModel::retry,
            onLoadMore = viewModel::loadMore,
        ),
        modifier = modifier,
    )
}

@Composable
fun ListingDetailScreen(
    slug: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ListingDetailViewModel = koinViewModel(key = "listing:$slug") { parametersOf(slug) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ListingDetailContent(
        state = state,
        actions = ListingDetailActions(
            onBack = onBack,
            onRetry = viewModel::retry,
            onConfirm = viewModel::confirm,
            onDismissConfirm = viewModel::dismissConfirm,
            onDeleteCopy = viewModel::setDeleteCopy,
            onRun = viewModel::run,
            onRelist = viewModel::relist,
            onCheckStatus = viewModel::checkStatus,
            onNoticeShown = viewModel::noticeShown,
        ),
        modifier = modifier,
    )
}
