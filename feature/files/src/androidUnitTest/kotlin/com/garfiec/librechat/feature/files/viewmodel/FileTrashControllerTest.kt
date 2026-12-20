package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.FileTrashResult
import com.garfiec.librechat.core.model.response.TrashPage
import com.garfiec.librechat.core.model.response.TrashedFile
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FileTrashControllerTest {

    private val fileRepository = mockk<FileRepository>(relaxed = true)
    private val listed = MutableStateFlow(
        listOf("file-1", "file-2", "file-3").map { id ->
            FileObject(fileId = id, filename = "$id.txt", filepath = "/files/$id", type = "text/plain", bytes = 1)
        },
    )
    private val notices = mutableListOf<FilesNotice>()
    private var restoredCount = 0

    private fun TestScope.controller() = FileTrashController(
        scope = this,
        fileRepository = fileRepository,
        listed = listed,
        onNotice = { notices += it },
        onRestored = { restoredCount++ },
    )

    @Test
    fun `a move takes the files off the list before the server answers`() = runTest {
        coEvery { fileRepository.moveFilesToTrash(any()) } returns Result.Success(FileTrashResult(changed = listOf("file-1")))
        val trash = controller()

        trash.moveToTrash(listOf("file-1"))

        assertThat(listed.value.map { it.fileId }).containsExactly("file-2", "file-3")
        advanceUntilIdle()
        assertThat(trash.pendingUndo.value?.count).isEqualTo(1)
        assertThat(notices).isEmpty()
    }

    @Test
    fun `Undo brings the trashed files back`() = runTest {
        coEvery { fileRepository.moveFilesToTrash(any()) } returns
            Result.Success(FileTrashResult(changed = listOf("file-1", "file-2")))
        coEvery { fileRepository.restoreFiles(listOf("file-1", "file-2")) } returns
            Result.Success(FileTrashResult(changed = listOf("file-1", "file-2")))
        val trash = controller()
        trash.moveToTrash(listOf("file-1", "file-2"))
        advanceUntilIdle()

        trash.undo(trash.pendingUndo.value!!.id)
        advanceUntilIdle()

        assertThat(listed.value.map { it.fileId }).containsExactly("file-3", "file-1", "file-2")
        assertThat(trash.pendingUndo.value).isNull()
        assertThat(notices).isEmpty()
    }

    @Test
    fun `a file the server could not move comes back flagged on the Undo`() = runTest {
        coEvery { fileRepository.moveFilesToTrash(any()) } returns
            Result.Success(FileTrashResult(changed = listOf("file-1"), failed = listOf("file-2")))
        val trash = controller()

        trash.moveToTrash(listOf("file-1", "file-2"))
        advanceUntilIdle()

        assertThat(listed.value.map { it.fileId }).containsExactly("file-3", "file-2")
        assertThat(trash.pendingUndo.value?.count).isEqualTo(1)
        assertThat(trash.pendingUndo.value?.someKept).isTrue()
        assertThat(notices).isEmpty()
    }

    @Test
    fun `a failed move puts every file back and offers no Undo`() = runTest {
        coEvery { fileRepository.moveFilesToTrash(any()) } returns Result.Error(message = "boom")
        val trash = controller()

        trash.moveToTrash(listOf("file-1"))
        advanceUntilIdle()

        assertThat(listed.value.map { it.fileId }).containsExactly("file-2", "file-3", "file-1")
        assertThat(trash.pendingUndo.value).isNull()
        assertThat(notices).containsExactly(FilesNotice.TRASH_FAILED)
    }

    @Test
    fun `a dismissed snackbar's Undo no longer restores`() = runTest {
        coEvery { fileRepository.moveFilesToTrash(any()) } returns Result.Success(FileTrashResult(changed = listOf("file-1")))
        val trash = controller()
        trash.moveToTrash(listOf("file-1"))
        advanceUntilIdle()
        val id = trash.pendingUndo.value!!.id

        trash.dropUndo(id)
        trash.undo(id)
        advanceUntilIdle()

        coVerify(exactly = 0) { fileRepository.restoreFiles(any()) }
    }

    @Test
    fun `the page loads when shown and leaves out a file past its purge time`() = runTest {
        coEvery { fileRepository.getTrashPage(null) } returns Result.Success(
            TrashPage(
                files = listOf(
                    TrashedFile(fileId = "t1", filename = "a.txt", purgeAfter = "2999-01-01T00:00:00Z"),
                    TrashedFile(fileId = "gone", filename = "c.txt", purgeAfter = "2000-01-01T00:00:00Z"),
                ),
                nextCursor = "c2",
            ),
        )
        val trash = controller()

        trash.setVisible(true)
        advanceUntilIdle()

        assertThat(trash.state.value.files.map { it.fileId }).containsExactly("t1")
        assertThat(trash.state.value.canLoadMore).isTrue()
    }

    @Test
    fun `a restored row leaves the page and the list reloads, and a purged one is gone even on a 404`() = runTest {
        coEvery { fileRepository.getTrashPage(null) } returns Result.Success(
            TrashPage(
                files = listOf(
                    TrashedFile(fileId = "t1", filename = "a.txt", purgeAfter = "2999-01-01T00:00:00Z"),
                    TrashedFile(fileId = "t2", filename = "b.txt", purgeAfter = "2999-01-01T00:00:00Z"),
                ),
            ),
        )
        coEvery { fileRepository.restoreFiles(listOf("t1")) } returns Result.Success(FileTrashResult(changed = listOf("t1")))
        coEvery { fileRepository.purgeFile("t2") } returns Result.Error(ApiException(404, "Not Found"))
        val trash = controller()
        trash.setVisible(true)
        advanceUntilIdle()

        trash.restore("t1")
        trash.purge("t2")
        advanceUntilIdle()

        assertThat(trash.state.value.files).isEmpty()
        assertThat(restoredCount).isEqualTo(1)
        assertThat(notices).isEmpty()
    }

    @Test
    fun `a purge the server could not finish keeps the row and says so`() = runTest {
        coEvery { fileRepository.getTrashPage(null) } returns Result.Success(
            TrashPage(files = listOf(TrashedFile(fileId = "t1", filename = "a.txt"))),
        )
        coEvery { fileRepository.purgeFile("t1") } returns Result.Error(ApiException(503, "Service Unavailable"))
        val trash = controller()
        trash.setVisible(true)
        advanceUntilIdle()

        trash.purge("t1")
        advanceUntilIdle()

        assertThat(trash.state.value.files.map { it.fileId }).containsExactly("t1")
        assertThat(trash.state.value.busyFileIds).isEmpty()
        assertThat(notices).containsExactly(FilesNotice.PURGE_FAILED)
    }

    @Test
    fun `the Trash count loads before the page is shown and follows moves restores and purges`() = runTest {
        coEvery { fileRepository.getTrashPage(null) } returns Result.Success(
            TrashPage(
                files = listOf(
                    TrashedFile(fileId = "t1", filename = "a.txt"),
                    TrashedFile(fileId = "t2", filename = "b.txt"),
                ),
                nextCursor = "next",
                total = 5,
            ),
        )
        coEvery { fileRepository.moveFilesToTrash(any()) } returns Result.Success(FileTrashResult(changed = listOf("file-1")))
        coEvery { fileRepository.restoreFiles(listOf("t1")) } returns Result.Success(FileTrashResult(changed = listOf("t1")))
        coEvery { fileRepository.purgeFile("t2") } returns Result.Success(Unit)
        val trash = controller()

        trash.loadCount()
        advanceUntilIdle()
        assertThat(trash.state.value.total).isEqualTo(5)

        trash.moveToTrash(listOf("file-1"))
        advanceUntilIdle()
        assertThat(trash.state.value.total).isEqualTo(6)

        trash.restore("t1")
        trash.purge("t2")
        advanceUntilIdle()
        assertThat(trash.state.value.total).isEqualTo(4)
    }

    @Test
    fun `a server that sends no total counts a complete first page`() = runTest {
        coEvery { fileRepository.getTrashPage(null) } returns Result.Success(
            TrashPage(files = listOf(TrashedFile(fileId = "t1", filename = "a.txt"))),
        )
        val trash = controller()

        trash.loadCount()
        advanceUntilIdle()

        assertThat(trash.state.value.total).isEqualTo(1)
    }
}
