package com.garfiec.librechat.feature.agents.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.DialogPreviewHost
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.resources.tool_auth_code_description
import com.garfiec.librechat.feature.agents.resources.tool_auth_code_field
import com.garfiec.librechat.feature.agents.resources.tool_auth_code_title
import org.jetbrains.compose.resources.stringResource

@PreviewNarrowScreens
@Composable
private fun CodeToolAuthGlassKeyboardPreview() = CodeToolAuthHost(UiStyle.LIQUID_GLASS, height = 400.dp)

@Composable
private fun CodeToolAuthHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    ToolAuthDialog(
        title = stringResource(Res.string.tool_auth_code_title),
        fieldLabel = stringResource(Res.string.tool_auth_code_field),
        description = stringResource(Res.string.tool_auth_code_description),
        onSubmit = {},
        onDismiss = {},
    )
}
