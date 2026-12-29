package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun PickersMaterialPreview() = PickerGallery(UiStyle.MATERIAL, darkTheme = false)

@PreviewNarrowScreens
@Composable
private fun PickersGlassPreview() = PickerGallery(UiStyle.LIQUID_GLASS, darkTheme = false)

@PreviewNarrowScreens
@Composable
private fun PickersGlassDarkPreview() = PickerGallery(UiStyle.LIQUID_GLASS, darkTheme = true)

@Composable
private fun PickerGallery(style: UiStyle, darkTheme: Boolean) {
    LibreChatTheme(darkTheme = darkTheme, uiStyle = style) {
        Column(
            modifier = Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AdaptiveDropdownField(value = "General", label = "Category") {}
            AdaptiveDropdownField(value = "Production version with a long name", label = "Zugriffsberechtigung") {}
            AdaptiveDropdownField(value = "", label = "Agent", placeholder = "Select an agent", enabled = false) {}
            AdaptiveDropdownField(value = "gpt-4") {}
            AdaptiveSlider(value = 0f, onValueChange = {})
            AdaptiveSlider(value = 0.6f, onValueChange = {}, steps = 4)
            AdaptiveSlider(value = 1f, onValueChange = {}, enabled = false)
            AdaptiveLinearProgressIndicator()
            AdaptiveScrollableTabRow(selectedTabIndex = 0, edgePadding = 0.dp) {
                Tab(selected = true, onClick = {}, text = { Text("Question 1") })
                Tab(selected = false, onClick = {}, text = { Text("Question 2") })
            }
        }
    }
}
