package com.garfiec.librechat.feature.chat.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.util.PermissionGate
import com.garfiec.librechat.core.model.PROMPT_SOURCE_LANGFUSE
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.core.model.permissions.shareScopes
import com.garfiec.librechat.feature.chat.prompts.components.PromptSortOrder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PromptsViewModel(
    private val promptRepository: PromptRepository,
    private val roleRepository: RoleRepository,
    private val permissionGate: PermissionGate,
) : ViewModel(), PromptsLibraryActions {

    private val _uiState = MutableStateFlow(PromptsUiState())
    val uiState: StateFlow<PromptsUiState> = _uiState.asStateFlow()

    // Keep raw domain groups for filtering/sorting by fields not in display data
    private var rawGroups: List<PromptGroup> = emptyList()

    // The PromptRepository.revision this list was built from, and the one the in-flight fetch is
    // for. Null until a load succeeds, so a failed one is retried on the next visit.
    private var loadedRevision: Long? = null
    private var requestedRevision: Long? = null
    private var reloadJob: Job? = null

    /** The open detail's load. Replaced by a newer one and cancelled on back, so a late result can't reopen it. */
    private var selectJob: Job? = null

    init {
        observePermissionFlags()
        loadInitialGroups()
    }

    /**
     * Bumped when any prompt is created, edited or deleted — the signal this list is stale.
     * Read from the screen's composition and paired with [refreshIfStale].
     */
    val promptLibraryRevision: StateFlow<Long> = promptRepository.revision

    /**
     * Re-reads the list, but only when a prompt actually changed since it was loaded.
     *
     * Failures stay silent: nobody asked for this fetch, and reporting it would put "Failed to
     * refresh prompts" on screen after a save that worked.
     */
    fun refreshIfStale() {
        val current = promptRepository.revision.value
        if (current == loadedRevision) return
        // Already fetching this revision (the initial load): joining it is what keeps the first
        // composition from duplicating it.
        if (reloadJob?.isActive == true && requestedRevision == current) return
        launchReload(current, surfaceErrors = false, fullSpinner = false)
    }

    /** Continuous collector mirroring CREATE/SHARE sub-action flags into UiState. */
    private fun observePermissionFlags() {
        viewModelScope.launch {
            roleRepository.userPermissions.collect { role ->
                _uiState.value = _uiState.value.copy(
                    promptsCreateEnabled = role.hasAccessOrPermissive(PermissionType.PROMPTS, Permission.CREATE),
                    promptsShareEnabled = role == null || role.shareScopes(PermissionType.PROMPTS).canShare,
                )
            }
        }
    }

    /** Fetches every prompt group once the role confirms PROMPTS.USE. Permissive on timeout. */
    private fun loadInitialGroups() {
        viewModelScope.launch {
            if (permissionGate.awaitRole()?.hasAccess(PermissionType.PROMPTS, Permission.USE) != false) {
                loadGroups()
            }
        }
    }

    /** The initial load and the empty-state retry: a full-screen spinner, failures shown. */
    override fun loadGroups() {
        launchReload(promptRepository.revision.value, surfaceErrors = true, fullSpinner = true)
    }

    /** The pull-to-refresh gesture. Its failures are the user's to see. */
    override fun refresh() {
        launchReload(promptRepository.revision.value, surfaceErrors = true, fullSpinner = false)
    }

    private fun launchReload(revision: Long, surfaceErrors: Boolean, fullSpinner: Boolean) {
        // Cancel-replace: the fetches are unordered and the write is last-writer-wins, so a
        // superseded reload could otherwise land on top of a newer list.
        reloadJob?.cancel()
        requestedRevision = revision
        reloadJob = viewModelScope.launch { fetchGroups(revision, surfaceErrors, fullSpinner) }
    }

    private suspend fun fetchGroups(revision: Long, surfaceErrors: Boolean, fullSpinner: Boolean) {
        _uiState.value = _uiState.value.copy(
            isLoading = fullSpinner,
            isRefreshing = !fullSpinner,
            error = if (surfaceErrors) null else _uiState.value.error,
        )
        // Every group, not a page: sorting, the category filter and the category chips all run
        // here over the whole list. The library route, not the picker's, so a group the content
        // filter blocks stays listed for its owner to fix or delete.
        when (val result = promptRepository.getLibraryGroups()) {
            is Result.Success -> {
                val groups = result.data
                rawGroups = groups
                loadedRevision = revision
                val categories = groups
                    .mapNotNull { it.category }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()

                _uiState.value = _uiState.value.copy(
                    groups = groups.map { it.toDisplayData() },
                    isLoading = false,
                    isRefreshing = false,
                    availableCategories = categories,
                )
                applyFilters()
            }
            is Result.Error -> {
                Logger.d(result.exception) { "Failed to load prompts: ${result.message}" }
                val message = if ((result.exception as? ApiException)?.statusCode == HTTP_FORBIDDEN) {
                    PromptsError.Forbidden
                } else {
                    PromptsError.Text(
                        result.message ?: if (fullSpinner) "Failed to load prompts" else "Failed to refresh prompts",
                    )
                }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = if (surfaceErrors) message else _uiState.value.error,
                )
            }
            is Result.Loading -> { /* no-op */ }
        }
    }

    override fun selectGroup(groupId: String) {
        selectJob?.cancel()
        selectJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            val groupResult = promptRepository.getGroup(groupId)
            val promptsResult = promptRepository.getPromptsByGroupId(groupId)

            when (groupResult) {
                is Result.Success -> {
                    val group = groupResult.data
                    if (group == null) {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            selectedGroup = _uiState.value.selectedGroup?.copy(isRetryingText = false),
                            error = PromptsError.Text("This prompt is not available."),
                        )
                        return@launch
                    }
                    val prompts = (promptsResult as? Result.Success)?.data ?: emptyList()
                    val merged = group.copy(prompts = prompts)
                    // An external group stores no text: it is read live, and a failed read is
                    // shown as such rather than as a prompt with no body.
                    val detail = when (val resolved = promptRepository.withResolvedText(merged)) {
                        is Result.Success -> resolved.data.toDetailDisplayData()
                        is Result.Error -> {
                            Logger.d(resolved.exception) { "Failed to resolve prompt text: ${resolved.message}" }
                            merged.toDetailDisplayData().copy(productionPromptText = null, textUnavailable = true)
                        }
                        is Result.Loading -> merged.toDetailDisplayData()
                    }
                    _uiState.value = _uiState.value.copy(
                        selectedGroup = detail,
                        isLoading = false,
                    )
                }
                is Result.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        selectedGroup = _uiState.value.selectedGroup?.copy(isRetryingText = false),
                        error = PromptsError.Text(groupResult.message ?: "Failed to load prompt details"),
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    /** Reads an external group's live text again after a failed read, from the open detail. */
    override fun retryPromptText() {
        val group = _uiState.value.selectedGroup ?: return
        if (!group.textUnavailable || group.isRetryingText) return
        _uiState.value = _uiState.value.copy(selectedGroup = group.copy(isRetryingText = true))
        selectGroup(group.id)
    }

    override fun clearSelectedGroup() {
        val loading = selectJob?.isActive == true
        selectJob?.cancel()
        selectJob = null
        _uiState.value = _uiState.value.copy(
            selectedGroup = null,
            pendingDeleteGroupId = null,
            isLoading = if (loading) false else _uiState.value.isLoading,
        )
    }

    override fun onCategorySelected(category: String?) {
        _uiState.value = _uiState.value.copy(selectedCategory = category)
        applyFilters()
    }

    override fun onSortOrderChanged(sortOrder: PromptSortOrder) {
        _uiState.value = _uiState.value.copy(sortOrder = sortOrder)
        applyFilters()
    }

    override fun showFilterSheet() {
        _uiState.value = _uiState.value.copy(showFilterSheet = true)
    }

    override fun dismissFilterSheet() {
        _uiState.value = _uiState.value.copy(showFilterSheet = false)
    }

    private fun applyFilters() {
        val state = _uiState.value
        var filtered = rawGroups

        // Apply category filter
        val selectedCat = state.selectedCategory
        if (selectedCat != null) {
            filtered = filtered.filter { it.category == selectedCat }
        }

        // Apply sort
        filtered = when (state.sortOrder) {
            PromptSortOrder.RECENT -> filtered.sortedByDescending { it.updatedAt ?: it.createdAt }
            PromptSortOrder.POPULAR -> filtered.sortedByDescending { it.numberOfGenerations }
            PromptSortOrder.ALPHABETICAL -> filtered.sortedBy { it.name.lowercase() }
        }

        _uiState.value = state.copy(filteredGroups = filtered.map { it.toDisplayData() })
    }

    /**
     * Asks for confirmation before [confirmDeleteGroup] runs. The server's group delete is a hard
     * cascade over every version with no restore, so the trash icon must never delete on its own.
     */
    override fun requestDeleteGroup(groupId: String) {
        if (_uiState.value.isDeleting) return
        // An externally managed group can't be deleted here; the server answers 403 read_only.
        if (_uiState.value.selectedGroup?.takeIf { it.id == groupId }?.external != null) return
        _uiState.value = _uiState.value.copy(pendingDeleteGroupId = groupId)
    }

    override fun dismissDeleteGroup() {
        _uiState.value = _uiState.value.copy(pendingDeleteGroupId = null)
    }

    override fun confirmDeleteGroup() {
        val groupId = _uiState.value.pendingDeleteGroupId ?: return
        _uiState.value = _uiState.value.copy(pendingDeleteGroupId = null, isDeleting = true)
        deleteGroup(groupId)
    }

    private fun deleteGroup(groupId: String) {
        viewModelScope.launch {
            // Close the detail view only on Success — doing it unconditionally reports a prompt as
            // gone while it is still on the server. `delete` is safeApiCall-wrapped, so failure
            // arrives as a returned Result.Error and a try/catch here would never see it.
            when (val result = promptRepository.delete(groupId)) {
                is Result.Success -> _uiState.value = _uiState.value.copy(
                    // The user may have backed out and opened another prompt while this was in flight.
                    selectedGroup = _uiState.value.selectedGroup?.takeIf { it.id != groupId },
                    isDeleting = false,
                )
                is Result.Error -> {
                    Logger.e(result.exception) { "Failed to delete prompt" }
                    _uiState.value = _uiState.value.copy(
                        error = PromptsError.Text(result.message ?: "Failed to delete prompt"),
                        isDeleting = false,
                    )
                }
                is Result.Loading -> _uiState.value = _uiState.value.copy(isDeleting = false)
            }
        }
    }

    fun setProductionTag(promptId: String) {
        viewModelScope.launch {
            when (val result = promptRepository.updatePromptProductionTag(promptId)) {
                is Result.Success -> {
                    // Reload the selected group to reflect the new production tag
                    val groupId = _uiState.value.selectedGroup?.id
                    if (groupId != null) {
                        selectGroup(groupId)
                    }
                }
                is Result.Error -> {
                    _uiState.value = _uiState.value.copy(
                        error = PromptsError.Text(result.message ?: "Failed to update production tag"),
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    override fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    // Share

    override fun showShareDialog(groupId: String) {
        _uiState.value = _uiState.value.copy(
            showShareDialog = true,
            shareGroupId = groupId,
        )
    }

    override fun dismissShareDialog() {
        _uiState.value = _uiState.value.copy(
            showShareDialog = false,
            shareGroupId = null,
        )
    }

    // Variable dialog

    override fun showVariableDialog(promptTemplate: String) {
        val variables = extractPromptVariables(promptTemplate)
        if (variables.isEmpty()) return
        _uiState.value = _uiState.value.copy(
            showVariableDialog = true,
            variablePromptTemplate = promptTemplate,
            variableNames = variables,
        )
    }

    override fun dismissVariableDialog() {
        _uiState.value = _uiState.value.copy(
            showVariableDialog = false,
            variablePromptTemplate = "",
            variableNames = emptyList(),
        )
    }
}

private fun PromptGroup.toDisplayData(): PromptGroupDisplayData {
    val promptText = resolvePromptText(this)
    return PromptGroupDisplayData(
        id = id ?: name,
        name = name,
        oneliner = oneliner,
        category = category,
        authorName = authorName,
        command = command,
        promptText = promptText,
        contentFilterBlocked = productionPrompt?.contentFilterBlocked == true,
    )
}

private fun PromptGroup.toDetailDisplayData(): PromptGroupDetailDisplayData {
    val promptText = resolvePromptText(this)
    return PromptGroupDetailDisplayData(
        id = id ?: name,
        name = name,
        oneliner = oneliner,
        category = category,
        authorName = authorName,
        command = command,
        productionId = productionId,
        productionPromptText = promptText,
        promptCount = prompts.size,
        external = if (isExternal) {
            ExternalPromptSource(isLangfuse = source == PROMPT_SOURCE_LANGFUSE, promptName = sourcePromptName)
        } else {
            null
        },
        contentFilterBlocked = productionPrompt?.contentFilterBlocked == true,
    )
}

private const val HTTP_FORBIDDEN = 403
