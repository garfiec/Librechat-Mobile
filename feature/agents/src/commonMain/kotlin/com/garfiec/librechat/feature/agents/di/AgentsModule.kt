package com.garfiec.librechat.feature.agents.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.feature.agents.marketplace.AgentPublishViewModel
import com.garfiec.librechat.feature.agents.marketplace.ListingDetailViewModel
import com.garfiec.librechat.feature.agents.marketplace.ListingsViewModel
import com.garfiec.librechat.feature.agents.viewmodel.AgentAclViewModel
import com.garfiec.librechat.feature.agents.viewmodel.AgentAutomationsViewModel
import com.garfiec.librechat.feature.agents.viewmodel.AgentDetailViewModel
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorViewModel
import com.garfiec.librechat.feature.agents.viewmodel.AgentMarketplaceViewModel
import com.garfiec.librechat.feature.agents.viewmodel.delegate.AgentCodeSources
import com.garfiec.librechat.feature.agents.viewmodel.delegate.AgentToolKeySources
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

expect val agentsPlatformModule: Module

val agentsModule = module {
    includes(agentsPlatformModule)

    factoryOf(::AgentCodeSources)
    factoryOf(::AgentToolKeySources)
    viewModelOf(::AgentMarketplaceViewModel)
    viewModelOf(::AgentAclViewModel)
    viewModelOf(::ListingsViewModel)
    viewModelOf(::AgentPublishViewModel)
    viewModel { params ->
        AgentAutomationsViewModel(
            scheduleRepository = get(),
            eventRepository = get(),
            configRepository = get(),
            roleRepository = get(),
            agentId = params.get(),
        )
    }
    viewModel { params -> ListingDetailViewModel(repository = get(), userRepository = get(), slug = params.get()) }
    // Koin's constructor-DSL (`viewModelOf`) wires every argument via `get()` and cannot read
    // values passed through `parametersOf`. Both VMs below receive `initialAgentId` from the
    // navigation layer via `parametersOf`, so the lambda-form `viewModel { params -> ... }` is
    // the only DSL that works here.
    viewModel { params ->
        AgentDetailViewModel(
            agentRepository = get(),
            serverDataStore = get(),
            favoritesRepository = get(),
            roleRepository = get(),
            configRepository = get(),
            userRepository = get(),
            initialAgentId = params.getOrNull(),
        )
    }
    viewModel { params ->
        AgentEditorViewModel(
            agentRepository = get(),
            configRepository = get(),
            mcpRepository = get(),
            toolKeys = get(),
            fileRepository = get(),
            skillsRepository = get(),
            roleRepository = get(),
            toolFavoritesRepository = get(),
            codeSources = get(),
            contentReader = get(),
            promptRepository = get(),
            memoryRepository = get(),
            ioDispatcher = get(KoinQualifiers.IO),
            initialAgentId = params.getOrNull(),
        )
    }
}
