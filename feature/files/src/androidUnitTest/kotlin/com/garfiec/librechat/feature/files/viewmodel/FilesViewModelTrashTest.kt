package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileTrashResult
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** How a delete reaches the File Trash, or the final delete on a server without one. */
@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModelTrashTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fileRepository = mockk<FileRepository>(relaxed = true)
    private val detected = MutableStateFlow<DetectedBackend?>(null)
    private val filesTrashed = MutableSharedFlow<Boolean>()
    private val conversationRepository = mockk<ConversationRepository>(relaxed = true) {
        every { filesTrashed } returns this@FilesViewModelTrashTest.filesTrashed
    }
    private val configRepository = mockk<ConfigRepository>(relaxed = true) {
        every { detectedBackendVersion } returns MutableStateFlow(null)
        every { detectedBackend } returns detected
    }
    private val files = listOf("file-1", "file-2", "file-3").map { id ->
        FileObject(fileId = id, filename = "$id.txt", filepath = "/files/$id", type = "text/plain", bytes = 1)
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { fileRepository.getFiles() } returns Result.Success(files)
        coEvery { fileRepository.getFilesPage(null, any(), any()) } returns Result.Success(FileListPage(files = files))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = FilesViewModel(
        fileRepository = fileRepository,
        configRepository = configRepository,
        conversationRepository = conversationRepository,
        fileReader = mockk(relaxed = true),
        serverDataStore = mockk(relaxed = true),
        settingsDataStore = mockk(relaxed = true) {
            every { filesViewMode } returns flowOf(null)
            every { filesSortField } returns flowOf(null)
            every { filesSortOrder } returns flowOf(null)
        },
        ioDispatcher = testDispatcher,
    )

    @Test
    fun `a delete on a server with a Trash moves the files there and offers them back`() = runTest {
        detected.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        coEvery { fileRepository.moveFilesToTrash(any()) } returns
            Result.Success(FileTrashResult(changed = listOf("file-1", "file-2")))
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.enterSelectionMode("file-1")
        viewModel.toggleFileSelection("file-2")

        viewModel.deleteSelected()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles.map { it.fileId }).containsExactly("file-3")
        assertThat(state.trashUndo?.count).isEqualTo(2)
        assertThat(state.isSelectionMode).isFalse()
        assertThat(state.filters).contains(FileTypeFilter.TRASH)
        coVerify(exactly = 0) { fileRepository.deleteFiles(any()) }
    }

    @Test
    fun `a server without a Trash keeps the final delete and has no Trash page`() = runTest {
        coEvery { fileRepository.deleteFiles(any()) } returns Result.Success(DeleteFilesResponse())
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.deleteFile("file-1")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.trashUndo).isNull()
        assertThat(viewModel.uiState.value.filters).doesNotContain(FileTypeFilter.TRASH)
        coVerify(exactly = 0) { fileRepository.moveFilesToTrash(any()) }
        coVerify { fileRepository.deleteFiles(any()) }
    }

    @Test
    fun `chat files moving to Trash reload the list, and again while some are still moving`() = runTest {
        viewModel()
        advanceUntilIdle()
        coVerify(exactly = 1) { fileRepository.getFiles() }

        filesTrashed.emit(false)
        advanceUntilIdle()
        coVerify(exactly = 2) { fileRepository.getFiles() }

        filesTrashed.emit(true)
        advanceUntilIdle()
        coVerify(exactly = 5) { fileRepository.getFiles() }
    }
}
