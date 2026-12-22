package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.model.ConversationImportActions
import com.garfiec.librechat.core.model.ConversationImportJob
import com.garfiec.librechat.core.model.ConversationImportStates
import com.garfiec.librechat.core.model.ConversationImportSummary
import com.garfiec.librechat.feature.settings.screen.PickedExport
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

class ConversationImportViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<ConversationRepository>()
    private val detected = MutableStateFlow<DetectedBackend?>(DetectedBackend("0.8.10-rc1", BackendBuildClass.RC))
    private val config = mockk<ConfigRepository> { every { detectedBackend } returns detected }
    private val export = PickedExport("chats.zip", "application/zip", byteArrayOf(1, 2, 3))

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun job(state: String, imported: Int = 0) =
        ConversationImportJob(id = "j1", state = state, format = "chatgpt", total = 3, imported = imported)

    @Test
    fun `an older server imports through the legacy route and reports the counts`() = runTest {
        detected.value = DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL)
        coEvery { repository.importConversations(any(), "chats.zip", "application/zip") } returns
            Result.Success(ConversationImportSummary(imported = 4, failed = 1))
        val vm = ConversationImportViewModel(repository, config)

        vm.onPicked(export)
        advanceUntilIdle()

        assertThat(vm.uiState.value.notice).isEqualTo(ConversationImportNotice.Imported(4, 1))
        coVerify(exactly = 0) { repository.startImportJob(any(), any(), any()) }
    }

    @Test
    fun `a job is previewed, confirmed and polled until it completes`() = runTest {
        coEvery { repository.startImportJob(any(), any(), any()) } returns Result.Success(job(ConversationImportStates.INSPECTING))
        coEvery { repository.getImportJob() } returnsMany listOf(
            Result.Success(job(ConversationImportStates.READY)),
            Result.Success(job(ConversationImportStates.IMPORTING, imported = 1)),
            Result.Success(job(ConversationImportStates.COMPLETED, imported = 3)),
        )
        coEvery { repository.updateImportJob("j1", ConversationImportActions.CONFIRM) } returns
            Result.Success(job(ConversationImportStates.IMPORTING))
        val vm = ConversationImportViewModel(repository, config)

        vm.onPicked(export)
        dispatcher.scheduler.runCurrent()
        assertThat(vm.uiState.value.job?.state).isEqualTo(ConversationImportStates.READY)

        vm.confirm()
        advanceUntilIdle()

        assertThat(vm.uiState.value.job?.state).isEqualTo(ConversationImportStates.COMPLETED)
        assertThat(vm.uiState.value.job?.imported).isEqualTo(3)
        coVerify { repository.updateImportJob("j1", ConversationImportActions.CONFIRM) }
    }

    @Test
    fun `a second import while one runs says the server is busy`() = runTest {
        coEvery { repository.startImportJob(any(), any(), any()) } returns
            Result.Error(ApiException(statusCode = 409, message = "busy"))
        val vm = ConversationImportViewModel(repository, config)

        vm.onPicked(export)
        advanceUntilIdle()

        assertThat(vm.uiState.value.notice).isEqualTo(ConversationImportNotice.Failed(ConversationImportError.BUSY))
        assertThat(vm.uiState.value.uploading).isFalse()
    }
}
