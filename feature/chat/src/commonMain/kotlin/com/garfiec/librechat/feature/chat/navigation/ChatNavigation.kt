package com.garfiec.librechat.feature.chat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import com.garfiec.librechat.core.model.preferences.ArtifactDisplayMode
import com.garfiec.librechat.core.ui.navigation.SidebarRoute
import com.garfiec.librechat.feature.chat.components.LocalArtifactFileActions
import com.garfiec.librechat.feature.chat.components.LocalOpenLibraryArtifact
import com.garfiec.librechat.feature.chat.components.LocalOpenSubagentThreadPanel
import com.garfiec.librechat.feature.chat.components.SubagentThreadPanel
import com.garfiec.librechat.feature.chat.components.artifact.Artifact
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactOrigin
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPresentationHost
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPresentationState
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactSheetHalfOpenBelowWidth
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewer
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.components.artifact.LocalArtifactHome
import com.garfiec.librechat.feature.chat.components.artifact.LocalArtifactOrigin
import com.garfiec.librechat.feature.chat.components.artifact.LocalEditArtifact
import com.garfiec.librechat.feature.chat.components.artifact.LocalOpenArtifact
import com.garfiec.librechat.feature.chat.components.artifact.ProvideAddArtifactToHomeScreen
import com.garfiec.librechat.feature.chat.components.artifact.ProvideArtifactDownloads
import com.garfiec.librechat.feature.chat.components.artifact.artifactHome
import com.garfiec.librechat.feature.chat.components.artifact.rememberAddArtifactToHomeScreen
import com.garfiec.librechat.feature.chat.components.rememberAttachmentFileActions
import com.garfiec.librechat.feature.chat.library.ArtifactLibraryScreen
import com.garfiec.librechat.feature.chat.library.LibraryArtifactCodeScreen
import com.garfiec.librechat.feature.chat.library.LibraryArtifactEditorScreen
import com.garfiec.librechat.feature.chat.library.LibraryArtifactViewerScreen
import com.garfiec.librechat.feature.chat.library.SharedArtifactScreen
import com.garfiec.librechat.feature.chat.prompts.PromptEditorScreen
import com.garfiec.librechat.feature.chat.prompts.PromptsLibraryScreen
import com.garfiec.librechat.feature.chat.screen.ArtifactEditorScreen
import com.garfiec.librechat.feature.chat.screen.ArtifactFullscreenScreen
import com.garfiec.librechat.feature.chat.screen.ChatScreen
import com.garfiec.librechat.feature.chat.screen.ConversationMediaScreen
import com.garfiec.librechat.feature.chat.screen.NewChatScreen
import com.garfiec.librechat.feature.chat.screen.SharedChatScreen
import com.garfiec.librechat.feature.chat.viewmodel.FollowedSubagentThread
import com.garfiec.librechat.feature.chat.viewmodel.ProjectLandingViewModel
import com.garfiec.librechat.feature.chat.viewmodel.PromptInsertionHandoff
import com.garfiec.librechat.feature.chat.viewmodel.chatHandoffKey
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable sealed interface ChatRoute : NavKey

/** [agentId] (when non-null) is the agent to pre-select for the new chat — set when
 *  starting a chat from an agent's detail/marketplace card so the new chat opens on
 *  that agent rather than falling back to last-used/first-agent/first-model.
 *  [endpoint]/[model] pre-select a concrete model instead (home-screen model shortcut /
 *  quick action), with [spec] the spec it was recorded from; they ride on the route so a
 *  payload-carrying NewChat replaces a bare landing NewChat (dedup-by-value) and re-seeds even
 *  when already on the landing. */
