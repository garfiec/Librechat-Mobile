package com.garfiec.librechat.feature.insights.di

import com.garfiec.librechat.feature.insights.viewmodel.InsightsConversationsViewModel
import com.garfiec.librechat.feature.insights.viewmodel.InsightsMemory
import com.garfiec.librechat.feature.insights.viewmodel.InsightsViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val insightsFeatureModule = module {
    singleOf(::InsightsMemory)
    viewModel { params ->
        InsightsViewModel(repository = get(), memory = get(), focus = params.getOrNull(), reload = params.getOrNull() ?: true)
    }
    viewModelOf(::InsightsConversationsViewModel)
}
