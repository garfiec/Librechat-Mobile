package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.garfiec.librechat.core.ui.glass.GlassPressFade

/** An M3 [IconToggleButton] with [AdaptiveIconButton]'s press feedback. */
@Composable
fun AdaptiveIconToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    GlassPressFade(interactionSource = null) { source, fade ->
        IconToggleButton(checked, onCheckedChange, modifier.then(fade), interactionSource = source, content = content)
    }
}

/** An M3 [IconButton] in both styles; in Liquid Glass it fades while pressed instead of rippling. */
@Composable
fun AdaptiveIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    shape: Shape = IconButtonDefaults.standardShape,
    content: @Composable () -> Unit,
) {
    GlassPressFade(interactionSource) { source, fade ->
        IconButton(
            onClick = onClick,
            modifier = modifier.then(fade),
            enabled = enabled,
            colors = colors,
            interactionSource = source,
            shape = shape,
            content = content,
        )
    }
}