@Serializable data class NewChat(
    val agentId: String? = null,
    val endpoint: String? = null,
    val model: String? = null,
    val spec: String? = null,
    /**
     * The account this landing belongs to — set when an account flip resets the back stack, and
     * otherwise unread. Load-bearing for identity alone: Nav3 keeps an entry's ViewModelStore until
     * that entry's key leaves the back stack, and the flip's `clear()` + `add(NewChat())` put the
     * SAME key straight back, so the outgoing account's landing ChatViewModel would survive with its
     * model selection and agent list (another server's agents in the selector, until a cold start).
     * A different value here is a different entry, and its store is discarded.
     */
    val accountScope: String? = null,
    /**
     * The project this new chat is filed into, and its name for the landing's "In <project>" chip.
     * A project-scoped landing is pushed over the project rather than made the root, and is replaced
     * by the chat once it starts, so Back from the chat returns to the project.
     */
    val chatProjectId: String? = null,
    val chatProjectName: String? = null,
) : ChatRoute, SidebarRoute

/** True for the landing a New chat tap would open: not filed into a project. */
val NewChat.isPlainLanding: Boolean get() = chatProjectId == null

/** The key this landing's server-file picks are addressed to; see [chatHandoffKey]. */
val NewChat.handoffKey: String? get() = chatHandoffKey(conversationId = null, chatProjectId = chatProjectId)

/**
 * [isTemporary] marks a conversation the user started as a temporary chat. It rides on the
 * route (not just the in-memory NewChatSelectionHandoff) so it survives process death: a restored
 * Chat(id) entry re-initializes temp-aware and never persists the server-hidden conversation to
 * Room. SECURITY: this is the temp-chat data-at-rest guard for the handed-off / restored Chat VM.
 */
@Serializable data class Chat(
    val conversationId: String? = null,
    val isTemporary: Boolean = false,
    /** Open at this message (a search hit): select its branch, scroll to it, highlight [highlightQuery]. */
    val targetMessageId: String? = null,
    val highlightQuery: String? = null,
    /** The hit matched in the message's reasoning, so the jump lands on a match there. */
    val targetInReasoning: Boolean = false,
) : ChatRoute, SidebarRoute

@Serializable data object PromptsLibrary : ChatRoute

@Serializable data class PromptEditor(val groupId: String? = null) : ChatRoute

/** Telegram-style "Show all media" gallery for a single conversation. */
@Serializable data class ConversationMedia(val conversationId: String) : ChatRoute

/**
 * Full-screen artifact viewer. Carries only the lightweight identity; the artifact's
 * (potentially large) content is handed off in-memory via [ArtifactViewerHandoff].
 */
@Serializable data class ArtifactFullscreen(
    val identifier: String,
    val version: Int,
    /** The shared chat it was opened from, whose files only that chat's route serves. */
    val sharedChat: SharedChat? = null,
    /** The user's own chat it was opened from. */
    val conversationId: String? = null,
) : ChatRoute

/** The code of the artifact at an [ArtifactPlace], called [title]. */
@Serializable data class ArtifactEditor(
    val conversationId: String,
    val messageId: String,
    val index: Int,
    val openings: List<String>,
    val title: String,
    val isTemporary: Boolean = false,
) : ChatRoute

/** The artifact library (0.9.0-rc1 exhibits). */
@Serializable data object ArtifactLibrary : ChatRoute

/** The archived artifacts of the library. */
@Serializable data object ArtifactArchive : ChatRoute

/** One library artifact at [version], or its newest when null. */
@Serializable data class LibraryArtifactViewer(
    val artifactId: String,
    val version: Int? = null,
    /** Opened from the chat right beneath it, which a request to the agent goes back to. */
    val fromChat: Boolean = false,
) : ChatRoute

/** The source files of [version] of a library artifact, starting with [path], or with its main one when null. */
@Serializable data class LibraryArtifactCode(
    val artifactId: String,
    val version: Int,
    val path: String? = null,
    /** Looked at from the editor, so it offers no other one. */
    val fromEditor: Boolean = false,
) : ChatRoute

/** The editor of the newest version of the artifact in [code], where it was opened, starting with [path]. */
@Serializable data class LibraryArtifactEditor(val code: LibraryArtifactCode, val path: String) : ChatRoute

/**
 * The in-app viewer for one of the ACTIVE account's shared links, by [shareId]. A link on another
 * signed-in account's server is pushed only after the switch to that account has reset the stack.
 * With [projectId], [shareId] is a chat shared read-only with that project.
 */
