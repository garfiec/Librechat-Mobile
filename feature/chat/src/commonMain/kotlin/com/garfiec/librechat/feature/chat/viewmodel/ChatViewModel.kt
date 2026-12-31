package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.speech.sttEndsOnPause
import com.garfiec.librechat.core.data.bookmarks.BookmarkPickerController
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.CodeWorkspacePreferenceStore
import com.garfiec.librechat.core.data.datastore.ComposerToolPinsStore
import com.garfiec.librechat.core.data.datastore.ConversationWebSearchStore
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.SpecChatTools
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.CodeRunRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.DraftRepository
import com.garfiec.librechat.core.data.repository.EndpointTokenRepository
import com.garfiec.librechat.core.data.repository.EventWatchRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.data.repository.FileExclusionRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.KeyRepository
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.data.repository.MemoryRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.PresetRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.data.repository.PullRequestRepository
import com.garfiec.librechat.core.data.repository.QueuedTurnRepository
import com.garfiec.librechat.core.data.repository.ReasoningCapabilitiesRepository
import com.garfiec.librechat.core.data.repository.ResumePinStore
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.data.repository.SideChatRepository
import com.garfiec.librechat.core.data.repository.SkillsRepository
import com.garfiec.librechat.core.data.repository.TagRepository
import com.garfiec.librechat.core.data.repository.TraceRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.repository.WebSearchReadinessRepository
import com.garfiec.librechat.core.data.repository.canTrashChatFiles
import com.garfiec.librechat.core.data.share.ShareLinkController
import com.garfiec.librechat.core.data.share.ShareLinkControllerFactory
import com.garfiec.librechat.core.data.util.PermissionGate
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.MinimalFeedback
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.isTraceViewerEnabled
import com.garfiec.librechat.core.model.config.savedSideChatsAvailable
import com.garfiec.librechat.core.model.content.speechTextOf
import com.garfiec.librechat.core.model.content.stripCitations
import com.garfiec.librechat.core.model.error.UserKeyError
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.preferences.DuringRunAction
import com.garfiec.librechat.core.model.preferences.LatexRenderer
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.model.pullrequest.pullRequestsAvailable
import com.garfiec.librechat.core.model.queuedturn.QueuedTurnReceiptSource
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.response.UploadRoute
import com.garfiec.librechat.core.model.response.defaultFileLimitsCoverAll
import com.garfiec.librechat.core.model.response.parsesMacroExcel
import com.garfiec.librechat.core.model.response.parsesPptx
import com.garfiec.librechat.core.model.speech.SttEngine
import com.garfiec.librechat.core.model.steer.MAX_QUOTE_COUNT
import com.garfiec.librechat.core.notifications.LiveReplies
import com.garfiec.librechat.core.notifications.ReplyWatch
import com.garfiec.librechat.core.notifications.ReplyWatchScheduler
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.core.ui.media.MediaItem
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.chat.components.AttachedFile
import com.garfiec.librechat.feature.chat.components.AttachmentDownload
import com.garfiec.librechat.feature.chat.components.CodeRunHost
import com.garfiec.librechat.feature.chat.components.ParsedMarkdownCache
import com.garfiec.librechat.feature.chat.components.PausePanelAutoAdvance
import com.garfiec.librechat.feature.chat.components.PickerScope
import com.garfiec.librechat.feature.chat.components.parsePickerQuery
import com.garfiec.librechat.feature.chat.components.pickerListsSkills
import com.garfiec.librechat.feature.chat.model.ComposerPickerItem
import com.garfiec.librechat.feature.chat.model.McpPick
import com.garfiec.librechat.feature.chat.model.PresetDisplayData
import com.garfiec.librechat.feature.chat.model.PromptMentionDisplayData
import com.garfiec.librechat.feature.chat.navigation.ShownChatSignal
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.pending_action_expired
import com.garfiec.librechat.feature.chat.resources.pending_action_gone
import com.garfiec.librechat.feature.chat.util.AskAnswerDraft
import com.garfiec.librechat.feature.chat.util.ConversationInfoInputs
import com.garfiec.librechat.feature.chat.util.DraftItem
import com.garfiec.librechat.feature.chat.util.ModelPick
import com.garfiec.librechat.feature.chat.util.ReplyAvatarMemo
import com.garfiec.librechat.feature.chat.util.SettingChip
import com.garfiec.librechat.feature.chat.util.SettingChipsMemo
import com.garfiec.librechat.feature.chat.util.SpecTools
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft
import com.garfiec.librechat.feature.chat.util.ToolPartIdentity
import com.garfiec.librechat.feature.chat.util.ToolPartKey
import com.garfiec.librechat.feature.chat.util.ToolPartStatus
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.conversationInfoOf
import com.garfiec.librechat.feature.chat.util.extractBranchMedia
import com.garfiec.librechat.feature.chat.util.isAddedAgentId
import com.garfiec.librechat.feature.chat.util.messageForLane
import com.garfiec.librechat.feature.chat.util.newChatDraftKey
import com.garfiec.librechat.feature.chat.util.overrideFor
import com.garfiec.librechat.feature.chat.util.parametersFor
import com.garfiec.librechat.feature.chat.util.parametersLaneRanOn
import com.garfiec.librechat.feature.chat.util.reopenedParameters
import com.garfiec.librechat.feature.chat.util.restore
import com.garfiec.librechat.feature.chat.util.serializeMessageForClipboard
import com.garfiec.librechat.feature.chat.util.stored
import com.garfiec.librechat.feature.chat.util.turnUsageOf
import com.garfiec.librechat.feature.chat.util.withAttachmentSources
import com.garfiec.librechat.feature.chat.viewmodel.delegate.AttachmentPreviewDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.BranchSwitch
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ChatBookmarksDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ChatConfigDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.CodeRunDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.CodeWorkspaceDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ComparisonModeDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ContextProjectionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ConversationActionsDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ConversationLoadDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.CoveredChatDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.DraftItemsDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.EndedRun
import com.garfiec.librechat.feature.chat.viewmodel.delegate.EndpointKeyStatusDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.EventWatchesDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.FavoritesDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.FileExclusionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.HandsFreeDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.InConversationSearchDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.JumpToMessageDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.LiveProgressDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.LiveReplyDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.LocalQueueContinuityDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.McpServersDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.MessageDeletionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.MessageEditingDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.MessageQueueDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.MessageTreeDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ModelSelectionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.OwnerTextDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PdfPasswordPrompt
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PendingActionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlatformDelegateFactory
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PlaygroundDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PresetPromptDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.PullRequestDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.QueueOrchestrationDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.QueuedTurnDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.QuoteReplyDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ReasoningCatalogDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.RememberedTools
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SendCompletionDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SendDispatchDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SendReadinessDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ShareData
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SideChatDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SkillPickerDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SkillsToggleDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SpecHandoffTargetsDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SteeringDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.StreamingHost
import com.garfiec.librechat.feature.chat.viewmodel.delegate.StreamingManagerDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SubagentHintsDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.SubagentTraceDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.ToolPartHydrationDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.UploadIntakeDelegate
import com.garfiec.librechat.feature.chat.viewmodel.delegate.serverCanOwn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock

