package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

// The steps of a reply as rows: a thought, code that ran, code that failed, a search, a plain tool.

@PreviewNarrowScreens
@Composable
internal fun ActivityRowsLightMaterialPreview() = ActivityRowsPreview(false, UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
internal fun ActivityRowsDarkGlassPreview() = ActivityRowsPreview(true, UiStyle.LIQUID_GLASS)

@Composable
private fun ActivityRowsPreview(dark: Boolean, style: UiStyle) {
    LibreChatTheme(darkTheme = dark, uiStyle = style) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp)) {
                ThinkingContentPart(
                    thinkingText = "The user wants last quarter's revenue split by region, so I need the CSV first.",
                    stateKey = "t",
                )
                CodeExecutionCard(
                    result = previewRun(intent = "Load the sales data and total it by region"),
                    phase = CodeExecutionPhase.FINISHED,
                    durationMs = 2_400,
                    stateKey = "c1",
                )
                CodeExecutionCard(
                    result = previewRun(error = "Traceback (most recent call last):\nKeyError: 'region_total'"),
                    phase = CodeExecutionPhase.ERROR,
                    durationMs = 800,
                    stateKey = "c2",
                )
                WebSearchCard(sources = emptyList(), phase = WebSearchPhase.SEARCHING, stateKey = "w")
                GenericToolCallCard(
                    toolName = "github · create_issue",
                    args = "{}",
                    output = null,
                    stateKey = "g",
                    closedStatus = RunStepStatus.CANCELLED,
                )
            }
        }
    }
}

private fun previewRun(intent: String? = null, error: String? = null) = CodeExecutionResult(
    language = "python",
    code = "totals = frame.groupby('region')['revenue'].sum()",
    output = null,
    error = error,
    exitCode = null,
    intent = intent,
)