@Serializable data class SharedChat(val shareId: String, val projectId: String? = null) : ChatRoute

/** An artifact included in the shared chat [shareId], read-only. */
@Serializable data class SharedChatArtifact(val shareId: String, val artifactId: String, val version: Int) : ChatRoute

/** An artifact of the ACTIVE account's server by its public link, read-only. */
@Serializable data class PublicArtifact(val linkId: String) : ChatRoute

@Suppress("LongParameterList") // one callback per host navigation action
fun EntryProviderScope<NavKey>.chatEntries(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    /** Removes the given entry wherever it sits; for a screen closing itself, which may not be on top. */
    onRemove: (NavKey) -> Unit,
    /** Goes from the given entry back to the chat beneath it; false when it can't. */
    onReturnToChat: (NavKey) -> Boolean,
    onNavigateToChat: (conversationId: String, isTemporary: Boolean) -> Unit,
    /** The chat a landing's first message started, replacing [onNavigateToChat] for that hand-off. */
    onLandingStartedChat: (conversationId: String, isTemporary: Boolean) -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
    /** Starts a new chat as the drawer's New chat does; the chat's side rail offers it. */
    onNewChat: (() -> Unit)? = null,
    /**
     * Deep-link target for the user-provided-key error CTA snackbar and
     * the model-selector "Add key" action on greyed endpoint groups. The host navigates
     * to Settings → Provider API Keys. When [endpointName] is non-null, the destination
     * screen auto-opens the Set Key bottom-sheet for that endpoint.
     */
    onNavigateToProviderKeys: (endpointName: String?) -> Unit,
    /** Navigates to the server-file picker; wired by the host to `navigator.navigate(FilesPicker)`. */
    onAttachFromServer: () -> Unit,
    /**
     * Opens the Memories page (owned by settings) from a memory card's Manage action; wired by the
     * host to `navigator.navigate(Memories)`. The chat hides the action from a role that may not
     * read memories.
     */
    onOpenMemories: () -> Unit,
    /** Opens an event automation's page (owned by schedules) from the card of an event. */
    onOpenEventAutomation: (automationId: String) -> Unit,
    /** Ends the session and signs the same account in again, for data that needs its company sign-in renewed. */
    onSignInAgain: () -> Unit,
    /** Opens What's new (owned by settings) from the update banner on an empty chat. */
    onOpenWhatsNew: () -> Unit = {},
    /** Opens the schedule editor (owned by schedules) preset to post into a chat; null hides the item. */
    onScheduleInChat: ((conversationId: String) -> Unit)? = null,
) {
    entry<NewChat> { key ->
        val projectName = key.chatProjectId?.let { projectId ->
            val landing = koinViewModel<ProjectLandingViewModel> {
                parametersOf(projectId, key.chatProjectName.orEmpty())
            }
            val project by landing.state.collectAsStateWithLifecycle()
            val currentOnRemove by rememberUpdatedState(onRemove)
            LaunchedEffect(project.deleted) {
                if (project.deleted) currentOnRemove(key)
            }
            project.name
        }
        NewChatScreen(
            initialAgentId = key.agentId,
            initialEndpoint = key.endpoint,
            initialModel = key.model,
            initialSpec = key.spec,
            chatProjectId = key.chatProjectId,
            chatProjectName = projectName,
            onConversationStart = { conversationId, isTemporary ->
                onLandingStartedChat(conversationId, isTemporary)
            },
            onOpenDrawer = onOpenDrawer,
            onNewChat = onNewChat,
            onNavigateToPromptsLibrary = { onNavigate(PromptsLibrary) },
            onNavigateToProviderKeys = onNavigateToProviderKeys,
            onAttachFromServer = onAttachFromServer,
            onOpenWhatsNew = onOpenWhatsNew,
            onOpenMemories = onOpenMemories,
            onOpenEventAutomation = onOpenEventAutomation,
        )
    }
    entry<Chat> { key ->
        ProvideOpenArtifact(onNavigate, conversationId = key.conversationId) {
            ChatScreen(
                conversationId = key.conversationId,
                // A restored temp Chat(id) entry carries isTemporary=true so the VM re-initializes
                // temp-aware (never persists the server-hidden conversation). See ChatViewModel.init.
                isTemporaryRoute = key.isTemporary,
                targetMessageId = key.targetMessageId,
                highlightQuery = key.highlightQuery,
                targetInReasoning = key.targetInReasoning,
                onOpenDrawer = onOpenDrawer,
                onNewChat = onNewChat,
                onNavigateToPromptsLibrary = { onNavigate(PromptsLibrary) },
                onNavigateBack = onBack,
                // Fork/duplicate produce real (non-temp) conversations.
                onNavigateToConversation = { conversationId -> onNavigateToChat(conversationId, false) },
                // Null on a new chat with no id yet, which hides the overflow menu item.
                onShowAllMedia = key.conversationId?.let { id -> { onNavigate(ConversationMedia(id)) } },
                onNavigateToProviderKeys = onNavigateToProviderKeys,
                onAttachFromServer = onAttachFromServer,
                onOpenWhatsNew = onOpenWhatsNew,
                onOpenMemories = onOpenMemories,
                onOpenEventAutomation = onOpenEventAutomation,
                onScheduleInChat = onScheduleInChat,
            )
        }
    }
    entry<ConversationMedia> { key ->
        ProvideOpenArtifact(onNavigate, conversationId = key.conversationId) {
            ConversationMediaScreen(conversationId = key.conversationId, onNavigateBack = onBack)
        }
    }
    sharedChatEntry(onNavigate = onNavigate, onBack = onBack, onRemove = onRemove)
    chatArtifactEntries(onNavigate = onNavigate, onBack = onBack, onRemove = onRemove)
    artifactLibraryEntries(onNavigate, onBack, onRemove, onReturnToChat, onSignInAgain)
    entry<PromptsLibrary> {
        // The chat entry is off-composition while the library is up, so the text is staged here and
        // collected when the chat screen re-enters on pop.
        val promptInsertionHandoff = koinInject<PromptInsertionHandoff>()
        PromptsLibraryScreen(
            onNavigateBack = onBack,
            onUseInChat = { text, groupId ->
                promptInsertionHandoff.put(text, groupId)
                onBack()
            },
            onNavigateToEditor = { groupId ->
                onNavigate(PromptEditor(groupId = groupId))
            },
        )
    }
    entry<PromptEditor> { key ->
        PromptEditorScreen(
            onBack = onBack,
            groupId = key.groupId,
        )
    }
}

