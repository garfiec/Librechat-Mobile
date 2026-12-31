package com.garfiec.librechat.feature.chat.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.usage.ItemUsageController

/** Holds the open prompt's usage card across configuration changes. */
class PromptUsageViewModel(repository: UsageRepository) : ViewModel() {
    val usage = ItemUsageController(repository, viewModelScope)
}
