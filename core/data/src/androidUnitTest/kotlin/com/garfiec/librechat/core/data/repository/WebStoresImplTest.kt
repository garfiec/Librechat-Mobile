package com.garfiec.librechat.core.data.repository

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.garfiec.librechat.core.data.db.LibreChatDatabase
import com.garfiec.librechat.core.data.db.entity.ArtifactShortcutEntity
import com.garfiec.librechat.core.data.db.entity.WebStoreEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebStoresImplTest {
    private var db: LibreChatDatabase? = null
    private val erased = mutableListOf<String>()

    @After
    fun tearDown() {
        db?.close()
    }

    private fun TestScope.stores(
        limit: Int? = null,
        erasesEverything: Boolean = false,
        erase: suspend (String) -> Boolean = { true },
    ): WebStoresImpl {
        val room = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LibreChatDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            // On the test's clock, or eraseAll's wait runs out while a query is still on another thread.
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler))
            .build()
        db = room
        return WebStoresImpl(
            dao = room.webStoreDao(),
            pins = room.artifactShortcutDao(),
            eraser = object : WebStoreEraser {
                override val limit = limit
                override suspend fun erase(name: String) = erase(name).also { if (it) erased += name }
                override suspend fun eraseEverything() = erasesEverything.also { if (it) erased += EVERYTHING }
            },
            // Not backgroundScope, whose work advanceUntilIdle leaves undone.
            appScope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        )
    }

    private suspend fun pin(id: String, origin: String?) = db!!.artifactShortcutDao().upsert(
        ArtifactShortcutEntity(id, "Pin", null, "game", "text/html", "Game", null, "<p>", 1, 0, origin),
    )

    private suspend fun names() = db!!.webStoreDao().all().map { it.name }

    @Test
    fun `leaving an account erases what its pages saved and keeps the pins'`() = runTest {
        val stores = stores()
        pin("p", CHAT_AND_PIN)
        pin("old", null)
        stores.opened(CHAT)
        stores.opened(CHAT_AND_PIN)
        advanceUntilIdle()

        stores.eraseAll()

        assertEquals(listOf(CHAT), erased)
        assertEquals(emptyList(), names())
    }

    @Test
    fun `a store that could not be erased is tried again at the next switch`() = runTest {
        var works = false
        val stores = stores { works }
        stores.opened(CHAT)
        advanceUntilIdle()

        stores.eraseAll()
        assertEquals(listOf(CHAT), names())

        works = true
        stores.eraseAll()
        assertEquals(listOf(CHAT), erased)
        assertEquals(emptyList(), names())
    }

    @Test
    fun `a store that never answers does not hold the switch`() = runTest {
        val stores = stores { CompletableDeferred<Boolean>().await() }
        stores.opened(CHAT)
        advanceUntilIdle()

        stores.eraseAll()

        assertEquals(listOf(CHAT), names())
    }

    @Test
    fun `removing a pin erases its store once neither a chat nor another pin uses it`() = runTest {
        val stores = stores()
        pin("twin", CHAT_AND_PIN)

        stores.pinRemoved(CHAT_AND_PIN)
        advanceUntilIdle()
        assertEquals(emptyList(), erased)

        db!!.artifactShortcutDao().deleteById("twin")
        stores.opened(CHAT_AND_PIN)
        advanceUntilIdle()
        stores.pinRemoved(CHAT_AND_PIN)
        advanceUntilIdle()
        assertEquals(emptyList(), erased)

        db!!.webStoreDao().run { delete(CHAT_AND_PIN, lastOpenedAt(CHAT_AND_PIN)!!) }
        stores.pinRemoved(CHAT_AND_PIN)
        advanceUntilIdle()
        assertEquals(listOf(CHAT_AND_PIN), erased)
    }

    @Test
    fun `without a pin everything goes at once`() = runTest {
        val stores = stores(erasesEverything = true)
        stores.opened(CHAT)
        stores.opened(SIGN_IN)
        advanceUntilIdle()

        stores.eraseAll()

        assertEquals(listOf(EVERYTHING), erased)
        assertEquals(emptyList(), names())
    }

    @Test
    fun `stores from before names were noted are looked for until everything is erased`() = runTest {
        val stores = stores(erasesEverything = true)
        stores.opened(SIGN_IN)
        stores.opened(CHAT)
        advanceUntilIdle()
        assertNull(stores.notedAmongUnnoted())

        db!!.webStoreDao().upsert(WebStoreEntity(UNNOTED_STORES, 0))
        assertEquals(setOf(SIGN_IN), stores.notedAmongUnnoted())

        pin("old", null)
        stores.eraseAll()
        assertEquals(listOf(SIGN_IN, CHAT), erased)
        assertEquals(emptySet(), stores.notedAmongUnnoted())

        db!!.artifactShortcutDao().deleteById("old")
        stores.eraseAll()
        assertNull(stores.notedAmongUnnoted())
    }

    @Test
    fun `a pin of any age, or one the launcher has yet to confirm, keeps its store`() = runTest {
        val stores = stores(erasesEverything = true)
        stores.pinRequested(CHAT_AND_PIN)
        stores.opened(CHAT)
        stores.opened(CHAT_AND_PIN)
        advanceUntilIdle()

        stores.eraseAll()
        assertEquals(listOf(CHAT), erased)
        assertEquals(listOf(CHAT_AND_PIN), names())

        stores.pinRemoved(CHAT_AND_PIN)
        pin("old", null)
        stores.eraseAll()
        assertEquals(listOf(CHAT, CHAT_AND_PIN), erased)
    }

    @Test
    fun `a sign-in page waits for the web pages' stores and not for the artifacts'`() = runTest {
        val signInErased = CompletableDeferred<Boolean>()
        val stores = stores { if (it == SIGN_IN) signInErased.await() else CompletableDeferred<Boolean>().await() }
        stores.opened(CHAT)
        stores.opened(SIGN_IN)
        advanceUntilIdle()

        stores.eraseAll()
        val waiting = launch { stores.awaitPagesErased() }
        advanceUntilIdle()
        assertTrue(waiting.isActive)

        signInErased.complete(true)
        advanceUntilIdle()
        assertTrue(waiting.isCompleted)
        assertEquals(listOf(CHAT), names())
    }

    @Test
    fun `a store opened again since the erase began is left alone`() = runTest {
        val stores = stores { name ->
            // As if both pages opened while the first store was being erased.
            if (name == SIGN_IN) listOf(SIGN_IN, CHAT).forEach { db!!.webStoreDao().upsert(WebStoreEntity(it, 2)) }
            true
        }
        db!!.webStoreDao().upsert(WebStoreEntity(CHAT, 1))
        db!!.webStoreDao().upsert(WebStoreEntity(SIGN_IN, 1))

        stores.eraseAll()

        assertEquals(listOf(SIGN_IN), erased)
        assertEquals(listOf(CHAT, SIGN_IN), names().sorted())
    }

    @Test
    fun `the mark for stores never noted is not taken for one past the limit`() = runTest {
        val stores = stores(limit = 1)
        stores.opened("a")
        advanceUntilIdle()
        db!!.webStoreDao().upsert(WebStoreEntity("a", 1))
        db!!.webStoreDao().upsert(WebStoreEntity(UNNOTED_STORES, 0))

        stores.opened("b")
        advanceUntilIdle()

        assertEquals(listOf("a"), erased)
        assertTrue(db!!.webStoreDao().contains(UNNOTED_STORES))
    }

    @Test
    fun `past the limit the store opened longest ago goes`() = runTest {
        val stores = stores(limit = 2)
        stores.opened("a")
        advanceUntilIdle()
        db!!.webStoreDao().upsert(WebStoreEntity("a", 1))
        db!!.webStoreDao().upsert(WebStoreEntity("b", 2))

        stores.opened("c")
        advanceUntilIdle()

        assertEquals(listOf("a"), erased)
        assertEquals(listOf("b", "c"), names().sorted())
    }

    private companion object {
        const val CHAT = "https://aaaa.invalid"
        const val SIGN_IN = "https://login.example.com"
        const val EVERYTHING = "everything"
        const val CHAT_AND_PIN = "https://bbbb.invalid"
    }
}
