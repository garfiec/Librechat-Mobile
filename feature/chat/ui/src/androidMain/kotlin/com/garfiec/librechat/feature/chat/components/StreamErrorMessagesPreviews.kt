package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun StreamErrorPartPreview() {
    LibreChatTheme(darkTheme = false) {
        CompositionLocalProvider(LocalStartNewChat provides {}) {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StreamErrorPart(raw = """{"type":"agent_not_found"}""")
                StreamErrorPart(raw = """{"type":"some_future_code","detail":"x"}""")
            }
        }
    }
}
