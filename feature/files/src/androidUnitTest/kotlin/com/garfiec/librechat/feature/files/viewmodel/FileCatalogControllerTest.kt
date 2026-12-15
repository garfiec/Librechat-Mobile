package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.FileCatalogView
import com.garfiec.librechat.core.model.response.FileListPage
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileCatalogControllerTest {

    private val repository = mockk<FileRepository>()
    private val errors = mutableListOf<String?>()

    private fun file(id: String, type: String = "application/pdf") =
        FileObject(fileId = id, filename = "$id.pdf", filepath = "/files/$id", type = type, bytes = 1L)

    private fun TestScope.controller() = FileCatalogController(
        scope = this,
        fileRepository = repository,
        onError = { errors += it },
        debounceMs = 300,
    )

    @Test
    fun `a page loads its own view the first time it is shown`() = runTest {
        coEvery { repository.getFileCatalog("", FileCatalogView.ALL, null) } returns
            Result.Success(FileListPage(listOf(file("a")), nextCursor = "c1"))
        coEvery { repository.getFileCatalog("", FileCatalogView.IMAGES, null) } returns
            Result.Success(FileListPage(listOf(file("img", "image/png"))))
        val catalog = controller()

        catalog.show(FileTypeFilter.ALL)
        advanceUntilIdle()
        catalog.show(FileTypeFilter.IMAGES)
        advanceUntilIdle()
        catalog.show(FileTypeFilter.ALL)
        advanceUntilIdle()

        val lists = catalog.state.value.lists
        assertThat(lists[FileTypeFilter.ALL]?.files?.map { it.fileId }).containsExactly("a")
        assertThat(lists[FileTypeFilter.ALL]?.nextCursor).isEqualTo("c1")
        assertThat(lists[FileTypeFilter.IMAGES]?.files?.map { it.fileId }).containsExactly("img")
        coVerify(exactly = 1) { repository.getFileCatalog("", FileCatalogView.ALL, null) }
    }

    @Test
    fun `typing searches once it pauses and drops every page`() = runTest {
        coEvery { repository.getFileCatalog(any(), any(), null) } returns Result.Success(FileListPage(listOf(file("a"))))
        coEvery { repository.getFileCatalog("budget", FileCatalogView.DOCUMENTS, null) } returns
            Result.Success(FileListPage(listOf(file("budget"))))
        val catalog = controller()
        catalog.show(FileTypeFilter.IMAGES)
        catalog.show(FileTypeFilter.DOCUMENTS)
        advanceUntilIdle()

        catalog.setQuery("bud")
        advanceTimeBy(100)
        catalog.setQuery(" budget ")
        assertThat(catalog.state.value.query).isEqualTo(" budget ")
        advanceTimeBy(301)
        runCurrent()

        val lists = catalog.state.value.lists
        assertThat(lists.keys).containsExactly(FileTypeFilter.DOCUMENTS)
        assertThat(lists[FileTypeFilter.DOCUMENTS]?.files?.map { it.fileId }).containsExactly("budget")
        coVerify(exactly = 0) { repository.getFileCatalog("bud", any(), any()) }
    }

    @Test
    fun `the next page appends without repeats and a failed one stops paging`() = runTest {
        coEvery { repository.getFileCatalog("", FileCatalogView.ALL, null) } returns
            Result.Success(FileListPage(listOf(file("a"), file("b")), nextCursor = "c1"))
        coEvery { repository.getFileCatalog("", FileCatalogView.ALL, "c1") } returns
            Result.Success(FileListPage(listOf(file("b"), file("c")), nextCursor = "c2"))
        coEvery { repository.getFileCatalog("", FileCatalogView.ALL, "c2") } returns Result.Error(Exception(), "nope")
        val catalog = controller()
        catalog.show(FileTypeFilter.ALL)
        advanceUntilIdle()

        catalog.loadMore()
        advanceUntilIdle()
        catalog.loadMore()
        advanceUntilIdle()
        catalog.loadMore()
        advanceUntilIdle()

        val list = catalog.state.value.lists.getValue(FileTypeFilter.ALL)
        assertThat(list.files.map { it.fileId }).containsExactly("a", "b", "c").inOrder()
        assertThat(list.loadMoreFailed).isTrue()
        assertThat(errors).containsExactly("nope")
        coVerify(exactly = 1) { repository.getFileCatalog("", FileCatalogView.ALL, "c2") }
    }

    @Test
    fun `an answer for an older search is dropped`() = runTest {
        coEvery { repository.getFileCatalog("", FileCatalogView.ALL, null) } coAnswers {
            kotlinx.coroutines.delay(1_000)
            Result.Success(FileListPage(listOf(file("stale"))))
        }
        coEvery { repository.getFileCatalog("new", FileCatalogView.ALL, null) } returns
            Result.Success(FileListPage(listOf(file("fresh"))))
        val catalog = controller()
        catalog.show(FileTypeFilter.ALL)
        runCurrent()

        catalog.setQuery("new")
        advanceUntilIdle()

        assertThat(catalog.state.value.lists[FileTypeFilter.ALL]?.files?.map { it.fileId }).containsExactly("fresh")
    }
}
