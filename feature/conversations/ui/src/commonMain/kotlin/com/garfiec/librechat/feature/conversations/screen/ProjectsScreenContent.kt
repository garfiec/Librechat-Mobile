package com.garfiec.librechat.feature.conversations.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveFloatingActionButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.UnderBarsPullToRefreshBox
import com.garfiec.librechat.core.ui.components.UpToTwoColumns
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.components.topbar.MaterialBarStyle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.core.ui.theme.chromeColors
import com.garfiec.librechat.feature.conversations.components.ProjectDeleteDialog
import com.garfiec.librechat.feature.conversations.components.ProjectEditorSheet
import com.garfiec.librechat.feature.conversations.components.ProjectMenuButton
import com.garfiec.librechat.feature.conversations.components.ProjectSaveOutcome
import com.garfiec.librechat.feature.conversations.components.ProjectTile
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.back
import com.garfiec.librechat.feature.conversations.resources.project_chat_count
import com.garfiec.librechat.feature.conversations.resources.project_create
import com.garfiec.librechat.feature.conversations.resources.project_create_confirm
import com.garfiec.librechat.feature.conversations.resources.project_create_failed
import com.garfiec.librechat.feature.conversations.resources.project_edit
import com.garfiec.librechat.feature.conversations.resources.project_new
import com.garfiec.librechat.feature.conversations.resources.project_shared_by
import com.garfiec.librechat.feature.conversations.resources.project_sort_activity
import com.garfiec.librechat.feature.conversations.resources.project_sort_created
import com.garfiec.librechat.feature.conversations.resources.project_sort_custom
import com.garfiec.librechat.feature.conversations.resources.project_sort_label
import com.garfiec.librechat.feature.conversations.resources.project_sort_name
import com.garfiec.librechat.feature.conversations.resources.project_unassigned
import com.garfiec.librechat.feature.conversations.resources.project_unassigned_subtitle
import com.garfiec.librechat.feature.conversations.resources.project_update_failed
import com.garfiec.librechat.feature.conversations.resources.projects_count
import com.garfiec.librechat.feature.conversations.resources.projects_empty
import com.garfiec.librechat.feature.conversations.resources.projects_empty_description
import com.garfiec.librechat.feature.conversations.resources.projects_load_failed
import com.garfiec.librechat.feature.conversations.resources.projects_no_match
import com.garfiec.librechat.feature.conversations.resources.projects_search
import com.garfiec.librechat.feature.conversations.resources.projects_shared_cut
import com.garfiec.librechat.feature.conversations.resources.projects_shared_with_you
import com.garfiec.librechat.feature.conversations.resources.projects_title
import com.garfiec.librechat.feature.conversations.resources.save
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectSort
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectsUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// One column on phones; two once each would still be this wide (tablets, an unfolded Fold).
private val ProjectCardMinWidth = 300.dp
private val CardShape = RoundedCornerShape(16.dp)
private const val PLACEHOLDER_COUNT = 3

