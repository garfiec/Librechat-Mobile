package com.garfiec.librechat.feature.conversations.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.feature.conversations.drawer.ChatFilterStore
import com.garfiec.librechat.feature.conversations.drawer.DrawerPreferences
import com.garfiec.librechat.feature.conversations.drawer.DrawerSearchSources
import com.garfiec.librechat.feature.conversations.drawer.DrawerUsageViewModel
import com.garfiec.librechat.feature.conversations.drawer.DrawerViewModel
import com.garfiec.librechat.feature.conversations.drawer.WorkspacePinsViewModel
import com.garfiec.librechat.feature.conversations.export.ConversationExporter
import com.garfiec.librechat.feature.conversations.export.ConversationImporter
import com.garfiec.librechat.feature.conversations.search.SearchViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.ArchivedConversationsViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.BookmarkChatsViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.BookmarksViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectChatsViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectInstructionsViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectSharingViewModel
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectsViewModel
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val conversationsModule = module {
    single {
        ConversationExporter(
            conversationRepository = get(),
            messageRepository = get(),
            ioDispatcher = get(KoinQualifiers.IO),
        )
    }
    single {
        ConversationImporter(
            ioDispatcher = get(KoinQualifiers.IO),
        )
    }

    viewModelOf(::ArchivedConversationsViewModel)
    viewModelOf(::ProjectsViewModel)
    viewModelOf(::BookmarksViewModel)
    // Drawer-data half of the nav shell's NavHostViewModel.
    factoryOf(::DrawerSearchSources)
    // One applied set of chat filters, shared by the drawer and the Search screen.
    singleOf(::ChatFilterStore)
    factoryOf(::DrawerPreferences)
    viewModelOf(::DrawerViewModel)
    viewModelOf(::WorkspacePinsViewModel)
    viewModelOf(::DrawerUsageViewModel)
    // The Search screen's initial query arrives from the navigation layer via parametersOf.
    viewModel { params ->
        SearchViewModel(
            initialQuery = params.get(),
            sources = get(),
            conversationRepository = get(),
            messageRepository = get(),
            agentRepository = get(),
            chatFilters = get(),
            activeAccountProvider = get(),
            defaultDispatcher = get(KoinQualifiers.Default),
            preferenceStore = get(),
        )
    }
    // projectId arrives from the navigation layer via parametersOf.
    viewModel { params ->
        ProjectChatsViewModel(
            projectId = params.get(),
            conversationRepository = get(),
            tagRepository = get(),
            shareLinkControllerFactory = get(),
            conversationExporter = get(),
            roleRepository = get(),
            configRepository = get(),
            projectRepository = get(),
            fileRepository = get(),
            agentRepository = get(),
            messageRepository = get(),
        )
    }
    viewModel { params ->
        ProjectSharingViewModel(
            projectId = params.get(),
            repository = get(),
            configRepository = get(),
            roleRepository = get(),
            permissionsRepository = get(),
        )
    }
    // The instructions editor's projectId arrives from the navigation layer via parametersOf.
    viewModel { params ->
        ProjectInstructionsViewModel(
            projectId = params.get(),
            projectRepository = get(),
            configRepository = get(),
        )
    }
    // The bookmark's name arrives from the navigation layer via parametersOf.
    viewModel { params ->
        BookmarkChatsViewModel(
            tag = params.get(),
            conversationRepository = get(),
            tagRepository = get(),
            shareLinkControllerFactory = get(),
            conversationExporter = get(),
            bookmarksGate = get(),
            roleRepository = get(),
            configRepository = get(),
            agentRepository = get(),
            messageRepository = get(),
        )
    }
}
