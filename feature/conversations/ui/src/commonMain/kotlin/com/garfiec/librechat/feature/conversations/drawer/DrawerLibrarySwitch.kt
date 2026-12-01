package com.garfiec.librechat.feature.conversations.drawer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.zIndex
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.chats
import com.garfiec.librechat.feature.conversations.resources.library
import com.garfiec.librechat.feature.conversations.resources.projects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where the Library section is between its two panels: [progress] is 0 on Chats and 1 on Projects,
 * and in between while the toggle is dragged or settling. The toggle's thumb and both panels read it.
 */
@Stable
internal class LibrarySwitch(private val scope: CoroutineScope, tab: DrawerTab) {
    // Bounded, so neither a drag nor a flick's spring carries the thumb past the track's ends.
    val progress = Animatable(tab.position).apply { updateBounds(0f, 1f) }

    /** The tab the switch is resting on or settling toward. */
    var target by mutableStateOf(tab)
        private set

    /** The tab the current swap leaves; its panel fades out first. */
    var from by mutableStateOf(tab)
        private set

    var dragging = false
        private set

    val chatsShown by derivedStateOf { progress.value < 1f }
    val projectsShown by derivedStateOf { progress.value > 0f }

    // Where the drag has carried the thumb. Kept apart from [progress], whose snaps land a frame later.
    private var dragAt = 0f

    // The cell the drag began on, and how far (in panels) the pointer has moved since.
    private var pressed = tab
    private var travel = 0f

    fun startDrag(pressed: DrawerTab) {
        dragging = true
        dragAt = progress.value
        this.pressed = pressed
        travel = 0f
        leaveRest()
    }

    /** Moves the thumb by [panels] (a whole cell is one). */
    fun dragBy(panels: Float) {
        travel += abs(panels)
        dragAt = (dragAt + panels).coerceIn(0f, 1f)
        scope.launch { progress.snapTo(dragAt) }
    }

    /**
     * Settles a drag on the side it was flung toward, or else the nearer one, and returns that tab.
     * Both velocities are in panels per second. A drag that isn't flung and is shorter than [tapSlop]
     * panels settles on the cell it was pressed on: a mouse starts a drag at a fraction of the touch
     * slop, so a click that moves a pixel would otherwise do nothing.
     */
    fun release(velocity: Float, flingVelocity: Float, tapSlop: Float): DrawerTab {
        val tab = when {
            velocity > flingVelocity -> DrawerTab.Projects
            velocity < -flingVelocity -> DrawerTab.Chats
            travel < tapSlop -> pressed
            dragAt >= 0.5f -> DrawerTab.Projects
            else -> DrawerTab.Chats
        }
        settle(tab, velocity)
        return tab
    }

    /**
     * Springs to [tab]; [velocity] is in panels per second. Velocity heading away from [tab] is
     * dropped: the bounds would stop the spring at the far end, with the thumb never moving.
     */
    fun settle(tab: DrawerTab, velocity: Float = 0f) {
        leaveRest()
        dragging = false
        target = tab
        val toward = if ((tab.position - progress.value) * velocity > 0f) velocity else 0f
        scope.launch { progress.animateTo(tab.position, SettleSpring, toward) }
    }

    /** Jumps straight to [tab], for a change that didn't come from the toggle. */
    fun jumpTo(tab: DrawerTab) {
        target = tab
        from = tab
        scope.launch { progress.snapTo(tab.position) }
    }

    // A swap reversed midway keeps its outgoing panel, so neither panel's alpha jumps.
    private fun leaveRest() {
        when (progress.value) {
            0f -> from = DrawerTab.Chats
            1f -> from = DrawerTab.Projects
        }
    }
}

private val DrawerTab.position: Float get() = if (this == DrawerTab.Chats) 0f else 1f

private val SettleSpring =
    spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/**
 * Follows [selectedTab] when it changes from outside the toggle (restored from storage, say),
 * without animating: the restore lands after first composition, and a slide there reads as a swap.
 */
@Composable
internal fun rememberLibrarySwitch(selectedTab: DrawerTab): LibrarySwitch {
    val scope = rememberCoroutineScope()
    val switch = remember(scope) { LibrarySwitch(scope, selectedTab) }
    LaunchedEffect(switch, selectedTab) {
        if (!switch.dragging && switch.target != selectedTab) switch.jumpTo(selectedTab)
    }
    return switch
}

/**
 * Shared axis X for one panel: it slides [PanelShift] toward the side it leaves by and crossfades,
 * the outgoing panel fading over the first part of the swap and the incoming one after it.
 */
internal fun Modifier.libraryPanel(switch: LibrarySwitch, tab: DrawerTab, rtl: Boolean): Modifier =
    zIndex(if (tab == switch.from) 0f else 1f).graphicsLayer {
        val p = switch.progress.value
        val travel = if (switch.from == DrawerTab.Chats) p else 1f - p
        alpha = if (tab == switch.from) {
            1f - (travel / OUTGOING_FADE).coerceIn(0f, 1f)
        } else {
            ((travel - INCOMING_FADE_START) / (1f - INCOMING_FADE_START)).coerceIn(0f, 1f)
        }
        val away = if (tab == DrawerTab.Chats) -p else 1f - p
        translationX = away * PanelShift.toPx() * if (rtl) -1f else 1f
    }

private val PanelShift = 32.dp
private const val OUTGOING_FADE = 0.35f
private const val INCOMING_FADE_START = 0.2f

