package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.dao.DraftDao
import com.garfiec.librechat.core.data.db.entity.DraftEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What the user has changed in the files of a library artifact and not published yet. */
@Serializable
data class ArtifactDraft(
    /** The version the changes follow, which is the last one the user was told about. */
    val base: Int,
    /** Changed files, and those in [unanswered] versions even when their text is as before. */
    val files: List<ArtifactDraftFile> = emptyList(),
    val note: String = "",
    /** Versions sent whose answer never came: each may have been made. */
    val unanswered: List<SentVersion> = emptyList(),
)

@Serializable
data class ArtifactDraftFile(
    val path: String,
    /** With plain line feeds and no byte order mark, whatever the file has. */
    val text: String,
    val crlf: Boolean = false,
    val byteOrderMark: Boolean = false,
    /** SHA-256 of the file the user's text started from or was last allowed to replace; null when there was none. */
    val baseSha: String? = null,
)

/** The SHA-256 of each file sent to follow version [base]. */
@Serializable
data class SentVersion(val base: Int, val files: Map<String, String>)

/** What the user has changed in the code of an artifact in a chat message and not saved yet. */
@Serializable
data class MessageArtifactDraft(
    /** The artifact's place among the message's, and the first lines of them all, when the changes began. */
    val index: Int,
    val openings: List<String>,
    /** The stored text the changes follow, and its revision at that place. */
    val base: String,
    val revision: Int,
    val text: String,
    /** The SHA-256 of texts sent whose answer never came: each may have been saved. */
    val unanswered: Set<String> = emptySet(),
)

/**
 * The one draft of an artifact, or of a message's artifacts, that an account may have. Its calls belong on
 * one thread. Opening it again hands it over: what an earlier store puts from then on is left out.
 */
interface EditDraftStore<T> {
    /** The draft as last put, also by an earlier store of the same thing. An error is not the same as no draft. */
    suspend fun load(): Result<T?>

    /**
     * Puts what [make] returns in place of the stored draft, or removes that when it is null. The last call
     * wins, and ends by itself whatever becomes of the caller. [make] runs off the caller's thread. The
     * answer is false when the device wouldn't store it. Nothing is stored for an account that has left the app.
     */
    fun put(make: () -> T?): Deferred<Boolean>
}

typealias ArtifactDraftStore = EditDraftStore<ArtifactDraft>

/**
 * Drafts of artifact edits, in the `drafts` table of the app's private database. Their rows carry the
 * account, so sign-out and account removal erase them with its other rows ([AccountDataPurger]). Those of a
 * temporary chat stay in memory.
 */