// debt — LargeClass: 1484-line file
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
class ChatViewModel(
    initialConversationId: String? = null,
    initialAgentId: String? = null,
    /** Explicit (endpoint, model) to pre-select on a new chat — set when launched from a home-screen
     *  model shortcut / quick action. Null for normal new chats. Mutually exclusive with an agent. */
    initialEndpoint: String? = null,
    initialModel: String? = null,
    /** The spec that model shortcut was recorded from, if any. */
    initialSpec: String? = null,
    /** True when this Chat(id) entry is a temporary chat. Rides on the Chat route so it
     *  survives process death: a restored entry re-initializes temp-aware and never persists the
     *  server-hidden conversation to Room. SECURITY: temp-chat data-at-rest guard — see init. */
    initialIsTemporary: Boolean = false,
    /** A message to open the chat at (a search hit), and the query to highlight in it. */
    initialTargetMessageId: String? = null,
    initialHighlightQuery: String? = null,
    /** The hit matched in the target's reasoning, so the jump lands on a match there. */
    initialTargetInReasoning: Boolean = false,
    /** Project a new chat started from a project is filed into (null for an ordinary new chat). */
    initialChatProjectId: String? = null,
    private val agentRepository: AgentRepository,
    private val chatRepository: ChatRepository,
    private val messageRepository: MessageRepository,
    private val fileRepository: FileRepository,
    private val resumePinStore: ResumePinStore,
    private val configRepository: ConfigRepository,
    private val conversationRepository: ConversationRepository,
    private val endpointTokenRepository: EndpointTokenRepository,
    reasoningCapabilitiesRepository: ReasoningCapabilitiesRepository,
    private val draftRepository: DraftRepository,
    localQueueStash: LocalQueueStash,
    favoritesRepository: FavoritesRepository,
    private val keyRepository: KeyRepository,
    presetRepository: PresetRepository,
    private val promptRepository: PromptRepository,
    queuedTurnRepository: QueuedTurnRepository,
    shareRepository: ShareRepository,
    shareLinkControllerFactory: ShareLinkControllerFactory,
    tagRepository: TagRepository,
    private val traceRepository: TraceRepository,
    mcpRepository: McpRepository,
    skillsRepository: SkillsRepository,
    userRepository: UserRepository,
    roleRepository: RoleRepository,
    memoryRepository: MemoryRepository,
    webSearchReadiness: WebSearchReadinessRepository,
    private val conversationWebSearchStore: ConversationWebSearchStore,
    codeEnvironmentRepository: CodeEnvironmentRepository,
    codeWorkspacePreferenceStore: CodeWorkspacePreferenceStore,
    pullRequestRepository: PullRequestRepository,
    eventWatchRepository: EventWatchRepository,
    fileExclusionRepository: FileExclusionRepository,
    codeRunRepository: CodeRunRepository,
    sideChatRepository: SideChatRepository,
    private val permissionGate: PermissionGate,
    private val connectivityObserver: ConnectivityObserver,
    private val activeAccountProvider: ActiveAccountProvider,
    serverDataStore: ServerDataStore,
    private val settingsDataStore: SettingsDataStore,
    platformDelegateFactory: PlatformDelegateFactory,
    private val json: Json,
    defaultDispatcher: CoroutineDispatcher,
    private val selectionHandoff: NewChatSelectionHandoff,
    private val serverFileSelectionHandoff: ServerFileSelectionHandoff,
    private val promptInsertionHandoff: PromptInsertionHandoff,
    private val siteIconPromptSession: SiteIconPromptSession,
    private val preferenceStore: PreferenceStore,
    private val composerToolPinsStore: ComposerToolPinsStore,
    /** Outlives this ViewModel: work that must finish after the chat is left (a waiting message delete). */
    applicationScope: CoroutineScope,
    shownChat: ShownChatSignal,
    foreground: ForegroundSignal,
    private val replyWatchScheduler: ReplyWatchScheduler? = null,
    /** Keeps a reply streaming with live progress after the user leaves, where the platform can. */
    liveReplies: LiveReplies? = null,
    /** The wall clock key expiries are held against; a test moves it to stand in for a sleep. */
    clock: Clock = Clock.System,
) : ViewModel(), ChatActions {

    private val _uiState = MutableStateFlow(ChatUiState())

    /** Set once the role confirms PROMPTS.USE, so a denied user's screen issues no prompt fetch. */
    private var promptsUseAllowed = false

    private val stateHandle = ChatStateHandle(_uiState, viewModelScope)

    // Mermaid SVG cache, scoped to this ViewModel's lifecycle. Filled by inline-
    // artifact WebViews via a JS bridge; read by SharedContentParts when a
    // recompose reaches an already-rendered flowchart mermaid.
    val mermaidRenderCache: com.garfiec.librechat.feature.chat.components.artifact.MermaidRenderCache =
        com.garfiec.librechat.feature.chat.components.artifact.MermaidRenderCache()

    // Parsed-AST cache for chat-text markdown. m3 parses async; when a LazyColumn
    // item is recycled its remembered state dies and parsing restarts, producing
    // a 0-px → final-height cascade that pushes adjacent inline-artifact slots
    // around (the scroll-jump root cause). Caching the parsed State.Success lets
    // re-entry render directly from the cached AST. See CachedMarkdown.
    val parsedMarkdownCache: ParsedMarkdownCache = ParsedMarkdownCache()

    // --- Platform delegates (created via factory so they get a narrowed handle over stateHandle) ---
    private val fileDelegate = platformDelegateFactory.createFileHandler(ErrorOnlyHandle(stateHandle))

    // Spoken without citation markers: "turn zero search zero" is not part of the reply.
    private val ttsDelegate = platformDelegateFactory.createTts(
        TtsHandle(stateHandle),
        getMessageText = { stripCitations(getSpeechText(it)) },
        onReadToEnd = { handsFreeDelegate.onReadToEnd(it) },
    )
    private val voiceDelegate =
        platformDelegateFactory.createVoiceInput(VoiceHandle(stateHandle, ::persistComposerDraft)) {
            // Words dictated into a reply wait there until it is added, whatever auto-send says.
            if (_uiState.value.composer.quoteReply?.dictating != true && handsFreeDelegate.onTakeCompleted()) sendMessage()
        }
    private val handsFreeDelegate: HandsFreeDelegate = HandsFreeDelegate(
        handle = HandsFreeHandle(stateHandle),
        voice = voiceDelegate,
        audio = platformDelegateFactory.createAudioGuard(viewModelScope),
        enabled = combine(
            preferenceStore.observe(AppPreferences.HandsFreeConversation),
            settingsDataStore.autoSendAfterStt,
            settingsDataStore.sttEndOfSpeech,
            settingsDataStore.autoReadEnabled,
            settingsDataStore.sttEngine,
        ) { on, autoSend, stopsAtPause, autoRead, engine ->
            on && autoSend && stopsAtPause && autoRead && sttEndsOnPause(SttEngine.fromStored(engine) == SttEngine.EXTERNAL)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false),
    )
    private val shareConsumer = platformDelegateFactory.createShareConsumer()

    // --- Delegates (each gets a narrowed handle that can write only its own slices) ---
    private val requestBuilder = ChatRequestBuilder { _uiState.value }
    private val treeDelegate = MessageTreeDelegate(MessageTreeHandle(stateHandle))

    // Explicitly typed: inference cannot close the loop through conversationLoadDelegate.
    private val comparisonDelegate: ComparisonModeDelegate = ComparisonModeDelegate(
        handle = ComparisonHandle(stateHandle),
        messageRepository = messageRepository,
        reloadConversation = { id, onSettled -> conversationLoadDelegate.loadConversation(id, onSettled = onSettled) },
        currentModelSpecs = { configRepository.startupConfig.value?.modelSpecs },
    )
    private val contextProjectionDelegate = ContextProjectionDelegate(
        ContextProjectionHandle(stateHandle),
        agentRepository,
        endpointTokenRepository,
    )
    private val ownerTextDelegate = OwnerTextDelegate(OwnerTextHandle(stateHandle), messageRepository)
    private val toolPartDelegate = ToolPartHydrationDelegate(
        scope = viewModelScope,
        messageRepository = messageRepository,
        currentConversationId = { _uiState.value.conversationId },
        currentMessages = { _uiState.value.messages },
        currentAccountId = { activeAccountProvider.currentAccountId()?.value },
        defaultDispatcher = defaultDispatcher,
        isStreaming = { _uiState.value.isStreaming },
    )
    private val subagentHintsDelegate = SubagentHintsDelegate(
        scope = viewModelScope,
        messageRepository = messageRepository,
        currentAccountId = { activeAccountProvider.currentAccountId()?.value },
        defaultDispatcher = defaultDispatcher,
    )
    private val specHandoffTargetsDelegate = SpecHandoffTargetsDelegate(viewModelScope, agentRepository)
    private val toolPartOverlay = ToolPartOverlay()
    private val searchDelegate = InConversationSearchDelegate(SearchHandle(stateHandle))
    private val jumpDelegate = JumpToMessageDelegate(JumpHandle(stateHandle), defaultDispatcher)

    /** Fires when a requested message isn't in the chat, for a "Message not found" snackbar. */
    val messageNotFound: Flow<Unit> = jumpDelegate.notFound

    // Channel-backed one-shot signal: a send arrived during Compare setup and was held. Surfaced as
    // a snackbar.
    private val _sendHeldForCompareSetup = Channel<Unit>(Channel.CONFLATED)
    val sendHeldForCompareSetup: Flow<Unit> = _sendHeldForCompareSetup.receiveAsFlow()
    val jumpBranchSwitched: Flow<BranchSwitch> = jumpDelegate.branchSwitched
    private val conversationActionsDelegate =
        ConversationActionsDelegate(
            handle = ConversationActionsHandle(stateHandle),
            conversationRepository = conversationRepository,
            shareRepository = shareRepository,
            shareLink = shareLinkControllerFactory.create(viewModelScope),
            draftRepository = draftRepository,
        )
    private val bookmarksDelegate = ChatBookmarksDelegate(BookmarksHandle(stateHandle), tagRepository)
    private val presetPromptDelegate =
        PresetPromptDelegate(
            PresetPromptHandle(stateHandle, ::persistComposerDraft),
            presetRepository,
            promptRepository,
        )
    private val skillPickerDelegate = SkillPickerDelegate(
        handle = SkillPickerHandle(stateHandle),
        skillsRepository = skillsRepository,
        userRepository = userRepository,
        configRepository = configRepository,
    )
    private val favoritesDelegate = FavoritesDelegate(FavoritesHandle(stateHandle), favoritesRepository)
    private val modelDelegate = ModelSelectionDelegate(
        handle = ModelSelectionHandle(stateHandle),
        configRepository = configRepository,
        agentRepository = agentRepository,
        settingsDataStore = settingsDataStore,
        permissionGate = permissionGate,
        connectivityObserver = connectivityObserver,
        preferLastUsedModel = preferenceStore.observe(AppPreferences.PreferLastUsedModel),
        pinnedPreset = presetPromptDelegate.pinnedPreset,
        initialAgentId = initialAgentId,
        initialEndpoint = initialEndpoint,
        initialModel = initialModel,
        initialSpec = initialSpec,
    )
    private val mcpServersDelegate =
        McpServersDelegate(ModelSelectionHandle(stateHandle), mcpRepository, toggleMcpServer = modelDelegate::toggleMcpServer)
    private val skillsToggleDelegate = SkillsToggleDelegate(SkillsToggleHandle(stateHandle), settingsDataStore)

    // The attached-machine workspace a chat's coding agents run on, and what each send carries.
    private val codeWorkspaceDelegate = CodeWorkspaceDelegate(
        handle = CodeWorkspaceHandle(stateHandle),
        configRepository = configRepository,
        roleRepository = roleRepository,
        environments = codeEnvironmentRepository,
        preferences = codeWorkspacePreferenceStore,
    )

    // The chat's pull request (a code chat started elsewhere): looked up, polled while in front.
    private val pullRequestDelegate = PullRequestDelegate(
        handle = PullRequestHandle(stateHandle),
        configRepository = configRepository,
        conversationRepository = conversationRepository,
        repository = pullRequestRepository,
    )

    // Run Code on a reply's fenced blocks; its own flow, read by the code blocks only.
    private val codeRunDelegate = CodeRunDelegate(
        scope = viewModelScope,
        repository = codeRunRepository,
        conversationId = { _uiState.value.conversationId },
        isTemporary = { _uiState.value.isTemporaryChat },
        onRunFailed = { stateHandle.update { copy(error = ChatNotice.RUN_CODE_FAILED.marker()) } },
    )

    /** What the chat screen lends its replies' code blocks (`LocalCodeRunHost`), behind RUN_CODE. */
    val codeRunHost = CodeRunHost(
        runs = codeRunDelegate.state,
        onRun = codeRunDelegate::run,
        onShown = codeRunDelegate::ensureLoaded,
    )

    // Side chat: questions about this chat answered in a copy of it; its own flow, read by the
    // sheet only.
    private val sideChatDelegate = SideChatDelegate(
        scope = viewModelScope,
        cleanupScope = applicationScope,
        repository = sideChatRepository,
        chatRepository = chatRepository,
        conversationRepository = conversationRepository,
        activeAccountProvider = activeAccountProvider,
        conversationId = { _uiState.value.conversationId },
        tipMessageId = { _uiState.value.sideChatTipMessageId },
        turnSettings = { sendDispatchDelegate.sideChatTurnSettings() },
    )

    val sideChatState: StateFlow<SideChatState> = sideChatDelegate.state

    init {
        viewModelScope.launch {
            _uiState.map { it.sideChatTipMessageId }.distinctUntilChanged().collect(sideChatDelegate::onTipChanged)
        }
        viewModelScope.launch {
            combine(
                preferenceStore.observe(AppPreferences.SideChats),
                configRepository.startupConfig,
                configRepository.detectedBackend,
                // The server keeps a fork of a temporary chat temporary, so it can't be a saved one.
                _uiState.map { it.isTemporaryChat }.distinctUntilChanged(),
            ) { storage, config, backend, temporary ->
                storage.takeIf { !temporary && config.savedSideChatsAvailable(backend) }
            }
                .collect(sideChatDelegate::setStorage)
        }
    }

    private val reasoningCatalogDelegate = ReasoningCatalogDelegate(
        handle = ReasoningHandle(stateHandle),
        repository = reasoningCapabilitiesRepository,
    )
    private val keyStatusDelegate = EndpointKeyStatusDelegate(
        handle = EndpointKeyHandle(stateHandle),
        keyRepository = keyRepository,
        clock = clock,
    )
    private val subagentTraceDelegate = SubagentTraceDelegate(SubagentHandle(stateHandle), json)
    private val attachmentPreviewDelegate =
        AttachmentPreviewDelegate(AttachmentPreviewHandle(stateHandle), fileRepository)
    private val newChatDraftKey = newChatDraftKey(initialChatProjectId)
    private val completionDelegate: SendCompletionDelegate = SendCompletionDelegate(
        handle = SendCompletionHandle(stateHandle),
        conversationRepository = conversationRepository,
        messageRepository = messageRepository,
        draftRepository = draftRepository,
        modelDelegate = modelDelegate,
        treeDelegate = treeDelegate,
        tts = ttsDelegate,
        selectionHandoff = selectionHandoff,
        reloadConversation = { id -> conversationLoadDelegate.loadConversation(id) },
        newChatDraftKey = newChatDraftKey,
        carrySkillsToggle = { conversationId, isTemporary ->
            skillsToggleDelegate.carryToCreatedConversation(conversationId, isTemporary)
            if (!isTemporary) rememberTools(conversationId)
        },
        awaitsSpokenReply = handsFreeDelegate::awaitsReply,
        isUnderArtifact = { coveredChatDelegate.isCovered },
        onReplyEnd = handsFreeDelegate::onReplyEnd,
    )

    // Channel-backed one-shot signal: N queued follow-ups were dropped on drain because they were
    // composed under an account the user has since switched away from. Surfaced as a snackbar.
    private val _queuedMessagesDropped = Channel<Int>(Channel.BUFFERED)
    val queuedMessagesDropped: Flow<Int> = _queuedMessagesDropped.receiveAsFlow()

    // Channel-backed one-shot signal: N steers went to the follow-up queue instead of into the
    // reply (it finished first, or the run could not take them). Surfaced as a snackbar.
    private val _steersQueuedAsFollowUp = Channel<Int>(Channel.BUFFERED)
    val steersQueuedAsFollowUp: Flow<Int> = _steersQueuedAsFollowUp.receiveAsFlow()

    /** An interrupt that didn't go as asked (one-shot, like [steersQueuedAsFollowUp]; never `error`). */
    private val _steerNotices = Channel<SteerNotice>(Channel.BUFFERED)
    val steerNotices: Flow<SteerNotice> = _steerNotices.receiveAsFlow()

    // Explicitly typed: inference cannot close the loop through sendDispatchDelegate.
    private val queueDelegate: MessageQueueDelegate = MessageQueueDelegate(
        handle = QueueHandle(stateHandle),
        // Drained items send with their snapshotted config but LIVE lineage. We first wait for
        // the previous reply to settle into the tree (the Final-triggered Room reload is async),
        // so the optimistic insert chains onto the freshly-finalized assistant message rather
        // than the still-optimistic user turn. No upload-wait is needed — attachments were
        // already resolved to FileReferences at queue time.
        sendWithSpec = { spec, awaitSettle ->
            viewModelScope.launch {
                if (awaitSettle) sendDispatchDelegate.awaitReplySettled()
                spec.drainParentMessageId?.let { parent ->
                    sendDispatchDelegate.awaitDrainParent(parent) { id -> conversationLoadDelegate.loadConversation(id) }
                }
                // drainNext POPS before it sends, and this gate is allowed to refuse (no model
                // selected, readiness timeout). Without putting the item back, a refusal silently
                // destroys a queued message — including a steer that was re-homed here precisely
                // so it could not be lost.
                sendReadinessDelegate.runWhenSendReady(
                    onRefused = { queueOrchestrationDelegate.requeueRefusedDrain(spec) },
                ) {
                    sendDispatchDelegate.doSendWithSpec(spec, drained = true)
                }
            }
        },
        activeAccountProvider = activeAccountProvider,
        onQueuedDropped = { count -> _queuedMessagesDropped.trySend(count) },
        markFilesUsed = { fileIds -> fileRepository.markFilesUsed(fileIds) },
        holdRenewalSupported = { fileRepository.supportsUsageHold() },
    )

    // Explicitly typed: inference cannot close the loop through queueOrchestrationDelegate.
    private val queuedTurnDelegate: QueuedTurnDelegate = QueuedTurnDelegate(
        handle = QueueHandle(stateHandle),
        repository = queuedTurnRepository,
        // The server started a run this client never asked for. Nothing else would notice it:
        // queued turns have no push channel, and the ordinary resume path only fires for a client
        // that was already streaming.
        onSuccessorOwed = { streamingManager.attachToServerStartedRun() },
        projectOrphan = { receipt -> queueOrchestrationDelegate.projectOrphanQueuedTurn(receipt) },
        onServerRowsCleared = { queueOrchestrationDelegate.tryResumeDrain() },
        onReceiptsApplied = { queueOrchestrationDelegate.onQueueReconciled() },
        claimPromotedSteer = { steer -> steeringDelegate.claimPromoted(steer) },
    )

    // --- Delegate-owned flows exposed to the UI ---
    val attachedFiles: StateFlow<List<AttachedFile>> get() = fileDelegate.attachedFiles
    val pdfPasswordPrompts: StateFlow<List<PdfPasswordPrompt>> get() = fileDelegate.pdfPasswordPrompts

    val shareLink: ShareLinkController get() = conversationActionsDelegate.shareLink

    /** The ⋮ menu's bookmark checklist on the open chat. */
    val bookmarkPicker: BookmarkPickerController get() = bookmarksDelegate.picker

    private data class TraceGateInputs(
        val conversationId: String?,
        val isStreaming: Boolean,
        val enabled: Boolean,
    )

    private data class BaseChatPrefs(
        val showImageDescriptions: Boolean,
        val dismissKeyboardOnSend: Boolean,
        val chatLayoutStyle: String,
        val showAvatars: Boolean,
        val showBubbles: Boolean,
    )

    private data class SttAndRendererPrefs(
        val latexRenderer: LatexRenderer,
        val autoSendAfterStt: Boolean,
        val sttEngine: String,
        val sttLanguage: String,
        val inlineArtifactPrefs: com.garfiec.librechat.core.model.preferences.InlineArtifactPrefs,
    )

    // Combined in stages because Kotlin's `combine` maxes out at 5 args. Each stage
    // produces a typed sub-record, and they're folded into `ChatPreferences` at the end.
    // Adding a new pref: extend a sub-record (or add a third combine) — no positional casts.
    private val baseChatPrefs = combine(
        settingsDataStore.showImageDescriptions,
        settingsDataStore.dismissKeyboardOnSend,
        settingsDataStore.chatLayoutStyle,
        settingsDataStore.showAvatars,
        settingsDataStore.showBubbles,
    ) { imgDesc, dismissKb, layout, avatars, bubbles ->
        BaseChatPrefs(imgDesc, dismissKb, layout, avatars, bubbles)
    }

    private val sttAndRendererPrefs = combine(
        settingsDataStore.latexRenderer,
        settingsDataStore.autoSendAfterStt,
        settingsDataStore.sttEngine,
        settingsDataStore.sttLanguage,
        settingsDataStore.inlineArtifactPrefs,
    ) { latex, autoSendStt, sttEngine, sttLang, inlineArtifacts ->
        SttAndRendererPrefs(latex, autoSendStt, sttEngine, sttLang, inlineArtifacts)
    }

    // Third stage: a stored choice wins; with none, ask unless the prompt was already closed
    // this process (see SiteIconPromptSession).
    private val siteIconsState = combine(
        preferenceStore.observe(AppPreferences.SiteIcons),
        siteIconPromptSession.dismissed,
    ) { choice, dismissed ->
        when (choice) {
            true -> SiteIconsState.ON
            false -> SiteIconsState.OFF
            null -> if (dismissed) SiteIconsState.OFF else SiteIconsState.ASK
        }
    }

    val chatPreferences: StateFlow<ChatPreferences> = combine(
        baseChatPrefs,
        sttAndRendererPrefs,
        siteIconsState,
        settingsDataStore.thinkingOpenByDefault,
        preferenceStore.observe(AppPreferences.CollapseLongUserMessages),
    ) { base, sttRenderer, siteIcons, thinkingOpen, collapseLong ->
        ChatPreferences(
            showImageDescriptions = base.showImageDescriptions,
            dismissKeyboardOnSend = base.dismissKeyboardOnSend,
            chatLayoutStyle = base.chatLayoutStyle,
            showAvatars = base.showAvatars,
            showBubbles = base.showBubbles,
            latexRenderer = sttRenderer.latexRenderer,
            autoSendAfterStt = sttRenderer.autoSendAfterStt,
            sttEngine = sttRenderer.sttEngine,
            sttLanguage = sttRenderer.sttLanguage,
            inlineArtifactPrefs = sttRenderer.inlineArtifactPrefs,
            thinkingOpenByDefault = thinkingOpen,
            collapseLongUserMessages = collapseLong,
            siteIcons = siteIcons,
        )
    }.combine(preferenceStore.observe(AppPreferences.FollowResponse)) { prefs, follow ->
        prefs.copy(followResponse = follow)
    }.combine(preferenceStore.observe(AppPreferences.ActionsOpenByDefault)) { prefs, open ->
        prefs.copy(actionsOpenByDefault = open)
    }.combine(preferenceStore.observe(AppPreferences.StepLines)) { prefs, style ->
        prefs.copy(stepLineStyle = style)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        // A store build's icons are on by default; seed that so they don't pop in on the first read.
        ChatPreferences(
            siteIcons = if (preferenceStore.initial(AppPreferences.SiteIcons) == true) SiteIconsState.ON else SiteIconsState.OFF,
        ),
    )

    // In-memory echo of the gauge-expanded toggle: a tap flips the UI synchronously instead of
    // waiting on the DataStore write round-trip (which would also make a quick second tap read
    // stale state). The persisted value only seeds the session until the first tap.
    private val contextGaugeExpandedOverride = MutableStateFlow<Boolean?>(null)

    // Folded first so the display combine below stays within Kotlin's 5-argument typed ceiling.
    private val contextUsagePrefs: Flow<ContextUsagePrefs> = combine(
        settingsDataStore.contextGaugeExpanded,
        contextGaugeExpandedOverride,
        settingsDataStore.effectiveContextSections,
        settingsDataStore.compactNudgeThreshold,
        settingsDataStore.compactNudgeSnoozes,
    ) { persisted, override, sections, threshold, snoozes ->
        ContextUsagePrefs(override ?: persisted, sections, threshold, snoozes)
    }

    private val chatDisplayPrefs: Flow<ChatDisplayPrefs> = combine(
        settingsDataStore.chatHeaderContent,
        settingsDataStore.chatHeaderAlignment,
        settingsDataStore.contextBarPlacement,
        contextUsagePrefs,
        settingsDataStore.duringRunAction,
    ) { content, alignment, contextBarPlacement, contextPrefs, duringRunAction ->
        ChatDisplayPrefs(
            content,
            alignment,
            contextBarPlacement,
            contextPrefs,
            duringRunAction,
        )
    }

    private val replyAvatarMemo = ReplyAvatarMemo()
    private val settingChipsMemo = SettingChipsMemo()

    val uiState: StateFlow<ChatUiState> = combine(
        _uiState,
        // Paired off the backing-state path, so a fetched tool part adds no hop to every state emission.
        combine(serverDataStore.currentUrlFlow, toolPartDelegate.loaded, subagentHintsDelegate.hints, ::Triple),
        settingsDataStore.chatFontSize,
        settingsDataStore.starredModelsDisplay,
        chatDisplayPrefs,
    ) { state, (url, loadedToolParts, subagentHints), fontSize, starredDisplay, displayPrefs ->
        // Fetched full tool calls go over the display path here, after it is built and before the
        // UI collects it: a fetch landing never rebuilds the tree or touches the streaming anchor,
        // and delegates keep reading the backing state's previews. Everything below builds on
        // `hydrated`: a field copied from `state` would put the previews back.
        val hydrated = toolPartOverlay.apply(state, loadedToolParts, subagentHints)
        hydrated.copy(
            prefs = ChatPrefsState(
                serverUrl = url,
                chatFontSize = fontSize,
                starredModelsDisplay = starredDisplay,
                chatHeaderContent = displayPrefs.content,
                chatHeaderAlignment = displayPrefs.alignment,
                contextBarPlacement = displayPrefs.contextBarPlacement,
                contextGaugeExpanded = displayPrefs.context.gaugeExpanded,
                contextSections = displayPrefs.context.sections,
                compactNudgeThreshold = displayPrefs.context.compactNudgeThreshold,
                compactNudgeSnoozes = displayPrefs.context.compactNudgeSnoozes,
                duringRunAction = displayPrefs.duringRunAction,
                // Mirrored into the backing state by its own collector, which the send reads.
                webSearchFirst = state.prefs.webSearchFirst,
            ),
            // The user record carries a RELATIVE `/images/…` avatar, which Coil has no fetcher for.
            // Resolved here rather than in `loadUserProfile` because the base URL arrives on its own
            // flow: resolving at load time races it and would pin an unloadable path for the session.
            // Idempotent — an already-absolute URL (a social-login avatar) passes through untouched.
            account = state.account.copy(
                userAvatarUrl = resolveAvatarUrl(state.account.userAvatarUrl, url),
            ),
            // Reply avatars, resolved here for the same reason: the URL, the endpoint configs (a custom
            // endpoint's served providerId) and the agents (an agent's avatar) each arrive on their own flow.
            content = hydrated.content.copy(
                displayMessages = replyAvatarMemo.resolve(
                    hydrated.content.displayMessages,
                    state.selectedEndpoint,
                    url,
                    state.endpointConfigs,
                    state.agents,
                    fallbackAgentId = state.selectedModel.takeIf { state.selectedEndpoint == EndpointConstants.AGENTS },
                    selectedAuthor = state.selectedAuthor,
                ),
            ),
            avatars = state.replyAvatars(url),
            // The composer's settings line, mapped here once rather than on every chrome recomposition.
            settingChips = settingChipsMemo.resolve(state.settingChipSlices) { state.settingChipInputs },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ChatUiState())

    // Channel-backed for exactly-once snackbar delivery across rotation.
    private val _userKeyErrors = Channel<UserKeyError>(Channel.BUFFERED)
    val userKeyErrors: Flow<UserKeyError> = _userKeyErrors.receiveAsFlow()

    private val conversationLoadDelegate = ConversationLoadDelegate(
        handle = ConversationLoadHandle(stateHandle),
        newChatDraftKey = newChatDraftKey,
        messageRepository = messageRepository,
        conversationRepository = conversationRepository,
        draftRepository = draftRepository,
        defaultDispatcher = defaultDispatcher,
        applyConversationModel = modelDelegate::applyConversationModel,
        restoreUnsentFiles = fileDelegate::addPreUploadedFiles,
        // A handed-off new chat already holds what its first turn was sent with.
        wantsStoredParameters = { !isHandedOffNewChat },
        rememberedTools = { id ->
            RememberedTools(conversationWebSearchStore.get(id), conversationWebSearchStore.specTools(id))
        },
        restoreParameters = { conversation, remembered ->
            // This device's last switch for this chat decides, unless the server's `web_search` is true
            // (built-in search, turned on in web since). Under a spec its tools decide instead, as web
            // layers the chat's stored toggles over the spec's. Written with the parameters, so the
            // load's "did the user change it meanwhile" check sees it.
            val spec = _uiState.value.selectedSpec
            val restored = _uiState.value.selection.reopenedParameters(conversation)
            val switch = remembered.webSearch.takeIf { spec == null && conversation.webSearch != true }
            modelDelegate.updateModelParameters(
                switch?.let { restored.copy(webSearch = it) } ?: restored,
                restoring = true,
            )
            val specTools = remembered.specTools?.takeIf { it.spec == spec }
                ?.let { SpecTools(it.spec, added = it.tools, addedMcp = it.mcp, artifactsMode = it.artifactsMode) }
            _uiState.update {
                it.copy(
                    selection = it.selection.copy(
                        keepsBuiltInSearch = spec == null && conversation.webSearch == true,
                        specTools = specTools ?: it.selection.specTools,
                    ),
                )
            }
        },
        onModelLoadSettled = {
            modelDelegate.conversationModelLoaded = true
            modelDelegate.refilterModels(isNewConversation)
        },
        rehydrateComparison = comparisonDelegate::rehydrateFromMessage,
        onMessagesSettled = attachmentPreviewDelegate::onMessagesSettled,
        currentModelSpecs = { configRepository.startupConfig.value?.modelSpecs },
        currentEndpointNames = { configRepository.endpointConfigs.value.keys },
        currentAccountId = { activeAccountProvider.currentAccountId()?.value },
        pullRequestsAvailable = {
            pullRequestsAvailable(configRepository.startupConfig.value, configRepository.detectedBackendVersion.value)
        },
        watchSelection = modelDelegate.selectionWatches::watch,
        lastCachedTurn = { completionDelegate.lastCachedTurn },
    )

    private val uploadIntakeDelegate = UploadIntakeDelegate(
        handle = UploadIntakeHandle(stateHandle),
        fileHandler = fileDelegate,
        settingsDataStore = settingsDataStore,
        awaitAgentProvider = { modelDelegate.awaitSelectedAgentProvider() },
        // Only the EXPOSED combine folds serverDataStore.currentUrlFlow into prefs.serverUrl.
        serverUrl = { uiState.value.serverUrl },
        turnOnToolForUpload = ::turnOnToolForUpload,
    )

    private val chatConfigDelegate = ChatConfigDelegate(
        handle = ChatConfigHandle(stateHandle),
        configRepository = configRepository,
        roleRepository = roleRepository,
        fileRepository = fileRepository,
        userRepository = userRepository,
        memoryRepository = memoryRepository,
        webSearchReadiness = webSearchReadiness,
    )

    private val pendingActionDelegate = PendingActionDelegate(
        handle = PendingActionHandle(stateHandle),
        chatRepository = chatRepository,
        requestBuilder = requestBuilder,
        resumeFailureMessage = { message -> message ?: "Could not resume the paused response." },
        fingerprintRejectedMessage = {
            "This paused response was started with a different setup, so it can't be answered here."
        },
        restoreAnswer = { text -> conversationLoadDelegate.restoreUnsentInput(text) },
        resumePinStore = resumePinStore,
        pauseExpiredMessage = { getString(Res.string.pending_action_expired) },
        pauseGoneMessage = { getString(Res.string.pending_action_gone) },
    )

    // Explicitly typed: inference cannot close the loop through sendDispatchDelegate.
    private val steeringDelegate: SteeringDelegate = SteeringDelegate(
        handle = SteeringHandle(stateHandle),
        chatRepository = chatRepository,
        // Snapshots the CURRENT send config. Only used for steers the server reported (a
        // reconnect, another device) — steers this client sent carry the spec they were
        // composed with, so a model switch mid-run never retro-edits them. Files staged in the
        // composer belong to the unsent message, so the follow-up takes none.
        buildFollowUp = { text -> sendDispatchDelegate.buildSendSpec(text)?.copy(attachments = emptyList()) },
        // Always the queue, never the live-send path: `runWhenSendReady` is allowed to REFUSE
        // (no model selected, or a readiness timeout), and a degraded steer has nowhere to put
        // the text back — its composer was cleared at send time. `enqueueSpec` self-drains the
        // moment the run is over, so an ended run still sends immediately; a paused queue holds
        // the item for the user's own "Send queued" instead of dropping it.
        enqueueFollowUp = { spec -> queueOrchestrationDelegate.enqueueSpec(spec) },
        // Deliberately NOT `enqueueSpec`: its self-drain would auto-send a parked steer on
        // conversation open, where the run is already over. See SteeringDelegate.reclaimParked.
        enqueueParked = queueDelegate::enqueue,
        pauseQueue = { queueDelegate.pause() },
        holdQueueForRefusal = { localId -> queueDelegate.holdForRefusal(localId) },
        // A held queue (behind a Stop, a stream error, a refused steer) does not self-drain, so "queued to
        // send after it" would be untrue; the row waits behind "Send queued", which is visible.
        onQueuedAsFollowUp = { count ->
            if (!_uiState.value.isQueuePaused) _steersQueuedAsFollowUp.trySend(count)
        },
        isStreaming = { _uiState.value.isStreaming },
        restageQuotes = { quotes -> sendDispatchDelegate.restagePendingQuotes(quotes) },
        onSteerNotice = { notice -> _steerNotices.trySend(notice) },
        armTimeoutMs = { _uiState.value.gates.steerArmConfirmationMs },
        promotable = { spec ->
            _uiState.value.let { it.gates.steerPromotionSupported && it.serverCanOwn(spec) }
        },
        adoptPromotedTurns = { receipts ->
            queuedTurnDelegate.applyReceipts(receipts, QueuedTurnReceiptSource.Enqueue)
            queuedTurnDelegate.ensurePolling(_uiState.value.conversationId)
        },
    )

    /**
     * The optimistic user-message id of the last queue drain's turn, with the item it drained. An
     * un-send of that id puts the item back at the queue head instead of into the composer, which
     * may hold other text; the stream end then pauses the queue.
     */
    private var drainedTurn: Pair<String, QueuedMessage>? = null

    private val streamingManager = StreamingManagerDelegate(
        handle = StreamingHandle(stateHandle),
        chatRepository = chatRepository,
        activeAccountProvider = activeAccountProvider,
        connectivityObserver = connectivityObserver,
        comparisonDelegate = comparisonDelegate,
        liveReply = LiveReplyDelegate(
            StreamingHandle(stateHandle),
            subagentTraceDelegate,
            attachmentPreviewDelegate,
            endpointTokenRepository,
        ),
        completionDelegate = completionDelegate,
        queueDelegate = queueDelegate,
        pendingActionDelegate = pendingActionDelegate,
        steeringDelegate = steeringDelegate,
        host = object : StreamingHost {
            override val isNewConversation get() = this@ChatViewModel.isNewConversation
            override val isHandedOffNewChat get() = this@ChatViewModel.isHandedOffNewChat
            override fun emitUserKeyError(error: UserKeyError) {
                _userKeyErrors.trySend(error)
            }
            override fun reloadConversation(conversationId: String) =
                conversationLoadDelegate.loadConversation(conversationId)
            override fun reloadEndedRun(conversationId: String, originAccount: AccountId?) =
                conversationLoadDelegate.loadConversation(conversationId, endedRun = EndedRun(originAccount))
            override fun reloadRestoringUnsaved(conversationId: String, unsent: Message, files: List<AttachedFile>) =
                conversationLoadDelegate.loadConversation(conversationId, unsavedTurn = unsent, unsavedFiles = files)
            override fun unsendTurn(optimisticId: String?, files: List<AttachedFile>) {
                val unsent = optimisticId?.let { id -> _uiState.value.messages.firstOrNull { it.messageId == id } }
                treeDelegate.unsendOptimisticTurn(optimisticId)
                drainedTurn?.takeIf { it.first == optimisticId }?.let { (_, drained) ->
                    queueDelegate.requeueRefusedDrain(drained)
                    return
                }
                // A file-only turn has no text but may carry quotes and picked skills to put back.
                unsent?.let {
                    conversationLoadDelegate.restoreUnsentInput(
                        it.text,
                        it.quotes.orEmpty(),
                        it.manualSkills.orEmpty(),
                        files,
                    )
                }
            }
            override fun surfaceSpecRefusal() = surfaceModelSheet(SendBlockReason.SelectModel)

            override fun forgetStaleAgents() {
                viewModelScope.launch { agentRepository.invalidateAgents() }
            }
        },
    )

    private val liveProgressDelegate = LiveProgressDelegate(
        state = _uiState,
        scope = viewModelScope,
        liveReplies = liveReplies,
        accounts = activeAccountProvider,
        clock = clock,
        onStop = { streamingManager.stopGeneration() },
    )

    // Explicitly typed: inference cannot close the loop through completionDelegate.
    private val coveredChatDelegate: CoveredChatDelegate = CoveredChatDelegate(
        scope = viewModelScope,
        shownChat = shownChat,
        foreground = foreground,
        onAttach = {
            attachReply()
            // The screen's pause ended the poll, the only way to hear of a queued turn the server starts.
            queueOrchestrationDelegate.refreshQueuedTurns()
        },
        onDetach = {
            queuedTurnDelegate.stopPolling()
            detachReply()
        },
    )

    private val messageDeletionDelegate = MessageDeletionDelegate(
        handle = MessageDeletionHandle(stateHandle),
        messageRepository = messageRepository,
        activeAccountProvider = activeAccountProvider,
        commitScope = applicationScope,
        reloadTemporaryChat = { id, onSettled -> conversationLoadDelegate.loadConversation(id, onSettled = onSettled) },
    )

    private val eventWatchesDelegate = EventWatchesDelegate(
        handle = EventWatchesHandle(stateHandle),
        repository = eventWatchRepository,
    )

    private val playgroundDelegate = PlaygroundDelegate(
        handle = PlaygroundHandle(stateHandle),
        messageRepository = messageRepository,
        reloadThread = { id -> conversationLoadDelegate.loadConversation(id) },
    )

    private val fileExclusionDelegate = FileExclusionDelegate(
        handle = FileExclusionHandle(stateHandle),
        repository = fileExclusionRepository,
        resend = { id -> editingDelegate.retryWithOwnFiles(id) },
    )

    private val sendReadinessDelegate = SendReadinessDelegate(
        handle = SendReadinessHandle(stateHandle),
        surfaceModelSheet = { reason -> surfaceModelSheet(reason) },
        deletionPending = { messageDeletionDelegate.hasPending },
        commitDeletions = { messageDeletionDelegate.commitAllAndAwait() },
    )

    private val sendDispatchDelegate = SendDispatchDelegate(
        handle = SendDispatchHandle(stateHandle),
        chatRepository = chatRepository,
        draftRepository = draftRepository,
        settingsDataStore = settingsDataStore,
        fileHandler = fileDelegate,
        requestBuilder = requestBuilder,
        activeAccountProvider = activeAccountProvider,
        beginStreaming = { optimisticUserMessageId, turnSpec, drainedSpec ->
            drainedTurn = drainedSpec?.let { optimisticUserMessageId to it }
            handsFreeDelegate.onTurnStarted(turnSpec.text)
            streamingManager.beginStreaming(
                isEdit = false,
                optimisticUserMessageId = optimisticUserMessageId,
                turnSpec = turnSpec,
            )
        },
        launchStream = streamingManager::launchStream,
        onComparisonSendStart = comparisonDelegate::onSendStart,
        buildAddedConvo = comparisonDelegate::buildAddedConvo,
        chatProjectId = initialChatProjectId,
        newChatDraftKey = newChatDraftKey,
        turnSkillsOn = skillsToggleDelegate::turnOn,
        loadSkillCatalog = { skillPickerDelegate.ensureLoaded(newTrigger = true) },
        codeWorkspace = codeWorkspaceDelegate::submissionForSend,
        sendsWithoutWorkspace = codeWorkspaceDelegate::sendsWithoutWorkspace,
        // Requeue first: pause() does nothing on an empty queue.
        onDrainHeld = { spec ->
            queueDelegate.requeueRefusedDrain(spec)
            queueDelegate.pause()
        },
    )

    private val draftItemsDelegate = DraftItemsDelegate(
        handle = DraftItemsHandle(stateHandle),
        fileHandler = fileDelegate,
        sendDispatchDelegate = sendDispatchDelegate,
    )

    private val quoteReplyDelegate = QuoteReplyDelegate(
        handle = QuoteReplyHandle(stateHandle),
        cancelDictation = ::cancelRecording,
    )

    private val queueOrchestrationDelegate = QueueOrchestrationDelegate(
        handle = QueueOrchestrationHandle(stateHandle),
        queueDelegate = queueDelegate,
        queuedTurnDelegate = queuedTurnDelegate,
        uploadIntakeDelegate = uploadIntakeDelegate,
        sendDispatchDelegate = sendDispatchDelegate,
        requestBuilder = requestBuilder,
        activeAccountProvider = activeAccountProvider,
        fileHandler = fileDelegate,
        generationEpoch = { pendingActionDelegate.generationEpoch },
        queueAnchor = streamingManager::queueAnchorFor,
    )

    private val localQueueContinuity = LocalQueueContinuityDelegate(
        handle = QueueHandle(stateHandle),
        queueStates = _uiState.map { it.queue },
        stash = localQueueStash,
        draftRepository = draftRepository,
        activeAccountProvider = activeAccountProvider,
        isTemporary = { _uiState.value.isTemporaryChat },
        putBackInComposer = ::putBackInComposer,
    )

    /** Recovered text goes after the chat's saved draft (read first, so it is not shadowed). */
    private suspend fun putBackInComposer(text: String) {
        val draft = _uiState.value.conversationId?.let { draftRepository.awaitDraft(it) }.orEmpty()
        _uiState.update {
            val base = it.composer.inputText.ifBlank { draft }
            val merged = listOf(base, text).filter { part -> part.isNotBlank() }.joinToString("\n\n")
            it.copy(composer = it.composer.copy(inputText = merged))
        }
        persistComposerDraft(_uiState.value.inputText)
    }

    private val editingDelegate = MessageEditingDelegate(
        handle = MessageEditingHandle(stateHandle),
        chatRepository = chatRepository,
        messageRepository = messageRepository,
        treeDelegate = treeDelegate,
        streamingManager = streamingManager,
        requestBuilder = requestBuilder,
        runWhenSendReady = sendReadinessDelegate::runWhenSendReady,
        onComparisonSendStart = comparisonDelegate::onSendStart,
        buildAddedConvo = comparisonDelegate::buildAddedConvo,
        codeWorkspace = codeWorkspaceDelegate::submissionForSend,
        reloadTemporaryChat = conversationLoadDelegate::reloadIfTemporary,
        liveGenerationEpoch = { pendingActionDelegate.generationEpoch },
    )

    /** True when this ViewModel was opened for a brand-new chat (no conversationId from navigation). */
    private val isNewConversation: Boolean

    /**
     * True when this ViewModel took the [NewChatSelectionHandoff] for a conversation just
     * created from the NewChat landing. Navigation to Chat(id) fires at the `created` SSE
     * event and resets the landing VM, so THIS VM is the one whose resumed stream sees the
     * first Final — with [isNewConversation] false. This flag keeps new-chat-only work
     * (title generation) running for the handed-off chat.
     */
    private val isHandedOffNewChat: Boolean

    private val draftRestore: Job

    init {
        val conversationId = initialConversationId
        isNewConversation = conversationId == null
        if (conversationId != null) {
            _uiState.update {
                it.copy(
                    // SECURITY: do not remove — temp-chat data-at-rest guard. Seeded from the Chat
                    // route (durable across process death), so a restored temp Chat(id) stays
                    // temp-aware from the first frame: this keeps loadConversation and
                    // loadConversationModel below off Room, which would otherwise upsert the
                    // server-hidden conversation, and makes follow-up sends temporary.
                    conversation = it.conversation.copy(
                        conversationId = conversationId,
                        isTemporaryChat = initialIsTemporary,
                    ),
                    // A temp chat has no cache to paint while its server copy loads into memory, so it
                    // opens ACTIVE rather than on a LOADING spinner.
                    content = it.content.copy(
                        screenState = if (initialIsTemporary) ChatScreenState.ACTIVE else ChatScreenState.LOADING,
                        // Settled by resumeActiveStreamIfNeeded below, which learns of a paused run.
                        runStatusSettled = false,
                    ),
                )
            }
            // If we arrived here straight from the NewChat landing (the common case for a
            // just-created chat), the landing VM staged the exact (endpoint, model) it sent.
            // Apply it up front so the header/selection is correct immediately and the
            // racy loadConversationModel GET below can't clobber it with a fallback guess
            // when the server hasn't persisted the conversation yet (the created-before-save
            // race). See NewChatSelectionHandoff.
            val handoff = selectionHandoff.take(conversationId)
            isHandedOffNewChat = handoff != null
            if (handoff != null) {
                Diag.d(
                    tag = "ModelSel",
                    attrs = mapOf(
                        "endpoint" to handoff.choice.endpoint,
                        "model" to (handoff.choice.model ?: "null"),
                        "sentWithoutWorkspaceNotice" to handoff.sentWithoutWorkspaceNotice.toString(),
                    ),
                ) { "handoff applied for $conversationId" }
                modelDelegate.applyResolvedConversationModel(handoff.choice.endpoint, handoff.choice.model, handoff.choice.spec)
                handoff.modelParameters?.let { modelDelegate.updateModelParameters(it, restoring = true) }
                handoff.specTools?.let { tools ->
                    _uiState.update {
                        if (it.selectedSpec != tools.spec) it else it.copy(selection = it.selection.copy(specTools = tools))
                    }
                }
                if (handoff.awaitsSpokenReply) handsFreeDelegate.resumeAwaiting()
                handoff.skillsToggle?.let { skillsToggleDelegate.seed(conversationId, it) }
                if (handoff.sentWithoutWorkspaceNotice) {
                    stateHandle.update { copy(error = ChatNotice.CODE_WORKSPACE_SENT_WITHOUT.marker()) }
                }
                // Chips the first send held back stay staged here, still saying why.
                if (handoff.stagedManualSkills.isNotEmpty()) {
                    sendDispatchDelegate.stageHeldBackManualSkills(
                        handoff.stagedManualSkills,
                        notice = handoff.skillsNotSentNotice,
                    )
                    // The send rechecks the chips against the catalog (active, invocable, the
                    // agent's scope), and holds them back until there is one.
                    skillPickerDelegate.ensureLoaded(newTrigger = true)
                }
            }
            // Seed the optimistic user message the landing VM sent, so it stays visible while the
            // resumed stream runs. The server doesn't persist the request message until the reply
            // completes, so the loadConversation read-through below would otherwise show only the
            // streaming bubble with no user message above it. loadConversation reconciles the seed
            // away by id once the server's copy lands. See NewChatSelectionHandoff.
            handoff?.optimisticUserMessage?.let { optimistic ->
                _uiState.update {
                    val seeded = listOf(optimistic)
                    it.copy(
                        content = it.content.copy(
                            messages = seeded,
                            displayMessages = buildActiveMessagePath(seeded, it.activeBranches),
                            pendingResumeUserMessage = optimistic,
                            // Show the message immediately instead of the LOADING spinner set above —
                            // we already have content to render while the stream resumes.
                            screenState = ChatScreenState.ACTIVE,
                        ),
                    )
                }
            }
            conversationLoadDelegate.loadConversation(conversationId, cacheFirst = true)
            initialTargetMessageId?.let { jumpDelegate.start(it, initialHighlightQuery, initialTargetInReasoning) }
            conversationLoadDelegate.loadConversationModel(conversationId)
            draftRestore = conversationLoadDelegate.restoreDraft(conversationId)
            // Before the attach below, so follow-ups queued before the chat was left are back in
            // the queue when the run they wait on is found still going.
            localQueueContinuity.start(conversationId)
            // Check if there's an active stream for this conversation (e.g. when
            // navigating here from NewChat immediately after sending). If so,
            // resume it so the user sees streaming content on this screen.
            streamingManager.resumeOnOpen(conversationId, onAttached = localQueueContinuity::onRunAttached)
        } else {
            isHandedOffNewChat = false
            // For new chats, mark conversationModelLoaded so refilterModels
            // doesn't wait for a conversation model that will never arrive.
            modelDelegate.conversationModelLoaded = true
            draftRestore = conversationLoadDelegate.restoreDraft(newChatDraftKey)
        }

        // Content shared in from another app, addressed to this chat by the navigation layer.
        // Covers both a share that launched the app (staged before this screen composed, drained
        // on subscribe) and one arriving while this ViewModel is already on screen.
        val handoffKey = chatHandoffKey(initialConversationId, initialChatProjectId)
        viewModelScope.launch {
            shareConsumer.sharesFor(handoffKey).collect { applyShare(it) }
        }

        // Collect server-file picker results routed to this conversation's own channel
        // (keyed by id; null for the NewChat landing). Consumed here in common code rather
        // than per-platform in the screen — mirroring how NewChatSelectionHandoff is wired.
        viewModelScope.launch {
            serverFileSelectionHandoff.selectionsFor(handoffKey).collect { files ->
                uploadIntakeDelegate.attachServerFiles(files)
            }
        }

        // Seed/refresh the context-usage gauge for a loaded or snapshot-less branch (v0.8.7).
        contextProjectionDelegate.start()
        ownerTextDelegate.start()
        toolPartDelegate.start(
            messages = _uiState.map { it.conversationId to it.messages },
            streaming = _uiState.map { it.isStreaming },
            connectivity = connectivityObserver.isConnected,
        )
        // Asked for what is on screen: the display path, not every stored branch.
        subagentHintsDelegate.start(
            messages = _uiState
                .map { it.conversationId to it.content.displayMessages }
                .distinctUntilChanged { a, b -> a.first == b.first && a.second === b.second }
                .map { (id, nodes) -> id to nodes.map { it.message } },
            connectivity = connectivityObserver.isConnected,
        )
        specHandoffTargetsDelegate.start(
            _uiState.map { it.content.displayMessages }.distinctUntilChanged().map { nodes -> nodes.map { it.message } },
        )
        // The Skills toggle follows the slot this chat maps to (conversation, new chat, temp, spec).
        skillsToggleDelegate.start()
        codeWorkspaceDelegate.start()
        pullRequestDelegate.start()
        eventWatchesDelegate.start()
        // The Thinking chip's catalog, and dropping a staged choice the selection stops accepting.
        reasoningCatalogDelegate.start()
        loadSkillCatalogWhenPickerOpens()
        clearCompactNudgeSnoozeWhenBelowThreshold()

        // Queued turns are reconciled by polling, so the poll has to be (re)aimed whenever the
        // conversation it is about changes — including the moment a new chat's id resolves, which
        // is the first point a follow-up can become server-owned.
        viewModelScope.launch {
            _uiState
                .map {
                    listOf(
                        it.conversationId,
                        it.selectedEndpoint,
                        it.gates.serverQueueSupported,
                        it.gates.serverQueueModelOnlySupported,
                    )
                }
                .distinctUntilChanged()
                .collect { queueOrchestrationDelegate.refreshQueuedTurns() }
        }

        // Single authority for a new chat's initial model selection. Continuous so
        // the retained NewChat landing VM re-syncs to last-used when it changes
        // (a model picked later inside a conversation), and deterministic so the
        // selection no longer races between the last-used read, agent auto-select,
        // and model fallbacks. No-ops for existing conversations (loadConversationModel
        // owns those). See ModelSelectionDelegate.seedInitialSelection.
        modelDelegate.seedInitialSelection(isNewConversation)

        // Resolves the selected agent's provider, which upload routing needs and which the agent
        // list can't supply (its projection omits the field). Continuous — the selection moves
        // well after startup.
        modelDelegate.observeSelectedAgentProvider()

        // Whether the selected agent is text-only, apart from the provider so attaching never waits on it.
        viewModelScope.launch {
            val selectedAgent = _uiState.map { state ->
                state.selectedModel?.takeIf { state.selectedEndpoint == EndpointConstants.AGENTS }
            }.distinctUntilChanged()
            combine(selectedAgent, agentRepository.revision, configRepository.detectedBackend) { agentId, _, detected ->
                agentId to detected
            }.collectLatest { (agentId, detected) ->
                _uiState.update { it.copy(selection = it.selection.copy(selectedAgentTextOnly = false)) }
                if (agentId != null && agentRepository.isSavedTextOnly(agentId, detected)) {
                    _uiState.update { it.copy(selection = it.selection.copy(selectedAgentTextOnly = true)) }
                }
            }
        }

        viewModelScope.launch {
            configRepository.endpointConfigs.collect { configs ->
                _uiState.update { it.copy(selection = it.selection.copy(endpointConfigs = configs)) }
                modelDelegate.refilterModels(isNewConversation)
                keyStatusDelegate.recomputeFor(configs)
                // If code interpreter is no longer available, remove it from enabled tools and
                // from what was added on top of a spec
                val agentsCapabilities = configs[EndpointConstants.AGENTS]?.capabilities
                if (agentsCapabilities != null && ToolConstants.EXECUTE_CODE !in agentsCapabilities) {
                    _uiState.update {
                        val specTools = it.selection.specTools
                        val code = ToolConstants.CODE_INTERPRETER
                        if (code in it.enabledTools || (specTools != null && code in specTools.added)) {
                            it.copy(
                                selection = it.selection.copy(
                                    enabledTools = it.enabledTools - code,
                                    specTools = specTools?.copy(added = specTools.added - code),
                                ),
                            )
                        } else {
                            it
                        }
                    }
                }
            }
        }

        // Mid-run steering (v0.8.8-rc1). Version-gated rather than self-proving: unlike a HITL
        // pause, which the server pushes, steering has to be OFFERED before any server has said
        // anything about it. Plain version compare since the rc1 tag shipped. Failing closed here
        // just leaves the composer queueing mid-run, which every supported server handles.
        viewModelScope.launch {
            configRepository.detectedBackend.collect { detected ->
                val supported = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.8-rc1",
                )
                // Fail-SAFE rather than fail-closed, unlike steering above: suppressed only on a
                // build that resolved to a tag below the routes. A 0.8.6/0.8.7 server renders
                // subagent trace cards, so this is what keeps the "View thread" row off exactly
                // the servers that cannot serve it, without hiding it from an unplaceable one.
                val subagentThreads = !BackendVersion.featureSupport(
                    detected = detected,
                    minVersion = "0.8.8-rc2",
                ).isRuledOut
                val serverQueue = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.8-rc2",
                    landedDate = "2026-08-31",
                )
                // queued-turns/v2 (163c1ad93, landed 2026-09-25): dated the day AFTER landing.
                val serverQueueApprovalMode = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.8",
                    landedDate = "2026-09-26",
                )
                // restoreAgentTriggerModelSpec (20701bed0, landed 2026-10-22): dated the day AFTER landing.
                val serverQueueEnforcedAgentSpec = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9-rc1",
                    landedDate = "2026-10-23",
                )
                // thinkingDisplay `updates` (40bb16ed, landed 2026-09-28): PRESENT only, dated the day
                // AFTER landing. Keep in step with AgentCapabilitiesDelegate; see VERSION_GATES.md.
                val thinkingDisplayUpdates = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.8",
                    landedDate = "2026-09-29",
                )
                // resolveUploadEndpoint (ec15075dc, landed 2026-09-09 03:28 UTC): PRESENT only, dated
                // the day AFTER landing. See VERSION_GATES.md.
                val providerScopedUploads = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.8-rc3",
                    landedDate = "2026-09-10",
                )
                // getModelKey (1f75cf077) and loadBranchReasoningOverride (749c1a394): PRESENT only, dated
                // the day AFTER landing. See VERSION_GATES.md.
                val bareBedrockClaudeReasoning = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9",
                    landedDate = "2026-11-14",
                )
                // ThinkingLevel.xhigh (b075605e9, landed 2026-11-16): PRESENT only, dated the day AFTER
                // landing. Keep in step with AgentCapabilitiesDelegate; see VERSION_GATES.md.
                val thinkingLevelXhigh = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9",
                    landedDate = "2026-11-17",
                )
                val reasoningLastsForConversation = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9",
                    landedDate = "2026-10-29",
                )
                val specToolsAreDefaults = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9",
                    landedDate = "2026-11-09",
                )
                val steerPromotion = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.8.9",
                    landedDate = "2026-11-11",
                )
                val serverQueueModelOnly = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-12-07",
                )
                val serverQueueReasoningRoute = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-11-29",
                )
                val titleStream = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-11-30",
                )
                val retiredEndpointsReadOnly = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-12-09",
                )
                val messageDeletion = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-12-01",
                )
                val fileExclusion = BackendVersion.supportsFeature(
                    detected = detected,
                    minVersion = "0.9.0-rc1",
                    landedDate = "2026-11-20",
                )
                _uiState.update {
                    it.copy(
                        selection = it.selection.copy(
                            thinkingDisplayUpdatesSupported = thinkingDisplayUpdates,
                            specToolsAreDefaults = specToolsAreDefaults,
                        ),
                        gates = it.gates.copy(
                            steeringSupported = supported,
                            subagentThreadsSupported = subagentThreads,
                            serverQueueSupported = serverQueue,
                            serverQueueApprovalModeSupported = serverQueueApprovalMode,
                            serverQueueEnforcedAgentSpecSupported = serverQueueEnforcedAgentSpec,
                            steerPromotionSupported = steerPromotion,
                            serverQueueModelOnlySupported = serverQueueModelOnly,
                            serverQueueReasoningRouteSupported = serverQueueReasoningRoute,
                            titleStreamSupported = titleStream,
                            retiredEndpointsReadOnly = retiredEndpointsReadOnly,
                            messageDeletionSupported = messageDeletion,
                            fileExclusionSupported = fileExclusion,
                            providerScopedUploadsSupported = providerScopedUploads,
                            bareBedrockClaudeReasoning = bareBedrockClaudeReasoning,
                            thinkingLevelXhighSupported = thinkingLevelXhigh,
                            reasoningLastsForConversation = reasoningLastsForConversation,
                            backendVersion = detected?.version,
                            macroExcelTextSupported = parsesMacroExcel(detected),
                            pptxTextSupported = parsesPptx(detected),
                            defaultFileLimitsCoverAll = defaultFileLimitsCoverAll(detected),
                        ),
                    )
                }
            }
        }

        viewModelScope.launch {
            configRepository.canTrashChatFiles().collect { can ->
                _uiState.update { it.copy(gates = it.gates.copy(canTrashFiles = can)) }
            }
        }

        // The during-run preference is folded into `prefs` by the `uiState` combine below, but that
        // copy exists only on the EXPOSED state. `sendDuringRun` decides from `_uiState`, which
        // carries `ChatPrefsState()`'s default — so without this collector the send reads that default
        // whatever the user chose, while the very same button renders the user's choice (it takes
        // its icon from the exposed state). Behaviour must never be decided from a slice
        // only the edge populates.
        viewModelScope.launch {
            settingsDataStore.duringRunAction.collect { action ->
                _uiState.update { it.copy(prefs = it.prefs.copy(duringRunAction = action)) }
            }
        }
        // Decides which web search a send runs, so it too lives on the backing state.
        viewModelScope.launch {
            preferenceStore.observe(AppPreferences.WebSearchFirst).collect { first ->
                _uiState.update { it.copy(prefs = it.prefs.copy(webSearchFirst = first)) }
            }
        }

        viewModelScope.launch {
            // refilterModels publishes the filtered availableModels into state; no
            // need to write the raw map first (it would only be overwritten).
            configRepository.availableModels.collect {
                modelDelegate.refilterModels(isNewConversation)
            }
        }

        // Gate the `xhigh` and `max` reasoning-effort dropdown values to v0.8.5-rc1+ servers.
        // Older servers reject the unknown enums at request time. See VERSION_GATES.md.
        viewModelScope.launch {
            configRepository.detectedBackendVersion.collect { version ->
                val supported = version != null &&
                    BackendVersion.isCompatibleOrNewer(version, "0.8.5-rc1")
                _uiState.update { it.copy(selection = it.selection.copy(extendedEffortSupported = supported)) }
            }
        }

        viewModelScope.launch {
            val endpointsResult = configRepository.fetchEndpoints()
            if (endpointsResult is Result.Error) {
                stateHandle.update {
                    copy(error = endpointsResult.message ?: "Could not load endpoint configuration")
                }
                return@launch
            }
            val modelsResult = configRepository.fetchModels()
            if (modelsResult is Result.Error) {
                stateHandle.update {
                    copy(error = modelsResult.message ?: "Could not load available models")
                }
            }
        }

        // Restore MCP server and tool selections from DataStore so they
        // survive the NewChat -> Chat(id) navigation re-creation.
        viewModelScope.launch {
            val mcpServers = settingsDataStore.selectedMcpServers.first()
            val tools = settingsDataStore.enabledTools.first()
            if (mcpServers.isNotEmpty() || tools.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        selection = it.selection.copy(
                            selectedMcpServerNames = mcpServers,
                            enabledTools = tools,
                        ),
                    )
                }
            }
        }

        viewModelScope.launch {
            settingsDataStore.artifactsMode.distinctUntilChanged().collect { mode ->
                _uiState.update { it.copy(selection = it.selection.copy(artifactsMode = mode)) }
            }
        }

        viewModelScope.launch {
            composerToolPinsStore.observe().collect { pins ->
                _uiState.update { it.copy(selection = it.selection.copy(toolPins = pins)) }
            }
        }

        presetPromptDelegate.loadPresets()
        // Favorites is user-personal (not server-permission-gated upstream); load eagerly
        // so the chat-side pin stars and Settings → Favorites stay in sync from cold start.
        favoritesDelegate.load()
        chatConfigDelegate.loadUserProfile()
        chatConfigDelegate.observeMemoriesPreference()
        chatConfigDelegate.loadFlags()
        chatConfigDelegate.loadWebSearchReadiness()
        rememberToolChanges()
        observeTraceAvailability()
        chatConfigDelegate.loadFileConfig()
        voiceDelegate.loadSpeechConfig()

        // Gated loads share a single 5-second role-await budget so offline/timeout
        // launches don't serialize into N×5s. `role?.hasAccess(...) != false`
        // preserves permissive default: null role (timeout/never-loaded) → true,
        // missing type/action → true, explicit false → false.
        viewModelScope.launch {
            val role = permissionGate.awaitRole()
            if (role?.hasAccess(PermissionType.PROMPTS, Permission.USE) != false) {
                presetPromptDelegate.loadAvailablePrompts()
                promptsUseAllowed = true
            }
            if (role?.hasAccess(PermissionType.MCP_SERVERS, Permission.USE) != false) {
                mcpServersDelegate.load()
            }
            // Always call loadAgents — it self-gates on the AGENTS.USE permission and
            // flips its agentsLoaded flag on every path (including denial). Skipping it
            // here would leave the flag false and park the seeder on the agents tier
            // forever (no model on the landing) for agents-denied users.
            modelDelegate.loadAgents(isNewConversation)
        }
    }

    // ── Core chat flow ──────────────────────────────────────────────

    override fun switchBranch(parentMessageId: String, siblingIndex: Int) =
        treeDelegate.switchBranch(parentMessageId, siblingIndex)

    override fun onInputChanged(text: String) {
        val canPickSkills = _uiState.value.canPickSkills
        val wasListingSkills = pickerListsSkills(_uiState.value.inputText, canPickSkills)
        val wasListingModels = parsePickerQuery(_uiState.value.inputText, canPickSkills)?.scope == PickerScope.MODEL
        _uiState.update { it.copy(composer = it.composer.copy(inputText = text)) }
        // `/model ` is a model selector too, so it takes the selector's self-heals as it opens.
        if (!wasListingModels && parsePickerQuery(text, canPickSkills)?.scope == PickerScope.MODEL) prepareModelSelector()
        // Opening the picker starts the load (loadSkillCatalogWhenPickerOpens); typing on in an
        // open one only picks up a catalog gone stale, never retries a failed load.
        if (wasListingSkills && pickerListsSkills(text, canPickSkills)) {
            skillPickerDelegate.ensureLoaded(newTrigger = false)
        }
        persistComposerDraft(text)
    }

    /**
     * Saves composer text as this chat's draft. Every write of the user's own text goes through
     * here (typing, an inserted prompt, dictation, a share), so reopening the chat brings back what
     * was on screen. Writes that only stage text for an immediate send, or swap in a queued item for
     * editing, deliberately skip it.
     */
    private fun persistComposerDraft(text: String) {
        // While editing a queued item the composer holds that item, not the persisted draft —
        // don't overwrite the on-disk new-message draft (it's restored on commit/cancel).
        if (_uiState.value.isEditingQueued || _uiState.value.isInsertingInHistory) return
        val draftKey = _uiState.value.conversationId ?: newChatDraftKey
        viewModelScope.launch {
            draftRepository.saveDraft(draftKey, text)
        }
    }

    /**
     * Starts the skill catalog load whenever a picker listing skills is on screen where a skill
     * could be picked: a leading `/`, `/skill ` or `$` and [ChatUiState.canPickSkills]. Driven by
     * the state rather than by a keystroke, so the picker also loads when its text arrives another
     * way (a restored draft, a failed send's text put back) or when the gate opens under a trigger
     * already typed (the role or config arriving late, a switch away from an assistants endpoint).
     */
    private fun loadSkillCatalogWhenPickerOpens() {
        viewModelScope.launch {
            _uiState
                // Only the slices the gate reads, so a streaming flush costs a few reference compares.
                .distinctUntilChangedBy { Triple(it.composer.inputText, it.gates, it.selection) }
                .map { pickerListsSkills(it.inputText, it.canPickSkills) }
                .distinctUntilChanged()
                .collect { open -> if (open) skillPickerDelegate.ensureLoaded(newTrigger = true) }
        }
    }

    private suspend fun applyShare(shareData: ShareData) {
        Logger.d { "applyShare: text=${shareData.text != null}, files=${shareData.fileRefs.size}" }

        if (shareData.fileRefs.isNotEmpty()) {
            // Always auto-routed, never prompted: this fires on cold start, before the endpoint
            // configs and the agent's provider have resolved, so a prompt here would both
            // interrupt and decide against context that isn't there yet.
            //
            // It must still go through the same intake, though. This flow also delivers shares
            // that arrive while the screen is already up, and routing without waiting on the
            // agent's provider sends every shared document down the provider path — the silent
            // drop this feature exists to fix, and a disagreement with the same file picked from
            // the "+" menu a second later.
            uploadIntakeDelegate.intakePickedFiles(shareData.fileRefs, prompt = false)
        }

        // The files above don't wait for the draft.
        shareData.text?.takeIf { it.isNotBlank() }?.let { appendToComposer(it) }
    }

    /**
     * Appended, never assigned: the composer may already hold a restored draft or something half-typed,
     * and [text] is one more thing the user wants to send — not a reason to drop what is already there.
     */
    private suspend fun appendToComposer(text: String) {
        // Joined before the merge: the restore drops the saved draft once the composer has text.
        draftRestore.join()
        _uiState.update {
            val existing = it.composer.inputText
            it.copy(composer = it.composer.copy(inputText = if (existing.isBlank()) text else "$existing\n$text"))
        }
        persistComposerDraft(_uiState.value.inputText)
    }

    // --- Message sending ---

    override fun sendMessage() {
        // In queued-edit mode the composer holds a queued item, not a new message — a send
        // (e.g. voice auto-send, which bypasses the UPDATE button) commits the edit instead of
        // live-sending, so the edit session is never orphaned.
        if (_uiState.value.isEditingQueued) {
            queueOrchestrationDelegate.commitQueuedEdit()
            return
        }
        // Insert mode's Send writes into the history; it never starts a reply.
        if (_uiState.value.isInsertingInHistory) {
            playgroundDelegate.submit()
            return
        }
        if (_uiState.value.isStreaming) return
        // The composer's Send is disabled through Compare setup, but voice auto-send arrives here
        // without it: keep the text and say why it didn't go.
        if (!_uiState.value.canStartRun) {
            _sendHeldForCompareSetup.trySend(Unit)
            return
        }
        val text = _uiState.value.composer.messageText
        // Read at fire time, not from [text]: the field stays editable while the send waits.
        uploadIntakeDelegate.withUploadGate(text) {
            sendReadinessDelegate.runWhenSendReady { sendDispatchDelegate.sendNow(_uiState.value.composer.messageText) }
        }
    }

    /**
     * An MCP App's approved `ui/message` or a tool-call-limit notice's prompt: sends only [text] as a
     * new user turn and leaves the composer as it is. Refused (false) while a reply runs, or before a
     * run can start, as web's `ask` refuses; once it returns true the turn is the chat's and a later
     * App abort can't undo it.
     */
    override fun sendAppMessage(text: String): Boolean {
        val state = _uiState.value
        if (state.isStreaming || !state.canStartRun || state.isEditingQueued) return false
        return sendDispatchDelegate.sendAppText(text.trim())
    }

    /**
     * Queues a follow-up message while a reply streams, to auto-send (FIFO) when the current
     * reply completes. Only valid mid-stream and on an existing conversation (the queue
     * affordance is hidden on the landing/new-chat screen). Shares [sendMessage]'s upload-wait
     * gate so a queued message with a still-uploading attachment captures it.
     */
    override fun queueMessage() {
        if (!_uiState.value.isStreaming || _uiState.value.isInsertingInHistory) return
        if (_uiState.value.conversationId == null) return
        val text = _uiState.value.composer.messageText
        uploadIntakeDelegate.withUploadGate(text) {
            queueOrchestrationDelegate.enqueueNow(_uiState.value.composer.messageText)
        }
    }

    /**
     * The composer's send while a reply is generating: routes to steering or queueing per
     * [ChatUiState.effectiveDuringRunAction], which has already degraded the user's preference
     * against what this server and this run actually support.
     */
    override fun sendDuringRun() {
        val state = _uiState.value
        if (state.isInsertingInHistory) return
        // Both branches below can reach `clearComposer()` without passing `withUploadGate`, and
        // that would drop an unsettled pick on the floor — nothing uploaded, no error, sheet gone.
        if (uploadIntakeDelegate.hasUnsettledPicks()) {
            Logger.d { "sendDuringRun: refusing — picked files are not settled yet" }
            return
        }
        // A run paused on `ask_user_question` is waiting for exactly this text, so a send that
        // reaches here (the screens hide the composer behind the question panel) must ANSWER the
        // pause, not queue a next turn. Queueing it fails silently: the pause stays unresolved and
        // the message arrives as a non-sequitur once the run expires.
        when (state.duringRunSendTarget.withStagedFiles(attachedFiles.value.isNotEmpty())) {
            DuringRunSendTarget.ANSWER_PAUSE -> {
                val answer = state.inputText.trim()
                if (answer.isEmpty()) return
                // A batched pause (one question or many) resolves through the batched channel:
                // the route reads the PAYLOAD to pick which body it accepts, and a pause carrying
                // `questions` rejects a bare `answer`. The delegate fills the question on the
                // panel's active tab (else the first one still unanswered) — the drafts are shared
                // state, so the answer shows up in that question's field — and submits the full map
                // once the last one is in; a partial map is 400 "Answers are required for every
                // question", so there is no per-question submit to route to. The composer is
                // cleared only if the delegate took the text, so a send it cannot use leaves the
                // words where the user put them.
                if (state.renderablePendingAction?.payload?.questions != null) {
                    if (pendingActionDelegate.answerNextBatchQuestion(answer)) sendDispatchDelegate.clearComposer(keepReplies = true)
                } else {
                    sendDispatchDelegate.clearComposer(keepReplies = true)
                    pendingActionDelegate.submitAnswerFromComposer(answer)
                }
            }

            DuringRunSendTarget.STEER -> steerMessage()
            DuringRunSendTarget.INTERRUPT -> steerMessage(interrupt = true)
            DuringRunSendTarget.QUEUE -> queueMessage()
        }
    }

    /**
     * Pushes the composer's text into the *running* turn (v0.8.8 steering) instead of waiting
     * for it to finish.
     *
     * Attachments send it to the queue instead: mobile steering is text-only, and silently
     * dropping the files the user attached would be worse than delivering the message a turn
     * later with them intact.
     *
     * [interrupt] is "Interrupt and steer": the same steer, sent with `preempt` so the run stops
     * its current tool or thinking step. It falls back exactly like a steer (to the queue when the
     * run can't take a steer, to a plain steer when it can't be interrupted), never to Stop + send.
     */
    override fun steerMessage(interrupt: Boolean) {
        val state = _uiState.value
        if (!state.isStreaming || !state.canSteerNow) return
        val conversationId = state.conversationId ?: return
        // Reachable directly from `DuringRunSendMenu`, not only via `sendDuringRun`, so the guard
        // has to sit here too. An unsettled pick is not yet in `attachedFiles`, so the check below
        // would wave it through and `clearComposer()` would destroy it.
        if (uploadIntakeDelegate.hasUnsettledPicks()) {
            Logger.d { "steerMessage: refusing — picked files are not settled yet" }
            return
        }
        if (attachedFiles.value.isNotEmpty()) {
            queueMessage()
            return
        }
        // The steer's own fallback spec, minted now: every degradation path re-homes it as a
        // queued follow-up, and rebuilding it then would capture whatever model, tools, and
        // attachments the composer holds by that point rather than what was sent.
        // The staged excerpts ride the spec, taken here rather than left behind: a steer carries
        // quotes from v0.8.8-rc2, and every path out of the delegate — injection, a rejection that
        // re-homes to the queue, a terminal leftover — delivers or restores what the spec holds.
        val spec = sendDispatchDelegate.buildSendSpec(state.composer.messageText)
            ?.let { it.copy(quotes = sendDispatchDelegate.takePendingQuotes(it.endpoint)) }
            ?: return
        sendDispatchDelegate.clearComposer()
        steeringDelegate.steer(conversationId, spec, interrupt = interrupt)
    }

    /** The during-run menu's explicit "Interrupt and steer" for this one message. */
    override fun interruptMessage() = steerMessage(interrupt = true)

    /** Withdraws a steer that has not been injected into the running reply yet. */
    override fun cancelSteer(steerId: String) = steeringDelegate.cancel(steerId)

    /** "Interrupt now" on a waiting steer chip: upgrades it to an interrupt in place. */
    override fun armSteer(steerId: String) = steeringDelegate.arm(steerId)

    /** The website-icons prompt's answer; also what stops it asking again. */
    override fun setShowSiteIcons(show: Boolean) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.SiteIcons, show) }
    }

    /** Whether Compare's side-by-side panes scroll together (see [AppPreferences.CompareSyncScroll]). */
    val compareSyncScroll: StateFlow<Boolean> = preferenceStore.observe(AppPreferences.CompareSyncScroll)
        .stateIn(viewModelScope, SharingStarted.Eagerly, preferenceStore.initial(AppPreferences.CompareSyncScroll))

    override fun setCompareSyncScroll(enabled: Boolean) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.CompareSyncScroll, enabled) }
    }

    /** The website-icons prompt was closed without a choice: stay quiet until the next launch. */
    override fun dismissSiteIconPrompt() = siteIconPromptSession.dismiss()

    /** Settings/composer-menu write for the default during-run action (steer, interrupt or queue). */
    override fun setDuringRunAction(action: DuringRunAction) {
        viewModelScope.launch { settingsDataStore.setDuringRunAction(action) }
    }

    override fun regenerateMessage(messageId: String) {
        if (_uiState.value.isEditingQueued) return
        editingDelegate.regenerateMessage(messageId)
    }

    /** "Retry without files" under a failed reply: its user turn again, as a new version, with no files. */
    override fun retryWithoutFiles(failedReplyId: String) {
        if (_uiState.value.isEditingQueued) return
        editingDelegate.retryWithoutFiles(failedReplyId)
    }

    override fun retryWithoutOlderFiles(failedReplyId: String) {
        if (_uiState.value.isEditingQueued || _uiState.value.isInsertingInHistory) return
        fileExclusionDelegate.retryWithoutOlderFiles(failedReplyId)
    }

    override fun loadFileExclusion() = fileExclusionDelegate.load()

    /** "Retry loading original" under a redacted user turn. */
    override fun retryOwnerTexts() = ownerTextDelegate.retry()

    /** "Branch without files" under a failed reply; see [ConversationActionsDelegate.branchWithoutFiles]. */
    override fun branchWithoutFiles(failedReplyId: String) = conversationActionsDelegate.branchWithoutFiles(failedReplyId)

    /**
     * What Read Aloud speaks for a message: its answer, never its reasoning (upstream
     * `getSpeechText`, see [speechTextOf]), and of a Compare reply only the primary lane, the one
     * offering Read aloud.
     */
    fun getSpeechText(messageId: String): String {
        val message = _uiState.value.messages.find { it.messageId == messageId } ?: return ""
        return speechTextOf(messageForLane(message, secondary = false))
    }

    /** Copies a message's answer text; see [serializeMessageForClipboard]. */
    override fun copyMessage(messageId: String, secondary: Boolean, write: (String) -> Unit) {
        val text = getMessageClipboardText(messageId, secondary)
        if (text.isNotBlank()) write(text)
    }

    /** A Compare reply copies only the lane its pane shows ([secondary]), as [messageForLane] scopes it. */
    internal fun getMessageClipboardText(messageId: String, secondary: Boolean = false): String {
        val message = _uiState.value.messages.find { it.messageId == messageId } ?: return ""
        return serializeMessageForClipboard(messageForLane(message, secondary))
    }

    /** Tool-call previews: what each card whose full content is not in place shows. */
    val toolPartStatuses: StateFlow<Map<ToolPartKey, ToolPartStatus>> get() = toolPartDelegate.statuses

    /** Model specs a reply here handed off to, for their cards' names (read only when one did). */
    val specHandoffTargets: StateFlow<List<HandoffTarget>> get() = specHandoffTargetsDelegate.targets

    /** A card that shows a preview's content opened: fetch its full part (a retry from failed). */
    override fun requestToolPart(key: ToolPartKey) = toolPartDelegate.request(key)

    /** An open card holds its fetched part against eviction until [releaseToolPart]. */
    override fun retainToolPart(identity: ToolPartIdentity) = toolPartDelegate.retain(identity)

    override fun releaseToolPart(identity: ToolPartIdentity) = toolPartDelegate.release(identity)

    override fun stopGeneration() = streamingManager.stopGeneration()

    /**
     * Resolves the paused run's tool batch. One [ToolApprovalResolution] per paused
     * `tool_call_id` — the server rejects a partial batch — and each decision must be one the
     * call's policy allows.
     */
    override fun resolveToolApproval(decisions: List<ToolApprovalResolution>) =
        pendingActionDelegate.submitToolDecisions(decisions)

    /** Answers a single-question `ask_user_question` pause and lets the run continue. */
    override fun answerPendingQuestion(answer: String) = pendingActionDelegate.submitAnswer(answer)

    /**
     * Answers a batched `ask_user_question` pause — one answer per question id.
     *
     * Separate from [answerPendingQuestion] because the resume route is: it selects the channel
     * from the pause's payload, so a batch cannot be resolved with a joined string and a single
     * question cannot be resolved with a map.
     */
    override fun answerPendingQuestions(answers: Map<String, String>) =
        pendingActionDelegate.submitAnswers(answers)

    /** One question's editor state, hoisted out of `AskUserQuestionPanel`. */
    override fun updateAskAnswerDraft(questionId: String, draft: AskAnswerDraft) =
        pendingActionDelegate.updateAskAnswerDraft(questionId, draft)

    override fun selectAskQuestion(questionId: String) = pendingActionDelegate.selectAskQuestion(questionId)

    override fun setAskPanelCollapsed(collapsed: Boolean) = pendingActionDelegate.setAskPanelCollapsed(collapsed)

    override fun updateToolDecisionDraft(toolCallId: String, draft: ToolDecisionDraft) =
        pendingActionDelegate.updateToolDecisionDraft(toolCallId, draft)

    override fun selectToolCall(toolCallId: String) = pendingActionDelegate.selectToolCall(toolCallId)

    override fun setToolPanelCollapsed(collapsed: Boolean) = pendingActionDelegate.setToolPanelCollapsed(collapsed)

    override fun pickAskOption(questionId: String, draft: AskAnswerDraft, advance: PausePanelAutoAdvance) =
        pendingActionDelegate.pickAskOption(questionId, draft, advance)

    override fun pickToolDecision(toolCallId: String, draft: ToolDecisionDraft, advance: PausePanelAutoAdvance) =
        pendingActionDelegate.pickToolDecision(toolCallId, draft, advance)

    override fun cancelPausePanelAutoAdvance() = pendingActionDelegate.cancelAutoAdvance()

    /** Continues the latest reply. Not in a comparison, whose panes use [keepAndContinue]. */
    override fun continueGeneration() {
        if (_uiState.value.isEditingQueued || _uiState.value.comparisonState.isEnabled) return
        editingDelegate.continueGeneration()
    }

    /** Manual context compaction (v0.8.8-rc3). See [ChatUiState.canCompactNow]. */
    override fun compactConversation() = editingDelegate.compactConversation()

    /** "Not now" on the compact suggestion: hide it in this conversation until usage reaches the next band. */
    override fun snoozeCompactNudge() {
        val state = uiState.value
        val conversationId = state.conversationId ?: return
        val nudge = state.compactNudge ?: return
        viewModelScope.launch { settingsDataStore.snoozeCompactNudge(conversationId, nudge.band) }
    }

    /**
     * Forgets a "Not now" once a real reading is back below the threshold (the user compacted, or
     * moved to a shorter branch), so the next fill suggests compacting again from the start.
     * Only a real reading counts: a chat still loading has none, and an estimate is a heuristic.
     */
    private fun clearCompactNudgeSnoozeWhenBelowThreshold() {
        viewModelScope.launch {
            uiState
                .map { state -> state.conversationId.takeIf { state.isBelowCompactThreshold } }
                .distinctUntilChanged()
                .collect { conversationId ->
                    if (conversationId != null && conversationId in uiState.value.prefs.compactNudgeSnoozes) {
                        settingsDataStore.clearCompactNudgeSnooze(conversationId)
                    }
                }
        }
    }

    /**
     * Bumped when any prompt is created, edited or deleted — the signal the composer's `/` picker
     * is stale. Read from the chat screen's composition (`ChatRoot`), not collected here, so the
     * refetch lands on a screen the user is looking at.
     */
    val promptLibraryRevision: StateFlow<Long> = promptRepository.revision

    /** Paired with [promptLibraryRevision]; a no-op unless a prompt changed since the last load. */
    override fun refreshPromptsIfStale() {
        if (!promptsUseAllowed) return
        presetPromptDelegate.refreshAvailablePromptsIfStale()
    }

    fun onPause() {
        codeWorkspaceDelegate.onForeground(false)
        pullRequestDelegate.onForeground(false)
        queuedTurnDelegate.stopPolling()
        mcpServersDelegate.onBackground()
    }

    /** The app left the foreground or another screen covers the chat; a dialog or another window only pauses it. */
    fun onStop() {
        if (!coveredChatDelegate.onStop()) {
            detachReply()
        } else if (streamingManager.isFollowingReply) {
            // The user can't see the reply end under the artifact, though the stream goes on.
            watchDetachedReply()
        }
    }

    private fun detachReply() {
        // Another account can neither follow this one's reply nor be told of it.
        if (streamingManager.originAccountChanged()) {
            streamingManager.onPause()
            return
        }
        // Kept streaming or detached, the watcher announces the reply when it ends.
        if (liveProgressDelegate.keepStreaming() || streamingManager.onPause()) watchDetachedReply()
    }

    private fun attachReply() {
        liveProgressDelegate.release()
        streamingManager.onResume()
    }

    /** Whether this chat is on screen, in an app in the foreground. */
    fun onVisibilityChanged(visible: Boolean) {
        sideChatDelegate.onVisibilityChanged(visible)
        handsFreeDelegate.onVisibilityChanged(visible)
    }

    /** Whether a sheet, a dialog or the drawer is over the chat. */
    fun onCoveredChanged(covered: Boolean) = handsFreeDelegate.onCoveredChanged(covered)

    /** [mcpSignInEnding]: an MCP sign-in ends on this return and re-reads the MCP statuses itself. */
    fun onResume(mcpSignInEnding: Boolean = false) {
        uiState.value.conversationId?.let { replyWatchScheduler?.stop(it) }
        coveredChatDelegate.onResume()
        attachReply()
        codeWorkspaceDelegate.onForeground(true)
        pullRequestDelegate.onForeground(true)
        eventWatchesDelegate.onForeground()
        // A foreground is a reconciliation point, not just a stream resume: the server may have
        // admitted, dropped or added a queued turn while the app was away, and there is nothing
        // to hear it from.
        queueOrchestrationDelegate.refreshQueuedTurns()
        // A key may have run out while the app was away, where the expiry timer doesn't count.
        keyStatusDelegate.resettle()
        // Skills may have changed on the Skills screen while this chat was behind it.
        val state = _uiState.value
        skillPickerDelegate.refreshOnReturn(pickerOpen = pickerListsSkills(state.inputText, state.canPickSkills))
        // A chip's tap acts on its server's status, which may have changed elsewhere meanwhile (the
        // MCP servers page, another chat's tool call, a browser sign-in finished there).
        mcpServersDelegate.onForeground(signInEnding = mcpSignInEnding)
    }

    /** The picker's retry after the skill catalog failed to load. */
    override fun retrySkillCatalog() = skillPickerDelegate.retry()

    /**
     * Submits [feedback] for a message, or clears it when null.
     *
     * Gated on `!isStreaming` like `switchBranch` / `rerunEdit` / `regenerateMessage`, and for
     * the same reason: the repository caches the result in Room, which nothing writes while a reply
     * streams (see the streaming anchor in feature/chat/CLAUDE.md).
     *
     * Defence in depth, not the only line: the thumbs are disabled while streaming
     * (`LocalFeedbackEnabled`), so the user never reaches the tag sheet, picks a reason and types a
     * comment only to have all of it dropped here. Keep both — this guard is what makes the Room
     * write safe regardless of which affordance grows a path to it.
     */
    override fun submitFeedback(messageId: String, feedback: MinimalFeedback?) {
        val conversationId = _uiState.value.conversationId ?: return
        if (_uiState.value.isStreaming) return
        viewModelScope.launch {
            val result = messageRepository.updateFeedback(conversationId, messageId, feedback)
            // The user picked a reason and may have typed up to 1024 characters. There is no
            // optimistic state, so a dropped submission leaves an empty thumb and no explanation.
            if (result is Result.Error) {
                stateHandle.update { copy(error = result.message ?: "Could not save your feedback") }
            } else {
                conversationLoadDelegate.reloadIfTemporary(conversationId)
            }
        }
    }

    /** A temporary chat isn't cached, so it has to be loaded again to show a saved artifact edit. */
    fun onArtifactEdited() {
        _uiState.value.conversationId?.let(conversationLoadDelegate::reloadIfTemporary)
    }

    override fun startEditing(messageId: String) {
        // Don't start a tree-message edit while a queued item occupies the composer (it would
        // build its resubmit from the queued item's loaded model/tools).
        if (_uiState.value.isEditingQueued) return
        editingDelegate.startEditing(messageId)
    }

    override fun onEditTextChanged(text: String) = editingDelegate.onEditTextChanged(text)

    override fun onEditPartTextChanged(index: Int, text: String) =
        editingDelegate.onEditPartTextChanged(index, text)

    override fun cancelEditing() = editingDelegate.cancelEditing()

    override fun rerunEdit() = editingDelegate.rerunEdit()

    override fun saveEdit() = editingDelegate.saveEdit()

    fun onPendingNavigationHandled() {
        handsFreeDelegate.end()
        streamingManager.reset()
        conversationLoadDelegate.stopObserving()
        // The conversation changes here: nothing learned about the previous one's previews applies.
        attachmentPreviewDelegate.reset()
        // A share sheet belongs to the conversation that just left this landing.
        conversationActionsDelegate.shareLink.close()
        bookmarksDelegate.close()
        // The landing now stands for the next new chat, which opens on the server's spec again.
        modelDelegate.rearmModelSpecDefault()
        // …and with Skills as the new-chat slot has them, not as a pick on the last one left them.
        skillsToggleDelegate.resetNewChat()
        // The next new chat decides its workspace afresh.
        codeWorkspaceDelegate.reset()
        // The reset below ends any Compare setup without Cancel or Start, so nothing would release
        // its hold; the queue it held is cleared with it.
        queueOrchestrationDelegate.clearCompareSetupHold()
        _uiState.update { current ->
            ChatUiState(
                // Everything else on the selection is server, account or app state whose source
                // won't re-emit (configs, agents, version gates, the tool toggles), so it carries over.
                selection = current.selection.copy(
                    // The next new chat starts from the carried spec's preset, not the last chat's tweaks.
                    modelParameters = current.selection.modelSpecs.parametersFor(current.selection.choice.spec)
                        ?: ModelParameters.DEFAULT,
                    keepsBuiltInSearch = false,
                    showModelSheet = false,
                    specTools = null,
                    skillsToggle = false,
                ),
                presetPrompts = current.presetPrompts,
                favorites = current.favorites,
                voice = VoiceState(serverSttEnabled = current.serverSttEnabled),
                // Server- and account-derived slices carry over: their sources are StateFlows behind
                // distinctUntilChanged, so a reset here would never be refilled while this landing
                // lives, and every later new chat would lose (say) the memory toggle.
                account = current.account,
                gates = current.gates.copy(traceViewerConversationId = null),
                conversation = ConversationMetaState(sharedLinksEnabled = current.sharedLinksEnabled),
            )
        }
    }

    override fun toggleTemporaryChat() = treeDelegate.toggleTemporaryChat()

    /**
     * A run started on another device reaches this screen only through a status check, so a refresh
     * asks for one: the server saves the reply when the run ends, and the reload alone shows nothing.
     */
    override fun refreshMessages() = conversationLoadDelegate.refreshMessages { conversationId ->
        val state = _uiState.value
        if (!state.isStreaming && state.conversationId == conversationId) {
            streamingManager.resumeOnOpen(conversationId, onAttached = localQueueContinuity::onRunAttached)
        }
    }

    /**
     * Resolves whether the trace entry point may render for the conversation on screen.
     *
     * Three eligibility inputs and then one network round trip, mirroring upstream's
     * `useTraceControl`: a persisted conversation, `interface.traceViewer` on, and a server not
     * known to predate the routes. There is no permission to check — unlike schedules, this is
     * interface config and conversation state only.
     *
     * `collectLatest` is doing real work here: the resolve suspends across the backend's
     * "ask again" waits, and leaving a conversation or starting a run has to cancel it rather
     * than let a late answer land against a conversation that is no longer on screen.
     *
     * Nothing is asked while a run is in flight, and the previous answer is KEPT rather than
     * cleared — the entry point must not blink out for the duration of every reply. The
     * re-emission when streaming ends is the re-read a settled run needs: the turn it just
     * added is what can make a trace readable for the first time.
     */
    private fun observeTraceAvailability() {
        viewModelScope.launch {
            combine(
                _uiState.map { it.conversationId }.distinctUntilChanged(),
                _uiState.map { it.isStreaming }.distinctUntilChanged(),
                configRepository.startupConfig
                    .map { isTraceViewerEnabled(it?.interfaceConfig?.traceViewer) }
                    .distinctUntilChanged(),
            ) { conversationId, isStreaming, enabled ->
                TraceGateInputs(conversationId, isStreaming, enabled)
            }.collectLatest { (conversationId, isStreaming, enabled) ->
                val isRuledOut = traceRepository.isRuledOutForServer()
                if (conversationId == null || !enabled || isRuledOut) {
                    setTraceViewerConversation(null)
                    return@collectLatest
                }
                val shouldResolve = shouldResolveTraceAvailability(
                    conversationId = conversationId,
                    enabled = true,
                    isRuledOut = false,
                    isStreaming = isStreaming,
                    alreadyShownFor = _uiState.value.gates.traceViewerConversationId,
                )
                if (!shouldResolve) return@collectLatest
                val result = traceRepository.resolveAvailability(conversationId)
                val available = result is Result.Success && result.data.available
                setTraceViewerConversation(conversationId.takeIf { available })
            }
        }
    }

    private fun setTraceViewerConversation(conversationId: String?) {
        _uiState.update {
            if (it.gates.traceViewerConversationId == conversationId) {
                it
            } else {
                it.copy(gates = it.gates.copy(traceViewerConversationId = conversationId))
            }
        }
    }

    /** Opens the model-selector sheet. Called when the user taps the model chip. */
    override fun openModelSheet() = surfaceModelSheet()

    /**
     * Side effects of surfacing the selector (retry a failed agent load, refetch favorites), split
     * out for the paged sheet, which shows the selector without setting `showModelSheet`. Every
     * selector path must route through here or these self-heals are lost.
     */
    override fun prepareModelSelector() {
        modelDelegate.retryAgentsIfFailed(isNewConversation)
        favoritesDelegate.refresh()
        // So the selector never offers an endpoint whose key ran out on a timer that slept.
        keyStatusDelegate.resettle()
    }

    /**
     * Single choke point for the *standalone* selector sheet, layering the sheet flag over
     * [prepareModelSelector]. A null [reason] leaves the current sendBlockReason untouched.
     */
    private fun surfaceModelSheet(reason: SendBlockReason? = null) {
        prepareModelSelector()
        _uiState.update {
            it.copy(
                composer = it.composer.copy(sendBlockReason = reason ?: it.sendBlockReason),
                // No picker on a server that hides it and offers no specs; the reason still shows.
                selection = it.selection.copy(showModelSheet = it.modelPickerShown),
            )
        }
    }

    /** Dismisses the model-selector sheet. Called on sheet dismiss and model selection. */
    override fun dismissModelSheet() {
        _uiState.update { it.copy(selection = it.selection.copy(showModelSheet = false)) }
    }

    /** Backs [com.garfiec.librechat.feature.chat.components.LocalAttachmentDownloader]; see [ChatConfigDelegate.downloadFileBytes]. */
    override suspend fun downloadFileBytes(attachment: Attachment): AttachmentDownload = chatConfigDelegate.downloadFileBytes(attachment)

    /** Dismisses the notice on screen; the next queued one takes its place. */
    override fun dismissError() {
        _uiState.value.error?.let(::dismissNotice)
    }

    /** Dismisses [shown], so a snackbar whose notice was already replaced dismisses nothing else. */
    fun dismissNotice(shown: String) {
        Diag.d(tag = NOTICE_TAG, attrs = mapOf("notice" to noticeLabel(shown))) {
            "dismissError on ${_uiState.value.conversationId ?: "landing"}"
        }
        stateHandle.retractNotice(shown)
    }

    // ── Code workspace row (attached machines) ──────────────────────────────

    /** Opens the workspace sheet; [machineId] is a machine picked from the machine chip. */
    override fun openCodeWorkspaceSheet(machineId: String?) = codeWorkspaceDelegate.openSheet(machineId)

    override fun dismissCodeWorkspaceSheet() = codeWorkspaceDelegate.dismissSheet()

    override fun selectCodeWorkspace(environmentId: String, workspaceId: String) =
        codeWorkspaceDelegate.selectWorkspace(environmentId, workspaceId)

    override fun setCodeCheckout(environmentId: String, mode: CodeCheckoutMode) =
        codeWorkspaceDelegate.setCheckout(environmentId, mode)

    override fun selectNoCodeWorkspace() = codeWorkspaceDelegate.selectNoWorkspace()

    override fun refreshCodeWorkspaces() = codeWorkspaceDelegate.refresh()

    override fun selectTransitionCodeWorkspace(environmentId: String, workspaceId: String) =
        codeWorkspaceDelegate.selectTransitionWorkspace(environmentId, workspaceId)

    override fun setTransitionCodeCheckout(environmentId: String, mode: CodeCheckoutMode) =
        codeWorkspaceDelegate.setTransitionCheckout(environmentId, mode)

    override fun confirmCodeWorkspaceTransition() = codeWorkspaceDelegate.confirmTransition()

    override fun detachCodeWorkspace() = codeWorkspaceDelegate.detach()

    override fun retryCodeWorkspaceCheck() = codeWorkspaceDelegate.refresh()

    override fun selectCodeApprovalMode(option: CodeApprovalOption) = codeWorkspaceDelegate.selectApprovalMode(option)

    /** The pull request sheet's Retry, after a refresh failed. */
    override fun retryPullRequest() = pullRequestDelegate.retry()

    override fun openPullRequestSheet() = pullRequestDelegate.openSheet()

    override fun dismissPullRequestSheet() = pullRequestDelegate.dismissSheet()

    /** The composer chip has been on screen long enough to count as read. */
    override fun markPullRequestSeen() = pullRequestDelegate.markSeen()

    override fun dismissSendBlockReason() {
        _uiState.update { it.copy(composer = it.composer.copy(sendBlockReason = null)) }
    }

    /**
     * Opens the full-screen media viewer at [url]. The swipeable list is the image set of the
     * current branch, computed once here from a state snapshot (never on the streaming hot path).
     * If [url] isn't in the derived list (an edge case), it opens as a single item rather than
     * silently jumping to index 0. Reads only state — no Room write, no `activeBranches` mutation —
     * so it never trips the streaming invariant.
     */
    override fun openMedia(url: String) {
        if (url.isBlank()) return
        val state = uiState.value
        val items = extractBranchMedia(
            displayMessages = state.displayMessages,
            activeToolCalls = state.activeToolCalls,
            streamingAttachments = state.streamingAttachments,
            baseUrl = state.serverUrl,
        )
        val index = items.indexOfFirst { it.url == url }
        val shown = if (index >= 0) items else listOf(MediaItem(url = url, contentDescription = ""))
        val attachments = state.displayMessages.flatMap { it.message.attachments.orEmpty() } +
            state.streamingAttachments
        val preview = MediaPreviewState(
            items = withAttachmentSources(shown, attachments, state.serverUrl),
            initialIndex = index.coerceAtLeast(0),
        )
        _uiState.update { it.copy(mediaPreview = preview) }
    }

    /**
     * Opens the media viewer on the composer's own images ([preview], built by the attachment strip
     * from what the draft holds), which are on the device and not in the thread.
     */
    override fun openDraftMedia(preview: MediaPreviewState) {
        _uiState.update { it.copy(mediaPreview = preview) }
    }

    override fun closeMedia() {
        _uiState.update { it.copy(mediaPreview = null) }
    }

    /** The reply runs on without this screen; the watcher announces it when it ends. */
    private fun watchDetachedReply() {
        val state = uiState.value
        if (state.isTemporaryChat) return
        val conversationId = state.conversationId ?: return
        val account = activeAccountProvider.currentAccountId() ?: return
        replyWatchScheduler?.watch(ReplyWatch(account, conversationId))
    }

    override fun onCleared() {
        super.onCleared()
        liveProgressDelegate.release()
        messageDeletionDelegate.commitAll()
        voiceDelegate.release()
        handsFreeDelegate.release()
        ttsDelegate.release()
        attachmentPreviewDelegate.cancelPolls()
        sideChatDelegate.release()
    }

    // ── Delegated public API ────────────────────────────────────────

    // Side chat
    override fun openSideChat() = sideChatDelegate.open()
    override fun closeSideChat() = sideChatDelegate.close()
    override fun askSideChat(text: String) = sideChatDelegate.ask(text)
    override fun stopSideChat() = sideChatDelegate.stop()
    override fun newSideChat() = sideChatDelegate.newSideChat()
    override fun selectSideChat(id: Int) = sideChatDelegate.selectSideChat(id)
    override fun setSideChatStorage(storage: SideChatStorage) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.SideChats, storage) }
    }
    override fun openSideChatAsMain() {
        val id = sideChatDelegate.openAsMain() ?: return
        _uiState.update { it.copy(actions = it.actions.copy(forkedConversationId = id)) }
    }
    override fun removeSideChatQuote(quote: String) = sideChatDelegate.removeQuote(quote)

    // Search
    override fun openSearch() = searchDelegate.openSearch()
    override fun closeSearch() = searchDelegate.closeSearch()
    override fun onSearchQueryChanged(query: String) = searchDelegate.onSearchQueryChanged(query)
    override fun nextSearchMatch() = searchDelegate.nextSearchMatch()
    override fun previousSearchMatch() = searchDelegate.previousSearchMatch()
    override fun onSearchScrollHandled() = searchDelegate.onSearchScrollHandled()

    // Conversation actions
    override fun showRenameDialog() = conversationActionsDelegate.showRenameDialog()
    override fun dismissRenameDialog() = conversationActionsDelegate.dismissRenameDialog()
    override fun renameConversation(newTitle: String) = conversationActionsDelegate.renameConversation(newTitle)
    override fun showDeleteConfirmation() = conversationActionsDelegate.showDeleteConfirmation()
    override fun dismissDeleteConfirmation() = conversationActionsDelegate.dismissDeleteConfirmation()
    override fun deleteConversation(trashFiles: Boolean) = conversationActionsDelegate.deleteConversation(trashFiles)
    override fun archiveConversation() = conversationActionsDelegate.archiveConversation()
    override fun duplicateConversation() = conversationActionsDelegate.duplicateConversation()
    fun onDuplicatedConversationHandled() = conversationActionsDelegate.onDuplicatedConversationHandled()
    override fun shareConversation() = conversationActionsDelegate.shareConversation()

    override fun openBookmarks() = bookmarksDelegate.open()
    fun closeShareSheet() = conversationActionsDelegate.closeShareSheet()
    override fun showForkOptions(messageId: String) = conversationActionsDelegate.showForkOptions(messageId)
    fun dismissForkOptions() = conversationActionsDelegate.dismissForkOptions()
    fun forkFromMessage(messageId: String, option: String, splitAtTarget: Boolean = false, excludeFiles: Boolean = false) =
        conversationActionsDelegate.forkFromMessage(messageId, option, splitAtTarget, excludeFiles)
    fun onForkedConversationHandled() = conversationActionsDelegate.onForkedConversationHandled()

    // TTS
    override fun readAloud(messageId: String) {
        handsFreeDelegate.onManualRead()
        ttsDelegate.readAloud(messageId)
    }
    fun stopReading() {
        handsFreeDelegate.end()
        ttsDelegate.stopReading()
    }

    // Voice input
    /** The mic would transcribe a read in progress, so dictation stops it first. */
    fun startRecording() {
        ttsDelegate.stopReading()
        handsFreeDelegate.onManualTake()
        voiceDelegate.startRecording()
    }
    override fun stopRecording() {
        handsFreeDelegate.onStoppedByHand()
        voiceDelegate.stopRecording()
    }
    fun cancelRecording() {
        handsFreeDelegate.onStoppedByHand()
        voiceDelegate.cancelRecording()
    }
    fun onDeviceSpeechResult(transcribedText: String) = voiceDelegate.onDeviceSpeechResult(transcribedText)

    // File attachments
    override fun onFilesSelected(platformRefs: List<Any>) = uploadIntakeDelegate.intakePickedFiles(platformRefs, prompt = true)

    /** "Upload to Code Environment" picks ([ChatUiState.codeUploadOffered]); see [turnOnToolForUpload]. */
    override fun onCodeFilesSelected(platformRefs: List<Any>) {
        if (!_uiState.value.codeUploadOffered) return
        turnOnToolForUpload(ToolConstants.CODE_INTERPRETER)
        uploadIntakeDelegate.intakeCodeFiles(platformRefs)
    }

    /**
     * Turns [tool] on for a file routed to it, as web does, before the upload starts so a send
     * parked on it carries the tool: on for ephemeral tools (a session addition under a spec); a
     * saved agent already has it, which is what offered the route.
     */
    private fun turnOnToolForUpload(tool: String) {
        val state = _uiState.value
        if (state.toolbarShown && tool !in state.selection.effectiveTools) modelDelegate.toggleTool(tool)
    }

    override fun setPendingUploadRoute(index: Int, route: UploadRoute) = uploadIntakeDelegate.setPendingUploadRoute(index, route)
    override fun setAllPendingUploadRoutes(route: UploadRoute) = uploadIntakeDelegate.setAllPendingUploadRoutes(route)
    override fun confirmPendingUploadRouting() = uploadIntakeDelegate.confirmPendingUploadRouting()
    override fun cancelPendingUploadRouting() = uploadIntakeDelegate.cancelPendingUploadRouting()
    override fun cancelPendingUploadSend() = uploadIntakeDelegate.cancelPendingUploadSend()
    override fun retryUpload(file: AttachedFile) = uploadIntakeDelegate.retryUpload(file)
    override fun submitPdfPassword(password: String) = uploadIntakeDelegate.submitPdfPassword(password)
    override fun dismissPdfPassword() = uploadIntakeDelegate.dismissPdfPassword()

    // Quoting a selected passage
    override fun openQuoteReply(passage: String) = quoteReplyDelegate.open(passage)
    override fun editQuoteReply(text: String) = quoteReplyDelegate.edit(text)
    override fun dictateQuoteReply() = quoteReplyDelegate.dictate()
    override fun submitQuoteReply() = quoteReplyDelegate.submit()
    override fun closeQuoteReply() = quoteReplyDelegate.close()
    override fun askBeside(passage: String) {
        if (!sideChatDelegate.askBeside(passage)) stateHandle.update { copy(error = ChatNotice.QUOTE_LIMIT.marker(MAX_QUOTE_COUNT)) }
    }

    // Pending skill chips (picked from the `/` and `$` list). A pick also turns Skills on here.
    fun addPendingManualSkill(name: String) {
        if (sendDispatchDelegate.addPendingManualSkill(name)) skillsToggleDelegate.turnOn()
    }

    override fun removeDraftItem(item: DraftItem) = draftItemsDelegate.remove(item)
    override fun undoDraftRemoval(id: Long) = draftItemsDelegate.undo(id)
    override fun dropDraftUndo(id: Long) = draftItemsDelegate.dropUndo(id)
    override fun deleteMessage(messageId: String) = messageDeletionDelegate.delete(messageId)
    override fun undoMessageDeletion(id: Long) = messageDeletionDelegate.undo(id)
    override fun commitMessageDeletion(id: Long) = messageDeletionDelegate.commit(id)

    override fun startPlaygroundInsert(messageId: String) = playgroundDelegate.start(messageId)
    override fun setPlaygroundInsertRole(role: InsertRole) = playgroundDelegate.setRole(role)
    override fun cancelPlaygroundInsert() = playgroundDelegate.cancel()

    /** Computed once as the sheet opens, from the messages held and the cached conversation row. */
    override fun openConversationInfo() {
        val id = _uiState.value.conversationId ?: return
        viewModelScope.launch {
            val cached = conversationRepository.observeConversation(id).first()
            val state = _uiState.value
            if (state.conversationId != id) return@launch
            val info = conversationInfoOf(
                ConversationInfoInputs(
                    conversationId = id,
                    title = state.conversationTitle,
                    conversation = cached,
                    messages = state.messages,
                    totals = state.content.contextUsageTotals,
                    endpoint = state.selectedEndpoint,
                    model = state.selectedModel,
                    spec = state.selectedSpec,
                    window = state.contextGaugeDetails?.usage?.windowTokens,
                    usageShown = state.contextUsageEnabled,
                    costShown = state.gates.costEnabled,
                    currency = state.gates.currency,
                ),
            )
            _uiState.update { it.copy(history = it.history.copy(conversationInfo = info)) }
        }
    }

    override fun closeConversationInfo() {
        _uiState.update { it.copy(history = it.history.copy(conversationInfo = null)) }
    }

    override fun openTurnUsage(messageId: String) {
        val state = _uiState.value
        val message = state.messages.find { it.messageId == messageId }?.takeUnless { it.isCreatedByUser } ?: return
        val view = turnUsageOf(message, state.content.pendingUsage, state.gates.costEnabled, state.gates.currency)
        _uiState.update { it.copy(history = it.history.copy(turnUsage = view)) }
    }

    override fun closeTurnUsage() {
        _uiState.update { it.copy(history = it.history.copy(turnUsage = null)) }
    }

    override fun stopEventWatch(watchId: String) = eventWatchesDelegate.stop(watchId)

    override fun retryEventWatches() = eventWatchesDelegate.retry()

    /**
     * Stages [value] from the Thinking sheet for the next message (v0.8.9-rc1); on a server that
     * inherits it, for the rest of the conversation. Picking the level already in effect clears it.
     */
    override fun selectThinkingLevel(value: String) {
        val chip = _uiState.value.thinkingChip ?: return
        _uiState.update { it.copy(composer = it.composer.copy(pendingReasoningOverride = chip.overrideFor(value))) }
    }

    // Queue
    override fun editQueued(localId: String) = queueOrchestrationDelegate.editQueued(localId)
    override fun commitQueuedEdit() = queueOrchestrationDelegate.commitQueuedEdit()
    override fun cancelQueuedEdit() = queueOrchestrationDelegate.cancelQueuedEdit()
    override fun cancelQueued(localId: String) = queueOrchestrationDelegate.cancelQueued(localId)
    override fun reorderQueue(fromIndex: Int, toIndex: Int) = queueOrchestrationDelegate.reorderQueue(fromIndex, toIndex)
    override fun sendQueuedNow() = queueOrchestrationDelegate.sendQueuedNow()

    // Presets and prompts
    override fun savePreset(name: String) = presetPromptDelegate.savePreset(name)
    override fun loadPreset(displayData: PresetDisplayData) = presetPromptDelegate.loadPreset(displayData)
    override fun refreshPresets() = presetPromptDelegate.refreshPresets()
    override fun deletePreset(presetId: String) = presetPromptDelegate.deletePreset(presetId)
    fun editPreset(preset: Preset) = presetPromptDelegate.editPreset(preset)
    fun handleSlashCommand(displayData: PromptMentionDisplayData) = presetPromptDelegate.handleSlashCommand(displayData)

    /**
     * A row picked from the composer's picker. A prompt runs as a slash command. A skill becomes a
     * pending chip (which also turns the conversation's Skills on), an MCP server switches when
     * its pick is [McpPick.TOGGLE] (the screen starts a sign-in or set-up), and a model is picked as
     * in the model sheet (the screen opens a missing key). All but a prompt clear the command and
     * query the composer holds: the list only opens when its trigger leads the input, so the whole
     * text is the command.
     */
    override fun selectPickerItem(item: ComposerPickerItem) {
        when (item) {
            is ComposerPickerItem.Prompt -> handleSlashCommand(item.prompt)
            is ComposerPickerItem.Skill -> {
                if (parsePickerQuery(_uiState.value.inputText, _uiState.value.canPickSkills) != null) onInputChanged("")
                addPendingManualSkill(item.skill.name)
            }
            is ComposerPickerItem.Mcp -> {
                if (parsePickerQuery(_uiState.value.inputText, _uiState.value.canPickSkills) != null) onInputChanged("")
                if (item.mcp.pick == McpPick.TOGGLE) toggleMcpServer(item.mcp.server.name)
            }
            is ComposerPickerItem.Model -> {
                if (parsePickerQuery(_uiState.value.inputText, _uiState.value.canPickSkills) != null) onInputChanged("")
                when (val pick = item.model.pick) {
                    is ModelPick.Spec -> onSpecSelected(pick.spec)
                    is ModelPick.Raw -> onModelSelected(pick.endpoint, pick.model)
                    // The screen opens Provider API Keys.
                    is ModelPick.AddKey -> Unit
                }
            }
        }
    }

    /**
     * Picks up text staged in [PromptInsertionHandoff] , whenever the chat screen enters composition,
     * first or again. A request about an artifact is appended. Other text replaces the composer's, so a
     * new-chat draft restored first yields to it, and one restored later yields because the composer
     * isn't blank.
     */
    override fun consumePendingPromptInsertion() {
        promptInsertionHandoff.take()?.let {
            if (it.append) {
                viewModelScope.launch { appendToComposer(it.text) }
            } else {
                presetPromptDelegate.insertPromptText(it.text, it.promptGroupId)
            }
        }
    }

    /**
     * Sends a new-chat starter through the composer, so the upload gate, the send preflight and a
     * failed send's restore all treat it as typed text. Refused over a non-blank composer, which
     * the starters are never shown over, so a draft is never replaced. The text skips
     * [persistComposerDraft]: that would race the send's draft delete and could bring the
     * starter back as the next new chat's draft.
     */
    override fun sendStarter(text: String) {
        if (_uiState.value.inputText.isNotBlank()) return
        sendDispatchDelegate.stageForSend(text)
        sendMessage()
    }

    /** Puts a new-chat starter in the composer unsent, as an agent page's starter arrives. */
    override fun editStarter(text: String) = presetPromptDelegate.insertPromptText(text)

    override fun confirmVariablePrompt(interpolated: String) = presetPromptDelegate.confirmVariablePrompt(interpolated)
    override fun dismissVariablePrompt() = presetPromptDelegate.dismissVariablePrompt()

    // Favorites (v0.8.5)
    override fun toggleAgentFavorite(agentId: String) = favoritesDelegate.toggleAgent(agentId)
    override fun toggleModelFavorite(endpoint: String, model: String) = favoritesDelegate.toggleModel(endpoint, model)
    override fun toggleSpecFavorite(name: String) = favoritesDelegate.toggleSpec(name)

    // Model selection and comparison
    override fun onSpecSelected(spec: ModelSpec) = modelDelegate.onSpecSelected(spec)

    override fun onModelSelected(endpoint: String, model: String) = modelDelegate.onChoiceSelected(ModelChoice.Raw(endpoint, model))
    override fun beginComparisonSetup() {
        comparisonDelegate.beginComparisonSetup()
        // Setup opens a model list (sheet or pane), so it takes the selector's self-heals.
        prepareModelSelector()
    }

    override fun cancelComparisonSetup() {
        comparisonDelegate.cancelComparisonSetup()
        // Cancel means a held follow-up goes to the chat's model alone. Its send builds the request
        // only once the gate is ready, which can be later, so restoring a held comparison now could
        // still turn it into a two-model send. When one is on its way, the old comparison stays off
        // (reopening the chat restores it).
        val followUpOwed = queueOrchestrationDelegate.releaseCompareSetupHold()
        conversationLoadDelegate.releaseRehydrateHeldForSetup(started = followUpOwed)
    }

    /**
     * Starts comparing against [endpoint]/[model] ([spec] when B is a spec), first applying
     * [primary] (a changed A) as the chat's own model. Refused as a whole mid-reply (see
     * ComparisonModeDelegate.startComparison), so a refused Start never applies A alone.
     */
    override fun startComparison(endpoint: String, model: String, spec: String?, primary: ComparisonPick?) {
        if (_uiState.value.isStreaming) return
        primary?.let { modelDelegate.onChoiceSelected(ModelChoice.restore(it.endpoint, it.model, it.spec)) }
        comparisonDelegate.startComparison(endpoint, model, spec)
        if (!_uiState.value.comparisonState.isEnabled) return
        conversationLoadDelegate.releaseRehydrateHeldForSetup(started = true)
        queueOrchestrationDelegate.releaseCompareSetupHold()
    }

    override fun stopComparison() = comparisonDelegate.stopComparison()
    override fun setSecondarySpec(spec: ModelSpec) = comparisonDelegate.setSecondarySpec(spec)

    override fun setSecondaryModel(endpoint: String, model: String) = comparisonDelegate.setSecondaryModel(endpoint, model)
    override fun toggleMcpServer(serverName: String) = modelDelegate.toggleMcpServer(serverName)

    /** A settings chip's "sign in" or "Start over", or the "+" sheet's "Sign in": see [McpServersDelegate.signIn]. */
    override fun signInMcpServer(
        serverName: String,
        openSignIn: (serverName: String, authorizationUrl: String) -> Boolean,
        onFailed: () -> Unit,
        selectWhenConnected: Boolean,
    ) = mcpServersDelegate.signIn(serverName, openSignIn, onFailed, selectWhenConnected)

    /** A connecting chip's or "+" sheet row's "Cancel sign-in": see [McpServersDelegate.cancelSignIn]. */
    override fun cancelMcpSignIn(serverName: String, onFailed: () -> Unit) =
        mcpServersDelegate.cancelSignIn(serverName, onFailed)

    /** An MCP sign-in ended: see [McpServersDelegate.onSignInEnded]. */
    override fun onMcpSignInEnded() = mcpServersDelegate.onSignInEnded()

    /** The variables sheet's Set / Not set: see [McpServersDelegate.userVarFlags]. */
    override suspend fun mcpVariableFlags(serverName: String): McpUserVarFlags? =
        mcpServersDelegate.userVarFlags(serverName)

    /** Runs in the ViewModel's scope, so closing the sheet doesn't cancel it: see [McpServersDelegate.saveUserVars]. */
    override suspend fun saveMcpVariables(serverName: String, values: Map<String, String?>): Boolean =
        viewModelScope.async { mcpServersDelegate.saveUserVars(serverName, values) }.await()

    /** See [McpServersDelegate.removeUserVars]; in the ViewModel's scope like [saveMcpVariables]. */
    override suspend fun removeMcpVariables(serverName: String): Boolean =
        viewModelScope.async { mcpServersDelegate.removeUserVars(serverName) }.await()

    /**
     * Turns Artifacts on in [mode], since picking a mode means using it. Saved app-wide, except under a
     * spec that sets a mode: there the pick stays with the chat, like its other tools.
     */
    override fun setArtifactsMode(mode: ArtifactsMode) {
        _uiState.update { it.copy(selection = it.selection.withArtifactsMode(mode)) }
        if (_uiState.value.selection.activeSpec?.artifactsMode != null) return
        viewModelScope.launch { settingsDataStore.setArtifactsMode(mode) }
        if (ToolConstants.ARTIFACTS !in _uiState.value.selection.effectiveTools) toggleTool(ToolConstants.ARTIFACTS)
    }

    override fun setToolPinned(key: String, pinned: Boolean) {
        viewModelScope.launch { composerToolPinsStore.setPinned(key, pinned) }
    }

    override fun toggleTool(toolName: String) {
        // Per conversation, so it never goes through the global enabled-tools store.
        if (toolName == ToolConstants.SKILLS) skillsToggleDelegate.toggle() else modelDelegate.toggleTool(toolName)
    }

    /**
     * Saves the user's LibreChat search keys ([auth] in web's form) and, once saved, turns Web Search
     * on through [toggleTool] if it is off. Runs in the ViewModel's scope, so closing the key sheet
     * doesn't cancel it; false when the server refused.
     */
    override suspend fun saveWebSearchKeys(auth: Map<String, String>): Boolean = viewModelScope.async {
        chatConfigDelegate.saveWebSearchKeys(auth).also { saved ->
            if (saved && ToolConstants.WEB_SEARCH !in _uiState.value.selection.effectiveTools) {
                toggleTool(ToolConstants.WEB_SEARCH)
            }
        }
    }.await()

    /** Removes the user's LibreChat search keys; false when the server refused. */
    override suspend fun removeWebSearchKeys(): Boolean =
        viewModelScope.async { chatConfigDelegate.removeWebSearchKeys() }.await()

    /** A settings-line chip's switch: the same toggle the "+" sheet's row flips. */
    override fun toggleSettingChip(chip: SettingChip) {
        when (chip) {
            is SettingChip.Tool -> toggleTool(chip.key)
            is SettingChip.Mcp -> toggleMcpServer(chip.name)
            is SettingChip.Thinking, SettingChip.McpServers, is SettingChip.MorePinned -> Unit
        }
    }

    /**
     * Stores the switches whenever they change within one conversation, whoever wrote them (a toggle,
     * a loaded preset, a queued edit's composer swap, the reopen's restore). A change of conversation
     * is not a change of switch: the reopen's restore is what sets the new one, and a new chat is
     * stored when it is created (`carrySkillsToggle`).
     */
    private fun rememberToolChanges() {
        viewModelScope.launch {
            var last: Triple<String?, Boolean, SpecTools?>? = null
            _uiState.map { Triple(it.conversationId, it.modelParameters.webSearch, it.selection.specTools) }
                .distinctUntilChanged()
                .collect { current ->
                    val previous = last
                    last = current
                    val id = current.first
                    if (id != null && previous?.first == id) rememberTools(id)
                }
        }
    }

    /**
     * Stores the tool switches for [conversationId] ([ConversationWebSearchStore]), so a reopened chat
     * has them back; the server saves none of them. Off a spec, the web-search switch; under one, the
     * chat's [SpecTools], once the user changed any. Not in a temporary chat.
     */
    private fun rememberTools(conversationId: String) {
        val state = _uiState.value
        if (state.isTemporaryChat) return
        val spec = state.selectedSpec
        if (spec == null) {
            val on = state.modelParameters.webSearch
            viewModelScope.launch { conversationWebSearchStore.set(conversationId, on) }
            return
        }
        val tools = state.selection.specTools?.takeIf { it.spec == spec } ?: return
        viewModelScope.launch {
            conversationWebSearchStore.setSpecTools(
                conversationId,
                SpecChatTools(spec, tools.added, tools.addedMcp, tools.artifactsMode),
            )
        }
    }

    override fun updateModelParameters(parameters: ModelParameters) = modelDelegate.updateModelParameters(parameters)

    override fun branchFromComparison(agentId: String) = comparisonDelegate.branchFromComparison(agentId)

    /**
     * Keeps [agentId]'s answer and continues it with the model that wrote it. A Continue sends with
     * the chat's model, which during a comparison is lane A's, so keeping lane B switches the chat
     * to lane B's model, spec and parameters first ([parametersLaneRanOn]); read now, since keeping
     * the lane clears the comparison. Its spec is held against the config as every writer holds it
     * ([stored]). A pick like any other, so it writes last-used, except in a temporary chat.
     */
    override fun keepAndContinue(agentId: String) {
        val state = _uiState.value
        val comparison = state.comparisonState
        val laneB = comparison.secondaryEndpoint?.takeIf { isAddedAgentId(agentId) }?.let { endpoint ->
            comparison.secondaryModel?.let { model -> ModelChoice.stored(endpoint, model, state.laneBSpec, state.modelSpecs) }
        }
        comparisonDelegate.keepAndContinue(agentId) {
            laneB?.let { choice ->
                // Read before the pick: moving onto or off a spec resets lane A's custom instructions.
                val ran = _uiState.value.selection.parametersLaneRanOn(choice)
                modelDelegate.onChoiceSelected(choice, saveLastUsed = !state.isTemporaryChat)
                modelDelegate.updateModelParameters(ran, restoring = true)
            }
            continueGeneration()
        }
    }

    override fun setContextGaugeExpanded(expanded: Boolean) {
        contextGaugeExpandedOverride.value = expanded
        viewModelScope.launch {
            // Survive ViewModel teardown (tap, then navigate away) and never crash on a storage
            // failure — the in-memory override above already reflects the user's choice.
            runCatching {
                withContext(NonCancellable) { settingsDataStore.setContextGaugeExpanded(expanded) }
            }
        }
    }
}

/**
 * Whether the agent is saved `text_only`, which only `/expanded` carries: asked only for an agent
 * the list says this account can edit, on a server with the switch. False when unknown.
 */
private suspend fun AgentRepository.isSavedTextOnly(agentId: String, detected: DetectedBackend?): Boolean {
    if (!BackendVersion.supportsFeature(detected, "0.9.0-rc1", landedDate = "2026-11-27")) return false
    if (listedEditVerdict(agentId) != true) return false
    return (getAgentForEditing(agentId) as? Result.Success)?.data?.textOnly == true
}
