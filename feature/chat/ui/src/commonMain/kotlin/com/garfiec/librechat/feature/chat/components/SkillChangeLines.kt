package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.theme.statusColors

/** A skill change's diff rows (`@@`, `-`, `+`): removed lines tinted red, added green. */
@Composable
internal fun SkillChangeLines(body: String, shape: Shape) {
    val colors = MaterialTheme.colorScheme
    val removed = colors.error.copy(alpha = 0.12f)
    val added = statusColors().success.copy(alpha = 0.14f)
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainerHighest, shape)
            .padding(vertical = 8.dp),
    ) {
        body.split('\n').forEach { line ->
            val tint = when {
                line.startsWith("-") -> removed
                line.startsWith("+") -> added
                else -> Color.Transparent
            }
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = if (line == "@@") colors.onSurfaceVariant else Color.Unspecified,
                modifier = Modifier.fillMaxWidth().background(tint).padding(horizontal = 8.dp),
            )
        }
    }
}
