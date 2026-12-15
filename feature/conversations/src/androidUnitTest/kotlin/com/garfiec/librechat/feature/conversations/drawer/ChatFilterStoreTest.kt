package com.garfiec.librechat.feature.conversations.drawer

import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.TagRepository
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.ConversationListFilters
import com.garfiec.librechat.core.model.ConversationPage
import com.garfiec.librechat.core.model.search.HighlightedSnippet
import com.garfiec.librechat.core.model.search.HitSource
import com.garfiec.librechat.core.model.search.MessageSearchHit
import com.garfiec.librechat.core.model.search.MessageSearchResult
import com.garfiec.librechat.core.model.search.RemoteSearchStatus
import com.garfiec.librechat.feature.conversations.search.TitleMatches
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

/** A store over [conversations], for a server at [version]; nothing else about the server is known. */
internal fun chatFilterStore(conversations: ConversationRepository, version: StateFlow<String?>) = ChatFilterStore(
    conversationRepository = conversations,
    tagRepository = mockk<TagRepository> { every { observeTags() } returns flowOf(emptyList()) },
    configRepository = mockk<ConfigRepository> {
        every { startupConfig } returns MutableStateFlow(null)
        every { detectedBackendVersion } returns version
        every { endpointConfigs } returns MutableStateFlow(emptyMap())
        every { serverUrl } returns flowOf("https://srv")
    },
    roleRepository = mockk<RoleRepository> { every { userPermissions } returns MutableStateFlow(null) },
    connectivityObserver = mockk<ConnectivityObserver> { every { isConnected } returns flowOf(true) },
)

internal fun ConversationRepository.caches(vararg chats: Conversation) {
    every { observeConversations(any()) } returns flowOf(Result.Success(chats.toList()))
}

/** The server lists [ids] for any filters (and, when given, [search]), on one page. */
internal fun ConversationRepository.lists(vararg ids: String, search: String? = null) {
    coEvery { getConversationsFiltered(any(), any(), search, any()) } returns
        Result.Success(ConversationPage(ids.map { Conversation(conversationId = it, title = "Pelican $it") }, nextCursor = null))
}

class ChatFilterStoreTest {

    private val conversations = mockk<ConversationRepository>()
    private val version = MutableStateFlow<String?>("0.8.9-rc1")
    private val store = chatFilterStore(conversations, version)

    @Test
    fun `cached chats are judged by their own fields, without asking the server`() = runTest {
        conversations.caches(
            Conversation(conversationId = "c1", endpoint = "openAI"),
            Conversation(conversationId = "c2", endpoint = "anthropic"),
        )

        val scope = store.scope(DrawerFilters(endpoints = listOf("openAI"))).first()

        assertThat(scope.allowed).containsExactly("c1")
        assertThat(scope.serverAllowed).isNull()
        coVerify(exactly = 0) { conversations.getConversationsFiltered(any(), any(), any(), any()) }
    }

    @Test
    fun `an attachments filter asks the server once, with every filter, and its answer settles every chat`() = runTest {
        conversations.caches(
            Conversation(conversationId = "c1", endpoint = "openAI"),
            Conversation(conversationId = "c2", endpoint = "openAI"),
        )
        conversations.lists("c2", "c7")

        val scope = store.scope(DrawerFilters(hasFiles = true, endpoints = listOf("openAI"))).first()

        assertThat(scope.allowed).containsExactly("c2")
        assertThat(scope.serverAllowed).containsExactly("c2", "c7")
        coVerify(exactly = 1) {
            conversations.getConversationsFiltered(match { it.hasFiles && it.endpoints == listOf("openAI") }, null, null, 100)
        }
    }

    @Test
    fun `a failed server answer fails the scope`() = runTest {
        conversations.caches(Conversation(conversationId = "c1"))
        coEvery { conversations.getConversationsFiltered(any(), any(), any(), any()) } returns Result.Error(message = "offline")

        val scope = store.scope(DrawerFilters(sharedOnly = true)).first()

        assertThat(scope.failed).isTrue()
        assertThat(scope.allowed).isEmpty()
    }

    @Test
    fun `matching chats walk every page, up to the cap`() = runTest {
        var asked = 0
        coEvery { conversations.getConversationsFiltered(any(), any(), any(), any()) } answers {
            asked++
            Result.Success(ConversationPage(listOf(Conversation(conversationId = "p$asked")), nextCursor = "next"))
        }

        val chats = store.matchingChats(ConversationListFilters(hasFiles = true))

        assertThat(chats?.size).isEqualTo(ChatFilterStore.MAX_PAGES)
        assertThat(asked).isEqualTo(ChatFilterStore.MAX_PAGES)
    }

    @Test
    fun `server hits stay only when their chat passes`() {
        val filters = ConversationListFilters(endpoints = listOf("openAI"))
        val scope = ChatScope.of(
            filters,
            listOf(Conversation(conversationId = "in", endpoint = "openAI"), Conversation(conversationId = "out", endpoint = "anthropic")),
            serverAllowed = null,
        )
        val result = MessageSearchResult(
            accountId = "a",
            query = "pelican",
            hits = listOf(hit("local", "out", HitSource.Local)) +
                listOf("in", "out", "listed", "unlisted").map { hit("r-$it", it, HitSource.Remote) },
            remoteStatus = RemoteSearchStatus.Done,
        )
        val titles = TitleMatches(
            query = "pelican",
            cached = emptyList(),
            server = listOf(Conversation(conversationId = "listed")),
        )

        // The cached half was already narrowed in SQL; the server half is judged here.
        assertThat(scope.narrow(result, titles).hits.map { it.messageId }).containsExactly("local", "r-in", "r-listed").inOrder()
        // With a server-only filter on, the server's answer is the word on a chat the cache doesn't hold.
        val decided = scope.copy(serverAllowed = setOf("unlisted"))
        assertThat(decided.narrow(result, titles).hits.map { it.messageId }).containsExactly("local", "r-in", "r-unlisted").inOrder()
    }

    @Test
    fun `a cached chat passes the list filters its own fields answer, ranges half-open`() {
        val from = Instant.fromEpochMilliseconds(1_000)
        val chat = Conversation(
            conversationId = "c",
            endpoint = "openAI",
            tags = listOf("work"),
            createdAt = from,
            updatedAt = from,
        )

        assertThat(ConversationListFilters(updatedAfter = from).admitsCached(chat)).isTrue()
        assertThat(ConversationListFilters(createdAfter = Instant.fromEpochMilliseconds(1_001)).admitsCached(chat)).isFalse()
        assertThat(ConversationListFilters(endpoints = listOf("anthropic")).admitsCached(chat)).isFalse()
        assertThat(ConversationListFilters(tags = listOf("home", "work")).admitsCached(chat)).isTrue()
        assertThat(ConversationListFilters(updatedAfter = from).admitsCached(chat.copy(updatedAt = null))).isFalse()
    }

    @Test
    fun `filters apply only on a server that takes them`() = runTest {
        version.value = "0.8.8"
        assertThat(store.enabled.first()).isFalse()
        version.value = null
        assertThat(store.enabled.first()).isFalse()
        version.value = "0.8.9-rc1"
        assertThat(store.enabled.first()).isTrue()
    }

    private fun hit(id: String, conversation: String, source: HitSource) = MessageSearchHit(
        accountId = "a", messageId = id, conversationId = conversation, conversationTitle = null, createdAt = null,
        isCreatedByUser = false, model = null, endpoint = null, snippet = HighlightedSnippet("pelican", emptyList(), false, false),
        source = source,
    )
}