private fun EntryProviderScope<NavKey>.chatArtifactEntries(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    onRemove: (NavKey) -> Unit,
) {
    entry<ArtifactFullscreen> { key ->
        // Provider present so the fullscreen viewer's toolbar can pin the artifact too.
        ProvideArtifactHome(key.conversationId, key.sharedChat) {
            ProvideAddArtifactToHomeScreen(rememberAddArtifactToHomeScreen()) {
                ProvideFileNotice(key.conversationId) {
                    ProvideAttachmentDownloader(key.sharedChat) {
                        ProvideArtifactDownloads {
                            val handoff = koinInject<ArtifactViewerHandoff>()
                            val editArtifact = rememberEditArtifact(onNavigate, key.sharedChat, handoff::turnTo)
                            CompositionLocalProvider(LocalEditArtifact provides editArtifact) {
                                ArtifactFullscreenScreen(
                                    identifier = key.identifier,
                                    version = key.version,
                                    onBack = onBack,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    entry<ArtifactEditor> { key ->
        ArtifactEditorScreen(
            place = remember(key) { ArtifactPlace(key.conversationId, key.messageId, key.index, key.openings, key.isTemporary) },
            title = key.title,
            onBack = { onRemove(key) },
        )
    }
}

private fun EntryProviderScope<NavKey>.artifactLibraryEntries(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    onRemove: (NavKey) -> Unit,
    onReturnToChat: (NavKey) -> Boolean,
    onSignInAgain: () -> Unit,
) {
    entry<ArtifactLibrary> {
        ArtifactLibraryScreen(
            onBack = onBack,
            onOpen = { id -> onNavigate(LibraryArtifactViewer(id)) },
            onOpenArchive = { onNavigate(ArtifactArchive) },
        )
    }
    entry<ArtifactArchive> {
        ArtifactLibraryScreen(
            onBack = onBack,
            onOpen = { id -> onNavigate(LibraryArtifactViewer(id)) },
            onOpenArchive = {},
            archive = true,
        )
    }
    entry<LibraryArtifactViewer> { key ->
        val promptInsertionHandoff = koinInject<PromptInsertionHandoff>()
        LibraryArtifactViewerScreen(
            artifactId = key.artifactId,
            version = key.version,
            onBack = { onRemove(key) },
            onOpen = { id -> onNavigate(LibraryArtifactViewer(id)) },
            onOpenCode = { id, version -> onNavigate(LibraryArtifactCode(id, version)) },
            onSignInAgain = onSignInAgain,
            onAskAgent = if (key.fromChat) {
                { text -> if (onReturnToChat(key)) promptInsertionHandoff.put(text, append = true) }
            } else {
                null
            },
        )
    }
    entry<LibraryArtifactCode> { key ->
        ProvideFileNotice {
            LibraryArtifactCodeScreen(
                artifactId = key.artifactId,
                version = key.version,
                path = key.path,
                onBack = { onRemove(key) },
                onEdit = if (key.fromEditor) null else { path -> onNavigate(LibraryArtifactEditor(key, path)) },
            )
        }
    }
    entry<LibraryArtifactEditor> { key ->
        val artifactId = key.code.artifactId
        LibraryArtifactEditorScreen(
            artifactId = artifactId,
            path = key.path,
            onBack = { onRemove(key) },
            onPublish = { version, path ->
                onRemove(key)
                onRemove(key.code)
                onNavigate(LibraryArtifactCode(artifactId, version, path))
            },
            onSeeVersion = { version, path -> onNavigate(LibraryArtifactCode(artifactId, version, path, fromEditor = true)) },
        )
    }
}

/**
 * The shared-chat viewer. Continue's copy takes its place, so Back from the copy returns to where the
 * link was opened.
 */
private fun EntryProviderScope<NavKey>.sharedChatEntry(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    onRemove: (NavKey) -> Unit,
) {
    entry<SharedChat> { key ->
        // The project routes read no artifacts, so a chat shared with a project opens none.
        val currentOnNavigate by rememberUpdatedState(onNavigate)
        val openArtifact = remember(key) {
            val open = { artifactId: String, version: Int ->
                currentOnNavigate(SharedChatArtifact(key.shareId, artifactId, version))
            }
            open.takeIf { key.projectId == null }
        }
        ProvideOpenArtifact(onNavigate, conversationId = null, sharedChat = key) {
            CompositionLocalProvider(LocalOpenLibraryArtifact provides openArtifact) {
                SharedChatScreen(
                    shareId = key.shareId,
                    projectId = key.projectId,
                    onNavigateBack = onBack,
                    onOpenConversation = { conversationId ->
                        onRemove(key)
                        onNavigate(Chat(conversationId))
                    },
                )
            }
        }
    }
    entry<SharedChatArtifact> { key ->
        SharedArtifactScreen(
            source = remember(key) { SharedArtifactSource.Chat(key.shareId, key.artifactId, key.version) },
            onBack = { onRemove(key) },
        )
    }
    entry<PublicArtifact> { key ->
        SharedArtifactScreen(
            source = remember(key) { SharedArtifactSource.PublicLink(key.linkId) },
            onBack = { onRemove(key) },
        )
    }
}

/**
 * Owns the screen-level artifact presentation and provides [LocalOpenArtifact] so artifacts tapped
 * deep in the message list just fire an event. Under the Full screen choice it pushes the
 * [ArtifactFullscreen] route (payload staged in [ArtifactViewerHandoff]); otherwise it opens the
 * artifact in an [ArtifactPresentationHost] around [content], which survives the tapped item
 * scrolling off-screen and keeps the page across rotation and folding. [conversationId] is the user's
 * chat shown; [sharedChat] is the shared chat shown, if it is one, so its files download through it.
 */
@Composable
internal fun ProvideOpenArtifact(
    onNavigate: (NavKey) -> Unit,
    conversationId: String?,
    sharedChat: SharedChat? = null,
    content: @Composable () -> Unit,
) {
    val handoff = koinInject<ArtifactViewerHandoff>()
    val preferences = koinInject<PreferenceStore>()
    val displayMode by preferences.observe(AppPreferences.ArtifactDisplay)
        .collectAsStateWithLifecycle(preferences.initial(AppPreferences.ArtifactDisplay))
    val splitFraction by preferences.observe(AppPreferences.ArtifactSplitFraction)
        .collectAsStateWithLifecycle(preferences.initial(AppPreferences.ArtifactSplitFraction))
    val origin = remember { ArtifactOrigin() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    // Read at tap time: the mode and the window only matter as the artifact opens.
    val currentMode by rememberUpdatedState(displayMode)
    val currentWindowWidth by rememberUpdatedState(windowWidth)
    val presentation = remember {
        ArtifactPresentationState<ChatPanel>().apply {
            handoff.takeReopened(conversationId)?.let { entry ->
                show(ChatPanel.Artifact(entry), opensFull = windowWidth >= ArtifactSheetHalfOpenBelowWidth)
            }
        }
    }
    LaunchedEffect(handoff.lastEdit) {
        val edit = handoff.takeLastEdit() ?: return@LaunchedEffect
        val shown = presentation.entry as? ChatPanel.Artifact ?: return@LaunchedEffect
        presentation.show(ChatPanel.Artifact(shown.entry.edited(edit.place, edit.text)), opensFull = false)
    }
    val editArtifact = rememberEditArtifact(onNavigate, sharedChat) { entry ->
        if (conversationId != null) handoff.reopenAfterEdit(conversationId, entry)
    }

    val openArtifact = remember(onNavigate, handoff, presentation, sharedChat, conversationId) {
        { artifact: Artifact, versions: List<Artifact> ->
            if (currentMode == ArtifactDisplayMode.FULLSCREEN) {
                handoff.put(artifact, versions)
                onNavigate(ArtifactFullscreen(artifact.identifier, artifact.version, sharedChat, conversationId))
            } else {
                presentation.show(
                    ChatPanel.Artifact(ArtifactViewerHandoff.Entry(artifact, versions)),
                    opensFull = currentWindowWidth >= ArtifactSheetHalfOpenBelowWidth,
                )
            }
        }
    }
    // Half height first, keeping the chat in view; a drag takes it to full.
    val openSubagentThread = remember(presentation) {
        { thread: FollowedSubagentThread -> presentation.show(ChatPanel.SubagentThread(thread), opensFull = false) }
    }

    // Wraps the content and the viewer alike, so the pin action reaches inline cards and the viewer
    // (no-op on platforms without a pin action).
    ProvideArtifactHome(conversationId, sharedChat) {
        ProvideFileNotice(conversationId) {
            ProvideAddArtifactToHomeScreen(rememberAddArtifactToHomeScreen()) {
                CompositionLocalProvider(
                    LocalOpenArtifact provides openArtifact,
                    LocalEditArtifact provides editArtifact,
                    LocalArtifactOrigin provides origin,
                    LocalOpenSubagentThreadPanel provides openSubagentThread,
                ) {
                    ArtifactPresentationHost(
                        state = presentation,
                        // The artifact display choice is about artifacts: a child thread always takes the
                        // pane beside the chat where the window is wide enough.
                        automatic = displayMode == ArtifactDisplayMode.AUTOMATIC || presentation.entry is ChatPanel.SubagentThread,
                        splitFraction = splitFraction,
                        onSplitFractionChange = { fraction ->
                            scope.launch { preferences.set(AppPreferences.ArtifactSplitFraction, fraction) }
                        },
                        origin = origin,
                        panelScope = { panel ->
                            ProvideAttachmentDownloader(sharedChat) {
                                // The host's lifetime, not one opening's: a save picker's result or a
                                // download can land after the viewer closed.
                                val fileActions = rememberAttachmentFileActions()
                                CompositionLocalProvider(LocalArtifactFileActions provides fileActions) {
                                    ProvideArtifactDownloads(panel)
                                }
                            }
                        },
                        viewer = { shown, controls, viewerModifier ->
                            when (shown) {
                                is ChatPanel.Artifact -> ArtifactViewer(
                                    artifact = shown.entry.artifact,
                                    versions = shown.entry.versions,
                                    inSheet = controls.inSheet,
                                    onClose = presentation::close,
                                    onExpand = controls.onExpand,
                                    onCollapse = controls.onCollapse,
                                    modifier = viewerModifier,
                                )
                                is ChatPanel.SubagentThread -> SubagentThreadPanel(
                                    thread = shown.thread,
                                    controls = controls,
                                    onClose = presentation::close,
                                    modifier = viewerModifier,
                                )
                            }
                        },
                        content = content,
                    )
                }
            }
        }
    }
}

/**
 * Opens the editor of a shown artifact that has a place. Null where none can be edited: in a shared chat, and
 * on a server that wouldn't refuse to save over somebody else's change. [onEdit] runs before it opens.
 */
@Composable
private fun rememberEditArtifact(
    onNavigate: (NavKey) -> Unit,
    sharedChat: SharedChat?,
    onEdit: (ArtifactViewerHandoff.Entry) -> Unit,
): ((Artifact, List<Artifact>) -> Unit)? {
    val backend by koinInject<ConfigRepository>().detectedBackend.collectAsStateWithLifecycle()
    val currentOnNavigate by rememberUpdatedState(onNavigate)
    val currentOnEdit by rememberUpdatedState(onEdit)
    val isOffered = sharedChat == null && refusesStaleArtifactEdits(backend)
    return remember(isOffered) {
        val edit = { artifact: Artifact, versions: List<Artifact> ->
            artifact.place?.let { place ->
                currentOnEdit(ArtifactViewerHandoff.Entry(artifact, versions))
                currentOnNavigate(
                    ArtifactEditor(place.conversationId, place.messageId, place.index, place.openings, artifact.title, place.isTemporary),
                )
            }
            Unit
        }
        edit.takeIf { isOffered }
    }
}

/** Older servers ignore the revision an edit names, and would save over somebody else's change. */
internal fun refusesStaleArtifactEdits(backend: DetectedBackend?): Boolean =
    BackendVersion.supportsFeature(backend, "0.9.0-rc1", landedDate = "2026-11-30")

/** Provides [LocalArtifactHome] to an artifact's viewer and its pin action alike. */
@Composable
private fun ProvideArtifactHome(conversationId: String?, sharedChat: SharedChat?, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalArtifactHome provides artifactHome(conversationId, sharedChat?.shareId), content = content)

/** What the chat's panel shows beside or over it. */
internal sealed interface ChatPanel {
    data class Artifact(val entry: ArtifactViewerHandoff.Entry) : ChatPanel

    data class SubagentThread(val thread: FollowedSubagentThread) : ChatPanel
}

val chatSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(NewChat::class, NewChat.serializer())
        subclass(Chat::class, Chat.serializer())
        subclass(PromptsLibrary::class, PromptsLibrary.serializer())
        subclass(PromptEditor::class, PromptEditor.serializer())
        subclass(ConversationMedia::class, ConversationMedia.serializer())
        subclass(ArtifactFullscreen::class, ArtifactFullscreen.serializer())
        subclass(ArtifactEditor::class, ArtifactEditor.serializer())
        subclass(SharedChat::class, SharedChat.serializer())
        subclass(SharedChatArtifact::class, SharedChatArtifact.serializer())
        subclass(PublicArtifact::class, PublicArtifact.serializer())
        subclass(ArtifactLibrary::class, ArtifactLibrary.serializer())
        subclass(ArtifactArchive::class, ArtifactArchive.serializer())
        subclass(LibraryArtifactViewer::class, LibraryArtifactViewer.serializer())
        subclass(LibraryArtifactCode::class, LibraryArtifactCode.serializer())
        subclass(LibraryArtifactEditor::class, LibraryArtifactEditor.serializer())
    }
}
