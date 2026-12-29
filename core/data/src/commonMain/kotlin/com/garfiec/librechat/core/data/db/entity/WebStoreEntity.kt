package com.garfiec.librechat.core.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A place a web page in the app may have saved data, to be erased when its account is left (see
 * `WebStores`). No accountId: every account is erased as it is left, so all rows are the active one's.
 */
@Entity(tableName = "web_stores")
data class WebStoreEntity(
    @PrimaryKey
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "last_opened_at")
    val lastOpenedAt: Long,
)
