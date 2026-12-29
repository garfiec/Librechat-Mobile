package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.model.preferences.ChatFontSize
import com.garfiec.librechat.core.model.preferences.ChatHeaderAlignment
import com.garfiec.librechat.core.model.preferences.ChatHeaderContent
import com.garfiec.librechat.core.model.preferences.StepLineStyle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Backs the Chat appearance page: message layout, bubbles, avatars, text size, the title bar and step lines. */
class ChatLayoutSettingsViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val preferenceStore: PreferenceStore,
) : ViewModel() {

    val uiState: StateFlow<ChatLayoutSettingsUiState> = combine(
        settingsDataStore.chatLayoutStyle,
        settingsDataStore.showBubbles,
        settingsDataStore.showAvatars,
        settingsDataStore.chatFontSize,
        combine(settingsDataStore.chatHeaderContent, settingsDataStore.chatHeaderAlignment, ::Pair),
    ) { layoutStyle, showBubbles, showAvatars, fontSize, (headerContent, headerAlignment) ->
        ChatLayoutSettingsUiState(
            layoutStyle = layoutStyle,
            showBubbles = showBubbles,
            showAvatars = showAvatars,
            fontSize = fontSize,
            headerContent = headerContent,
            headerAlignment = headerAlignment,
        )
    }.combine(preferenceStore.observe(AppPreferences.StepLines)) { state, stepLines ->
        state.copy(stepLineStyle = stepLines)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ChatLayoutSettingsUiState())

    fun setLayoutStyle(style: String) {
        viewModelScope.launch { settingsDataStore.setChatLayoutStyle(style) }
    }

    fun setShowBubbles(show: Boolean) {
        viewModelScope.launch { settingsDataStore.setShowBubbles(show) }
    }

    fun setShowAvatars(show: Boolean) {
        viewModelScope.launch { settingsDataStore.setShowAvatars(show) }
    }

    fun setFontSize(size: ChatFontSize) {
        viewModelScope.launch { settingsDataStore.setChatFontSize(size) }
    }

    fun setHeaderContent(content: ChatHeaderContent) {
        viewModelScope.launch { settingsDataStore.setChatHeaderContent(content) }
    }

    fun setHeaderAlignment(alignment: ChatHeaderAlignment) {
        viewModelScope.launch { settingsDataStore.setChatHeaderAlignment(alignment) }
    }

    fun setStepLineStyle(style: StepLineStyle) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.StepLines, style) }
    }
}
