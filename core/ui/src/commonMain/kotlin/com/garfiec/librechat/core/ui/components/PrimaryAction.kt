package com.garfiec.librechat.core.ui.components

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.topbar.BarIcon
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.theme.isLiquidGlass

/**
 * The one thing a list screen makes (a new agent, an upload), given to [AdaptiveScaffold]: a floating
 * button in Material, a button in the screen's `AdaptiveTopBar` in Liquid Glass.
 *
 * [label] is always the button's accessible name. [fabExpanded] shows it beside the Material button's
 * icon (false once the list has scrolled); null keeps that button to its icon.
 */
@Immutable
data class PrimaryAction(
    val label: String,
    val onClick: () -> Unit,
    val icon: BarIcon = BarIcons.Add,
    val fabExpanded: Boolean? = null,
)

/** The action the bar in an [AdaptiveScaffold]'s `topBar` slot adds to its own; null in Material. */
internal val LocalBarPrimaryAction = staticCompositionLocalOf<PrimaryAction?> { null }

/** What a list leaves free at its end so its last item clears a [PrimaryAction]'s floating button. */
@Composable
fun primaryActionClearance(): Dp = if (isLiquidGlass) 16.dp else 96.dp

@Composable
internal fun PrimaryActionButton(action: PrimaryAction) {
    if (action.fabExpanded == null) {
        AdaptiveFloatingActionButton(onClick = action.onClick) {
            Icon(action.icon.vector, contentDescription = action.label)
        }
    } else {
        AdaptiveExtendedFloatingActionButton(
            text = action.label,
            icon = { Icon(action.icon.vector, contentDescription = null) },
            onClick = action.onClick,
            expanded = action.fabExpanded,
        )
    }
}
