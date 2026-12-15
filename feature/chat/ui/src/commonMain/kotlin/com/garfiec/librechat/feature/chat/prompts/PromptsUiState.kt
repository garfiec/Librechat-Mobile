package com.garfiec.librechat.feature.chat.prompts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.resources.share_sheet_error_forbidden
import com.garfiec.librechat.feature.chat.prompts.components.PromptSortOrder
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as CoreUiRes

@Immutable
data class PromptsUiState(
    val groups: List<PromptGroupDisplayData> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: PromptsError? = null,
    val selectedGroup: PromptGroupDetailDisplayData? = null,
    // Filter and sort state
    val selectedCategory: String? = null,
    val sortOrder: PromptSortOrder = PromptSortOrder.RECENT,
    val availableCategories: List<String> = emptyList(),
    val showFilterSheet: Boolean = false,
    val filteredGroups: List<PromptGroupDisplayData> = emptyList(),
    // Share state
    val showShareDialog: Boolean = false,
    val shareGroupId: String? = null,
    // Variable dialog state
    val showVariableDialog: Boolean = false,
    val variablePromptTemplate: String = "",
    val variableNames: List<String> = emptyList(),
    val pendingDeleteGroupId: String? = null,
    val isDeleting: Boolean = false,
    // Role-permission gates — default permissive.
    val promptsCreateEnabled: Boolean = true,
    val promptsShareEnabled: Boolean = true,
)

/** A failure the library reports, as its card and snackbar word it. */
@Immutable
sealed interface PromptsError {
    data class Text(val text: String) : PromptsError

    /** The role may not do this (403): the server's own text is English and says only "Forbidden". */
    data object Forbidden : PromptsError
}

@Composable
fun PromptsError.message(): String = when (this) {
    is PromptsError.Text -> text
    PromptsError.Forbidden -> stringResource(CoreUiRes.string.share_sheet_error_forbidden)
}
