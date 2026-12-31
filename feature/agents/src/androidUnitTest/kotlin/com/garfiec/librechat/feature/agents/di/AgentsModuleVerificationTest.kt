package com.garfiec.librechat.feature.agents.di

import android.app.Application
import android.content.Context
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.marketplace.MarketplacePublishControllerFactory
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.AgentToolsRepository
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.MemoryRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.data.repository.ToolFavoritesRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.repository.WebSearchReadinessRepository
import com.garfiec.librechat.core.data.util.PermissionGate
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Test
import org.koin.test.verify.verify

class AgentsModuleVerificationTest {
    @Test
    fun verifyAgentsModule() {
        agentsModule.verify(
            extraTypes = listOf(
                MarketplacePublishControllerFactory::class,
                MarketplaceRepository::class,
                Context::class,
                Application::class,
                AgentRepository::class,
                AgentToolsRepository::class,
                CodeEnvironmentRepository::class,
                ConfigRepository::class,
                FavoritesRepository::class,
                FileRepository::class,
                McpRepository::class,
                PermissionsRepository::class,
                MemoryRepository::class,
                PromptRepository::class,
                RoleRepository::class,
                ScheduleRepository::class,
                EventAutomationRepository::class,
                SkillsRepository::class,
                ToolFavoritesRepository::class,
                WebSearchReadinessRepository::class,
                UserRepository::class,
                PermissionGate::class,
                ServerDataStore::class,
                // Provided by core:common CommonModule via KoinQualifiers.IO.
                CoroutineDispatcher::class,
            ),
        )
    }
}
