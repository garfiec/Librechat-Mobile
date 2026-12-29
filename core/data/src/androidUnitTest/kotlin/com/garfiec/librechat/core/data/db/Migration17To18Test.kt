package com.garfiec.librechat.core.data.db

import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import com.garfiec.librechat.core.data.repository.UNNOTED_STORES
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration17To18Test {
    @Test
    fun `an existing pin is kept whole and stays on the shared store`() {
        val connection = AndroidSQLiteDriver().open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE artifact_shortcuts (id TEXT NOT NULL, shortcut_label TEXT NOT NULL, emoji TEXT, " +
                    "identifier TEXT NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, language TEXT, " +
                    "content TEXT NOT NULL, version INTEGER NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(id))",
            )
            connection.execSQL(
                "INSERT INTO artifact_shortcuts VALUES ('p', 'Game', NULL, 'game', 'text/html', 'Game', NULL, '<p>', 2, 5)",
            )

            LibreChatDatabase_AutoMigration_17_18_Impl().migrate(connection)

            connection.prepare("SELECT id, content, version, created_at, storage_origin FROM artifact_shortcuts").use {
                assertTrue(it.step())
                assertEquals("p", it.getText(0))
                assertEquals("<p>", it.getText(1))
                assertEquals(2L, it.getLong(2))
                assertEquals(5L, it.getLong(3))
                assertTrue(it.isNull(4))
            }
            connection.prepare("SELECT name FROM web_stores").use {
                assertTrue(it.step())
                assertEquals(UNNOTED_STORES, it.getText(0))
                assertFalse(it.step())
            }
        } finally {
            connection.close()
        }
    }
}
