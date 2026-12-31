package com.garfiec.librechat.feature.chat.di

import com.garfiec.librechat.core.common.di.KoinQualifiers
import com.garfiec.librechat.feature.chat.library.AndroidLivePageSupport
import com.garfiec.librechat.feature.chat.library.LivePageSupport
import com.garfiec.librechat.feature.chat.viewmodel.ChatViewModel
import com.garfiec.librechat.feature.chat.viewmodel.delegate.AndroidDelegateFactory
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformDelegateFactory
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

actual val chatPlatformModule: Module = module {
    single<PlatformDelegateFactory> {
        AndroidDelegateFactory(
            appContext = androidContext(),
            fileRepository = get(),
            speechRepository = get(),
            settingsDataStore = get(),
            preferenceStore = get(),
            ioDispatcher = get(KoinQualifiers.IO),
        )
    }

    single<LivePageSupport> { AndroidLivePageSupport(androidContext()) }

    viewModel { params ->
        ChatViewModel(
            // Positional: [0] conversationId, [1] initialAgentId — both String?, so
            // type-based getOrNull() is ambiguous; read by index from values.
            initialConversationId = params.values.getOrNull(0) as String?,
            initialAgentId = params.values.getOrNull(1) as String?,
            // [2] isTemporary route flag (temp-chat data-at-rest guard); absent on non-temp callers.
            initialIsTemporary = params.values.getOrNull(2) as? Boolean ?: false,
            // [3] initialEndpoint, [4] initialModel — model-shortcut pre-select; absent otherwise.
            initialEndpoint = params.values.getOrNull(3) as String?,
            initialModel = params.values.getOrNull(4) as String?,
            // [5] targetMessageId, [6] highlightQuery — open at a search hit; absent otherwise.
            initialTargetMessageId = params.values.getOrNull(5) as String?,
            initialHighlightQuery = params.values.getOrNull(6) as String?,
            // [7] the hit matched in the target's reasoning; absent otherwise.
            initialTargetInReasoning = params.values.getOrNull(7) as? Boolean ?: false,
            // [8] project a new chat is filed into; absent otherwise.
            initialChatProjectId = params.values.getOrNull(8) as String?,
            // [9] the spec a model shortcut was recorded from; absent otherwise.
            initialSpec = params.values.getOrNull(9) as String?,
            agentRepository = get(),
            chatRepository = get(),
            messageRepository = get(),
            fileRepository = get(),
            configRepository = get(),
            conversationRepository = get(),
            endpointTokenRepository = get(),
            reasoningCapabilitiesRepository = get(),
            draftRepository = get(),
            localQueueStash = get(),
            favoritesRepository = get(),
            keyRepository = get(),
            presetRepository = get(),
            promptRepository = get(),
            queuedTurnRepository = get(),
            shareRepository = get(),
            shareLinkControllerFactory = get(),
            tagRepository = get(),
            traceRepository = get(),
            mcpRepository = get(),
            skillsRepository = get(),
            userRepository = get(),
            roleRepository = get(),
            memoryRepository = get(),
            webSearchReadiness = get(),
            conversationWebSearchStore = get(),
            codeEnvironmentRepository = get(),
            codeWorkspacePreferenceStore = get(),
            pullRequestRepository = get(),
            eventWatchRepository = get(),
            fileExclusionRepository = get(),
            codeRunRepository = get(),
            sideChatRepository = get(),
            permissionGate = get(),
            connectivityObserver = get(),
            activeAccountProvider = get(),
            serverDataStore = get(),
            settingsDataStore = get(),
            platformDelegateFactory = get(),
            json = get(),
            defaultDispatcher = get(KoinQualifiers.Default),
            selectionHandoff = get(),
            serverFileSelectionHandoff = get(),
            promptInsertionHandoff = get(),
            siteIconPromptSession = get(),
            preferenceStore = get(),
            composerToolPinsStore = get(),
            resumePinStore = get(),
            applicationScope = get(KoinQualifiers.ApplicationScope),
            shownChat = get(),
            foreground = get(),
            replyWatchScheduler = get(),
            liveReplies = get(),
        )
    }
}
