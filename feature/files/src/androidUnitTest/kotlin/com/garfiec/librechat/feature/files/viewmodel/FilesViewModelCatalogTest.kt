package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.FileCatalogView
import com.garfiec.librechat.core.model.response.FileListPage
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

/** The attach picker searching the server's catalog, or filtering the loaded list on an older server. */
@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModelCatalogTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fileRepository = mockk<FileRepository>(relaxed = true)
    private val detected = MutableStateFlow<DetectedBackend?>(null)
    private val configRepository = mockk<ConfigRepository>(relaxed = true) {
        every { detectedBackendVersion } returns MutableStateFlow(null)
        every { detectedBackend } returns detected
    }
    private val document = file("doc", "application/pdf")
    private val image = file("img", "image/png")
    private val audio = file("song", "audio/mpeg")

    private fun file(id: String, type: String) = FileObject(fileId = id, filename = id, filepath = "/f/$id", type = type, bytes = 1)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { fileRepository.getFiles() } returns Result.Success(listOf(document, image, audio))
        coEvery { fileRepository.getFilesPage(null, any(), any()) } returns
            Result.Success(FileListPage(listOf(document, image, audio)))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = FilesViewModel(
        fileRepository = fileRepository,
        configRepository = configRepository,
        conversationRepository = mockk { every { filesTrashed } returns MutableSharedFlow() },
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
    fun `the picker searches the server catalog where it is offered`() = runTest {
        detected.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        coEvery { fileRepository.getFileCatalog("", FileCatalogView.ALL, null) } returns
            Result.Success(FileListPage(listOf(document)))
        coEvery { fileRepository.getFileCatalog("", FileCatalogView.IMAGES, null) } returns
            Result.Success(FileListPage(listOf(image)))
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.catalogSearch).isEqualTo("")
        assertThat(viewModel.uiState.value.filters).isEqualTo(CATALOG_FILTERS)
        assertThat(viewModel.uiState.value.displayFiles.map { it.fileId }).containsExactly("doc")

        viewModel.setFilter(FileTypeFilter.IMAGES)
        advanceUntilIdle()
        viewModel.toggleFileSelection("img")

        assertThat(viewModel.uiState.value.displayFiles.map { it.fileId }).containsExactly("img")
        assertThat(viewModel.confirmSelection().map { it.fileId }).containsExactly("img")
    }

    @Test
    fun `the picker filters the loaded list on a server without the catalog`() = runTest {
        detected.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.enterPickerMode()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.catalogSearch).isNull()
        assertThat(viewModel.uiState.value.displayFiles).hasSize(3)
        coVerify(exactly = 0) { fileRepository.getFileCatalog(any(), any(), any()) }
    }
}
