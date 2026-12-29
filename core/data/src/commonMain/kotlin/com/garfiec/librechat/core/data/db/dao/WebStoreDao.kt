package com.garfiec.librechat.core.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.garfiec.librechat.core.data.db.entity.WebStoreEntity
import com.garfiec.librechat.core.data.repository.UNNOTED_STORES

@Dao
interface WebStoreDao {

    @Upsert
    suspend fun upsert(store: WebStoreEntity)

    /** Like [past], without the row that is no store ([UNNOTED_STORES]). */
    @Query("SELECT * FROM web_stores WHERE name != '$UNNOTED_STORES'")
    suspend fun all(): List<WebStoreEntity>

    /** All but the [kept] opened last. */
    @Query("SELECT * FROM web_stores WHERE name != '$UNNOTED_STORES' ORDER BY last_opened_at DESC LIMIT -1 OFFSET :kept")
    suspend fun past(kept: Int): List<WebStoreEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM web_stores WHERE name = :name)")
    suspend fun contains(name: String): Boolean

    @Query("SELECT last_opened_at FROM web_stores WHERE name = :name")
    suspend fun lastOpenedAt(name: String): Long?

    @Query("DELETE FROM web_stores WHERE name = '$UNNOTED_STORES'")
    suspend fun deleteUnnotedMark()

    /** Leaves the row of a store opened again since [lastOpenedAt] was read. */
    @Query("DELETE FROM web_stores WHERE name = :name AND last_opened_at = :lastOpenedAt")
    suspend fun delete(name: String, lastOpenedAt: Long)
}
