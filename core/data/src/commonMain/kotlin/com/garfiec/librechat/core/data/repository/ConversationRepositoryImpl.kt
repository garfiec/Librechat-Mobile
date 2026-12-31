package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.identity.flatMapAccountOrEmpty
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.dao.ConversationDao
import com.garfiec.librechat.core.data.db.dao.MessageDao
import com.garfiec.librechat.core.data.db.dao.PrefetchWatermarkDao
import com.garfiec.librechat.core.data.db.dao.withReadStateOf
import com.garfiec.librechat.core.data.mapper.toEntity
import com.garfiec.librechat.core.data.mapper.toModel
import com.garfiec.librechat.core.data.mapper.toModels
import com.garfiec.librechat.core.data.search.SearchIndexMaintenance
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.ConversationImportJob
import com.garfiec.librechat.core.model.ConversationImportSummary
import com.garfiec.librechat.core.model.ConversationListFilters
import com.garfiec.librechat.core.model.ConversationPage
import com.garfiec.librechat.core.model.SAVED_TAG
import com.garfiec.librechat.core.model.content.containsToolCallPreviewMarkers
import com.garfiec.librechat.core.model.request.ForkConversationRequest
import com.garfiec.librechat.core.model.response.ForkConversationResponse
import com.garfiec.librechat.core.network.api.ConversationsApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.time.Clock
import kotlin.time.Instant

