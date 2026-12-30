package com.garfiec.librechat.core.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.topbar.CoversNativeBars
import com.garfiec.librechat.core.ui.platform.LocalWindowFeatures
import com.garfiec.librechat.core.ui.theme.LocalDarkTheme
import kotlin.math.roundToInt

/**
 * iOS's confirmation for a destructive choice: a glass panel beside the control that asked for it,
 * with the choice as a red capsule. It has no Cancel; a tap outside or back is one.
 * [anchor] is the touch it opens from, in the root.
 */
// [modifier] is the caller's, for the panel; the root is the full-screen dismiss layer.
@Suppress("ModifierNotUsedAtRoot")
@Composable
internal fun GlassConfirmationPopover(
    anchor: Offset,
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    text: @Composable (() -> Unit)? = null,
) {
    val style = rememberGlassStyle() ?: return
    var frame by remember { mutableStateOf<Rect?>(null) }
    CoversNativeBars(bounds = { frame })
    val backdrop = LocalGlassBackdrop.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    PlatformBackHandler(enabled = true) { currentOnDismiss() }

    val shown = remember { Animatable(0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, ShowSpec) }
    var hostOrigin by remember { mutableStateOf(Offset.Zero) }
    var growFrom by remember { mutableStateOf(TransformOrigin.Center) }
    val colors = MaterialTheme.colorScheme
    val safeArea = WindowInsets.safeDrawing
    val bars = LocalWindowFeatures.current.verticalBars

    Box(Modifier.fillMaxSize().onPlaced { hostOrigin = it.positionInRoot() }) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (waitForUpOrCancellation() != null) currentOnDismiss()
                }
            },
        )
        Layout(
            content = {
                Column(
                    modifier = modifier
                        .onPlaced { frame = it.boundsInRoot() }
                        .graphicsLayer {
                            alpha = shown.value.coerceIn(0f, 1f)
                            val scale = START_SCALE + (1f - START_SCALE) * shown.value
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = growFrom
                        }
                        .glassSurface(style, PanelShape, backdrop)
                        .clip(PanelShape)
                        .background(GlassDefaults.panelThickening(colors.surface, LocalDarkTheme.current))
                        // Takes the touches on its own surface, which would otherwise dismiss it.
                        .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
                        // The content behind is still in the tree, unlike behind a dialog window.
                        .semantics {
                            isTraversalGroup = true
                            dismiss {
                                currentOnDismiss()
                                true
                            }
                        }
                        .padding(PanelPadding),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Scrolls in what the button leaves, so a long message never pushes it off.
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSurface,
                        )
                        if (text != null) {
                            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium, content = text)
                            }
                        }
                    }
                    ConfirmCapsule(confirmLabel, onConfirm)
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val room = overlayBounds(constraints, safeArea, bars, PanelMargin.roundToPx())
            val width = PanelWidth.roundToPx().coerceAtMost(room.width.coerceAtLeast(0))
            val panel = measurables.single().measure(
                Constraints(minWidth = width, maxWidth = width, maxHeight = room.height.coerceAtLeast(0)),
            )
            val local = anchor - hostOrigin
            val gap = AnchorGap.roundToPx()
            val x = (local.x.roundToInt() - panel.width / 2).coerceIn(room.left, (room.right - panel.width).coerceAtLeast(room.left))
            val touchY = local.y.roundToInt()
            val (y, opensDown) = placeBesideAnchor(touchY + gap, touchY - gap - panel.height, panel.height, room.top, room.bottom)
            growFrom = TransformOrigin(
                pivotFractionX = ((local.x - x) / panel.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                pivotFractionY = if (opensDown) 0f else 1f,
            )
            layout(constraints.maxWidth, constraints.maxHeight) { panel.place(x, y) }
        }
    }
}

@Composable
private fun ConfirmCapsule(label: String, onClick: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(red.copy(alpha = CAPSULE_ALPHA))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = red,
            textAlign = TextAlign.Center,
        )
    }
}

private val ShowSpec = spring<Float>(dampingRatio = 0.8f, stiffness = 600f)
private const val START_SCALE = 0.6f
private const val CAPSULE_ALPHA = 0.12f
private val PanelShape = RoundedCornerShape(28.dp)
private val PanelWidth = 280.dp
private val PanelPadding = 16.dp
private val PanelMargin = 12.dp

/** Clears the finger that opened it. */
private val AnchorGap = 24.dp
