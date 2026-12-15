package com.garfiec.librechat.core.data.db

import com.garfiec.librechat.core.data.db.entity.DraftEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Host-JVM (Robolectric) proof that the `accountId`-filtered tenant reads never cross accounts — the
 * read half of the leak fix. Two accounts' rows share the one DB; each filtered read for account A
 * must return only A's rows, and **by-PK reads must return null for a foreign id** (the deep-link /
 * stale-id leak), not the foreign row. Harness + entity builders come from [AccountIsolationTestBase].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountReadIsolationTest : AccountIsolationTestBase() {

    @Test
    fun conversations_areAccountScoped_listAndByPk() = runTest {
        val convDao = db.conversationDao()
        convDao.upsert(conversation("convA", accountA))
        convDao.upsert(conversation("convB", accountB))

        // List: A's account sees only convA.
        val listA = convDao.observeConversationsForAccount(accountA, isArchived = false).first()
        assertThat(listA.map { it.conversationId }).containsExactly("convA")

        // By-PK: A can read its own row, but reading B's row under A's account returns null.
        assertThat(convDao.getByIdForAccount("convA", accountA)?.conversationId).isEqualTo("convA")
        assertThat(convDao.getByIdForAccount("convB", accountA)).isNull()
        assertThat(convDao.observeByIdForAccount("convB", accountA).first()).isNull()
    }

    @Test
    fun messages_areAccountScoped_listSiblingsAndByPk() = runTest {
        val msgDao = db.messageDao()
        // Same conversationId across accounts to prove the filter is accountId, not just conv.
        msgDao.upsert(message("mA", conversationId = "conv", accountId = accountA))
        msgDao.upsert(message("mB", conversationId = "conv", accountId = accountB))

        val listA = msgDao.observeMessagesForAccount("conv", accountA).first()
        assertThat(listA.map { it.messageId }).containsExactly("mA")

        val siblingsA = msgDao.getSiblingsForAccount("conv", parentMessageId = "p", accountId = accountA)
        assertThat(siblingsA.map { it.messageId }).containsExactly("mA")

        assertThat(msgDao.getByIdForAccount("mB", accountA)).isNull()
    }

    @Test
    fun eventTriggers_areAccountScoped_andSkipTurnsAPersonSent() = runTest {
        val msgDao = db.messageDao()
        val trigger = """{"subject":{"kind":"subscription"}}"""
        msgDao.upsert(message("mA", conversationId = "conv", accountId = accountA).copy(isCreatedByUser = true, trigger = trigger))
        msgDao.upsert(message("mB", conversationId = "conv", accountId = accountB).copy(isCreatedByUser = true, trigger = trigger))
        msgDao.upsert(
            message("sent", conversationId = "conv2", accountId = accountA)
                .copy(isCreatedByUser = true, isUserSubmitted = true, trigger = trigger),
        )
        msgDao.upsert(message("reply", conversationId = "conv3", accountId = accountA).copy(trigger = trigger))

        val rows = msgDao.triggersForAccount(accountA, listOf("conv", "conv2", "conv3"))
        assertThat(rows.map { it.conversationId }).containsExactly("conv")
    }

    @Test
    fun drafts_areAccountScoped_listAndByConversation() = runTest {
        val draftDao = db.draftDao()
        draftDao.upsertDraft(DraftEntity(conversationId = "conv", text = "A's draft", accountId = accountA))
        // A different conversation owned by B (drafts PK is conversation_id, so use a distinct id).
        draftDao.upsertDraft(DraftEntity(conversationId = "convB", text = "B's draft", accountId = accountB))

        assertThat(draftDao.observeDraftsForAccount(accountA).first().map { it.conversationId })
            .containsExactly("conv")
        assertThat(draftDao.getDraftForAccount("conv", accountA)?.text).isEqualTo("A's draft")
        assertThat(draftDao.getDraftForAccount("convB", accountA)).isNull()
    }

    @Test
    fun tags_areAccountScoped() = runTest {
        val tagDao = db.conversationTagDao()
        tagDao.upsertAll(
            listOf(
                tag("work", accountA),
                tag("home", accountB),
            ),
        )

        val tagsA = tagDao.observeTagsForAccount(accountA).first()
        assertThat(tagsA.map { it.tag }).containsExactly("work")
    }

    @Test
    fun messageSearch_isAccountScoped_ftsScanAndCount() = runTest {
        val msgDao = db.messageDao()
        val searchDao = db.messageSearchDao()
        // Same word, same conversationId, two accounts: the shared FTS index must not leak B's hit.
        msgDao.upsertAllIndexed(listOf(message("mA", conversationId = "conv", accountId = accountA, text = "pelican")))
        msgDao.upsertAllIndexed(listOf(message("mB", conversationId = "conv", accountId = accountB, text = "pelican")))

        assertThat(searchDao.search(accountA, "\"pelican\"", limit = 10).map { it.messageId }).containsExactly("mA")
        assertThat(searchDao.scanPage(accountA, Long.MAX_VALUE, Long.MAX_VALUE, limit = 10).map { it.messageId })
            .containsExactly("mA")
        assertThat(searchDao.countForAccount(accountA)).isEqualTo(1)
    }
}
