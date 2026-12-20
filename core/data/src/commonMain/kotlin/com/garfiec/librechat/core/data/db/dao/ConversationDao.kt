package com.garfiec.librechat.core.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.garfiec.librechat.core.common.identity.CrossAccount
import com.garfiec.librechat.core.data.db.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

/** The three columns the prefetcher's selection and freshness rules need. */
data class PrefetchCandidate(
    val conversationId: String,
    val updatedAt: Long,
    val pinned: Boolean,
)

/**
 * A candidate plus the title, for the settings readout — which has to name the conversations it
 * lists, where the engine only ever needs their ids.
 */
data class PrefetchCandidateDetail(
    val conversationId: String,
    val title: String,
    val updatedAt: Long,
    val pinned: Boolean,
) {
    fun toCandidate(): PrefetchCandidate = PrefetchCandidate(conversationId, updatedAt, pinned)
}

/** A row's id and its tags column (a JSON list), for overlaying cached tags on rows from the server. */
data class ConversationTagsRow(
    val conversationId: String,
    val tags: String,
)

/** What a search hit shows of its conversation. */
data class ConversationTitle(
    val conversationId: String,
    val title: String,
    val isArchived: Boolean,
)

@Suppress("TooManyFunctions") // debt: 23 functions
@Dao
interface ConversationDao {

    // --- Account-scoped reads (row-tenancy). Every read filters accountId, incl. by-PK:
    // a known/stale/deep-linked id from the shared DB must not let account B read A's row. ---

    @Query(
        "SELECT * FROM conversations WHERE accountId = :accountId AND isArchived = :isArchived " +
            "ORDER BY pinned DESC, updatedAt DESC",
    )
    fun observeConversationsForAccount(accountId: String, isArchived: Boolean): Flow<List<ConversationEntity>>

