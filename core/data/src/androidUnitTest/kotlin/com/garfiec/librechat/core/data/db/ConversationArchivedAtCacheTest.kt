package com.garfiec.librechat.core.data.db

import com.garfiec.librechat.core.data.mapper.toEntity
import com.garfiec.librechat.core.data.mapper.toModel
import com.garfiec.librechat.core.model.Conversation
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Instant

/** The archived list is ordered by when each chat was archived, which rides the cached row (`archivedAt`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationArchivedAtCacheTest : AccountIsolationTestBase() {

    private fun archived(id: String, updatedAt: Long, archivedAt: Long?, createdAt: Long = updatedAt) = Conversation(
        conversationId = id,
        isArchived = true,
        createdAt = Instant.fromEpochMilliseconds(createdAt),
        updatedAt = Instant.fromEpochMilliseconds(updatedAt),
        archivedAt = archivedAt?.let(Instant::fromEpochMilliseconds),
    ).toEntity().copy(accountId = accountA)

    @Test
    fun theArchivedListIsInArchiveOrderWithUnstampedRowsLast() = runTest {
        val dao = db.conversationDao()
        dao.upsertAll(
            listOf(
                archived("new", updatedAt = 900, archivedAt = 1_000),
                archived("mid", updatedAt = 600, archivedAt = 1_100),
                archived("old", updatedAt = 100, archivedAt = 1_200),
                archived("pinned", updatedAt = 950, archivedAt = 1_050).copy(pinned = true),
                archived("legacy-young", updatedAt = 800, archivedAt = null, createdAt = 700),
                archived("legacy-old", updatedAt = 990, archivedAt = null, createdAt = 50),
            ),
        )

        val ids = dao.observeArchivedForAccount(accountA).first().map { it.conversationId }

        assertThat(ids).containsExactly("old", "mid", "pinned", "new", "legacy-young", "legacy-old").inOrder()
    }

    @Test
    fun archivedAtRoundTripsThroughTheRow() {
        val stamp = Instant.fromEpochMilliseconds(1_234)

        assertThat(Conversation(conversationId = "c1", archivedAt = stamp).toEntity().toModel().archivedAt).isEqualTo(stamp)
    }

    @Test
    fun aListRowWithoutTheStampKeepsTheLocalOneOnlyWhileArchived() = runTest {
        val dao = db.conversationDao()
        dao.upsertPreservingTags(accountA, archived("c1", updatedAt = 100, archivedAt = 500))

        dao.upsertPreservingTags(accountA, archived("c1", updatedAt = 100, archivedAt = null))
        assertThat(dao.getByIdForAccount("c1", accountA)!!.archivedAt).isEqualTo(500)

        dao.upsertPreservingTags(accountA, archived("c1", updatedAt = 100, archivedAt = null).copy(isArchived = false))
        assertThat(dao.getByIdForAccount("c1", accountA)!!.archivedAt).isNull()
    }

    @Test
    fun unarchivingClearsTheStampAndKeepsLastActivity() = runTest {
        val dao = db.conversationDao()
        dao.upsert(archived("c1", updatedAt = 100, archivedAt = 500))

        dao.updateArchived("c1", isArchived = false, archivedAt = null, accountId = accountA)

        val row = dao.getByIdForAccount("c1", accountA)!!
        assertThat(row.isArchived).isFalse()
        assertThat(row.archivedAt).isNull()
        assertThat(row.updatedAt).isEqualTo(100)
    }
}
