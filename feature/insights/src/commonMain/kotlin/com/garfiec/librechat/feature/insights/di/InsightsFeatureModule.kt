package com.garfiec.librechat.feature.insights.di

import com.garfiec.librechat.feature.insights.viewmodel.InsightsFilterMemory
import com.garfiec.librechat.feature.insights.viewmodel.InsightsViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val insightsFeatureModule = module {
    singleOf(::InsightsFilterMemory)
    viewModelOf(::InsightsViewModel)
}