    /** The archived list as the server pages it: newest archive first; unstamped rows last, by `createdAt`. */
    @Query(
        "SELECT * FROM conversations WHERE accountId = :accountId AND isArchived = 1 " +
            "ORDER BY archivedAt DESC, createdAt DESC",
    )
    fun observeArchivedForAccount(accountId: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE conversationId = :id AND accountId = :accountId")
    suspend fun getByIdForAccount(id: String, accountId: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE conversationId = :id AND accountId = :accountId")
    fun observeByIdForAccount(id: String, accountId: String): Flow<ConversationEntity?>

    // --- Background prefetch. Projections rather than entities: the prefetcher needs three columns
    // and reading the entity would decode the `tags` JSON of every row for nothing. ---

    @Query(
        "SELECT conversationId, updatedAt, pinned FROM conversations " +
            "WHERE accountId = :accountId AND isArchived = 0 ORDER BY updatedAt DESC LIMIT :limit",
    )
    suspend fun recentForPrefetch(accountId: String, limit: Int): List<PrefetchCandidate>

    @Query(
        "SELECT conversationId, updatedAt, pinned FROM conversations " +
            "WHERE accountId = :accountId AND isArchived = 0 AND pinned = 1",
    )
    suspend fun pinnedForPrefetch(accountId: String): List<PrefetchCandidate>

    /** Titles for search hits. Chunk the ids — SQLite binds at most ~999 variables per statement. */
    @Query(
        "SELECT conversationId, title, isArchived FROM conversations " +
            "WHERE accountId = :accountId AND conversationId IN (:conversationIds)",
    )
    suspend fun titlesFor(accountId: String, conversationIds: List<String>): List<ConversationTitle>

    /** Archived conversation ids, so a search that excludes them can filter scanned rows. */
    @Query("SELECT conversationId FROM conversations WHERE accountId = :accountId AND isArchived = 1")
    suspend fun archivedIds(accountId: String): List<String>

    /** Prune candidates. Archived rows are included: they are the least likely to be reopened. */
    @Query("SELECT conversationId FROM conversations WHERE accountId = :accountId AND updatedAt < :cutoff")
    suspend fun conversationIdsOlderThan(accountId: String, cutoff: Long): List<String>

    // Observed variants for the prefetch status readout. Their WHERE/ORDER clauses must stay
    // identical to recentForPrefetch/pinnedForPrefetch above: any divergence makes the readout
    // describe a different set than the engine works on, silently.

    @Query(
        "SELECT conversationId, title, updatedAt, pinned FROM conversations " +
            "WHERE accountId = :accountId AND isArchived = 0 ORDER BY updatedAt DESC LIMIT :limit",
    )
    fun observeRecentForPrefetch(accountId: String, limit: Int): Flow<List<PrefetchCandidateDetail>>

    @Query(
        "SELECT conversationId, title, updatedAt, pinned FROM conversations " +
            "WHERE accountId = :accountId AND isArchived = 0 AND pinned = 1",
    )
    fun observePinnedForPrefetch(accountId: String): Flow<List<PrefetchCandidateDetail>>

    @Upsert
    suspend fun upsert(conversation: ConversationEntity)

    @Upsert
    suspend fun upsertAll(conversations: List<ConversationEntity>)

    // Atomic read-merge-write that preserves locally-stored tags when a row already exists for this
    // account, and its cached model parameters when the incoming row has none. Used by paths that
    // receive server responses without the `tags` field (list endpoint + streaming save). Must run
    // inside a single transaction so it can't be interleaved by a concurrent
    // updateTags write from `syncFavoritesFromServer` (which would otherwise get clobbered). The body
    // threads `accountId` (reads via `getByIdForAccount`), so it is account-safe despite @CrossAccount
    // suppressing the concrete-body lint.
    @CrossAccount
    @Transaction
    suspend fun upsertPreservingTags(accountId: String, entities: List<ConversationEntity>) {
        for (entity in entities) {
            if (entity.conversationId.isBlank()) {
                upsert(entity)
                continue
            }
            val existing = getByIdForAccount(entity.conversationId, accountId)
            // The list route sends no parameters either: keep the ones a full read cached.
            val toUpsert = if (existing != null) {
                entity.copy(
                    tags = existing.tags,
                    modelParams = entity.modelParams ?: existing.modelParams,
                    // A list row from an older replica (or a stream's stub) doesn't say; keep what a
                    // full read learned.
                    isCodeConversation = entity.isCodeConversation ?: existing.isCodeConversation,
                    archivedAt = entity.archivedAt ?: existing.archivedAt.takeIf { entity.isArchived },
                ).withReadStateOf(existing)
            } else {
                entity
            }
            upsert(toUpsert)
        }
    }

    @CrossAccount
    suspend fun upsertPreservingTags(accountId: String, entity: ConversationEntity) {
        upsertPreservingTags(accountId, listOf(entity))
    }

    /**
     * The user caught up (`POST /api/convos/seen` answered). Does NOT touch `updatedAt`: reading a
     * chat is not activity, and the server writes with `timestamps: false` for the same reason.
     */
    @Query(
        "UPDATE conversations SET lastSeenAt = :lastSeenAt, isMarkedUnread = NULL " +
            "WHERE conversationId = :id AND accountId = :accountId",
    )
    suspend fun markSeen(id: String, lastSeenAt: Long, accountId: String)

    /** The read state `POST /api/convos/unread` answered with. Leaves `updatedAt` alone, as [markSeen]. */
    @Query(
        "UPDATE conversations SET lastResponseAt = COALESCE(:lastResponseAt, lastResponseAt), " +
            "lastResponseMessageId = :lastResponseMessageId, lastResponseIsManual = :lastResponseIsManual, " +
            "isMarkedUnread = :isMarkedUnread, lastSeenAt = NULL " +
            "WHERE conversationId = :id AND accountId = :accountId",
    )
    suspend fun markUnread(
        id: String,
        lastResponseAt: Long?,
        lastResponseMessageId: String?,
        lastResponseIsManual: Boolean?,
        isMarkedUnread: Boolean?,
        accountId: String,
    )

    /**
     * The read stamps a stopped or failed reply's terminal frame carries, applied only when newer
     * than the cached one. Leaves `updatedAt` and the user's catch-up alone.
     */
    @Query(
        "UPDATE conversations SET lastResponseAt = :lastResponseAt, " +
            "lastResponseMessageId = :lastResponseMessageId, lastResponseIsManual = NULL " +
            "WHERE conversationId = :id AND accountId = :accountId " +
            "AND (lastResponseAt IS NULL OR lastResponseAt < :lastResponseAt)",
    )
    suspend fun stampReply(id: String, lastResponseAt: Long, lastResponseMessageId: String?, accountId: String)

    @Query("DELETE FROM conversations WHERE conversationId = :id AND accountId = :accountId")
    suspend fun deleteById(id: String, accountId: String)

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE conversationId = :id AND accountId = :accountId")
    suspend fun updateTitle(id: String, title: String, updatedAt: Long, accountId: String)

    /**
     * Deliberately does NOT touch `updatedAt`: filing a chat away is not activity, and an unarchived
     * chat must return to its place in the drawer's date groups. Upstream's own route passes
     * `preserveUpdatedAt: true` for exactly this.
     */
    @Query(
        "UPDATE conversations SET isArchived = :isArchived, archivedAt = :archivedAt " +
            "WHERE conversationId = :id AND accountId = :accountId",
    )
    suspend fun updateArchived(id: String, isArchived: Boolean, archivedAt: Long?, accountId: String)

    /** Same rule as [updateArchived], and upstream passes `timestamps: false` for the same reason. */
    @Query(
        "UPDATE conversations SET isArchived = 1, archivedAt = :archivedAt " +
            "WHERE accountId = :accountId AND isArchived = 0",
    )
    suspend fun archiveAllForAccount(accountId: String, archivedAt: Long)

    @Query("UPDATE conversations SET pinned = :pinned WHERE conversationId = :id AND accountId = :accountId")
    suspend fun updatePinned(id: String, pinned: Boolean, accountId: String)

    @Query("UPDATE conversations SET tags = :tagsJson, updatedAt = :updatedAt WHERE conversationId = :id AND accountId = :accountId")
    suspend fun updateTags(id: String, tagsJson: String, updatedAt: Long, accountId: String)

    /** Rewrites a row's tags without touching `updatedAt`, for a bookmark renamed or deleted account-wide. */
    @Query("UPDATE conversations SET tags = :tagsJson WHERE conversationId = :id AND accountId = :accountId")
    suspend fun replaceTags(id: String, tagsJson: String, accountId: String)

    /** Rows that carry at least one tag (archived included). */
    @Query("SELECT * FROM conversations WHERE accountId = :accountId AND tags != '[]'")
    suspend fun taggedForAccount(accountId: String): List<ConversationEntity>

    /** The cached tags of each of [ids] this account has a row for. At most ~999 ids per call (SQLite's bind limit). */
    @Query("SELECT conversationId, tags FROM conversations WHERE accountId = :accountId AND conversationId IN (:ids)")
    fun observeTagsFor(accountId: String, ids: List<String>): Flow<List<ConversationTagsRow>>

    @Query("UPDATE conversations SET chatProjectId = :chatProjectId WHERE conversationId = :id AND accountId = :accountId")
    suspend fun updateChatProjectId(id: String, chatProjectId: String?, accountId: String)

    // Logout / account-remove scoped purge (the leak fix): delete only this account's rows.
    @Query("DELETE FROM conversations WHERE accountId = :accountId")
    suspend fun deleteAllForAccount(accountId: String)
}

/**
 * Read state travels as one group: a payload that carries none of it (an older server, or a write
 * path whose response omits it) keeps what the cache knew rather than reading the chat as seen.
 */
internal fun ConversationEntity.withReadStateOf(existing: ConversationEntity): ConversationEntity =
    if (lastResponseAt != null || lastSeenAt != null || isMarkedUnread != null) {
        this
    } else {
        copy(
            lastResponseAt = existing.lastResponseAt,
            lastResponseMessageId = existing.lastResponseMessageId,
            lastResponseIsManual = existing.lastResponseIsManual,
            isMarkedUnread = existing.isMarkedUnread,
            lastSeenAt = existing.lastSeenAt,
        )
    }
