package com.garfiec.librechat.core.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Liquid Glass's press feedback for anything tappable: the whole row dims flat, at once, and clears
 * as the finger lifts. `LibreChatTheme` provides it as `LocalIndication`, so a plain `clickable`
 * needs nothing. M3's own controls ignore that local and bring their ripple: wrap those in
 * [GlassPressFade].
 */
internal data class GlassPressIndication(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlassPressNode(interactionSource, color)
}

private class GlassPressNode(
    private val source: InteractionSource,
    private val color: Color,
) : Modifier.Node(), DrawModifierNode {
    private val level = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch { source.animatePressLevel(level) }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (level.value > 0f) drawRect(color, alpha = level.value * PRESSED_DIM)
    }
}

/**
 * Turns off the press ripple of the M3 control in [content] and fades the control while it is
 * pressed; M3 still highlights it for keyboard focus and hover. [content] passes both arguments on
 * to the control; in Material they are the caller's own source and an empty modifier.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassPressFade(
    interactionSource: MutableInteractionSource?,
    content: @Composable (MutableInteractionSource?, Modifier) -> Unit,
) {
    var source = interactionSource
    var fade: Modifier = Modifier
    var ripple = LocalRippleConfiguration.current
    if (isLiquidGlass) {
        val pressed = interactionSource ?: remember { MutableInteractionSource() }
        val level = remember(pressed) { Animatable(0f) }
        LaunchedEffect(pressed, level) {
            pressed.animatePressLevel(level) { active -> if (active.any { it is PressInteraction.Press }) 1f else 0f }
        }
        source = pressed
        fade = Modifier.graphicsLayer { alpha = 1f - level.value * PRESSED_FADE }
        ripple = PressFreeRipple
    }
    CompositionLocalProvider(LocalRippleConfiguration provides ripple) { content(source, fade) }
}

/** 1 while pressed, less for keyboard focus and hover, 0 at rest. */
private fun pressLevel(active: Collection<Interaction>): Float = when {
    active.any { it is PressInteraction.Press } -> 1f
    active.any { it is FocusInteraction.Focus } -> FOCUS_LEVEL
    active.any { it is HoverInteraction.Enter } -> HOVER_LEVEL
    else -> 0f
}

private suspend fun InteractionSource.animatePressLevel(
    level: Animatable<Float, *>,
    levelOf: (Collection<Interaction>) -> Float = ::pressLevel,
) = coroutineScope {
    val active = mutableListOf<Interaction>()
    interactions.collect { interaction ->
        when (interaction) {
            is PressInteraction.Press, is FocusInteraction.Focus, is HoverInteraction.Enter -> active += interaction
            is PressInteraction.Release -> active -= interaction.press
            is PressInteraction.Cancel -> active -= interaction.press
            is FocusInteraction.Unfocus -> active -= interaction.focus
            is HoverInteraction.Exit -> active -= interaction.enter
        }
        val target = levelOf(active)
        // Snapped, not animated: in a scrolling list a tap's press and release arrive together, and
        // the fade out must still start from fully pressed to be seen.
        if (target > level.value) level.snapTo(target) else launch { level.animateTo(target, ReleaseSpec) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private val PressFreeRipple = RippleConfiguration(
    rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.1f, hoveredAlpha = 0.08f, pressedAlpha = 0f),
)

private const val PRESSED_DIM = 0.12f
private const val PRESSED_FADE = 0.6f
private const val FOCUS_LEVEL = 0.6f
private const val HOVER_LEVEL = 0.3f
private val ReleaseSpec = tween<Float>(durationMillis = 250)
