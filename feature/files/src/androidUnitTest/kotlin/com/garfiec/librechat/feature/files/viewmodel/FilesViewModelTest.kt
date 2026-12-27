package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.pdf.PdfPasswordProtectedException
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.DeleteFilesResponse
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.garfiec.librechat.core.ui.components.PdfPasswordPromptUi
import com.garfiec.librechat.feature.files.platform.FileReader
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val fileRepository = mockk<FileRepository>(relaxed = true)
    private val backendVersionFlow = MutableStateFlow<String?>(null)
    private val detectedBackendFlow = MutableStateFlow<DetectedBackend?>(null)
    private val configRepository = mockk<ConfigRepository>(relaxed = true) {
        every { detectedBackendVersion } returns backendVersionFlow
        every { detectedBackend } returns detectedBackendFlow
    }
    private val fileReader = mockk<FileReader>(relaxed = true)
    private val serverDataStore = mockk<ServerDataStore>(relaxed = true)
    private val settingsDataStore = mockk<SettingsDataStore>(relaxed = true)

    // In-memory backing for the persisted sort/view-mode so setters round-trip through the flows.
    private val filesViewModeFlow = MutableStateFlow<String?>(null)
    private val filesSortFieldFlow = MutableStateFlow<String?>(null)
    private val filesSortOrderFlow = MutableStateFlow<String?>(null)

    private lateinit var viewModel: FilesViewModel

    private val testFiles = listOf(
        FileObject(
            fileId = "file-1",
            filename = "document.pdf",
            filepath = "/files/user1/document.pdf",
            type = "application/pdf",
            bytes = 1024L,
            createdAt = "2026-02-19T10:00:00.000Z",
        ),
        FileObject(
            fileId = "file-2",
            filename = "photo.jpg",
            filepath = "/images/user1/photo.jpg",
            type = "image/jpeg",
            bytes = 2048L,
            createdAt = "2026-02-18T10:00:00.000Z",
        ),
        FileObject(
            fileId = "file-3",
            filename = "song.mp3",
            filepath = "/audio/user1/song.mp3",
            type = "audio/mpeg",
            bytes = 4096L,
            createdAt = "2026-02-17T10:00:00.000Z",
        ),
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { fileRepository.getFiles() } returns Result.Success(testFiles)
        every { serverDataStore.getBaseUrl() } returns "https://chat.example.com"
        every { settingsDataStore.filesViewMode } returns filesViewModeFlow
        every { settingsDataStore.filesSortField } returns filesSortFieldFlow
        every { settingsDataStore.filesSortOrder } returns filesSortOrderFlow
        coEvery { settingsDataStore.setFilesViewMode(any()) } answers { filesViewModeFlow.value = firstArg() }
        coEvery { settingsDataStore.setFilesSort(any(), any()) } answers {
            filesSortFieldFlow.value = firstArg()
            filesSortOrderFlow.value = secondArg()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = FilesViewModel(
        fileRepository = fileRepository,
        configRepository = configRepository,
        conversationRepository = mockk { every { filesTrashed } returns MutableSharedFlow() },
        fileReader = fileReader,
        serverDataStore = serverDataStore,
        settingsDataStore = settingsDataStore,
        ioDispatcher = testDispatcher,
    )

    @Test
    fun `initial state loads files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles).hasSize(3)
        assertThat(state.isLoading).isFalse()
        assertThat(state.hasFiles).isTrue()
    }

    @Test
    fun `a generated image shows without its storage id, and a producer's name wins`() = runTest {
        val generated = testFiles[1].copy(fileId = "img-1", filename = "img-1-sunset.png", context = "image_generation")
        val named = testFiles[0].copy(filename = "file-1-report.pdf", originalName = "Q3 report.pdf")
        val uploaded = testFiles[2].copy(filename = "file-3-song.mp3")
        coEvery { fileRepository.getFiles() } returns Result.Success(listOf(generated, named, uploaded))

        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.displayFiles.map { it.filename })
            .containsExactly("sunset.png", "Q3 report.pdf", "file-3-song.mp3")
    }

    @Test
    fun `loadFiles error shows error message`() = runTest {
        coEvery { fileRepository.getFiles() } returns Result.Error(message = "Network error")

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo("Network error")
        assertThat(state.isLoading).isFalse()
    }

    @Test
    fun `empty file list shows hasFiles false`() = runTest {
        coEvery { fileRepository.getFiles() } returns Result.Success(emptyList())

        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.hasFiles).isFalse()
        assertThat(viewModel.uiState.value.displayFiles).isEmpty()
    }

    @Test
    fun `setFilter with IMAGES shows only image files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setFilter(FileTypeFilter.IMAGES)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles).hasSize(1)
        assertThat(state.displayFiles[0].fileId).isEqualTo("file-2")
        assertThat(state.selectedFilter).isEqualTo(FileTypeFilter.IMAGES)
    }

    @Test
    fun `every filter's page is ready before it is selected`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        val pages = viewModel.uiState.value.filesByFilter
        assertThat(viewModel.uiState.value.selectedFilter).isEqualTo(FileTypeFilter.ALL)
        assertThat(pages[FileTypeFilter.ALL]!!.map { it.fileId }).containsExactlyElementsIn(
            viewModel.uiState.value.displayFiles.map { it.fileId },
        ).inOrder()
        assertThat(pages[FileTypeFilter.IMAGES]!!.map { it.fileId }).containsExactly("file-2")
        assertThat(pages[FileTypeFilter.DOCUMENTS]!!.map { it.fileId }).containsExactly("file-1")
    }

    @Test
    fun `image preview opens from a page swiped to before the filter follows`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.setFilter(FileTypeFilter.DOCUMENTS)
        advanceUntilIdle()

        viewModel.openImagePreview("file-2")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.mediaPreview).isNotNull()
    }

    @Test
    fun `setFilter with DOCUMENTS shows only document files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setFilter(FileTypeFilter.DOCUMENTS)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles).hasSize(1)
        assertThat(state.displayFiles[0].fileId).isEqualTo("file-1")
    }

    @Test
    fun `setFilter with AUDIO shows only audio files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setFilter(FileTypeFilter.AUDIO)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.displayFiles).hasSize(1)
        assertThat(viewModel.uiState.value.displayFiles[0].fileId).isEqualTo("file-3")
    }

    @Test
    fun `setFilter with ALL shows all files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setFilter(FileTypeFilter.IMAGES)
        advanceUntilIdle()
        viewModel.setFilter(FileTypeFilter.ALL)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.displayFiles).hasSize(3)
    }

    @Test
    fun `deleteFile removes file from list on success`() = runTest {
        coEvery { fileRepository.deleteFiles(any()) } returns Result.Success(DeleteFilesResponse())

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.deleteFile("file-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles).hasSize(2)
        assertThat(state.displayFiles.any { it.fileId == "file-1" }).isFalse()
    }

    @Test
    fun `deleteFile error shows error message`() = runTest {
        coEvery { fileRepository.deleteFiles(any()) } returns
            Result.Error(message = "Delete failed")

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.deleteFile("file-1")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo("Delete failed")
        assertThat(viewModel.uiState.value.displayFiles).hasSize(3)
    }

    @Test
    fun `refresh reloads files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isRefreshing).isFalse()
        coVerify(exactly = 2) { fileRepository.getFiles() }
    }

    @Test
    fun `a paging server is read a page at a time, and a failed page stops paging until a refresh`() = runTest {
        detectedBackendFlow.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        // Pages come in updatedAt order, which the date sort keeps.
        val edited = testFiles[1].copy(updatedAt = "2026-02-20T10:00:00.000Z")
        coEvery { fileRepository.getFilesPage(null, FileListSortBy.UPDATED_AT, true) } returns
            Result.Success(FileListPage(files = listOf(edited, testFiles[0]), nextCursor = "c2"))
        coEvery { fileRepository.getFilesPage("c2", FileListSortBy.UPDATED_AT, true) } returnsMany listOf(
            Result.Error(message = "boom"),
            Result.Success(FileListPage(files = testFiles.drop(1), nextCursor = null)),
        )
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canLoadMore).isFalse()

        viewModel.refresh()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.canLoadMore).isTrue()
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.displayFiles.map { it.fileId })
            .containsExactly("file-2", "file-1", "file-3").inOrder()
        // A row shows the date that order is by: updatedAt, else createdAt.
        assertThat(viewModel.uiState.value.displayFiles.map { it.date })
            .containsExactly(edited.updatedAt, testFiles[0].createdAt, testFiles[2].createdAt).inOrder()
        assertThat(viewModel.uiState.value.canLoadMore).isFalse()
        coVerify(exactly = 0) { fileRepository.getFiles() }
    }

    @Test
    fun `a sort change on a partly loaded list asks the server again in the new order`() = runTest {
        detectedBackendFlow.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        coEvery { fileRepository.getFilesPage(null, any(), any()) } returns
            Result.Success(FileListPage(files = testFiles.take(1), nextCursor = "c2"))
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.setSort(FileSortField.NAME, FileSortOrder.ASCENDING)
        advanceUntilIdle()
        coVerify { fileRepository.getFilesPage(null, FileListSortBy.FILENAME, false) }
    }

    @Test
    fun `dismissError clears error state`() = runTest {
        coEvery { fileRepository.getFiles() } returns Result.Error(message = "Error")

        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isNotNull()

        viewModel.dismissError()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `enterSelectionMode enables selection with initial file`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isSelectionMode).isTrue()
        assertThat(state.selectedFileIds).containsExactly("file-1")
    }

    @Test
    fun `toggleFileSelection adds and removes files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()

        viewModel.toggleFileSelection("file-2")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedFileIds).containsExactly("file-1", "file-2")

        viewModel.toggleFileSelection("file-1")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedFileIds).containsExactly("file-2")
    }

    @Test
    fun `toggleFileSelection exits selection mode when last file deselected`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()

        viewModel.toggleFileSelection("file-1")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isSelectionMode).isFalse()
        assertThat(viewModel.uiState.value.selectedFileIds).isEmpty()
    }

    @Test
    fun `exitSelectionMode clears selection`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()

        viewModel.exitSelectionMode()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isSelectionMode).isFalse()
        assertThat(viewModel.uiState.value.selectedFileIds).isEmpty()
    }

    @Test
    fun `deleteSelected removes selected files on success`() = runTest {
        coEvery { fileRepository.deleteFiles(any()) } returns Result.Success(DeleteFilesResponse())

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-2")
        advanceUntilIdle()

        viewModel.deleteSelected()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles).hasSize(1)
        assertThat(state.displayFiles[0].fileId).isEqualTo("file-3")
        assertThat(state.isSelectionMode).isFalse()
    }

    @Test
    fun `deleteSelected keeps the files the server reported as failed`() = runTest {
        // v0.8.8-rc2: a PARTIAL delete answers 200 with the failures in the body. Treating that
        // as "all gone" drops rows for files that are still on the server, and the list only
        // disagrees with reality until the next refresh — no error, nothing to see.
        coEvery { fileRepository.deleteFiles(any()) } returns Result.Success(
            DeleteFilesResponse(
                message = "Some files could not be deleted",
                deletedFileIds = listOf("file-1"),
                failedFileIds = listOf("file-2"),
            ),
        )

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterSelectionMode("file-1")
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-2")
        advanceUntilIdle()

        viewModel.deleteSelected()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles.map { it.fileId }).containsExactly("file-2", "file-3")
        // The failed one stays selected so the user can retry it without re-picking.
        assertThat(state.isSelectionMode).isTrue()
        assertThat(state.selectedFileIds).containsExactly("file-2")
        assertThat(state.error).isEqualTo("Some files could not be deleted")
    }

    @Test
    fun `deleteFile keeps the row when the server reports it failed`() = runTest {
        coEvery { fileRepository.deleteFiles(any()) } returns Result.Success(
            DeleteFilesResponse(message = "Some files could not be deleted", failedFileIds = listOf("file-1")),
        )

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.deleteFile("file-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.displayFiles.any { it.fileId == "file-1" }).isTrue()
        assertThat(state.error).isEqualTo("Some files could not be deleted")
    }

    @Test
    fun `view mode starts on grid and toggles to list and back`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.viewMode).isEqualTo(FileViewMode.GRID)

        viewModel.toggleViewMode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.viewMode).isEqualTo(FileViewMode.LIST)

        viewModel.toggleViewMode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.viewMode).isEqualTo(FileViewMode.GRID)
    }

    @Test
    fun `toggleViewMode persists the new mode`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.toggleViewMode()
        advanceUntilIdle()

        coVerify { settingsDataStore.setFilesViewMode(FileViewMode.LIST.toStorageString()) }
    }

    @Test
    fun `persisted view mode hydrates initial state`() = runTest {
        filesViewModeFlow.value = FileViewMode.LIST.toStorageString()

        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.viewMode).isEqualTo(FileViewMode.LIST)
    }

    @Test
    fun `setSort updates sort field and order`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setSort(FileSortField.NAME, FileSortOrder.ASCENDING)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.sortField).isEqualTo(FileSortField.NAME)
        assertThat(state.sortOrder).isEqualTo(FileSortOrder.ASCENDING)
    }

    @Test
    fun `setSort persists the field and order`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.setSort(FileSortField.NAME, FileSortOrder.ASCENDING)
        advanceUntilIdle()

        coVerify {
            settingsDataStore.setFilesSort(
                FileSortField.NAME.toStorageString(),
                FileSortOrder.ASCENDING.toStorageString(),
            )
        }
    }

    @Test
    fun `persisted sort hydrates initial state`() = runTest {
        filesSortFieldFlow.value = FileSortField.NAME.toStorageString()
        filesSortOrderFlow.value = FileSortOrder.ASCENDING.toStorageString()

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.sortField).isEqualTo(FileSortField.NAME)
        assertThat(state.sortOrder).isEqualTo(FileSortOrder.ASCENDING)
    }

    @Test
    fun `filter is not persisted across sessions`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.setFilter(FileTypeFilter.IMAGES)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedFilter).isEqualTo(FileTypeFilter.IMAGES)

        // A fresh ViewModel (new app session) starts back at ALL — the filter was never persisted.
        val next = createViewModel()
        advanceUntilIdle()
        assertThat(next.uiState.value.selectedFilter).isEqualTo(FileTypeFilter.ALL)
    }

    @Test
    fun `downloadFileBytes returns null for blank userId`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        val result = viewModel.downloadFileBytes("file-1", null)
        assertThat(result).isNull()
    }

    @Test
    fun `downloadFileBytes returns bytes on success`() = runTest {
        val bytes = byteArrayOf(1, 2, 3)
        coEvery { fileRepository.downloadFile("user-1", "file-1") } returns Result.Success(bytes)

        viewModel = createViewModel()
        advanceUntilIdle()

        val result = viewModel.downloadFileBytes("file-1", "user-1")
        assertThat(result).isEqualTo(bytes)
    }

    @Test
    fun `downloadFileBytes returns null on error`() = runTest {
        coEvery { fileRepository.downloadFile("user-1", "file-1") } returns
            Result.Error(message = "Not found")

        viewModel = createViewModel()
        advanceUntilIdle()

        val result = viewModel.downloadFileBytes("file-1", "user-1")
        assertThat(result).isNull()
    }

    @Test
    fun `selectAll selects all visible files`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterEditMode()
        advanceUntilIdle()
        viewModel.selectAll()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedFileIds)
            .containsExactly("file-1", "file-2", "file-3")
    }

    @Test
    fun `selectAll keeps picks made under a different filter`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        // Pick the image while the Images filter is active...
        viewModel.setFilter(FileTypeFilter.IMAGES)
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-2")
        // ...then switch to Documents and Select All. The image pick must survive.
        viewModel.setFilter(FileTypeFilter.DOCUMENTS)
        advanceUntilIdle()
        viewModel.selectAll()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedFileIds)
            .containsExactly("file-1", "file-2")
    }

    @Test
    fun `enterPickerMode enables sticky empty selection`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isPickerMode).isTrue()
        assertThat(state.isSelectionMode).isTrue()
        assertThat(state.selectedFileIds).isEmpty()
    }

    @Test
    fun `picker mode keeps selection mode when last file deselected`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-1")
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-1")
        advanceUntilIdle()

        // Unlike the delete flow, emptying the picker selection must not exit selection mode.
        assertThat(viewModel.uiState.value.isPickerMode).isTrue()
        assertThat(viewModel.uiState.value.isSelectionMode).isTrue()
        assertThat(viewModel.uiState.value.selectedFileIds).isEmpty()
    }

    @Test
    fun `confirmSelection returns the picked file objects`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()
        viewModel.toggleFileSelection("file-1")
        viewModel.toggleFileSelection("file-3")
        advanceUntilIdle()

        val picked = viewModel.confirmSelection()
        assertThat(picked.map { it.fileId }).containsExactly("file-1", "file-3")
    }

    @Test
    fun `confirmSelection is empty when nothing picked`() = runTest {
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()

        assertThat(viewModel.confirmSelection()).isEmpty()
    }

    @Test
    fun `late backend-version detection updates picker mime types`() = runTest {
        coEvery { fileRepository.getFileConfig() } returns Result.Success(
            FileUploadConfig(
                supportedMimeTypes = listOf(
                    "^application/pdf$",
                    "^application/vnd\\.openxmlformats-officedocument\\.presentationml\\.template$",
                ),
            ),
        )

        viewModel = createViewModel()
        advanceUntilIdle()

        // Version still undetected: .potx is withheld, the rest of the allowlist is offered.
        assertThat(viewModel.uiState.value.pickerMimeTypes).containsExactly("application/pdf")

        // Detection resolving after the config load must widen the picker in place.
        backendVersionFlow.value = "0.8.8-rc1"
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pickerMimeTypes).containsExactly(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
        )
    }

    private fun pickPdf() {
        every { fileReader.getFileName("picked") } returns "grades.pdf"
        every { fileReader.getMimeType("picked") } returns "application/pdf"
        every { fileReader.readBytes("picked") } returns ByteArray(10)
    }

    private fun uploadAnswers(password: String?, result: Result<FileObject>) = coEvery {
        fileRepository.uploadFile(
            bytes = any(), filename = any(), type = any(), fileId = any(), endpoint = any(),
            model = any(), agentId = any(), toolResource = any(), messageFile = any(),
            width = any(), height = any(), onProgress = any(), pdfPassword = password,
        )
    } returns result

    @Test
    fun `a password-protected PDF prompts instead of showing an error`() = runTest {
        pickPdf()
        uploadAnswers(null, Result.Error(exception = PdfPasswordProtectedException(incorrectPassword = false), message = "x"))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.uploadFile("picked")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.pdfPasswordPrompt).isEqualTo(PdfPasswordPromptUi("grades.pdf", incorrectPassword = false))
        assertThat(state.error).isNull()
        assertThat(state.isUploading).isFalse()
    }

    @Test
    fun `the typed password re-uploads the same file`() = runTest {
        pickPdf()
        uploadAnswers(null, Result.Error(exception = PdfPasswordProtectedException(incorrectPassword = false)))
        uploadAnswers("hunter2", Result.Success(testFiles.first().copy(fileId = "new")))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.uploadFile("picked")
        advanceUntilIdle()
        viewModel.submitPdfPassword("hunter2")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.pdfPasswordPrompt).isNull()
        assertThat(state.displayFiles.map { it.fileId }).contains("new")
    }

    @Test
    fun `a wrong password prompts again and dismissing drops it`() = runTest {
        pickPdf()
        uploadAnswers(null, Result.Error(exception = PdfPasswordProtectedException(incorrectPassword = false)))
        uploadAnswers("nope", Result.Error(exception = PdfPasswordProtectedException(incorrectPassword = true)))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.uploadFile("picked")
        advanceUntilIdle()
        viewModel.submitPdfPassword("nope")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pdfPasswordPrompt?.incorrectPassword).isTrue()

        viewModel.dismissPdfPassword()
        advanceUntilIdle()
        viewModel.submitPdfPassword("late")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pdfPasswordPrompt).isNull()
        coVerify(exactly = 0) {
            fileRepository.uploadFile(
                bytes = any(), filename = any(), type = any(), fileId = any(), endpoint = any(),
                model = any(), agentId = any(), toolResource = any(), messageFile = any(),
                width = any(), height = any(), onProgress = any(), pdfPassword = "late",
            )
        }
    }
}
