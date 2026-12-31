package com.garfiec.librechat.feature.skills.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.usage.ItemUsageController

/** Holds a skill page's usage card across configuration changes. */
class SkillUsageViewModel(repository: UsageRepository) : ViewModel() {
    val usage = ItemUsageController(repository, viewModelScope)
}
