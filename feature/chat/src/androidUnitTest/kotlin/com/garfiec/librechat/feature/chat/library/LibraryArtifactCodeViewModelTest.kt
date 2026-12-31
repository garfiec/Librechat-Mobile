package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFile
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.feature.chat.components.AttachmentDownload
import com.garfiec.librechat.feature.chat.components.bytes
import com.garfiec.librechat.feature.chat.components.codeRows
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryArtifactCodeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val published = MutableSharedFlow<ArtifactVersionRef>(extraBufferCapacity = 2)
    private val repository =
        mockk<ArtifactsRepository> { every { published } returns this@LibraryArtifactCodeViewModelTest.published }
    private var ref = ArtifactVersionRef("a1", 2)

    private var permissions = PermissionBits.VIEW
    private var newest = 5

    private fun serves(vararg files: Pair<String, ByteArray>, entry: String = "") {
        val listed = files.map { (path, bytes) -> LibraryArtifactFile(path, bytes.size.toLong()) }
        coEvery { repository.version(ref) } returns Result.Success(
            LibraryArtifactDetail(
                LibraryArtifact(artifactId = "a1", title = "Plan", currentVersion = newest, permissions = permissions),
                LibraryArtifactVersion(number = ref.version, entry = entry, files = listed),
            ),
        )
        files.forEach { (path, bytes) -> coEvery { repository.file(ref, path) } returns Result.Success(bytes) }
    }

    private fun TestScope.opened(): LibraryArtifactCodeViewModel =
        LibraryArtifactCodeViewModel(repository, "a1", 2, testDispatcher).also { advanceUntilIdle() }

    private fun refused(status: Int, code: String) =
        Result.Error(ApiException(status, "no", body = """{"error":{"code":"$code"}}"""))

    private val LibraryArtifactCodeViewModel.content get() = state.value.content
    private fun LibraryArtifactCodeViewModel.file(path: String) = state.value.files.first { it.path == path }

    @Before
    fun setUp() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the version asked for opens on its entry file, not on its first or on the newest version`() = runTest(testDispatcher) {
        serves("a.css" to "a{}".encodeToByteArray(), "pages/index.html" to "<p>".encodeToByteArray(), entry = "pages/index.html")

        val viewModel = opened()

        assertThat(viewModel.state.value.file?.path).isEqualTo("pages/index.html")
        assertThat(viewModel.state.value.title).isEqualTo("Plan")
        assertThat(viewModel.state.value.version).isEqualTo(2)
        assertThat(viewModel.text).isEqualTo("<p>")
        assertThat((viewModel.content as LibraryCodeContent.Text).language).isEqualTo("html")
        coVerify(exactly = 0) { repository.file(any(), "a.css") }
    }

    @Test
    fun `editing is offered for text of the newest version, to those who may`() = runTest(testDispatcher) {
        val page = "index.html" to "<p>\r\n".encodeToByteArray()
        fun offered(bits: Int, current: Int): Boolean {
            permissions = bits
            newest = current
            serves(page)
            return opened().state.value.canEdit
        }

        assertThat(offered(PermissionBits.VIEW or PermissionBits.EDIT, current = 2)).isTrue()
        assertThat(offered(PermissionBits.VIEW, current = 2)).isFalse()
        assertThat(offered(PermissionBits.VIEW or PermissionBits.EDIT, current = 3)).isFalse()

        permissions = PermissionBits.VIEW or PermissionBits.EDIT
        newest = 2
        serves(page, "mixed.txt" to "a\r\nb\n".encodeToByteArray(), "photo.png" to byteArrayOf(0, 1))
        val viewModel = opened()
        for (path in listOf("mixed.txt", "photo.png")) {
            viewModel.choose(viewModel.file(path))
            advanceUntilIdle()
            assertThat(viewModel.state.value.canEdit).isFalse()
        }
    }

    @Test
    fun `the newest version gives way to one the user publishes, at the same file, and an older one stays`() = runTest(testDispatcher) {
        permissions = PermissionBits.VIEW or PermissionBits.EDIT
        fun offer(version: Int, text: String) {
            ref = ArtifactVersionRef("a1", version)
            serves("index.html" to "<p>".encodeToByteArray(), "b.css" to text.encodeToByteArray())
        }
        newest = 2
        offer(2, "old{}")
        val shown = opened()
        shown.choose(shown.file("b.css"))
        advanceUntilIdle()
        newest = 5
        offer(2, "old{}")
        val older = opened()
        offer(5, "new{}")

        published.tryEmit(ArtifactVersionRef("a2", 7))
        published.tryEmit(ArtifactVersionRef("a1", 5))
        advanceUntilIdle()

        assertThat(shown.state.value.version).isEqualTo(5)
        assertThat(shown.state.value.file?.path).isEqualTo("b.css")
        assertThat(shown.text).isEqualTo("new{}")
        assertThat(shown.state.value.canEdit).isTrue()
        assertThat((shown.download(shown.file("index.html")) as AttachmentDownload.Bytes).bytes?.decodeToString()).isEqualTo("<p>")
        coVerify { repository.file(ArtifactVersionRef("a1", 5), "index.html") }
        assertThat(older.state.value.version).isEqualTo(2)

        coEvery { repository.version(ArtifactVersionRef("a1", 6)) } returns refused(500, "server_error")
        published.tryEmit(ArtifactVersionRef("a1", 6))
        advanceUntilIdle()
        assertThat(shown.state.value.version).isEqualTo(5)
        assertThat(shown.text).isEqualTo("new{}")
        newest = 6
        offer(6, "newer{}")
        coEvery { repository.file(ref, "b.css") } returns Result.Error(IOException())
        published.tryEmit(ref)
        advanceUntilIdle()
        assertThat(shown.state.value.version).isEqualTo(5)
        assertThat(shown.text).isEqualTo("new{}")
        assertThat(shown.state.value.updatedTo).isEqualTo(5)
        offer(6, "newer{}")
        published.tryEmit(ref)
        advanceUntilIdle()
        assertThat(shown.text).isEqualTo("newer{}")
        assertThat(shown.state.value.updatedTo).isEqualTo(6)
        assertThat(shown.state.value.canEdit).isTrue()
    }

    @Test
    fun `the text stays until that of the newer version is read, also when another file is chosen meanwhile`() = runTest(testDispatcher) {
        fun offer(version: Int) {
            newest = version
            ref = ArtifactVersionRef("a1", version)
            serves("a.css" to "a$version".encodeToByteArray(), "b.css" to "b$version".encodeToByteArray())
        }
        offer(2)
        val viewModel = opened()
        offer(3)
        val slow = CompletableDeferred<Unit>()
        coEvery { repository.file(ref, "a.css") } coAnswers {
            slow.await()
            Result.Success("a3".encodeToByteArray())
        }

        published.tryEmit(ref)
        advanceUntilIdle()
        assertThat(viewModel.state.value.version).isEqualTo(2)
        assertThat(viewModel.text).isEqualTo("a2")
        assertThat(viewModel.content).isInstanceOf(LibraryCodeContent.Text::class.java)
        viewModel.choose(viewModel.file("b.css"))
        advanceUntilIdle()
        assertThat(viewModel.text).isEqualTo("b2")

        slow.complete(Unit)
        advanceUntilIdle()
        assertThat(viewModel.state.value.version).isEqualTo(3)
        assertThat(viewModel.state.value.file?.path).isEqualTo("b.css")
        assertThat(viewModel.text).isEqualTo("b3")
        assertThat(viewModel.state.value.updatedTo).isEqualTo(3)
    }

    @Test
    fun `a newer version that couldn't be read is tried again when the user comes back`() = runTest(testDispatcher) {
        fun offer(version: Int) {
            newest = version
            ref = ArtifactVersionRef("a1", version)
            serves("a.css" to "a$version".encodeToByteArray())
        }
        offer(2)
        val viewModel = opened()
        coEvery { repository.version(ArtifactVersionRef("a1", 3)) } returns Result.Error(IOException())
        published.tryEmit(ArtifactVersionRef("a1", 3))
        advanceUntilIdle()
        assertThat(viewModel.text).isEqualTo("a2")

        offer(3)
        viewModel.catchUp()
        advanceUntilIdle()
        assertThat(viewModel.text).isEqualTo("a3")
        assertThat(viewModel.state.value.updatedTo).isEqualTo(3)

        viewModel.catchUp()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.file(ref, "a.css") }
    }

    @Test
    fun `an announced version leaves a newer one on screen, and one behind the newest gives way to that`() = runTest(testDispatcher) {
        permissions = PermissionBits.VIEW or PermissionBits.EDIT
        fun offer(version: Int) {
            newest = maxOf(newest, version)
            ref = ArtifactVersionRef("a1", version)
            serves("a.css" to "v$version".encodeToByteArray())
        }
        newest = 3
        offer(3)
        val behind = LibraryArtifactCodeViewModel(repository, "a1", 3, testDispatcher).also { advanceUntilIdle() }
        offer(5)
        offer(4)
        val ahead = LibraryArtifactCodeViewModel(repository, "a1", 5, testDispatcher).also { advanceUntilIdle() }

        published.tryEmit(ArtifactVersionRef("a1", 4))
        advanceUntilIdle()

        for (viewModel in listOf(ahead, behind)) {
            assertThat(viewModel.state.value.version).isEqualTo(5)
            assertThat(viewModel.text).isEqualTo("v5")
            assertThat(viewModel.state.value.canEdit).isTrue()
        }
    }

    @Test
    fun `a file asked for by name opens first`() = runTest(testDispatcher) {
        serves("a.css" to "a{}".encodeToByteArray(), "b.css" to "b{}".encodeToByteArray(), entry = "a.css")

        val viewModel = LibraryArtifactCodeViewModel(repository, "a1", 2, testDispatcher, path = "b.css").also { advanceUntilIdle() }

        assertThat(viewModel.state.value.file?.path).isEqualTo("b.css")
    }

    @Test
    fun `an entry the version doesn't list gives way to its first file`() = runTest(testDispatcher) {
        serves("a.css" to "a{}".encodeToByteArray(), entry = "gone.html")

        assertThat(opened().state.value.file?.path).isEqualTo("a.css")
    }

    @Test
    fun `a file over a mebibyte isn't fetched to say so, and one of a mebibyte is shown`() = runTest(testDispatcher) {
        serves("full.txt" to ByteArray(1_048_576) { 'x'.code.toByte() }, "over.txt" to ByteArray(1_048_577) { 'x'.code.toByte() })
        val viewModel = opened()
        assertThat(viewModel.content).isInstanceOf(LibraryCodeContent.Text::class.java)

        viewModel.choose(viewModel.file("over.txt"))
        advanceUntilIdle()

        assertThat(viewModel.content).isEqualTo(LibraryCodeContent.TooLarge)
        coVerify(exactly = 0) { repository.file(any(), "over.txt") }
    }

    @Test
    fun `a file that turns out larger than it was listed is too large too`() = runTest(testDispatcher) {
        serves("a.txt" to "a".encodeToByteArray())
        coEvery { repository.file(ref, "a.txt") } returns Result.Success(ByteArray(1_048_577) { 'x'.code.toByte() })

        assertThat(opened().content).isEqualTo(LibraryCodeContent.TooLarge)
    }

    @Test
    fun `the bytes and not the name decide whether a file is text`() = runTest(testDispatcher) {
        serves(
            "bad.txt" to byteArrayOf(0x61, 0xFF.toByte(), 0x62),
            "nul.txt" to byteArrayOf(0x61, 0, 0x62),
            "cut.txt" to byteArrayOf(0x61, 0xE2.toByte(), 0x82.toByte()),
            "photo.png" to "plain words".encodeToByteArray(),
            "bom.txt" to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 0x61),
        )
        val viewModel = opened()
        val texts = viewModel.state.value.files.associate { file ->
            viewModel.choose(file)
            advanceUntilIdle()
            file.path to viewModel.text.takeIf { viewModel.content != LibraryCodeContent.NotText }
        }

        assertThat(texts).containsExactly("bad.txt", null, "nul.txt", null, "cut.txt", null, "photo.png", "plain words", "bom.txt", "a")
    }

    @Test
    fun `a late answer doesn't replace the file chosen after it`() = runTest(testDispatcher) {
        serves("slow.txt" to "slow".encodeToByteArray(), "quick.txt" to "quick".encodeToByteArray())
        val slow = CompletableDeferred<Unit>()
        coEvery { repository.file(ref, "slow.txt") } coAnswers {
            withContext(NonCancellable) { slow.await() }
            Result.Success("slow".encodeToByteArray())
        }
        val viewModel = opened()

        viewModel.choose(viewModel.file("quick.txt"))
        advanceUntilIdle()
        slow.complete(Unit)
        advanceUntilIdle()

        assertThat(viewModel.state.value.file?.path).isEqualTo("quick.txt")
        assertThat(viewModel.text).isEqualTo("quick")
        assertThat((viewModel.content as LibraryCodeContent.Text).rows.size).isEqualTo(1)
    }

    @Test
    fun `a failed load is tried again where it stopped, and one of something gone says so`() = runTest(testDispatcher) {
        serves("a.txt" to "a".encodeToByteArray())
        coEvery { repository.version(ref) } returns Result.Error(IOException())
        val viewModel = opened()
        assertThat(viewModel.content).isEqualTo(LibraryCodeContent.Failed)
        assertThat(viewModel.state.value.file).isNull()

        serves("a.txt" to "a".encodeToByteArray())
        coEvery { repository.file(ref, "a.txt") } returns Result.Error(IOException())
        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.content).isEqualTo(LibraryCodeContent.Failed)
        assertThat(viewModel.state.value.file?.path).isEqualTo("a.txt")

        coEvery { repository.file(ref, "a.txt") } returns refused(403, "forbidden")
        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.content).isEqualTo(LibraryCodeContent.Gone)

        coEvery { repository.version(ref) } returns refused(404, "version_not_found")
        assertThat(opened().content).isEqualTo(LibraryCodeContent.Gone)
    }

    @Test
    fun `saving uses the file on screen, and fetches one that isn't shown`() = runTest(testDispatcher) {
        serves("a.txt" to "a".encodeToByteArray(), "big.bin" to ByteArray(1_048_577))
        val viewModel = opened()

        assertThat(viewModel.download(viewModel.file("a.txt")).bytes?.decodeToString()).isEqualTo("a")
        coVerify(exactly = 1) { repository.file(ref, "a.txt") }

        viewModel.choose(viewModel.file("big.bin"))
        advanceUntilIdle()
        assertThat(viewModel.download(viewModel.file("big.bin")).bytes?.size).isEqualTo(1_048_577)
        coEvery { repository.file(ref, "big.bin") } returns Result.Error(IOException())
        assertThat(viewModel.download(viewModel.file("big.bin"))).isEqualTo(AttachmentDownload.Failed)
    }

    @Test
    fun `a file is saved as one plain name, whatever its path says`() {
        val names = mapOf(
            "css/site.css" to "site.css",
            "../../etc/passwd" to "passwd",
            "/data/x.txt" to "x.txt",
            "a/.." to "download",
            "a/..\\..\\b.txt" to "_.._b.txt",
            "a/" to "download",
            "a/invoice‮fdp.exe" to "invoice_fdp.exe",
        )
        assertThat(names.keys.associateWith(::libraryFileName)).isEqualTo(names)
    }

    @Test
    fun `a file is handed on as what it is`() {
        val text = LibraryCodeContent.Text(codeRows("a"), null)
        assertThat(libraryFileMime("Index.HTML", text)).isEqualTo("text/html")
        assertThat(libraryFileMime("Dockerfile", text)).isNull()
        assertThat(libraryFileMime("pier.JPG", LibraryCodeContent.NotText)).isEqualTo("image/jpeg")
        assertThat(libraryFileMime("plan.pdf", LibraryCodeContent.NotText)).isEqualTo("application/pdf")
        assertThat(libraryFileMime("a.html", LibraryCodeContent.NotText)).isNull()
    }

    @Test
    fun `a file too large to look into goes by its name, and one whose name tells nothing goes as bytes`() {
        val names = mapOf(
            "data.JSON" to "application/json",
            "index.html" to "text/html",
            "photo.svg" to "image/svg+xml",
            "rows.csv" to "text/plain",
            "server.log" to "text/plain",
            "main.rs" to "text/plain",
            "pier.png" to "image/png",
            "plan.pdf" to "application/pdf",
            "app.apk" to null,
            "setup.exe" to null,
            "all.zip" to null,
            "data.bin" to null,
            "Makefile" to null,
        )
        assertThat(names.keys.associateWith { libraryFileMime(it, LibraryCodeContent.TooLarge) }).isEqualTo(names)
    }
}
