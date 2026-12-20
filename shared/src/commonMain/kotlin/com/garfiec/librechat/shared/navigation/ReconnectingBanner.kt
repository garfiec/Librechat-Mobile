package com.garfiec.librechat.shared.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.platform.verticalBarColumn
import com.garfiec.librechat.shared.resources.Res
import com.garfiec.librechat.shared.resources.reconnecting_to_server
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

private val BannerShape = RoundedCornerShape(12.dp)

/**
 * "Reconnecting to <server>…" while the refresh on return to the app is slow
 * ([NavHostViewModel.reconnectingTo]). It clears itself when the refresh ends; it has no action.
 * Collects [hostFlow] here so the shell doesn't recompose for it.
 */
@Composable
internal fun ReconnectingBanner(hostFlow: StateFlow<String?>, modifier: Modifier = Modifier) {
    val host by hostFlow.collectAsStateWithLifecycle()
    ReconnectingBannerContent(host, modifier)
}

@Composable
internal fun ReconnectingBannerContent(host: String?, modifier: Modifier = Modifier) {
    // Keeps the last host through the exit animation.
    var shown by remember { mutableStateOf(host) }
    if (host != null) shown = host
    AnimatedVisibility(
        visible = host != null,
        modifier = modifier.fillMaxWidth(),
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.verticalBarColumn)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .background(MaterialTheme.colorScheme.secondaryContainer, BannerShape)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = stringResource(Res.string.reconnecting_to_server, shown.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
