package com.garfiec.librechat.core.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.db.LibreChatDatabase
import com.garfiec.librechat.core.data.db.dao.DraftDao
import com.garfiec.librechat.core.data.db.entity.DraftEntity
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactDraftRepositoryTest {
    private lateinit var db: LibreChatDatabase
    private val alice = AccountId("server1:alice")
    private val bob = AccountId("server1:bob")
    private val aliceElsewhere = AccountId("server2:alice")
    private val provider = InMemoryActiveAccountProvider().apply { set(alice) }
    private val known = mutableSetOf(alice.value, bob.value, aliceElsewhere.value)
    private val roster = mockk<AccountRoster> { coEvery { contains(any()) } answers { firstArg<String>() in known } }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LibreChatDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun repository(dao: DraftDao = db.draftDao(), dispatcher: CoroutineDispatcher = Dispatchers.IO) =
        ArtifactDraftRepository(dao, provider, roster, CoroutineScope(Dispatchers.Default), dispatcher)

    private fun draft(text: String) = ArtifactDraft(
        base = 3,
        files = listOf(ArtifactDraftFile("index.html", text, crlf = true, byteOrderMark = true, baseSha = "ab")),
        note = "Bigger title",
        unanswered = listOf(SentVersion(3, mapOf("index.html" to "cd"))),
    )

    private fun purger(drafts: ArtifactDraftRepository = repository()) = AccountDataPurger(
        conversationDao = db.conversationDao(),
        messageDao = db.messageDao(),
        draftDao = db.draftDao(),
        artifactDrafts = drafts,
        tagDao = db.conversationTagDao(),
        prefetchWatermarkDao = db.prefetchWatermarkDao(),
        projectOrderDao = db.projectOrderDao(),
        ioDispatcher = Dispatchers.IO,
    )

    @Test
    fun `a draft is read back whole after the app was killed, and gone once removed`() = runBlocking<Unit> {
        repository().open("a1").put { draft("<p>\n") }.join()

        assertThat(repository().open("a1").load().getOrNull()).isEqualTo(draft("<p>\n"))
        assertThat(repository().open("a2").load().getOrNull()).isNull()

        repository().open("a1").put { null }.join()
        assertThat(repository().open("a1").load().getOrNull()).isNull()
    }

    @Test
    fun `accounts keep separate drafts of the same artifact, on one server and on two`() = runBlocking<Unit> {
        for (account in listOf(alice, bob, aliceElsewhere)) {
            provider.set(account)
            assertThat(repository().open("a1").load().getOrNull()).isNull()
            repository().open("a1").put { draft(account.value) }.join()
        }

        for (account in listOf(alice, bob, aliceElsewhere)) {
            provider.set(account)
            assertThat(repository().open("a1").load().getOrNull()).isEqualTo(draft(account.value))
        }
    }

    @Test
    fun `text typed before a switch is stored for the account that typed it`() = runBlocking<Unit> {
        val store = repository().open("a1")
        provider.set(bob)

        store.put { draft("alice's") }.join()

        assertThat(repository().open("a1").load().getOrNull()).isNull()
        provider.set(alice)
        assertThat(repository().open("a1").load().getOrNull()).isEqualTo(draft("alice's"))
    }

    @Test
    fun `signing out erases the account's drafts, and a late write brings none back`() = runBlocking<Unit> {
        val store = repository().open("a1")
        store.put { draft("alice's") }.join()
        provider.set(bob)
        repository().open("a1").put { draft("bob's") }.join()

        known -= alice.value
        purger().purge(alice)
        store.put { draft("late") }.join()

        assertThat(db.draftDao().observeDraftsForAccount(alice.value).first()).isEmpty()
        assertThat(repository().open("a1").load().getOrNull()).isEqualTo(draft("bob's"))
    }

    @Test
    fun `an account is known to have a draft until that is published, discarded or erased`() = runBlocking<Unit> {
        val repository = repository()
        db.draftDao().upsertDraft(DraftEntity(conversationId = "new", text = "A message", accountId = alice.value))
        assertThat(repository.accountsWithDrafts.first()).isEmpty()

        val store = repository.open("a1")
        store.put { draft("alice's") }.join()
        assertThat(repository.accountsWithDrafts.first()).containsExactly(alice.value)
        assertThat(repository.hasDraft.first()).isTrue()
        provider.set(bob)
        assertThat(repository.hasDraft.first()).isFalse()

        store.put { null }.join()
        assertThat(repository.accountsWithDrafts.first()).isEmpty()

        store.put { draft("alice's") }.join()
        assertThat(repository.accountsWithDrafts.first()).containsExactly(alice.value)
        purger().purge(alice)
        assertThat(repository.accountsWithDrafts.first()).isEmpty()
    }

    @Test
    fun `an account erased while its draft is being written leaves nothing behind`() = runBlocking<Unit> {
        val real = db.draftDao()
        val dao = mockk<DraftDao> {
            coEvery { upsertDraft(any()) } coAnswers {
                known -= alice.value
                purger().purge(alice)
                real.upsertDraft(firstArg())
            }
            coEvery { deleteAllForAccount(any()) } coAnswers { real.deleteAllForAccount(firstArg()) }
        }

        repository(dao).open("a1").put { draft("late") }.join()

        assertThat(real.observeDraftsForAccount(alice.value).first()).isEmpty()
    }

    @Test
    fun `the last write wins over one still under way, and a gone screen stops neither`() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val real = db.draftDao()
        val dao = mockk<DraftDao> {
            coEvery { upsertDraft(any()) } coAnswers {
                started.complete(Unit)
                finish.await()
                real.upsertDraft(firstArg())
            }
            coEvery { deleteDraftForAccount(any(), any()) } coAnswers { real.deleteDraftForAccount(firstArg(), secondArg()) }
        }
        val store = repository(dao).open("a1")
        val screen = launch(Dispatchers.Unconfined) { store.put { draft("typed") }.join() }
        started.await()
        screen.cancel()
        val removal = launch(Dispatchers.Unconfined) { store.put { null }.join() }

        finish.complete(Unit)
        removal.join()

        assertThat(repository().open("a1").load().getOrNull()).isNull()
    }

    @Test
    fun `an older write that gets its turn after a newer one changes nothing`() = runBlocking<Unit> {
        val waiting = ArrayDeque<Runnable>()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = waiting.addLast(block)
        }
        val written = mutableListOf<String>()
        val dao = mockk<DraftDao> { coEvery { upsertDraft(any()) } answers { written += firstArg<DraftEntity>().text } }
        val store = repository(dao, held).open("a1")
        store.put { draft("older") }
        store.put { draft("newer") }

        while (waiting.isNotEmpty()) waiting.removeLast().run()

        assertThat(written.last()).contains("newer")
    }

    @Test
    fun `an editor opened while the last one is still storing finds its text`() = runBlocking<Unit> {
        val waiting = ArrayDeque<Runnable>()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = waiting.addLast(block)
        }
        var row: DraftEntity? = null
        val dao = mockk<DraftDao> {
            coEvery { upsertDraft(any()) } answers { row = firstArg() }
            coEvery { getDraftForAccount(any(), any()) } answers { row }
        }
        val drafts = repository(dao, held)
        drafts.open("a1").put { draft("last words") }

        val found = async(Dispatchers.Unconfined) { drafts.open("a1").load() }
        // The newest first, as a dispatcher with many threads may do.
        while (waiting.isNotEmpty()) waiting.removeLast().run()

        assertThat(found.await().toString()).contains("last words")
    }

    @Test
    fun `an editor that another took over from neither replaces nor clears the draft`() = runBlocking<Unit> {
        val drafts = repository()
        val first = drafts.open("a1")
        first.put { draft("first") }
        val second = drafts.open("a1")
        assertThat(second.load().getOrNull()).isEqualTo(draft("first"))
        second.put { draft("second") }.await()

        first.put { draft("late") }.await()
        first.put { null }.await()

        assertThat(second.load().getOrNull()).isEqualTo(draft("second"))
    }

    @Test
    fun `a draft that can't be read doesn't end the app, nor passes for none`() = runBlocking<Unit> {
        val dao = mockk<DraftDao> { coEvery { getDraftForAccount(any(), any()) } throws IOException("disk") }

        assertThat(repository(dao).open("a1").load()).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `a draft that can't be stored doesn't end the edit, and its text stays out of the log`() = runBlocking<Unit> {
        val logged = mutableListOf<String>()
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                logged += "$message ${throwable?.message}"
            }
        }
        val dao = mockk<DraftDao> { coEvery { upsertDraft(any()) } throws IOException("full: secretPlan") }
        Logger.addLogWriter(writer)
        try {
            assertThat(repository(dao).open("a1").put { draft("secretPlan") }.await()).isFalse()
        } finally {
            Logger.setLogWriters(Logger.config.logWriterList - writer)
        }

        assertThat(logged.filter { "secretPlan" in it }).isEmpty()
    }

    private val edit =
        MessageArtifactDraft(1, listOf("a", "b"), base = "old", revision = 2, text = "new", unanswered = setOf("ab"))
    private suspend fun ArtifactDraftRepository.chat(chat: String, message: String = "m1", isTemporary: Boolean = false) =
        openMessage(chat, message, isTemporary)

    @Test
    fun `a message's drafts outlive the app and go with their chat`() = runBlocking<Unit> {
        repository().open("c1").put { draft("library") }.join()
        for (chat in listOf("c1", "c11")) repository().chat(chat).put { listOf(edit) }.join()
        repository().chat("c1", "m2").put { listOf(edit) }.join()
        assertThat(repository().chat("c1").load().getOrNull()).containsExactly(edit)
        assertThat(repository().hasDraft.first()).isTrue()

        repository().removeChat(bob.value, "c1")
        assertThat(repository().chat("c1").load().getOrNull()).containsExactly(edit)
        repository().removeChat(alice.value, "c1")
        assertThat(repository().chat("c1").load().getOrNull()).isNull()
        assertThat(repository().chat("c1", "m2").load().getOrNull()).isNull()
        assertThat(repository().chat("c11").load().getOrNull()).containsExactly(edit)

        repository().removeChat(alice.value, conversationId = null)
        assertThat(repository().chat("c11").load().getOrNull()).isNull()
        assertThat(repository().open("c1").load().getOrNull()).isEqualTo(draft("library"))
    }

    @Test
    fun `a temporary chat's drafts are never stored, and gone with the app or the account`() = runBlocking<Unit> {
        val drafts = repository()
        drafts.chat("c1", isTemporary = true).put { listOf(edit) }.join()
        assertThat(db.draftDao().observeDraftsForAccount(alice.value).first()).isEmpty()
        assertThat(drafts.chat("c1", isTemporary = true).load().getOrNull()).containsExactly(edit)
        assertThat(drafts.accountsWithDrafts.first()).containsExactly(alice.value)
        assertThat(repository().chat("c1", isTemporary = true).load().getOrNull()).isNull()

        purger(drafts).purge(alice)
        assertThat(drafts.chat("c1", isTemporary = true).load().getOrNull()).isNull()
        assertThat(drafts.accountsWithDrafts.first()).isEmpty()
    }
}
