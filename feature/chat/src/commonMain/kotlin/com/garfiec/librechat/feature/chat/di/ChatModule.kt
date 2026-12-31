package com.garfiec.librechat.feature.chat.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.core.data.repository.ArtifactDraftRepository
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.library.ArtifactLibraryViewModel
import com.garfiec.librechat.feature.chat.library.LibraryArtifactCodeViewModel
import com.garfiec.librechat.feature.chat.library.LibraryArtifactEditorViewModel
import com.garfiec.librechat.feature.chat.library.LibraryArtifactViewerViewModel
import com.garfiec.librechat.feature.chat.library.LiveEra
import com.garfiec.librechat.feature.chat.library.SharedArtifactViewModel
import com.garfiec.librechat.feature.chat.navigation.ShownChatSignal
import com.garfiec.librechat.feature.chat.prompts.PromptEditorViewModel
import com.garfiec.librechat.feature.chat.prompts.PromptPublishViewModel
import com.garfiec.librechat.feature.chat.prompts.PromptShareViewModel
import com.garfiec.librechat.feature.chat.prompts.PromptUsageViewModel
import com.garfiec.librechat.feature.chat.prompts.PromptsViewModel
import com.garfiec.librechat.feature.chat.viewmodel.ArtifactEditorViewModel
import com.garfiec.librechat.feature.chat.viewmodel.BackgroundTasksViewModel
import com.garfiec.librechat.feature.chat.viewmodel.ChatBalanceViewModel
import com.garfiec.librechat.feature.chat.viewmodel.ChatNoticeHandoff
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMediaViewModel
import com.garfiec.librechat.feature.chat.viewmodel.ConversationSeenViewModel
import com.garfiec.librechat.feature.chat.viewmodel.LocalQueueStash
import com.garfiec.librechat.feature.chat.viewmodel.McpAppsViewModel
import com.garfiec.librechat.feature.chat.viewmodel.McpSignInViewModel
import com.garfiec.librechat.feature.chat.viewmodel.NewChatSelectionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.ProjectLandingViewModel
import com.garfiec.librechat.feature.chat.viewmodel.PromptInsertionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.ServerFileSelectionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.SessionHandoffViewModel
import com.garfiec.librechat.feature.chat.viewmodel.SharedChatViewModel
import com.garfiec.librechat.feature.chat.viewmodel.SiteIconPromptSession
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelViewModel
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadsViewModel
import com.garfiec.librechat.feature.chat.viewmodel.TraceViewerViewModel
import com.garfiec.librechat.feature.chat.viewmodel.UpdateBannerViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val chatModule = module {
    includes(chatPlatformModule)
    single { NewChatSelectionHandoff() }
    single { PromptInsertionHandoff() }
    single { ChatNoticeHandoff() }
    single { ServerFileSelectionHandoff() }
    single { ArtifactViewerHandoff() }
    single { ShownChatSignal() }
    single { SiteIconPromptSession() }
    single { LocalQueueStash() }
    viewModelOf(::PromptsViewModel)
    viewModelOf(::PromptPublishViewModel)
    viewModelOf(::PromptUsageViewModel)
    viewModelOf(::PromptShareViewModel)
    viewModelOf(::SubagentThreadsViewModel)
    viewModelOf(::SubagentThreadPanelViewModel)
    viewModelOf(::SessionHandoffViewModel)
    viewModelOf(::TraceViewerViewModel)
    viewModelOf(::BackgroundTasksViewModel)
    viewModelOf(::ConversationSeenViewModel)
    viewModelOf(::UpdateBannerViewModel)
    viewModelOf(::ChatBalanceViewModel)
    viewModelOf(::McpSignInViewModel)
    viewModelOf(::McpAppsViewModel)
    // Whether it is the list of archived artifacts, from the route via parametersOf.
    viewModel { params ->
        ArtifactLibraryViewModel(
            repository = get(),
            roleRepository = get(),
            permissionsRepository = get(),
            liveRepository = get(),
            archive = params.get(),
        )
    }
    single { LiveEra() }
    // The artifact and the version to show (null for the newest), from the route via parametersOf.
    viewModel { params ->
        LibraryArtifactViewerViewModel(
            repository = get(),
            liveRepository = get(),
            mcpRepository = get(),
            permissionsRepository = get(),
            roleRepository = get(),
            support = get(),
            era = get(),
            savedState = get(),
            artifactId = params[0],
            version = params.values.getOrNull(1) as? Int,
        )
    }
    viewModel { params ->
        LibraryArtifactCodeViewModel(
            repository = get(),
            artifactId = params[0],
            version = params[1],
            path = params.values.getOrNull(2) as? String,
            defaultDispatcher = get(KoinQualifiers.Default),
        )
    }
    viewModel { params ->
        LibraryArtifactEditorViewModel(
            repository = get(),
            openDraft = get<ArtifactDraftRepository>()::open,
            artifactId = params[0],
            path = params[1],
            defaultDispatcher = get(KoinQualifiers.Default),
        )
    }
    viewModel { params ->
        ArtifactEditorViewModel(
            messages = get(),
            chats = get(),
            handoff = get(),
            accounts = get(),
            drafts = get(),
            place = params[0],
            hadChanges = params[1],
            scope = get(KoinQualifiers.ApplicationScope),
            mainDispatcher = get(KoinQualifiers.Main),
            defaultDispatcher = get(KoinQualifiers.Default),
        )
    }
    viewModel { params ->
        SharedArtifactViewModel(shareRepository = get(), configRepository = get(), source = params.get())
    }
    // Koin's constructor-DSL (`viewModelOf`) wires every argument via `get()` and cannot read
    // values passed through `parametersOf`. This VM receives its `initialGroupId` from the
    // navigation layer via `parametersOf`, so the lambda-form `viewModel { params -> ... }` is
    // the only DSL that works here.
    viewModel { params ->
        PromptEditorViewModel(
            promptRepository = get(),
            initialGroupId = params.getOrNull(),
        )
    }
    // The project's id and the name it was opened with, from the NewChat route via parametersOf.
    viewModel { params ->
        ProjectLandingViewModel(
            projectId = params[0],
            initialName = params[1],
            projectRepository = get(),
        )
    }
    // conversationId arrives from the navigation layer via parametersOf — same reason as above.
    viewModel { params ->
        ConversationMediaViewModel(
            conversationId = params.get(),
            messageRepository = get(),
            fileRepository = get(),
            userRepository = get(),
            serverDataStore = get(),
            defaultDispatcher = get(KoinQualifiers.Default),
            fileExclusionRepository = get(),
            configRepository = get(),
        )
    }
    viewModel { params ->
        SharedChatViewModel(
            shareId = params.get(),
            shareRepository = get(),
            conversationRepository = get(),
            activeAccountProvider = get(),
            serverUrlProvider = get(),
            configRepository = get(),
            projectId = params.values.getOrNull(1) as? String,
        )
    }
}

expect val chatPlatformModule: Module
