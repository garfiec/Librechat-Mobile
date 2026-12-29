package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.glass.GlassDefaults
import com.garfiec.librechat.core.ui.theme.isLiquidGlass

/**
 * An M3 [DropdownMenuItem] in Material; an iOS menu row in Liquid Glass: body-size text on a 44dp
 * row that dims flat when pressed.
 *
 * Glass leaves [leadingIcon] out. Pass [keepIconInGlass] on every item of a menu whose icons tell
 * its things apart (a model lane, a destination) or show state, rather than decorate an action.
 * [contentPadding] applies in Material only.
 */
@Composable
fun AdaptiveDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors = MenuDefaults.itemColors(),
    contentPadding: PaddingValues = MenuDefaults.DropdownMenuItemContentPadding,
    interactionSource: MutableInteractionSource? = null,
    keepIconInGlass: Boolean = false,
) {
    if (!isLiquidGlass) {
        DropdownMenuItem(
            text = text,
            onClick = onClick,
            modifier = modifier,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            enabled = enabled,
            colors = colors,
            contentPadding = contentPadding,
            interactionSource = interactionSource,
        )
        return
    }
    Row(
        modifier = modifier
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .fillMaxWidth()
            .sizeIn(minWidth = MinItemWidth, maxWidth = MaxItemWidth, minHeight = MinItemHeight)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else GlassDefaults.DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (keepIconInGlass && leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides colors.leadingIconColor, content = leadingIcon)
        }
        CompositionLocalProvider(LocalContentColor provides colors.textColor) {
            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                Box(Modifier.weight(1f)) { text() }
            }
        }
        trailingIcon?.let { CompositionLocalProvider(LocalContentColor provides colors.trailingIconColor, content = it) }
    }
}

/**
 * Sets a menu's destructive items apart as their own group, after every other item. Liquid Glass
 * only: Material tells them apart by colour alone.
 */
@Composable
fun AdaptiveMenuGroupDivider(modifier: Modifier = Modifier) {
    if (isLiquidGlass) AdaptiveDivider(modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

private val MinItemWidth = 112.dp
private val MaxItemWidth = 280.dp
private val MinItemHeight = 44.dp
