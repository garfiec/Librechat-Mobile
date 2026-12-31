package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.dao.ConversationDao
import com.garfiec.librechat.core.data.db.dao.MessageDao
import com.garfiec.librechat.core.data.db.dao.PrefetchWatermarkDao
import com.garfiec.librechat.core.data.db.entity.ConversationEntity
import com.garfiec.librechat.core.data.search.SearchIndexMaintenance
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.ConversationImportSummary
import com.garfiec.librechat.core.model.SAVED_TAG
import com.garfiec.librechat.core.model.response.ConversationListResponse
import com.garfiec.librechat.core.network.api.ConversationsApi
import com.google.common.truth.Truth.assertThat
import io.mockk.MockKMatcherScope
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // debt: 805-line file
class ConversationRepositoryImplTest {

    private val conversationsApi = mockk<ConversationsApi>(relaxed = true)
    private val conversationDao = mockk<ConversationDao>(relaxed = true)
    private val messageDao = mockk<MessageDao>(relaxed = true)
    private val prefetchWatermarkDao = mockk<PrefetchWatermarkDao>(relaxed = true)
    private val artifactDrafts = mockk<ArtifactDraftRepository>(relaxed = true)
    private val roster = mockk<AccountRoster>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private val account = AccountId("srv:user-1")
    private val activeAccountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(account))
    private val shareChanges = ShareChangeSignal()
    private val tagRepository = mockk<TagRepository>(relaxed = true)
    private val tagChanges = TagChangeSignal()
    private val detectedBackend = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.8.9-rc1", BackendBuildClass.RC))
    private val configRepository = mockk<ConfigRepository>(relaxed = true) {
        every { detectedBackend } returns this@ConversationRepositoryImplTest.detectedBackend
    }

    private lateinit var repository: ConversationRepositoryImpl

    @Before
    fun setup() {
        coEvery { tagRepository.refreshTags() } returns Result.Success(Unit)
        repository = ConversationRepositoryImpl(
            conversationsApi = conversationsApi,
            conversationDao = conversationDao,
            messageDao = messageDao,
            prefetchWatermarkDao = prefetchWatermarkDao,
            artifactDrafts = artifactDrafts,
            activeAccountProvider = activeAccountProvider,
            roster = roster,
            json = json,
            dispatcher = UnconfinedTestDispatcher(),
            shareChanges = shareChanges,
            tagRepository = tagRepository,
            tagChanges = tagChanges,
            configRepository = configRepository,
        )
    }

    private fun entity(id: String, tagsJson: String) = ConversationEntity(
        conversationId = id,
        title = "Title $id",
        user = "user-1",
        endpoint = null,
        endpointType = null,
        model = null,
        agentId = null,
        isArchived = false,
        tags = tagsJson,
        iconURL = null,
        greeting = null,
        modelParams = null,
        createdAt = 0L,
        updatedAt = 0L,
        lastSyncedAt = 0L,
    )

    @Test
    fun `loadNextPage delegates server entities to upsertPreservingTags`() = runTest {
        val serverConvo = Conversation(conversationId = "convo-1", title = "Server Title")
        coEvery { conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any()) } returns
            ConversationListResponse(conversations = listOf(serverConvo), nextCursor = null)

        val captured = slot<List<ConversationEntity>>()
        coEvery { conversationDao.upsertPreservingTags(account.value, capture(captured)) } answers {}

        val result = repository.loadNextPage(cursor = null)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val entity = captured.captured.single()
        assertThat(entity.conversationId).isEqualTo("convo-1")
        assertThat(entity.title).isEqualTo("Server Title")
    }

    @Test
    fun `loadNextPage stores the archived list's rows as archived when the server omits isArchived`() = runTest {
        coEvery { conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any()) } returns
            ConversationListResponse(conversations = listOf(Conversation(conversationId = "a")), nextCursor = null)
        val captured = slot<List<ConversationEntity>>()
        coEvery { conversationDao.upsertPreservingTags(account.value, capture(captured)) } answers {}

        repository.loadNextPage(cursor = null, isArchived = true)

        assertThat(captured.captured.single().isArchived).isTrue()
    }

    private suspend fun sortByOfFirstPage(isArchived: Boolean): String? {
        val sortBy = mutableListOf<String?>()
        coEvery {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), captureNullable(sortBy), any())
        } returns ConversationListResponse(conversations = emptyList(), nextCursor = null)
        repository.loadNextPage(cursor = null, isArchived = isArchived)
        return sortBy.single()
    }

    @Test
    fun `loadNextPage asks an rc2+ server for the archive in archive order`() = runTest {
        assertThat(sortByOfFirstPage(isArchived = true)).isEqualTo("archivedAt")
    }

    @Test
    fun `loadNextPage sends no archive sort to a server below rc2`() = runTest {
        detectedBackend.value = DetectedBackend("0.8.8-rc1", BackendBuildClass.RC)

        assertThat(sortByOfFirstPage(isArchived = true)).isNull()
    }

    @Test
    fun `loadNextPage sends no archive sort to an unplaceable server`() = runTest {
        detectedBackend.value = null

        assertThat(sortByOfFirstPage(isArchived = true)).isNull()
    }

    private suspend fun archivedIdsShown(): List<String?> {
        coEvery { conversationDao.observeArchivedForAccount(account.value) } returns
            flowOf(listOf(entity("by-archive-time", "[]")))
        coEvery { conversationDao.observeConversationsForAccount(account.value, true) } returns
            flowOf(listOf(entity("by-last-activity", "[]")))
        val result = repository.observeConversations(isArchived = true).first()
        return (result as Result.Success).data.map { it.conversationId }
    }

    @Test
    fun `the archived list is in archive order on an rc2+ server`() = runTest {
        assertThat(archivedIdsShown()).containsExactly("by-archive-time")
    }

    @Test
    fun `the archived list keeps last-activity order below rc2, where archiving bumps it`() = runTest {
        detectedBackend.value = DetectedBackend("0.8.7", BackendBuildClass.OFFICIAL)

        assertThat(archivedIdsShown()).containsExactly("by-last-activity")
    }

    @Test
    fun `the drawer list keeps the default sort`() = runTest {
        assertThat(sortByOfFirstPage(isArchived = false)).isNull()
    }

    @Test
    fun `getConversationsForTag asks for that tag and returns the page as the server sent it`() = runTest {
        val serverConvo = Conversation(conversationId = "convo-1", title = "Server Title")
        coEvery {
            conversationsApi.getConversations(cursor = "c1", limit = 40, tags = listOf("Work / Q3"))
        } returns ConversationListResponse(conversations = listOf(serverConvo), nextCursor = "c2")
        val captured = slot<List<ConversationEntity>>()
        coEvery { conversationDao.upsertPreservingTags(account.value, capture(captured)) } answers {}

        val result = repository.getConversationsForTag("Work / Q3", cursor = "c1", limit = 40)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val page = (result as Result.Success).data
        assertThat(page.conversations.map { it.conversationId }).containsExactly("convo-1")
        assertThat(page.nextCursor).isEqualTo("c2")
        // The list omits tags, so the cache write must be the one that keeps them.
        assertThat(captured.captured.single().conversationId).isEqualTo("convo-1")
        coVerify(exactly = 0) { conversationDao.upsert(any()) }
    }

    @Test
    fun `refreshConversation lets the server's tags replace the cached ones`() = runTest {
        // The single-conversation GET is the full document: a tag set on the web must land, and one
        // removed there must go, so the write must not be the tag-preserving upsert.
        coEvery { conversationsApi.getConversation("convo-1") } returns
            Conversation(conversationId = "convo-1", tags = listOf("web-only", SAVED_TAG, ""))
        val captured = slot<ConversationEntity>()
        coEvery { conversationDao.upsert(capture(captured)) } just Runs

        val result = repository.refreshConversation("convo-1", originAccount = null)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(captured.captured.tags).isEqualTo("""["web-only","Saved"]""")
        assertThat(captured.captured.accountId).isEqualTo(account.value)
        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<ConversationEntity>()) }
        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<List<ConversationEntity>>()) }
    }

    @Test
    fun `refreshConversation does not cache the server's projection of an unsaved first turn`() = runTest {
        val started = Instant.parse("2026-11-11T10:00:00Z")
        coEvery { conversationsApi.getConversation("convo-1") } returns Conversation(
            conversationId = "convo-1",
            title = "New Chat",
            createdAt = started,
            updatedAt = started,
            provisional = true,
        )

        val result = repository.refreshConversation("convo-1", originAccount = null)

        assertThat((result as Result.Success).data.title).isEqualTo("New Chat")
        coVerify(exactly = 0) { conversationDao.upsert(any<ConversationEntity>()) }
    }

    @Test
    fun `refreshConversation caches a saved conversation a proxy marked no-store`() = runTest {
        coEvery { conversationsApi.getConversation("convo-1") } returns Conversation(
            conversationId = "convo-1",
            title = "New Chat",
            createdAt = Instant.parse("2026-11-11T10:00:00Z"),
            updatedAt = Instant.parse("2026-11-11T10:00:05Z"),
            provisional = true,
        )

        repository.refreshConversation("convo-1", originAccount = null)

        coVerify(exactly = 1) { conversationDao.upsert(any<ConversationEntity>()) }
    }

    @Test
    fun `refreshConversation does not cache a record whose spec target the server couldn't resolve`() = runTest {
        coEvery { conversationsApi.getConversation("convo-1") } returns Conversation(
            conversationId = "convo-1",
            title = "Trip plan",
            targetResolutionFailed = true,
            provisional = true,
        )

        val result = repository.refreshConversation("convo-1", originAccount = null)

        assertThat((result as Result.Success).data.title).isEqualTo("Trip plan")
        coVerify(exactly = 0) { conversationDao.upsert(any<ConversationEntity>()) }
    }

    @Test
    fun `refreshConversationIfSaved reads an unsaved chat as null on a server that answers 204`() = runTest {
        detectedBackend.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        coEvery { conversationsApi.getConversationIfSaved("convo-1") } returns null

        val result = repository.refreshConversationIfSaved("convo-1", originAccount = null)

        assertThat((result as Result.Success).data).isNull()
        coVerify(exactly = 0) { conversationsApi.getConversation(any()) }
        coVerify(exactly = 0) { conversationDao.upsert(any<ConversationEntity>()) }
    }

    @Test
    fun `refreshConversationIfSaved keeps the plain read on an older server`() = runTest {
        coEvery { conversationsApi.getConversation("convo-1") } returns Conversation(conversationId = "convo-1", title = "Trip")

        val result = repository.refreshConversationIfSaved("convo-1", originAccount = null)

        assertThat((result as Result.Success).data?.title).isEqualTo("Trip")
        coVerify(exactly = 0) { conversationsApi.getConversationIfSaved(any()) }
        coVerify(exactly = 1) { conversationDao.upsert(any<ConversationEntity>()) }
    }

    @Test
    fun `archive marks the cached row archived`() = runTest {
        coEvery { conversationsApi.archive("convo-1", true) } returns
            Conversation(conversationId = "convo-1", isArchived = true)

        val result = repository.archive("convo-1", isArchived = true)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { conversationDao.updateArchived("convo-1", true, any(), account.value) }
        coVerify(exactly = 0) { conversationDao.deleteById(any(), any()) }
    }

    @Test
    fun `archive stamps the server's archivedAt`() = runTest {
        val archivedAt = Instant.fromEpochMilliseconds(1_760_000_000_000)
        coEvery { conversationsApi.archive("convo-1", true) } returns
            Conversation(conversationId = "convo-1", isArchived = true, archivedAt = archivedAt)

        repository.archive("convo-1", isArchived = true)

        coVerify(exactly = 1) {
            conversationDao.updateArchived("convo-1", true, archivedAt.toEpochMilliseconds(), account.value)
        }
    }

    @Test
    fun `unarchive clears the stamp`() = runTest {
        coEvery { conversationsApi.archive("convo-1", false) } returns
            Conversation(conversationId = "convo-1", isArchived = false)

        repository.archive("convo-1", isArchived = false)

        coVerify(exactly = 1) { conversationDao.updateArchived("convo-1", false, null, account.value) }
    }

    @Test
    fun `archiveAll stamps the bulk-archived rows`() = runTest {
        val before = Clock.System.now().toEpochMilliseconds()

        repository.archiveAll()

        coVerify(exactly = 1) { conversationDao.archiveAllForAccount(account.value, more(before - 1)) }
    }

    @Test
    fun `an archive that turns the chat temporary drops it from the cache`() = runTest {
        coEvery { conversationsApi.archive("convo-1", true) } returns
            Conversation(conversationId = "convo-1", isArchived = true, isTemporary = true)

        val result = repository.archive("convo-1", isArchived = true)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { conversationDao.deleteById("convo-1", account.value) }
        coVerify(exactly = 0) { conversationDao.updateArchived(any(), any(), any(), any()) }
    }

    @Test
    fun `a delete the server took refreshes tag counts and bumps the tag revision`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false
        coEvery { conversationsApi.deleteAllConversations() } returns false

        repository.delete("convo-1")
        coVerify(exactly = 1) { tagRepository.refreshTags() }
        assertThat(tagChanges.revision.value).isEqualTo(1L)

        repository.deleteAll()
        coVerify(exactly = 2) { tagRepository.refreshTags() }
        assertThat(tagChanges.revision.value).isEqualTo(2L)
    }

    @Test
    fun `only a delete that trashes files says so, with whether some are still moving`() = runTest {
        coEvery { conversationsApi.deleteConversation(any(), any()) } returns true
        coEvery { conversationsApi.deleteAllConversations(any()) } returns false
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.filesTrashed.collect(seen::add) }

        repository.delete("convo-1")
        assertThat(seen).isEmpty()

        repository.delete("convo-1", trashFiles = true)
        repository.deleteAll(trashFiles = true)
        assertThat(seen).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a failed tag refresh after a delete doesn't fail the delete`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false
        coEvery { tagRepository.refreshTags() } returns Result.Error(message = "Access denied")

        assertThat(repository.delete("convo-1")).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `a delete the server refused leaves tag counts alone`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } throws RuntimeException("offline")

        repository.delete("convo-1")

        coVerify(exactly = 0) { tagRepository.refreshTags() }
        assertThat(tagChanges.revision.value).isEqualTo(0L)
    }

    @Test
    fun `delete cascades to the conversation's cached messages`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false

        val result = repository.delete("convo-1")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        // Room has no FK cascade, so the row-only delete would strand the messages and let a bound
        // chat pane keep rendering the deleted thread. Both deletes must be account-scoped.
        coVerify(exactly = 1) { conversationDao.deleteById("convo-1", account.value) }
        coVerify(exactly = 1) { messageDao.deleteAllForConversation("convo-1", account.value) }
        coVerify(exactly = 1) { artifactDrafts.removeChat(account.value, "convo-1") }
    }

    @Test
    fun `delete still succeeds when the message cascade fails`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false
        // Server row + conversation row are already gone; a Room failure purging the cached
        // messages must not flip delete() to Error (that would suppress the drawer's navigate-off).
        coEvery { messageDao.deleteAllForConversation("convo-1", account.value) } throws RuntimeException("disk I/O")

        val result = repository.delete("convo-1")

        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `delete keeps local rows when no account is resolved`() = runTest {
        activeAccountProvider.clear() // Resolved(null) — currentAccountId() is null
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false

        repository.delete("convo-1")

        // Unresolved account: the by-PK local deletes can't be safely scoped, so neither runs.
        coVerify(exactly = 0) { conversationDao.deleteById(any(), any()) }
        coVerify(exactly = 0) { messageDao.deleteAllForConversation(any(), any()) }
    }

    @Test
    fun `a delete the server took bumps the share revision, since its shared links went with it`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } returns false
        coEvery { conversationsApi.deleteAllConversations() } returns false

        repository.delete("convo-1")
        assertThat(shareChanges.revision.value).isEqualTo(1L)

        repository.deleteAll()
        assertThat(shareChanges.revision.value).isEqualTo(2L)
    }

    @Test
    fun `a delete the server refused leaves the share revision alone`() = runTest {
        coEvery { conversationsApi.deleteConversation("convo-1") } throws RuntimeException("offline")
        coEvery { conversationsApi.deleteAllConversations() } throws RuntimeException("offline")

        assertThat(repository.delete("convo-1")).isInstanceOf(Result.Error::class.java)
        assertThat(repository.deleteAll()).isInstanceOf(Result.Error::class.java)

        assertThat(shareChanges.revision.value).isEqualTo(0L)
    }

    @Test
    fun `deleteAll also clears the account's cached messages and prefetch watermarks`() = runTest {
        coEvery { conversationsApi.deleteAllConversations() } returns false

        val result = repository.deleteAll()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        coVerify(exactly = 1) { messageDao.deleteAllForAccount(account.value) }
        coVerify(exactly = 1) { prefetchWatermarkDao.deleteAllForAccount(account.value) }
        coVerify(exactly = 1) { conversationDao.deleteAllForAccount(account.value) }
        coVerify(exactly = 1) { artifactDrafts.removeChat(account.value, conversationId = null) }
    }

    @Test
    fun `deleteAll purges messages through the search index when it has one`() = runTest {
        val maintenance = mockk<SearchIndexMaintenance>()
        coEvery { maintenance.purgeAccountMessages(account.value) } returns SearchIndexMaintenance.PurgePath.Rebuild
        coEvery { conversationsApi.deleteAllConversations() } returns false
        val indexed = ConversationRepositoryImpl(
            conversationsApi = conversationsApi,
            conversationDao = conversationDao,
            messageDao = messageDao,
            prefetchWatermarkDao = prefetchWatermarkDao,
            artifactDrafts = artifactDrafts,
            activeAccountProvider = activeAccountProvider,
            roster = roster,
            json = json,
            dispatcher = UnconfinedTestDispatcher(),
            searchIndexMaintenance = maintenance,
            shareChanges = shareChanges,
            tagRepository = tagRepository,
            tagChanges = tagChanges,
            configRepository = configRepository,
        )

        indexed.deleteAll()

        coVerify(exactly = 1) { maintenance.purgeAccountMessages(account.value) }
        coVerify(exactly = 0) { messageDao.deleteAllForAccount(any()) }
        coVerify(exactly = 1) { conversationDao.deleteAllForAccount(account.value) }
    }

    @Test
    fun `deleteAll keeps local rows when no account is resolved`() = runTest {
        activeAccountProvider.clear()
        coEvery { conversationsApi.deleteAllConversations() } returns false

        repository.deleteAll()

        coVerify(exactly = 0) { messageDao.deleteAllForAccount(any()) }
        coVerify(exactly = 0) { prefetchWatermarkDao.deleteAllForAccount(any()) }
        coVerify(exactly = 0) { conversationDao.deleteAllForAccount(any()) }
    }

    @Test
    fun `saveConversation delegates to upsertPreservingTags`() = runTest {
        val streamingConvo = Conversation(conversationId = "convo-1", title = "Updated mid-stream")

        val captured = slot<ConversationEntity>()
        coEvery { conversationDao.upsertPreservingTags(account.value, capture(captured)) } answers {}

        repository.saveConversation(streamingConvo, originAccount = null)

        assertThat(captured.captured.conversationId).isEqualTo("convo-1")
        assertThat(captured.captured.title).isEqualTo("Updated mid-stream")
    }

    @Test
    fun `saveConversation no-op for blank conversationId`() = runTest {
        val blank = Conversation(conversationId = "", title = "Blank")

        repository.saveConversation(blank, originAccount = null)

        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<ConversationEntity>()) }
    }

    @Test
    fun `saveConversation stamps the captured origin account, not the live active one`() = runTest {
        // The stream started under account A; the user has since switched so B is now active.
        val origin = AccountId("srv:origin-A")
        activeAccountProvider.set(AccountId("srv:active-B"))
        coEvery { roster.contains(origin.value) } returns true // A is still a known account
        val captured = slot<ConversationEntity>()
        coEvery { conversationDao.upsertPreservingTags(origin.value, capture(captured)) } answers {}

        repository.saveConversation(Conversation(conversationId = "c1", title = "A's reply"), originAccount = origin)

        // Row is attributed to A (the origin), never to the live active B.
        assertThat(captured.captured.accountId).isEqualTo(origin.value)
        coVerify(exactly = 0) { conversationDao.upsertPreservingTags("srv:active-B", any<ConversationEntity>()) }
    }

    @Test
    fun `saveConversation skips when the captured origin account was removed since capture`() = runTest {
        val origin = AccountId("srv:removed-A")
        coEvery { roster.contains(origin.value) } returns false // A was removed (logout / remove-account)

        repository.saveConversation(Conversation(conversationId = "c1", title = "orphan"), originAccount = origin)

        // Don't resurrect a removed account's purged rows.
        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<ConversationEntity>()) }
    }

    @Test
    fun `syncFavoritesFromServer adds SAVED_TAG to existing rows server reports as favorited`() = runTest {
        val serverConvo = Conversation(conversationId = "convo-1", title = "Cross-client fav")
        coEvery {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any())
        } returns ConversationListResponse(conversations = listOf(serverConvo), nextCursor = null)
        coEvery { conversationDao.getByIdForAccount("convo-1", account.value) } returns entity("convo-1", """["work"]""")
        coEvery { conversationDao.observeConversationsForAccount(account.value, false) } returns flowOf(emptyList())
        coEvery { conversationDao.updateTags(any(), any(), any(), any()) } just Runs

        repository.syncFavoritesFromServer()

        val tagsCaptor = slot<String>()
        coVerify(exactly = 1) {
            conversationDao.updateTags("convo-1", capture(tagsCaptor), any(), any())
        }
        assertThat(json.decodeFromString<List<String>>(tagsCaptor.captured))
            .containsExactly("work", SAVED_TAG).inOrder()
    }

    @Test
    fun `syncFavoritesFromServer removes SAVED_TAG from rows server no longer considers favorited`() = runTest {
        coEvery {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any())
        } returns ConversationListResponse(conversations = emptyList(), nextCursor = null)
        val staleFav = entity("convo-stale", """["work","Saved"]""")
        coEvery { conversationDao.observeConversationsForAccount(account.value, false) } returns flowOf(listOf(staleFav))
        coEvery { conversationDao.updateTags(any(), any(), any(), any()) } just Runs

        repository.syncFavoritesFromServer()

        val tagsCaptor = slot<String>()
        coVerify(exactly = 1) {
            conversationDao.updateTags("convo-stale", capture(tagsCaptor), any(), any())
        }
        assertThat(json.decodeFromString<List<String>>(tagsCaptor.captured))
            .containsExactly("work")
    }

    @Test
    fun `syncFavoritesFromServer upserts missing conversations with SAVED_TAG preset`() = runTest {
        val serverConvo = Conversation(conversationId = "convo-new", title = "From web")
        coEvery {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any())
        } returns ConversationListResponse(conversations = listOf(serverConvo), nextCursor = null)
        coEvery { conversationDao.getByIdForAccount("convo-new", account.value) } returns null
        coEvery { conversationDao.observeConversationsForAccount(account.value, false) } returns flowOf(emptyList())

        val upsertCaptor = slot<ConversationEntity>()
        coEvery { conversationDao.upsert(capture(upsertCaptor)) } answers {}

        repository.syncFavoritesFromServer()

        assertThat(upsertCaptor.captured.conversationId).isEqualTo("convo-new")
        assertThat(json.decodeFromString<List<String>>(upsertCaptor.captured.tags))
            .containsExactly(SAVED_TAG)
    }

    @Test
    fun `syncFavoritesFromServer paginates through multiple pages`() = runTest {
        val page1 = ConversationListResponse(
            conversations = listOf(Conversation(conversationId = "c1")),
            nextCursor = "cursor-2",
        )
        val page2 = ConversationListResponse(
            conversations = listOf(Conversation(conversationId = "c2")),
            nextCursor = null,
        )
        coEvery {
            conversationsApi.getConversations(null, any(), any(), any(), any(), any(), any())
        } returns page1
        coEvery {
            conversationsApi.getConversations("cursor-2", any(), any(), any(), any(), any(), any())
        } returns page2
        coEvery { conversationDao.getByIdForAccount(any(), any()) } returns null
        coEvery { conversationDao.observeConversationsForAccount(account.value, false) } returns flowOf(emptyList())
        coEvery { conversationDao.upsert(any()) } answers {}

        repository.syncFavoritesFromServer()

        coVerify(exactly = 1) {
            conversationsApi.getConversations(null, any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 1) {
            conversationsApi.getConversations("cursor-2", any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 2) { conversationDao.upsert(any()) }
    }

    @Test
    fun `syncFavoritesFromServer writes nothing from a page that returns after an account switch`() = runTest {
        coEvery {
            conversationsApi.getConversations(null, any(), any(), any(), any(), any(), any())
        } returns ConversationListResponse(conversations = listOf(Conversation(conversationId = "c1")), nextCursor = "cursor-2")
        // Page 2 was sent as the next account, so it lists that account's favorites.
        coEvery {
            conversationsApi.getConversations("cursor-2", any(), any(), any(), any(), any(), any())
        } coAnswers {
            activeAccountProvider.set(AccountId("srv:other"))
            ConversationListResponse(conversations = listOf(Conversation(conversationId = "c2")), nextCursor = null)
        }
        coEvery { conversationDao.getByIdForAccount(any(), any()) } returns null
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("c-saved", """["Saved"]""")))

        repository.syncFavoritesFromServer()

        coVerify(exactly = 0) { conversationDao.upsert(match { it.conversationId == "c2" }) }
        coVerify(exactly = 0) { conversationDao.updateTags(any(), any(), any(), any()) }
    }

    @Test
    fun `syncFavoritesFromServer no-op when local and server match`() = runTest {
        val serverConvo = Conversation(conversationId = "convo-1")
        coEvery {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any())
        } returns ConversationListResponse(conversations = listOf(serverConvo), nextCursor = null)
        coEvery { conversationDao.getByIdForAccount("convo-1", account.value) } returns entity("convo-1", """["Saved"]""")
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("convo-1", """["Saved"]""")))

        repository.syncFavoritesFromServer()

        coVerify(exactly = 0) { conversationDao.updateTags(any(), any(), any(), any()) }
        coVerify(exactly = 0) { conversationDao.upsert(any()) }
    }

    private suspend fun MockKMatcherScope.pinnedPage(cursor: String?) = conversationsApi.getConversations(
        cursor = cursor,
        limit = 100,
        isArchived = any(),
        tags = any(),
        search = any(),
        sortBy = any(),
        sortDirection = any(),
        projectId = any(),
        filters = any(),
        pinned = true,
    )

    @Test
    fun `syncPinnedFromServer caches pins the list pages never reached`() = runTest {
        coEvery { pinnedPage(null) } returns ConversationListResponse(
            conversations = listOf(Conversation(conversationId = "old", pinned = true)),
            nextCursor = null,
        )
        coEvery { conversationDao.observeConversationsForAccount(account.value, false) } returns flowOf(emptyList())

        repository.syncPinnedFromServer()

        coVerify(exactly = 1) {
            conversationDao.upsertPreservingTags(
                account.value,
                match<List<ConversationEntity>> {
                    it.single().conversationId == "old" && it.single().pinned && it.single().accountId == account.value
                },
            )
        }
    }

    @Test
    fun `syncPinnedFromServer unpins rows the server no longer lists as pinned`() = runTest {
        coEvery { pinnedPage(null) } returns ConversationListResponse(conversations = emptyList(), nextCursor = null)
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("stale", "[]").copy(pinned = true), entity("plain", "[]")))

        repository.syncPinnedFromServer()

        coVerify(exactly = 1) { conversationDao.updatePinned("stale", false, account.value) }
        coVerify(exactly = 0) { conversationDao.updatePinned("plain", any(), any()) }
    }

    @Test
    fun `syncPinnedFromServer paginates with limit 100`() = runTest {
        coEvery { pinnedPage(null) } returns ConversationListResponse(
            conversations = listOf(Conversation(conversationId = "p1", pinned = true)),
            nextCursor = "cursor-2",
        )
        coEvery { pinnedPage("cursor-2") } returns ConversationListResponse(
            conversations = listOf(Conversation(conversationId = "p2", pinned = true)),
            nextCursor = null,
        )
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("p2", "[]").copy(pinned = true)))

        repository.syncPinnedFromServer()

        coVerify(exactly = 1) { pinnedPage(null) }
        coVerify(exactly = 1) { pinnedPage("cursor-2") }
        coVerify(exactly = 0) { conversationDao.updatePinned(any(), any(), any()) }
    }

    @Test
    fun `syncPinnedFromServer writes nothing from a page that returns after an account switch`() = runTest {
        coEvery { pinnedPage(null) } coAnswers {
            activeAccountProvider.set(AccountId("srv:other"))
            ConversationListResponse(conversations = listOf(Conversation(conversationId = "p1", pinned = true)), nextCursor = null)
        }
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("local-pin", "[]").copy(pinned = true)))

        repository.syncPinnedFromServer()

        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<List<ConversationEntity>>()) }
        coVerify(exactly = 0) { conversationDao.updatePinned(any(), any(), any()) }
    }

    @Test
    fun `syncPinnedFromServer sends nothing to a server tagged below rc2`() = runTest {
        detectedBackend.value = DetectedBackend("0.8.8-rc1", BackendBuildClass.RC)

        repository.syncPinnedFromServer()

        coVerify(exactly = 0) {
            conversationsApi.getConversations(any(), any(), any(), any(), any(), any(), any(), any(), any(), true)
        }
        coVerify(exactly = 0) { conversationDao.updatePinned(any(), any(), any()) }
    }

    @Test
    fun `syncPinnedFromServer stops on a server that ignored the pinned filter`() = runTest {
        detectedBackend.value = null
        coEvery { pinnedPage(null) } returns ConversationListResponse(
            conversations = listOf(
                Conversation(conversationId = "p1", pinned = true),
                Conversation(conversationId = "u1", pinned = false),
            ),
            nextCursor = "cursor-2",
        )
        coEvery {
            conversationDao.observeConversationsForAccount(account.value, false)
        } returns flowOf(listOf(entity("local-pin", "[]").copy(pinned = true)))

        repository.syncPinnedFromServer()

        coVerify(exactly = 1) { pinnedPage(null) }
        coVerify(exactly = 0) { pinnedPage("cursor-2") }
        coVerify(exactly = 0) { conversationDao.upsertPreservingTags(any(), any<List<ConversationEntity>>()) }
        coVerify(exactly = 0) { conversationDao.updatePinned(any(), any(), any()) }
    }

    @Test
    fun `an import holding tool-call previews is refused before it is sent`() = runTest {
        val file = """{"conversation":{"conversationId":"c"},"messages":[{"messageId":"m","content":[
            {"type":"tool_call","tool_call":{"id":"t","output":"head","outputTruncated":true,"outputLength":900}}]}]}"""

        val result = repository.importConversations(file.encodeToByteArray(), "export.json", "application/json")

        assertThat((result as Result.Error).exception).isInstanceOf(ToolCallPreviewImportException::class.java)
        coVerify(exactly = 0) { conversationsApi.importConversations(any(), any(), any()) }
    }

    @Test
    fun `an import without previews goes to the server`() = runTest {
        coEvery { conversationsApi.importConversations(any(), any(), any()) } returns ConversationImportSummary(imported = 1, failed = 0)
        val file = """{"conversation":{"conversationId":"c"},"messages":[{"messageId":"m","content":[
            {"type":"tool_call","tool_call":{"id":"t","output":"whole"}}]}]}"""

        repository.importConversations(file.encodeToByteArray(), "export.json", "application/json")

        coVerify(exactly = 1) { conversationsApi.importConversations(any(), any(), any()) }
    }
}