// Sliding pill toggle: the rounded track, its slightly-tighter moving thumb, and each icon+label
// cell's size (equal widths so the thumb offset is a whole-cell step): at least the minimum, wider
// when a label needs it.
private val PillTrackShape = RoundedCornerShape(12.dp)
private val PillThumbShape = RoundedCornerShape(8.dp)
private val TrackInset = 3.dp
private val DrawerTabCellMinWidth = 88.dp
private val DrawerTabCellHeight = 34.dp
private val CellIconSize = 16.dp
private val CellIconGap = 6.dp
private val CellInset = 8.dp

// A release this fast picks the side it's heading to, however far the thumb got.
private val FlingVelocity = 400.dp

/**
 * The Library section's heading, with the toggle that slides between the recents and projects views
 * beside it (the heading names the whole section; the toggle picks what the list shows). The toggle
 * drops below the heading when a translation leaves them too little room side by side.
 */
@Composable
internal fun LibraryHeader(
    switch: LibrarySwitch,
    selectedTab: DrawerTab,
    onSelect: (DrawerTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp)) {
        val lineWidth = maxWidth
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.library),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            DrawerTabToggle(switch = switch, selectedTab = selectedTab, onSelect = onSelect, maxWidth = lineWidth)
        }
    }
}

/**
 * Sliding-pill toggle for the drawer's two list modes: a rounded track holding two equal-width
 * icon+label cells (chat / workspaces) with a highlighted thumb between them. Tapping a cell selects
 * it; dragging along the track scrubs the thumb and the panels below, and the release settles on the
 * nearer side (or the flung one). The drag is claimed at the touch slop, ahead of the drawer's swipe.
 */
@Composable
internal fun DrawerTabToggle(
    switch: LibrarySwitch,
    selectedTab: DrawerTab,
    onSelect: (DrawerTab) -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = Dp.Infinity,
) {
    val glass = isLiquidGlass
    val thumbColor = if (glass) GlassControlColors.segmentThumb else MaterialTheme.colorScheme.secondaryContainer
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val chatsLabel = stringResource(Res.string.chats)
    val projectsLabel = stringResource(Res.string.projects)
    // Never wider than the line, where a long label is cut short instead.
    val cellWidth = min(rememberCellWidth(listOf(chatsLabel, projectsLabel)), (maxWidth - TrackInset * 2) / 2)
    val cellPx = with(density) { cellWidth.toPx() }
    val flingPx = with(density) { FlingVelocity.toPx() }
    val insetPx = with(density) { TrackInset.toPx() }
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val select = { tab: DrawerTab ->
        switch.settle(tab)
        if (tab != selectedTab) onSelect(tab)
    }
    Box(
        modifier = modifier
            .clip(PillTrackShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // Claimed at the touch slop and consumed, ahead of the drawer's swipe; the cell's tap cancels too.
            .draggable(
                state = rememberDraggableState { delta -> switch.dragBy(delta / cellPx) },
                orientation = Orientation.Horizontal,
                reverseDirection = rtl,
                onDragStarted = { start ->
                    // Pointer x is physical, so Chats is the right-hand cell in RTL.
                    val left = start.x < insetPx + cellPx
                    switch.startDrag(pressed = if (left != rtl) DrawerTab.Chats else DrawerTab.Projects)
                },
                onDragStopped = { velocity ->
                    val tab = switch.release(velocity / cellPx, flingPx / cellPx, touchSlop / cellPx)
                    if (tab != selectedTab) onSelect(tab)
                },
            )
            .padding(TrackInset)
            .height(DrawerTabCellHeight),
    ) {
        Box(
            modifier = Modifier
                .width(cellWidth)
                .fillMaxHeight()
                // offset {} already mirrors x in RTL; negating it here would flip it twice.
                .offset { IntOffset((cellPx * switch.progress.value).roundToInt(), 0) }
                .then(if (glass) Modifier.shadow(2.dp, PillThumbShape) else Modifier)
                .clip(PillThumbShape)
                .background(thumbColor),
        )
        val onThumb = switch.progress.value.coerceIn(0f, 1f)
        Row {
            DrawerTabToggleCell(
                icon = Icons.AutoMirrored.Filled.Chat,
                label = chatsLabel,
                width = cellWidth,
                onThumb = 1f - onThumb,
                onClick = { select(DrawerTab.Chats) },
            )
            DrawerTabToggleCell(
                icon = Icons.Default.Workspaces,
                label = projectsLabel,
                width = cellWidth,
                onThumb = onThumb,
                onClick = { select(DrawerTab.Projects) },
            )
        }
    }
}

/** The width of a toggle cell: the minimum, or the widest label beside its icon if that's wider. */
@Composable
private fun rememberCellWidth(labels: List<String>): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    return remember(labels, style, measurer, density) {
        val widest = labels.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
        max(DrawerTabCellMinWidth, with(density) { widest.toDp() } + CellIconSize + CellIconGap + CellInset * 2)
    }
}

/** One icon+label cell of [DrawerTabToggle]; its tint follows how much of the thumb is under it. */
@Composable
private fun DrawerTabToggleCell(
    icon: ImageVector,
    label: String,
    width: Dp,
    onThumb: Float,
    onClick: () -> Unit,
) {
    val selectedColor =
        if (isLiquidGlass) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSecondaryContainer
    val contentColor = lerp(MaterialTheme.colorScheme.onSurfaceVariant, selectedColor, onThumb)
    Row(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .clip(PillThumbShape)
            // No ripple: the thumb is the feedback, and a ripple would flash under a drag's start.
            .clickable(interactionSource = null, indication = null, role = Role.Tab, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(CellIconSize),
            tint = contentColor,
        )
        Spacer(modifier = Modifier.width(CellIconGap))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
