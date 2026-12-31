package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.usage.ItemUsageController

/** Holds an MCP server page's usage card across configuration changes. */
class McpUsageViewModel(repository: UsageRepository) : ViewModel() {
    val usage = ItemUsageController(repository, viewModelScope)
}