/** `ProjectsScreen`'s page, from its state. [descriptionLimit] caps the editor's description. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreenContent(
    state: ProjectsUiState,
    descriptionLimit: Int,
    snackbarHostState: SnackbarHostState,
    onProjectClick: (projectId: String, projectName: String) -> Unit,
    onNavigateBack: () -> Unit,
    onNewChatInProject: (projectId: String, projectName: String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSortChange: (ProjectSort) -> Unit,
    onCreateProject: (name: String, description: String, onResult: (ProjectSaveOutcome) -> Unit) -> Unit,
    onEditProject: (
        projectId: String,
        name: String,
        description: String,
        onResult: (ProjectSaveOutcome) -> Unit,
    ) -> Unit,
    onDeleteProject: (projectId: String) -> Unit,
    modifier: Modifier = Modifier,
    onRetryLoadMore: () -> Unit = {},
) {
    val uiState by rememberUpdatedState(state)
    var showCreateDialog by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<ChatProject?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatProject?>(null) }

    val unassignedLabel = stringResource(Res.string.project_unassigned)

    val gridState = rememberLazyGridState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisibleIndex = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = gridState.layoutInfo.totalItemsCount
            lastVisibleIndex >= totalItems - 3 && uiState.hasMore && !uiState.isLoading && !uiState.loadMoreFailed
        }
    }
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(Unit) {
        snapshotFlow { shouldLoadMore }.collect { if (it) currentOnLoadMore() }
    }

    // From the search the shown list answers, not the typed one, which runs ahead of the results.
    val isSearching = uiState.shownQuery.isNotEmpty()
    val isFirstLoad = uiState.isLoading && uiState.projects.isEmpty()
    val loadFailed = uiState.loadFailed && uiState.projects.isEmpty() && !uiState.isLoading
    val hasNoProjects = uiState.projects.isEmpty() && uiState.sharedProjects.isEmpty() &&
        !uiState.isLoading && !isSearching && !loadFailed

    AdaptiveScaffold(
        modifier = modifier,
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.back), onNavigateBack),
                    title = BarTitle(stringResource(Res.string.projects_title)),
                ),
                materialStyle = MaterialBarStyle(translucent = true),
            )
        },
        floatingActionButton = {
            // The empty state carries its own create button; two would compete.
            if (!hasNoProjects && uiState.canCreate) {
                AdaptiveFloatingActionButton(onClick = { showCreateDialog = true }) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(Res.string.project_new), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        },
    ) { innerPadding ->
        UnderBarsPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onRefresh,
            barPadding = innerPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            val minCardWidth = ProjectCardMinWidth * LocalDensity.current.fontScale
            LazyVerticalGrid(
                state = gridState,
                columns = remember(minCardWidth) { UpToTwoColumns(minCardWidth) },
                modifier = Modifier.fillMaxSize(),
                // Bottom room so the last card scrolls clear of the FAB.
                contentPadding = innerPadding + PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!hasNoProjects) {
                    fullWidthItem(key = "search") {
                        AdaptiveOutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchQueryChange,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(stringResource(Res.string.projects_search)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                        )
                    }
                    fullWidthItem(key = "sort") {
                        SortRow(uiState = uiState, onSortChange = onSortChange)
                    }
                }

                if (!isSearching) {
                    fullWidthItem(key = "unassigned") {
                        UnassignedRow(
                            label = unassignedLabel,
                            onClick = { onProjectClick(ChatProject.UNASSIGNED, unassignedLabel) },
                        )
                    }
                }

                when {
                    isFirstLoad -> items(PLACEHOLDER_COUNT, key = { "placeholder_$it" }) { ProjectCardPlaceholder() }

                    loadFailed -> fullWidthItem(key = "error") {
                        ErrorBanner(
                            message = stringResource(Res.string.projects_load_failed),
                            onRetry = onRetry,
                        )
                    }

                    hasNoProjects -> fullWidthItem(key = "empty") {
                        EmptyState(
                            title = stringResource(Res.string.projects_empty),
                            description = stringResource(Res.string.projects_empty_description),
                            icon = Icons.Default.Folder,
                            modifier = Modifier.padding(vertical = 48.dp),
                            action = if (uiState.canCreate) {
                                {
                                    AdaptiveButton(onClick = { showCreateDialog = true }) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(Res.string.project_create))
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }

                    uiState.projects.isEmpty() && uiState.sharedProjects.isEmpty() && !uiState.isLoading ->
                        fullWidthItem(key = "no_match") {
                            EmptyState(
                                title = stringResource(Res.string.projects_no_match, uiState.shownQuery),
                                icon = Icons.Default.Search,
                                modifier = Modifier.padding(vertical = 48.dp),
                            )
                        }

                    else -> items(uiState.projects, key = { it.id }, contentType = { "project" }) { project ->
                        ProjectCard(
                            project = project,
                            showDescription = descriptionLimit > 0,
                            onClick = { onProjectClick(project.id, project.name) },
                            onEdit = { editTarget = project },
                            onNewChat = { onNewChatInProject(project.id, project.name) },
                            onDelete = { deleteTarget = project },
                        )
                    }
                }

                if (!isFirstLoad && !loadFailed && uiState.sharedProjects.isNotEmpty()) {
                    sharedProjectItems(uiState, showDescription = descriptionLimit > 0, onProjectClick = onProjectClick)
                }

                if (uiState.isLoading && uiState.projects.isNotEmpty()) {
                    fullWidthItem(key = "loading_more") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AdaptiveCircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else if (uiState.loadMoreFailed && uiState.projects.isNotEmpty()) {
                    fullWidthItem(key = "load_more_failed") {
                        ErrorBanner(
                            message = stringResource(Res.string.projects_load_failed),
                            onRetry = onRetryLoadMore,
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        ProjectEditorSheet(
            title = stringResource(Res.string.project_new),
            confirmLabel = stringResource(Res.string.project_create_confirm),
            failureMessage = stringResource(Res.string.project_create_failed),
            maxDescriptionLength = descriptionLimit,
            onConfirm = onCreateProject,
            onDismiss = { showCreateDialog = false },
        )
    }

    editTarget?.let { target ->
        ProjectEditorSheet(
            title = stringResource(Res.string.project_edit),
            confirmLabel = stringResource(Res.string.save),
            initialName = target.name,
            initialDescription = target.description.orEmpty(),
            failureMessage = stringResource(Res.string.project_update_failed),
            maxDescriptionLength = descriptionLimit,
            onConfirm = { name, description, onResult -> onEditProject(target.id, name, description, onResult) },
            onDismiss = { editTarget = null },
        )
    }

    deleteTarget?.let { target ->
        ProjectDeleteDialog(
            projectName = target.name,
            onConfirm = {
                onDeleteProject(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

/** The projects others share with the user, after the user's own; opened, never edited from here. */
private fun LazyGridScope.sharedProjectItems(
    uiState: ProjectsUiState,
    showDescription: Boolean,
    onProjectClick: (projectId: String, projectName: String) -> Unit,
) {
    fullWidthItem(key = "shared_header") {
        Text(
            text = stringResource(Res.string.projects_shared_with_you),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
    }
    items(uiState.sharedProjects, key = { "shared_${it.id}" }, contentType = { "project" }) { project ->
        ProjectCard(
            project = project,
            showDescription = showDescription,
            onClick = { onProjectClick(project.id, project.name) },
            onEdit = null,
            onDelete = null,
        )
    }
    if (uiState.moreShared) {
        fullWidthItem(key = "shared_cut") {
            Text(
                text = stringResource(Res.string.projects_shared_cut),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun LazyGridScope.fullWidthItem(
    key: String,
    content: @Composable LazyGridItemScope.() -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key, content = content)

private val ProjectSort.label: StringResource
    get() = when (this) {
        ProjectSort.ACTIVITY -> Res.string.project_sort_activity
        ProjectSort.CREATED -> Res.string.project_sort_created
        ProjectSort.NAME -> Res.string.project_sort_name
        ProjectSort.CUSTOM -> Res.string.project_sort_custom
    }

@Composable
private fun SortRow(uiState: ProjectsUiState, onSortChange: (ProjectSort) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Weighted without fill: the chip keeps its size until the row is tight, then gives way first.
        Box(modifier = Modifier.weight(1f, fill = false)) {
            AdaptiveFilterChip(
                selected = true,
                onClick = { menuOpen = true },
                label = { Text(stringResource(uiState.sort.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(
                        Icons.AutoMirrored.Filled.Sort,
                        contentDescription = stringResource(Res.string.project_sort_label),
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
            AdaptiveDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = chromeColors().popover,
            ) {
                ProjectSort.entries.forEach { sort ->
                    DropdownMenuItem(
                        text = { Text(stringResource(sort.label)) },
                        trailingIcon = {
                            if (sort == uiState.sort) Icon(Icons.Default.Check, contentDescription = null)
                        },
                        onClick = {
                            menuOpen = false
                            onSortChange(sort)
                        },
                    )
                }
            }
        }
        // Only a complete list has a count worth stating; a paged one would understate it.
        if (!uiState.hasMore && uiState.projects.isNotEmpty()) {
            Text(
                text = pluralStringResource(Res.plurals.projects_count, uiState.projects.size, uiState.projects.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

/** The read-side "no project" filter. Not a project: no tile, no count, no menu. */
@Composable
private fun UnassignedRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Inbox, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.project_unassigned_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ProjectCard(
    project: ChatProject,
    /** False when descriptions are off on the server: stored ones are not shown. */
    showDescription: Boolean,
    onClick: () -> Unit,
    /** Null for a project somebody else owns: its card has no menu. */
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onNewChat: (() -> Unit)? = null,
) {
    val format = LocalDateTimeFormat.current
    val reference = LocalRelativeTimeReference.current
    val activityIso = project.lastConversationAt ?: project.updatedAt ?: project.createdAt
    val activity = remember(activityIso, format, reference) {
        activityIso?.let(::parseIsoInstantOrNull)?.listLabel(format, reference)
    }
    AdaptiveCard(
        modifier = modifier.fillMaxWidth().clip(CardShape).clickable(onClick = onClick),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ProjectTile(projectId = project.id, name = project.name, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Every slot keeps its height when empty, so cards in a grid row line up.
                if (showDescription) {
                    Text(
                        text = project.description?.trim().orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = project.owner?.let { owner ->
                            if (owner.isEmpty()) {
                                stringResource(Res.string.projects_shared_with_you)
                            } else {
                                stringResource(Res.string.project_shared_by, owner)
                            }
                        } ?: pluralStringResource(
                            Res.plurals.project_chat_count,
                            project.conversationCount,
                            project.conversationCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activity != null) {
                        Text(
                            text = activity.resolve(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
            if (onEdit != null && onDelete != null) {
                ProjectMenuButton(onEdit = onEdit, onDelete = onDelete, onNewChat = onNewChat)
            }
        }
    }
}

/** First-load stand-in that mirrors the card's slots, so the grid doesn't jump on arrival. */
@Composable
private fun ProjectCardPlaceholder() {
    val block = MaterialTheme.colorScheme.surfaceContainerHighest
    val typography = MaterialTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(block))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            PlaceholderLine(block, typography.titleMedium, barHeight = 16.dp, widthFraction = 0.5f)
            Spacer(Modifier.height(4.dp))
            PlaceholderLine(block, typography.bodyMedium, barHeight = 12.dp, widthFraction = 0.9f)
            PlaceholderLine(block, typography.bodyMedium, barHeight = 12.dp, widthFraction = 0.6f)
            Spacer(Modifier.height(8.dp))
            PlaceholderLine(block, typography.labelMedium, barHeight = 12.dp, widthFraction = 0.3f)
        }
    }
}

/** One text line's slot at [style]'s line height, with a bar centred in it. */
@Composable
private fun PlaceholderLine(color: Color, style: TextStyle, barHeight: Dp, widthFraction: Float) {
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(Modifier.fillMaxWidth().height(lineHeight), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth(widthFraction).height(barHeight).clip(RoundedCornerShape(4.dp)).background(color))
    }
}