class ArtifactDraftRepository(
    private val draftDao: DraftDao,
    private val activeAccountProvider: ActiveAccountProvider,
    private val roster: AccountRoster,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val rows = mutableMapOf<String, Row>()
    private val memory = MutableStateFlow<Map<String, DraftEntity>>(emptyMap())

    /**
     * The ids of the accounts with a draft, stored or in memory, which signing them out erases. Stored
     * ones are left out when they can't be read.
     */
    val accountsWithDrafts: Flow<Set<String>>
        get() = draftDao.observeAccountsWithDrafts(KEY_PREFIX)
            .catch { e ->
                Logger.w { "The accounts with artifact drafts weren't read: ${e::class.simpleName}" }
                emit(emptyList())
            }
            .combine(memory) { stored, held -> stored.toSet() + held.values.mapNotNull { it.accountId } }
            .distinctUntilChanged()

    /** Whether the active account is one of [accountsWithDrafts]. */
    val hasDraft: Flow<Boolean>
        get() = combine(accountsWithDrafts, activeAccountProvider.state) { accounts, state ->
            (state as? AccountState.Resolved)?.id?.value in accounts
        }.distinctUntilChanged()

    /** The draft of [artifactId] for the account that is active now, also after the user switches to another. */
    suspend fun open(artifactId: String): ArtifactDraftStore = open(artifactId, isTemporary = false, ArtifactDraft.serializer())

    /** Like [open], the drafts of the artifacts in one message. */
    suspend fun openMessage(
        conversationId: String,
        messageId: String,
        isTemporary: Boolean,
    ): EditDraftStore<List<MessageArtifactDraft>> =
        open("$CHAT$conversationId:$messageId", isTemporary, ListSerializer(MessageArtifactDraft.serializer()))

    /** Removes the drafts in the chat [conversationId] of [accountId], or in all its chats. */
    suspend fun removeChat(accountId: String, conversationId: String?) {
        val prefix = "$KEY_PREFIX$accountId:$CHAT" + conversationId?.let { "$it:" }.orEmpty()
        memory.update { held -> held.filterKeys { !it.startsWith(prefix) } }
        draftDao.deleteDraftsForAccount(prefix, accountId)
    }

    /** Lets go of what is only in memory for [accountId], which has left the app. */
    fun forget(accountId: String) = memory.update { held -> held.filterValues { it.accountId != accountId } }

    private suspend fun <T> open(name: String, isTemporary: Boolean, serializer: KSerializer<T>): EditDraftStore<T> {
        val accountId = activeAccountProvider.awaitResolvedAccount().value
        // The account is in the key too, as the key alone is the table's primary key.
        val key = "$KEY_PREFIX$accountId:$name"
        return Store(rows.getOrPut(key) { Row(accountId, key, isTemporary) }, serializer)
    }

    private inner class Store<T>(private val row: Row, private val serializer: KSerializer<T>) : EditDraftStore<T> {
        init {
            row.owner = this
        }

        override suspend fun load(): Result<T?> =
            row.load { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }

        override fun put(make: () -> T?): Deferred<Boolean> =
            if (row.owner === this) row.put { make()?.let { json.encodeToString(serializer, it) } } else CompletableDeferred(true)
    }

    private inner class Row(private val accountId: String, private val key: String, private val isTemporary: Boolean) {
        var owner: Store<*>? = null
        private val writing = Mutex()
        private val latest = MutableStateFlow<(() -> String?)?>(null)
        private var lastPut: Deferred<Boolean>? = null

        @Suppress("TooGenericExceptionCaught") // whatever the database throws, its message may quote the text
        suspend fun <T> load(decode: (String) -> T?): Result<T?> {
            lastPut?.await()
            return withContext(dispatcher) {
                try {
                    val stored = if (isTemporary) memory.value[key] else draftDao.getDraftForAccount(key, accountId)
                    Result.Success(stored?.let { decode(it.text) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w { "An artifact draft wasn't read: ${e::class.simpleName}" }
                    Result.Error(e)
                }
            }
        }

        fun put(make: () -> String?): Deferred<Boolean> {
            latest.value = make
            return scope.async(dispatcher) {
                writing.withLock {
                    (latest.value !== make || write(make())).also { latest.compareAndSet(make, null) }
                }
            }.also { lastPut = it }
        }

        @Suppress("TooGenericExceptionCaught") // a full disk must not end the edit, and its text must stay out of the log
        private suspend fun write(text: String?): Boolean = try {
            if (text == null) {
                if (isTemporary) memory.update { it - key } else draftDao.deleteDraftForAccount(key, accountId)
            } else if (roster.contains(accountId)) {
                val draft = DraftEntity(conversationId = key, text = text, accountId = accountId)
                if (isTemporary) memory.update { it + (key to draft) } else draftDao.upsertDraft(draft)
                // The account may have been erased since the check, and this row must not outlive it.
                if (!roster.contains(accountId)) {
                    forget(accountId)
                    draftDao.deleteAllForAccount(accountId)
                }
            }
            true
        } catch (e: Exception) {
            Logger.w { "An artifact draft wasn't stored: ${e::class.simpleName}" }
            false
        }
    }

    private companion object {
        const val KEY_PREFIX = "artifact:"

        /** Sets a message's drafts apart from those of a library artifact, whose id has no colon. */
        const val CHAT = "chat:"
    }
}
