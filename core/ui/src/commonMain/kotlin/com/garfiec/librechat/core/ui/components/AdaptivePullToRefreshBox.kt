package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.theme.isLiquidGlass

/**
 * An M3 [PullToRefreshBox]. In Liquid Glass the content moves down with the pull, as an iOS list
 * does, and the activity indicator shows in the gap above it. [indicatorTopPadding] lowers the
 * indicator past a bar the content scrolls under.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdaptivePullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    indicatorTopPadding: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = isLiquidGlass
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            val placed = Modifier.align(Alignment.TopCenter).padding(top = indicatorTopPadding)
            if (glass) {
                GlassRefreshIndicator(state, isRefreshing, placed)
            } else {
                PullToRefreshDefaults.Indicator(state = state, isRefreshing = isRefreshing, modifier = placed)
            }
        },
        content = if (glass) {
            { PulledContent(state, content) }
        } else {
            content
        },
    )
}

/**
 * An [AdaptivePullToRefreshBox] for a list that scrolls under the screen's bars: the box isn't
 * padded, the list takes [barPadding] (the Scaffold's) into its `contentPadding`, and the spinner
 * drops in below the top bar instead of behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnderBarsPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    barPadding: PaddingValues,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    AdaptivePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        indicatorTopPadding = barPadding.calculateTopPadding(),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PulledContent(state: PullToRefreshState, content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            // Clipped only while it is moved down, so it never draws over what is below the box.
            .graphicsLayer { clip = state.distanceFraction > 0f }
            .graphicsLayer { translationY = state.distanceFraction * RefreshGap.toPx() },
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlassRefreshIndicator(state: PullToRefreshState, isRefreshing: Boolean, modifier: Modifier = Modifier) {
    val color = GlassControlColors.secondaryLabel
    val placed = modifier
        .graphicsLayer {
            alpha = state.distanceFraction.coerceIn(0f, 1f)
            translationY = (state.distanceFraction * RefreshGap.toPx() - size.height) / 2
        }
        .size(RefreshSpinnerSize)
    if (isRefreshing) {
        GlassActivityIndicator(color, placed)
    } else {
        GlassPullSpokes(color, shown = { state.distanceFraction }, modifier = placed)
    }
}

private val RefreshGap = 56.dp
private val RefreshSpinnerSize = 28.dp
