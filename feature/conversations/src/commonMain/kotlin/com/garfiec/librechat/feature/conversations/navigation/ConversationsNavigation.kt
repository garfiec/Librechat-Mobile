package com.garfiec.librechat.feature.conversations.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.ui.navigation.SidebarRoute
import com.garfiec.librechat.feature.conversations.screen.ArchivedConversationsScreen
import com.garfiec.librechat.feature.conversations.screen.BookmarkChatsScreen
import com.garfiec.librechat.feature.conversations.screen.BookmarksScreen
import com.garfiec.librechat.feature.conversations.screen.ProjectChatsScreen
import com.garfiec.librechat.feature.conversations.screen.ProjectInstructionsScreen
import com.garfiec.librechat.feature.conversations.screen.ProjectsScreen
import com.garfiec.librechat.feature.conversations.search.SearchScreen
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable sealed interface ConversationsRoute : NavKey

@Serializable data object ArchivedConversations : ConversationsRoute

/** Browse-all-folders index (v0.8.7). */
@Serializable data object Projects : ConversationsRoute, SidebarRoute

/** The Bookmarks index (conversation tags), opened from the drawer's footer. */
@Serializable data object Bookmarks : ConversationsRoute

/**
 * One bookmark's chats, opened from its card on the index. [tag] is the name it had then: the
 * screen follows a rename itself, so the key stays the one to remove it by.
 */
@Serializable data class BookmarkChats(
    val tag: String,
) : ConversationsRoute

/** Full message search, opened from the drawer with its query (or empty). */
@Serializable data class Search(
    val query: String = "",
) : ConversationsRoute

/** Per-project filtered conversation list ("Show all" / folder tap) — v0.8.7. */
@Serializable data class ProjectChats(
    val projectId: String,
    val projectName: String,
) : ConversationsRoute, SidebarRoute

/** A project's instructions editor (v0.8.9-rc1), opened from its Instructions card. */
@Serializable data class ProjectInstructions(
    val projectId: String,
) : ConversationsRoute, SidebarRoute

fun EntryProviderScope<NavKey>.conversationsEntries(
    onConversationClick: (String) -> Unit,
    onNavigateToProject: (projectId: String, projectName: String) -> Unit = { _, _ -> },
    onNewChatInProject: (projectId: String, projectName: String) -> Unit = { _, _ -> },
    /** The project page's Instructions card asked for its editor. */
    onOpenProjectInstructions: (projectId: String) -> Unit = {},
    /** A chat a member shared with the project was tapped: open it read-only. */
    onOpenProjectChat: (projectId: String, chatId: String) -> Unit = { _, _ -> },
    /** A bookmark card was tapped: open that bookmark's chats. */
    onNavigateToBookmark: (tag: String) -> Unit = {},
    onBack: () -> Unit = {},
    /** Removes the given entry wherever it sits; for a screen closing itself, which may not be on top. */
    onRemove: (NavKey) -> Unit = {},
    onOpenMessage: (conversationId: String, messageId: String, query: String, inReasoning: Boolean) -> Unit =
        { conversationId, _, _, _ -> onConversationClick(conversationId) },
) {
    entry<ArchivedConversations> {
        ArchivedConversationsScreen(
            onNavigateBack = onBack,
            onConversationClick = onConversationClick,
        )
    }
    entry<Projects> {
        ProjectsScreen(
            onProjectClick = onNavigateToProject,
            onNavigateBack = onBack,
            onNewChatInProject = onNewChatInProject,
        )
    }
    entry<Bookmarks> { route ->
        BookmarksScreen(
            onBookmarkClick = onNavigateToBookmark,
            onNavigateBack = onBack,
            onCloseSelf = { onRemove(route) },
        )
    }
    entry<BookmarkChats> { route ->
        BookmarkChatsScreen(
            tag = route.tag,
            onConversationClick = onConversationClick,
            onNavigateBack = onBack,
            onCloseSelf = { onRemove(route) },
        )
    }
    entry<Search> { route ->
        SearchScreen(
            initialQuery = route.query,
            onNavigateBack = onBack,
            onOpenMessage = onOpenMessage,
            onOpenConversation = onConversationClick,
        )
    }
    entry<ProjectChats> { route ->
        ProjectChatsScreen(
            projectId = route.projectId,
            projectName = route.projectName,
            onConversationClick = onConversationClick,
            onNavigateBack = onBack,
            onCloseSelf = { onRemove(route) },
            onNewChatInProject = onNewChatInProject,
            onEditInstructions = onOpenProjectInstructions,
            onOpenSharedChat = onOpenProjectChat,
        )
    }
    entry<ProjectInstructions> { route ->
        ProjectInstructionsScreen(
            projectId = route.projectId,
            onClose = { onRemove(route) },
        )
    }
}

val conversationsSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ArchivedConversations::class, ArchivedConversations.serializer())
        subclass(Projects::class, Projects.serializer())
        subclass(Bookmarks::class, Bookmarks.serializer())
        subclass(BookmarkChats::class, BookmarkChats.serializer())
        subclass(ProjectChats::class, ProjectChats.serializer())
        subclass(Search::class, Search.serializer())
        subclass(ProjectInstructions::class, ProjectInstructions.serializer())
    }
}
