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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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

/**
 * The one draft of an artifact that an account may have. Its calls belong on one thread. Opening it again
 * hands it over: what an earlier store puts from then on is left out.
 */
interface ArtifactDraftStore {
    /** The draft as last put, also by an earlier store of the same artifact. An error is not the same as no draft. */
    suspend fun load(): Result<ArtifactDraft?>

    /**
     * Puts what [make] returns in place of the stored draft, or removes that when it is null. The last call
     * wins, and ends by itself whatever becomes of the caller. [make] runs off the caller's thread. The
     * answer is false when the device wouldn't store it. Nothing is stored for an account that has left the app.
     */
    fun put(make: () -> ArtifactDraft?): Deferred<Boolean>
}

/**
 * Drafts of artifact edits, in the `drafts` table of the app's private database. Their rows carry the
 * account, so sign-out and account removal erase them with its other rows ([AccountDataPurger]).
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

    /** The ids of the accounts with a stored draft, which signing them out erases. Empty when that can't be read. */
    val accountsWithDrafts: Flow<Set<String>>
        get() = draftDao.observeAccountsWithDrafts(KEY_PREFIX)
            .map { it.toSet() }
            .catch { e ->
                Logger.w { "The accounts with artifact drafts weren't read: ${e::class.simpleName}" }
                emit(emptySet())
            }
            .distinctUntilChanged()

    /** Whether the active account is one of [accountsWithDrafts]. */
    val hasDraft: Flow<Boolean>
        get() = combine(accountsWithDrafts, activeAccountProvider.state) { accounts, state ->
            (state as? AccountState.Resolved)?.id?.value in accounts
        }.distinctUntilChanged()

    /** The draft of [artifactId] for the account that is active now, also after the user switches to another. */
    suspend fun open(artifactId: String): ArtifactDraftStore {
        val accountId = activeAccountProvider.awaitResolvedAccount().value
        // The account is in the key too, as the key alone is the table's primary key.
        val key = "$KEY_PREFIX$accountId:$artifactId"
        return Store(rows.getOrPut(key) { Row(accountId, key) })
    }

    private class Store(private val row: Row) : ArtifactDraftStore {
        init {
            row.owner = this
        }

        override suspend fun load() = row.load()
        override fun put(make: () -> ArtifactDraft?) = if (row.owner === this) row.put(make) else CompletableDeferred(true)
    }

    private inner class Row(private val accountId: String, private val key: String) {
        var owner: Store? = null
        private val writing = Mutex()
        private val latest = MutableStateFlow<(() -> ArtifactDraft?)?>(null)
        private var lastPut: Deferred<Boolean>? = null

        @Suppress("TooGenericExceptionCaught") // whatever the database throws, its message may quote the text
        suspend fun load(): Result<ArtifactDraft?> {
            lastPut?.await()
            return withContext(dispatcher) {
                try {
                    val stored = draftDao.getDraftForAccount(key, accountId)?.text
                    Result.Success(stored?.let { runCatching { json.decodeFromString(ArtifactDraft.serializer(), it) }.getOrNull() })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w { "An artifact draft wasn't read: ${e::class.simpleName}" }
                    Result.Error(e)
                }
            }
        }

        fun put(make: () -> ArtifactDraft?): Deferred<Boolean> {
            latest.value = make
            return scope.async(dispatcher) {
                writing.withLock {
                    (latest.value !== make || write(make())).also { latest.compareAndSet(make, null) }
                }
            }.also { lastPut = it }
        }

        @Suppress("TooGenericExceptionCaught") // a full disk must not end the edit, and its text must stay out of the log
        private suspend fun write(draft: ArtifactDraft?): Boolean = try {
            if (draft == null) {
                draftDao.deleteDraftForAccount(key, accountId)
            } else if (roster.contains(accountId)) {
                val text = json.encodeToString(ArtifactDraft.serializer(), draft)
                draftDao.upsertDraft(DraftEntity(conversationId = key, text = text, accountId = accountId))
                // The account may have been erased since the check, and this row must not outlive it.
                if (!roster.contains(accountId)) draftDao.deleteAllForAccount(accountId)
            }
            true
        } catch (e: Exception) {
            Logger.w { "An artifact draft wasn't stored: ${e::class.simpleName}" }
            false
        }
    }

    private companion object {
        const val KEY_PREFIX = "artifact:"
    }
}
