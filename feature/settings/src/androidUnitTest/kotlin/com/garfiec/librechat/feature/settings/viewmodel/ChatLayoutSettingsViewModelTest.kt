package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.ChatLayoutConstants
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.model.preferences.ChatFontSize
import com.garfiec.librechat.core.model.preferences.ChatHeaderAlignment
import com.garfiec.librechat.core.model.preferences.ChatHeaderContent
import com.garfiec.librechat.core.model.preferences.StepLineStyle
import com.google.common.truth.Truth.assertThat
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class ChatLayoutSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val settingsDataStore = mockk<SettingsDataStore>(relaxed = true)
    private val preferenceStore = mockk<PreferenceStore>(relaxed = true)
    private val layoutStyle = MutableStateFlow(ChatLayoutConstants.THREAD)
    private val showBubbles = MutableStateFlow(false)
    private val showAvatars = MutableStateFlow(true)
    private val fontSize = MutableStateFlow(ChatFontSize.MEDIUM)
    private val headerContent = MutableStateFlow(ChatHeaderContent.TITLE)
    private val headerAlignment = MutableStateFlow(ChatHeaderAlignment.LEFT)
    private val stepLines = MutableStateFlow(StepLineStyle.CURVED)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { settingsDataStore.chatLayoutStyle } returns layoutStyle
        every { settingsDataStore.showBubbles } returns showBubbles
        every { settingsDataStore.showAvatars } returns showAvatars
        every { settingsDataStore.chatFontSize } returns fontSize
        every { settingsDataStore.chatHeaderContent } returns headerContent
        every { settingsDataStore.chatHeaderAlignment } returns headerAlignment
        every { preferenceStore.observe(AppPreferences.StepLines) } returns stepLines
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `uiState follows the store`() = runTest {
        val viewModel = ChatLayoutSettingsViewModel(settingsDataStore, preferenceStore)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value).isEqualTo(ChatLayoutSettingsUiState())

        layoutStyle.value = ChatLayoutConstants.TWO_SIDED
        showBubbles.value = true
        showAvatars.value = false
        fontSize.value = ChatFontSize.LARGE
        headerContent.value = ChatHeaderContent.MODEL
        headerAlignment.value = ChatHeaderAlignment.FILL
        stepLines.value = StepLineStyle.THREAD
        advanceUntilIdle()

        assertThat(viewModel.uiState.value).isEqualTo(
            ChatLayoutSettingsUiState(
                layoutStyle = ChatLayoutConstants.TWO_SIDED,
                showBubbles = true,
                showAvatars = false,
                fontSize = ChatFontSize.LARGE,
                headerContent = ChatHeaderContent.MODEL,
                headerAlignment = ChatHeaderAlignment.FILL,
                stepLineStyle = StepLineStyle.THREAD,
            ),
        )
    }

    @Test
    fun `setters write the store`() = runTest {
        val viewModel = ChatLayoutSettingsViewModel(settingsDataStore, preferenceStore)

        viewModel.setLayoutStyle(ChatLayoutConstants.TWO_SIDED)
        viewModel.setShowBubbles(true)
        viewModel.setShowAvatars(false)
        viewModel.setFontSize(ChatFontSize.SMALL)
        viewModel.setHeaderContent(ChatHeaderContent.NONE)
        viewModel.setHeaderAlignment(ChatHeaderAlignment.CENTER)
        viewModel.setStepLineStyle(StepLineStyle.THREAD)
        advanceUntilIdle()

        coVerify { settingsDataStore.setChatLayoutStyle(ChatLayoutConstants.TWO_SIDED) }
        coVerify { settingsDataStore.setShowBubbles(true) }
        coVerify { settingsDataStore.setShowAvatars(false) }
        coVerify { settingsDataStore.setChatFontSize(ChatFontSize.SMALL) }
        coVerify { settingsDataStore.setChatHeaderContent(ChatHeaderContent.NONE) }
        coVerify { settingsDataStore.setChatHeaderAlignment(ChatHeaderAlignment.CENTER) }
        coVerify { preferenceStore.set(AppPreferences.StepLines, StepLineStyle.THREAD) }
    }
}