@Suppress("LongParameterList", "TooManyFunctions") // debt: constructor dependencies; 31 functions
class ConversationRepositoryImpl(
    private val conversationsApi: ConversationsApi,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val prefetchWatermarkDao: PrefetchWatermarkDao,
    private val artifactDrafts: ArtifactDraftRepository,
    private val activeAccountProvider: ActiveAccountProvider,
    private val roster: AccountRoster,
    private val json: Json,
    private val dispatcher: CoroutineDispatcher,
    private val searchIndexMaintenance: SearchIndexMaintenance? = null,
    // The server deletes a conversation's shared links with it, so the Shared chats page and the
    // chat menu's "Link active" cue must hear about every delete, from any surface.
    private val shareChanges: ShareChangeSignal,
    // A deleted chat leaves its tags' counts one lower server-side; the cached counts must follow,
    // and a bookmark's chat list must drop it.
    private val tagRepository: TagRepository,
    private val tagChanges: TagChangeSignal,
    private val configRepository: ConfigRepository,
) : ConversationRepository {

    // toModels() decodes each row's tags JSON and formats two timestamps, so the whole cached list
    // is remapped on every Room emission (a rename/pin/delete re-emits). flowOn keeps that off the
    // collector's thread — all three collectors observe from the main dispatcher.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeConversations(isArchived: Boolean): Flow<Result<List<Conversation>>> =
        activeAccountProvider.flatMapAccountOrEmpty(Result.Success(emptyList())) { account ->
            val rows = if (isArchived) {
                // Below rc2 there is no archivedAt and archiving bumps updatedAt, which is then archive
                // order and the order the server pages by.
                configRepository.detectedBackend.map(::supportsArchiveSort).distinctUntilChanged()
                    .flatMapLatest { byArchiveTime ->
                        if (byArchiveTime) {
                            conversationDao.observeArchivedForAccount(account.value)
                        } else {
                            conversationDao.observeConversationsForAccount(account.value, isArchived = true)
                        }
                    }
            } else {
                conversationDao.observeConversationsForAccount(account.value, isArchived = false)
            }
            rows.map { entities -> Result.Success(entities.toModels()) as Result<List<Conversation>> }
        }.flowOn(dispatcher)

    override suspend fun loadNextPage(
        cursor: String?,
        tags: List<String>?,
        search: String?,
        sortBy: String?,
        sortDirection: String?,
        isArchived: Boolean,
    ): Result<String?> {
        return safeApiCall {
            // Capture identity before the network suspend so an in-flight account switch can't
            // mis-attribute these rows; skip the cache write entirely when unresolved (warming /
            // logged out) rather than stamping a null orphan.
            val accountId = activeAccountProvider.currentAccountId()?.value
            val response = conversationsApi.getConversations(
                cursor = cursor,
                isArchived = isArchived,
                tags = tags,
                search = search,
                sortBy = sortBy
                    ?: ARCHIVE_SORT.takeIf { isArchived && supportsArchiveSort(configRepository.detectedBackend.value) },
                sortDirection = sortDirection,
            )
            if (accountId != null) {
                // The list omits isArchived before v0.8.8-rc3; the server filters by the requested
                // variant, so stamp it.
                conversationDao.upsertPreservingTags(
                    accountId,
                    response.conversations.map { it.toEntity().copy(accountId = accountId, isArchived = isArchived) },
                )
            }
            response.nextCursor
        }
    }

    override suspend fun getConversationsForProject(
        projectId: String,
        cursor: String?,
        limit: Int,
        sortBy: String?,
        sortDirection: String?,
    ): Result<ConversationPage> {
        return safeApiCall {
            // Capture identity before the network suspend so an in-flight account switch can't
            // mis-attribute these rows; skip the cache write entirely when unresolved rather than
            // stamping a null orphan the account-filtered reads can't see and the reconciler reaps.
            val accountId = activeAccountProvider.currentAccountId()?.value
            val response = conversationsApi.getConversations(
                cursor = cursor,
                limit = limit,
                projectId = projectId,
                sortBy = sortBy,
                sortDirection = sortDirection,
            )
            // Warm the cache (these are real conversations, and the upsert keeps each row's
            // chatProjectId fresh for the drawer move-picker), but return the page directly:
            // the project-filtered LIST view is network-direct by design, not a Room query.
            if (accountId != null) {
                conversationDao.upsertPreservingTags(
                    accountId,
                    response.conversations.map { it.toEntity().copy(accountId = accountId) },
                )
            }
            ConversationPage(
                conversations = response.conversations,
                nextCursor = response.nextCursor,
            )
        }
    }

    override suspend fun getConversationsForTag(
        tag: String,
        cursor: String?,
        limit: Int,
    ): Result<ConversationPage> {
        return safeApiCall {
            // Captured before the network suspend, as in getConversationsForProject.
            val accountId = activeAccountProvider.currentAccountId()?.value
            val response = conversationsApi.getConversations(
                cursor = cursor,
                limit = limit,
                tags = listOf(tag),
            )
            // The list omits tags: the preserving upsert keeps what the cache knows of them.
            if (accountId != null) {
                conversationDao.upsertPreservingTags(
                    accountId,
                    response.conversations.map { it.toEntity().copy(accountId = accountId) },
                )
            }
            ConversationPage(
                conversations = response.conversations,
                nextCursor = response.nextCursor,
            )
        }
    }

    override suspend fun getConversation(id: String, originAccount: AccountId?): Result<Conversation> {
        val account = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
        val cached = account?.let { conversationDao.getByIdForAccount(id, it) }
        if (cached != null) return Result.Success(cached.toModel())
        return refreshConversation(id, originAccount)
    }

    override suspend fun refreshConversation(id: String, originAccount: AccountId?): Result<Conversation> =
        when (val result = refresh(id, originAccount, ifSaved = false)) {
            is Result.Success -> Result.Success(checkNotNull(result.data))
            is Result.Error -> result
            is Result.Loading -> result
        }

    override suspend fun refreshConversationIfSaved(id: String, originAccount: AccountId?): Result<Conversation?> =
        refresh(id, originAccount, ifSaved = supportsMissingEmpty(configRepository.detectedBackend.value))

    private suspend fun refresh(id: String, originAccount: AccountId?, ifSaved: Boolean): Result<Conversation?> {
        // Origin-capture: this finalize may land after a switch. When the origin account is no longer
        // live, skip the network refresh (the GET rides the LIVE snapshot and would carry this id to
        // the new account's server) and serve the cached copy — a routine post-switch skip, not a bug.
        if (!originTransportAllowed(originAccount, activeAccountProvider)) {
            val account = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
            val cached = account?.let { conversationDao.getByIdForAccount(id, it)?.toModel() }
            return cached?.let { Result.Success(it) }
                ?: Result.Error(IllegalStateException("Skipped refresh for a non-active account's conversation"))
        }
        return safeApiCall {
            val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
            val conversation = if (ifSaved) {
                conversationsApi.getConversationIfSaved(id) ?: return@safeApiCall null
            } else {
                conversationsApi.getConversation(id)
            }
            if (accountId != null && !conversation.isUnsavedProjection && conversation.targetResolutionFailed != true) {
                // The single-conversation GET is the full document, tags included: the server's tags
                // win over the cached ones. Only the list paths, which omit tags, preserve them.
                val tags = conversation.tags.filter { it.isNotBlank() }
                val entity = conversation.copy(tags = tags).toEntity().copy(accountId = accountId)
                val existing = conversationDao.getByIdForAccount(id, accountId)
                conversationDao.upsert(existing?.let(entity::withReadStateOf) ?: entity)
            }
            conversation
        }
    }

    override suspend fun updateTitle(id: String, title: String): Result<Conversation> {
        return apiCallCatching({
            // Capture identity before the network suspend; skip the local cache update when unresolved
            // rather than running an account-blind by-PK write.
            val accountId = activeAccountProvider.currentAccountId()?.value
            val updated = conversationsApi.updateTitle(id, title)
            if (accountId != null) {
                conversationDao.updateTitle(id, title, Clock.System.now().toEpochMilliseconds(), accountId)
            }
            Result.Success(updated)
        }) { e ->
            // v0.8.9-rc1's rename handler names its refusals; the 409 is retryable.
            renameRefusalOf(e)?.let { Result.Error(RenameRefusedException(it, e), kind = FailureKind.Server) }
                ?: e.toSafeError()
        }
    }

    override suspend fun generateTitle(conversationId: String, originAccount: AccountId?): Result<String> {
        // Origin-capture: the gen_title long-poll returns minutes later, possibly post-switch — stamp
        // the account that started the send, not the live active one. The POST rides the LIVE snapshot,
        // so it must not fire once the origin is no longer active (it would carry this conversation id
        // to the new account's server under its bearer). A benign skip, not a thrown invariant.
        if (!originTransportAllowed(originAccount, activeAccountProvider)) {
            return Result.Error(
                IllegalStateException("Skipped title generation for a non-active account's conversation"),
            )
        }
        return safeApiCall {
            val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster)
            val response = conversationsApi.generateTitle(conversationId)
            if (accountId != null) {
                conversationDao.updateTitle(conversationId, response.title, Clock.System.now().toEpochMilliseconds(), accountId)
            }
            response.title
        }
    }

    override suspend fun archive(id: String, isArchived: Boolean): Result<Conversation> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            val updated = conversationsApi.archive(id, isArchived)
            if (accountId != null) {
                // All-data retention can turn the chat temporary on archive; the server lists no
                // temporary chat, archived or not, so neither may the cache.
                if (updated.isTemporary == true) {
                    conversationDao.deleteById(id, accountId)
                } else {
                    val archivedAt = if (isArchived) {
                        (updated.archivedAt ?: Clock.System.now()).toEpochMilliseconds()
                    } else {
                        null
                    }
                    conversationDao.updateArchived(id, isArchived, archivedAt, accountId)
                }
            }
            updated
        }
    }

    override suspend fun pin(id: String, pinned: Boolean): Result<Conversation> {
        return safeApiCall {
            // Capture identity before the network suspend; skip the local cache update when unresolved
            // rather than running an account-blind by-PK write.
            val accountId = activeAccountProvider.currentAccountId()?.value
            val updated = conversationsApi.pin(id, pinned)
            if (accountId != null) {
                conversationDao.updatePinned(id, pinned, accountId)
            }
            updated
        }
    }

    private val _filesTrashed =
        MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val filesTrashed: SharedFlow<Boolean> = _filesTrashed.asSharedFlow()

    override suspend fun delete(id: String, trashFiles: Boolean): Result<Unit> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            val filesPending = conversationsApi.deleteConversation(id, trashFiles)
            if (trashFiles) _filesTrashed.tryEmit(filesPending)
            shareChanges.bump()
            // The local delete must be account-scoped, so it can't run while unresolved. The server row
            // is already gone, so the stale local row lingers in the list until a resolved-account wipe;
            // log it. In practice a delete is a foreground action where the account is resolved.
            if (accountId != null) {
                conversationDao.deleteById(id, accountId)
                // Cascade the cached messages too. MessageEntity has no FK to the conversation, so the
                // row-only delete would strand this convo's messages in Room — and any chat pane still
                // bound to [id] (deleted from a surface that doesn't navigate off it) keeps rendering
                // them via observeMessages. Best-effort: the server row is already gone, so a Room
                // failure here must NOT flip delete() to Result.Error (that would suppress the drawer's
                // navigate-off and surface a spurious "failed to delete"). A lingering message cache is
                // harmless — the pane navigates away, and it's cleared on the next sync/account wipe.
                suspendRunCatching { messageDao.deleteAllForConversation(id, accountId) }
                    .onFailure { Logger.w(it) { "Deleted $id but failed to purge its cached messages" } }
                suspendRunCatching { artifactDrafts.removeChat(accountId, id) }
                    .onFailure { Logger.w(it) { "Deleted $id but failed to remove its artifact drafts" } }
            } else {
                Logger.w { "Server-deleted $id but kept local row: no resolved account to scope the delete" }
            }
            refreshTagCountsAfterDelete()
        }
    }

    override suspend fun forkConversation(
        conversationId: String,
        messageId: String,
        option: String?,
        splitAtTarget: Boolean?,
        latestMessageId: String?,
        excludeFiles: Boolean?,
    ): Result<ForkConversationResponse> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            val response = conversationsApi.forkConversation(
                ForkConversationRequest(
                    conversationId = conversationId,
                    messageId = messageId,
                    option = option,
                    splitAtTarget = splitAtTarget,
                    latestMessageId = latestMessageId,
                    excludeFiles = excludeFiles,
                ),
            )
            cacheOwned(accountId, response.conversation)
            response
        }
    }

    override suspend fun duplicateConversation(
        conversationId: String,
        title: String?,
    ): Result<Conversation> {
        return safeApiCall {
            val accountId = activeAccountProvider.currentAccountId()?.value
            val duplicated = conversationsApi.duplicateConversation(conversationId, title)
            cacheOwned(accountId, duplicated)
            duplicated
        }
    }

    override suspend fun importConversations(
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): Result<ConversationImportSummary> {
        if (holdsToolCallPreviews(bytes, mimeType)) return Result.Error(ToolCallPreviewImportException())
        return safeApiCall { conversationsApi.importConversations(bytes, filename, mimeType) }
    }

    override suspend fun startImportJob(bytes: ByteArray, filename: String, mimeType: String): Result<ConversationImportJob> {
        if (holdsToolCallPreviews(bytes, mimeType)) return Result.Error(ToolCallPreviewImportException())
        return safeApiCall { conversationsApi.startImportJob(bytes, filename, mimeType) }
    }

    override suspend fun getImportJob(): Result<ConversationImportJob?> =
        safeApiCall { conversationsApi.getImportJob().job }

    override suspend fun updateImportJob(id: String, action: String): Result<ConversationImportJob?> =
        safeApiCall { conversationsApi.updateImportJob(id, action).job }

    /**
     * The import routes have no preview guard: a file holding shortened tool output would be stored
     * shortened for good. Only JSON is read; a ZIP or a file that isn't JSON is the server's to refuse.
     */
    private suspend fun holdsToolCallPreviews(bytes: ByteArray, mimeType: String): Boolean {
        if (!mimeType.contains("json", ignoreCase = true)) return false
        return withContext(dispatcher) {
            suspendRunCatching { json.parseToJsonElement(bytes.decodeToString()).containsToolCallPreviewMarkers() }
                .getOrDefault(false)
        }
    }

    override suspend fun deleteAll(trashFiles: Boolean): Result<Unit> {
        // Scope the local wipe to the active account: an unscoped DELETE would also destroy another
        // account's cached conversations if their rows coexist (e.g. a prior user who never logged out).
        val accountId = activeAccountProvider.currentAccountId()?.value
        return safeApiCall {
            val filesPending = conversationsApi.deleteAllConversations(trashFiles)
            if (trashFiles) _filesTrashed.tryEmit(filesPending)
            shareChanges.bump()
            if (accountId != null) {
                // The same set AccountDataPurger clears, minus the account-level rows (message and library
                // drafts, tags) the server call never touched. Messages have no FK to their conversation, so a
                // conversation-only wipe would strand every cached message (still searchable, still
                // counted); a watermark outliving its rows reads as "already warm", so the
                // prefetcher would never re-fetch a conversation restored from an import.
                searchIndexMaintenance?.purgeAccountMessages(accountId) ?: messageDao.deleteAllForAccount(accountId)
                prefetchWatermarkDao.deleteAllForAccount(accountId)
                conversationDao.deleteAllForAccount(accountId)
                artifactDrafts.removeChat(accountId, conversationId = null)
            }
            refreshTagCountsAfterDelete()
        }
    }

    override suspend fun archiveAll(): Result<Int> {
        // Scoped like deleteAll: an unscoped local update would also archive a coexisting
        // account's cached rows, which the server call never touched.
        val accountId = activeAccountProvider.currentAccountId()?.value
        return safeApiCall {
            val response = conversationsApi.archiveAll()
            if (accountId != null) {
                conversationDao.archiveAllForAccount(accountId, Clock.System.now().toEpochMilliseconds())
            }
            response.archivedCount
        }
    }

    override suspend fun saveConversation(conversation: Conversation, originAccount: AccountId?) {
        val id = conversation.conversationId ?: return
        if (id.isBlank()) return
        // Origin-capture: the final-event save lands after the stream, possibly post-switch — stamp
        // the originating account, and skip when unresolved or removed-since-capture.
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return
        conversationDao.upsertPreservingTags(accountId, conversation.toEntity().copy(accountId = accountId))
    }

    override suspend fun getConversationsFiltered(
        filters: ConversationListFilters,
        cursor: String?,
        search: String?,
        limit: Int,
    ): Result<ConversationPage> = safeApiCall {
        val response = conversationsApi.getConversations(
            cursor = cursor,
            limit = limit,
            search = search?.takeIf { it.isNotBlank() },
            filters = filters,
        )
        ConversationPage(conversations = response.conversations, nextCursor = response.nextCursor)
    }

    override fun observeConversation(id: String): Flow<Conversation?> =
        activeAccountProvider.flatMapAccountOrEmpty(null) { account ->
            conversationDao.observeByIdForAccount(id, account.value).map { it?.toModel() }
        }.flowOn(dispatcher)

    override suspend fun fetchConversationUncached(id: String): Result<Conversation> =
        safeApiCall { conversationsApi.getConversation(id) }

    override suspend fun markSeen(id: String, lastResponseAt: Instant): Result<Boolean> {
        // Captured before the network suspend, so a switch mid-request can't write another account's row.
        val accountId = activeAccountProvider.currentAccountId()?.value
        val result = safeApiCall {
            val response = conversationsApi.markSeen(id, lastResponseAt.toString())
            if (response.modified && accountId != null) {
                // Never earlier than the reply acknowledged, as the server stamps it.
                val now = Clock.System.now()
                val seenAt = if (lastResponseAt > now) lastResponseAt else now
                conversationDao.markSeen(id, seenAt.toEpochMilliseconds(), accountId)
            }
            response.modified
        }
        if (result is Result.Success && !result.data) refreshConversation(id, originAccount = null)
        return result
    }

    override suspend fun stampReply(conversation: Conversation, originAccount: AccountId?) {
        val id = conversation.conversationId?.takeIf { it.isNotBlank() } ?: return
        val stamp = conversation.lastResponseAt ?: return
        val accountId = resolveWriteAccountId(originAccount, activeAccountProvider, roster) ?: return
        withContext(dispatcher) {
            conversationDao.stampReply(id, stamp.toEpochMilliseconds(), conversation.lastResponseMessageId, accountId)
        }
    }

    override suspend fun markUnread(id: String): Result<Unit> = safeApiCall {
        val accountId = activeAccountProvider.currentAccountId()?.value
        val response = conversationsApi.markUnread(id)
        if (accountId != null) {
            conversationDao.markUnread(
                id = id,
                lastResponseAt = response.lastResponseAt?.toEpochMilliseconds(),
                lastResponseMessageId = response.lastResponseMessageId,
                lastResponseIsManual = response.lastResponseIsManual,
                isMarkedUnread = response.isMarkedUnread ?: true,
                accountId = accountId,
            )
        }
    }

    private suspend fun updateConversationTagsLocal(id: String, tags: List<String>) {
        // Local-only tag write; skip when unresolved rather than running an account-blind by-PK update.
        // Unlike the server-backed writes there is no remote copy to recover from, so a drop loses the
        // edit outright — log it. In practice the account is resolved during active use; an unresolved
        // window here only happens mid warming / soft-expiry re-auth.
        val accountId = activeAccountProvider.currentAccountId()?.value ?: run {
            Logger.w { "Dropping local tag update for $id: no resolved account" }
            return
        }
        conversationDao.updateTags(id, encodeTags(tags), Clock.System.now().toEpochMilliseconds(), accountId)
    }

    // Reconciles SAVED_TAG attachment between the local Room cache and server by
    // paginating `GET /api/convos?tags=Saved`. Needed because upstream's
    // getConvosByCursor projection omits `tags`, so the main conversation list
    // endpoint can't deliver cross-client favorite changes. Only the reserved
    // SAVED_TAG is synced; other user-created tags aren't fetched here. Known
    // gap: the stale-removal pass below only scans non-archived rows, so a
    // conversation that was archived while favorited and later unfavorited
    // elsewhere will keep its local SAVED_TAG until the user unarchives it.
    override suspend fun syncFavoritesFromServer(): Result<Unit> = safeApiCall {
        val account = activeAccountProvider.currentAccountId() ?: return@safeApiCall
        val serverFavoriteIds = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val response = conversationsApi.getConversations(
                cursor = cursor,
                tags = listOf(SAVED_TAG),
            )
            // A page answered after a switch lists the next account's favorites; skip the strip pass too.
            if (activeAccountProvider.currentAccountId() != account) return@safeApiCall
            for (convo in response.conversations) {
                val id = convo.conversationId ?: continue
                serverFavoriteIds.add(id)
                val existing = conversationDao.getByIdForAccount(id, account.value)
                if (existing == null) {
                    conversationDao.upsert(
                        convo.toEntity()
                            .copy(tags = encodeTags(listOf(SAVED_TAG)), accountId = account.value),
                    )
                } else {
                    val currentTags = existing.toModel().tags
                    if (SAVED_TAG !in currentTags) {
                        updateConversationTagsLocal(id, currentTags + SAVED_TAG)
                    }
                }
            }
            cursor = response.nextCursor
        } while (cursor != null)

        val localEntities = conversationDao.observeConversationsForAccount(account.value, isArchived = false).first()
        for (entity in localEntities) {
            val currentTags = entity.toModel().tags
            if (SAVED_TAG in currentTags && entity.conversationId !in serverFavoriteIds) {
                updateConversationTagsLocal(
                    entity.conversationId,
                    currentTags.filterNot { it == SAVED_TAG },
                )
            }
        }
    }

    // The list pages are ordered by updatedAt and pinning doesn't touch it, so an old pin or an unpin made
    // elsewhere reaches the cache only through this drain. An UNKNOWN server is asked: one that ignores
    // `pinned` lists unpinned rows, and the drain stops there before any write from that page or a prune.
    override suspend fun syncPinnedFromServer(): Result<Unit> = safeApiCall {
        val support = BackendVersion.featureSupport(
            configRepository.detectedBackend.value,
            minVersion = PINNED_FILTER_MIN_VERSION,
            landedDate = PINNED_FILTER_LANDED_DATE,
        )
        if (support.isRuledOut) return@safeApiCall
        val account = activeAccountProvider.currentAccountId() ?: return@safeApiCall
        val serverPinnedIds = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val response = conversationsApi.getConversations(cursor = cursor, limit = PINNED_PAGE_SIZE, pinned = true)
            if (activeAccountProvider.currentAccountId() != account) return@safeApiCall
            if (response.conversations.any { it.pinned != true }) return@safeApiCall
            conversationDao.upsertPreservingTags(
                account.value,
                response.conversations.map { it.toEntity().copy(accountId = account.value) },
            )
            response.conversations.mapNotNullTo(serverPinnedIds) { it.conversationId }
            cursor = response.nextCursor
        } while (cursor != null)

        conversationDao.observeConversationsForAccount(account.value, isArchived = false).first()
            .filter { it.pinned && it.conversationId !in serverPinnedIds }
            .forEach { conversationDao.updatePinned(it.conversationId, false, account.value) }
    }

    // Best-effort, like the message purge: the server delete already happened, so a failed tag refresh
    // must not flip delete() to an error; the counts catch up on the next refresh. refreshTags returns
    // its failure rather than throwing, and a 403 (bookmarks not permitted) lands there too. The
    // revision bump makes every bookmark surface reload.
    private suspend fun refreshTagCountsAfterDelete() {
        if (tagRepository.refreshTags() is Result.Error) {
            Logger.w { "Deleted a conversation but failed to refresh tag counts" }
        }
        tagChanges.bump()
    }

    // Stamps + caches a single server-returned conversation for the account captured at request time.
    // Skips when no account is resolved (warming / logged out → never write a null orphan) or the
    // server returned no conversationId.
    private suspend fun cacheOwned(accountId: String?, conversation: Conversation) {
        if (accountId != null && conversation.conversationId != null) {
            conversationDao.upsert(conversation.toEntity().copy(accountId = accountId))
        }
    }

    private fun encodeTags(tags: List<String>): String =
        json.encodeToString(ListSerializer(serializer<String>()), tags)

    private companion object {
        // Also gates the `archivedAt` sort, which landed the same day for the same release.
        const val PINNED_FILTER_MIN_VERSION = "0.8.8-rc2"
        const val PINNED_FILTER_LANDED_DATE = "2026-08-16"

        /** `GET /api/convos/:id?missing=empty` answers an unsaved chat 204 (0.9.0-rc1, landed 2026-12-02). */
        fun supportsMissingEmpty(detected: DetectedBackend?): Boolean = BackendVersion.supportsFeature(
            detected,
            minVersion = "0.9.0-rc1",
            landedDate = "2026-12-02",
        )

        // Fail closed: rc1 and older answer an unknown sort field with a 500, which would fail the whole list.
        fun supportsArchiveSort(detected: DetectedBackend?): Boolean = BackendVersion.supportsFeature(
            detected,
            minVersion = PINNED_FILTER_MIN_VERSION,
            landedDate = PINNED_FILTER_LANDED_DATE,
        )
        const val ARCHIVE_SORT = "archivedAt"
        const val PINNED_PAGE_SIZE = 100
    }
}
