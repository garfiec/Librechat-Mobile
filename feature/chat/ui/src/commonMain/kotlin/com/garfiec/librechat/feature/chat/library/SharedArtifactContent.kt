package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_back
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.library_viewer_frame_failed
import com.garfiec.librechat.feature.chat.resources.library_viewer_load_failed
import com.garfiec.librechat.feature.chat.resources.shared_artifact_gone
import com.garfiec.librechat.feature.chat.resources.shared_artifact_link_gone
import com.garfiec.librechat.feature.chat.resources.shared_artifact_notice
import com.garfiec.librechat.feature.chat.resources.shared_artifact_title
import org.jetbrains.compose.resources.stringResource

enum class SharedArtifactProblem {
    /** The server says no more than this: withdrawn, ended, or never there. */
    GONE,
    LOAD,

    /** The page could not draw the artifact, or did not answer. */
    FRAME,
}

@Immutable
data class SharedArtifactUiState(
    /** Opened by a public link rather than from a shared chat. */
    val isLink: Boolean = false,
    /** What the server calls itself. */
    val appName: String = "LibreChat",
    /** Null when the artifact has no title. */
    val title: String? = null,
    /** Null until the artifact is read. */
    val kind: String? = null,
    /** The signed address the frame loads; null while it is being read. */
    val url: String? = null,
    /** Raised to load the page again, also when its address stays the same. */
    val round: Int = 0,
    val problem: SharedArtifactProblem? = null,
    /** A link the artifact asked to open, waiting for the user's answer. */
    val pendingLink: String? = null,
    /** The page asked for a link that its artifact may not open; the screen says so once. */
    val linkRefused: Boolean = false,
)

/** Someone else's artifact, to look at and nothing else. [frame] is composed only while there is an address to load. */
@Composable
fun SharedArtifactContent(
    state: SharedArtifactUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenLink: (String) -> Unit,
    onDismissLink: () -> Unit,
    frame: @Composable (url: String, modifier: Modifier) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHost: @Composable () -> Unit = {},
) {
    AdaptiveScaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            val untitled = if (state.kind == null) Res.string.shared_artifact_title else Res.string.exhibit_untitled
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), onBack),
                    title = BarTitle(
                        text = state.title ?: stringResource(untitled),
                        subtitle = state.kind?.let { libraryKindLabel(it) },
                    ),
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val url = state.url
            if (url != null && state.problem == null) {
                Text(
                    text = stringResource(Res.string.shared_artifact_notice, state.appName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.problem != null -> ErrorBanner(
                        message = stringResource(
                            when (state.problem) {
                                SharedArtifactProblem.GONE ->
                                    if (state.isLink) Res.string.shared_artifact_link_gone else Res.string.shared_artifact_gone
                                SharedArtifactProblem.LOAD -> Res.string.library_viewer_load_failed
                                SharedArtifactProblem.FRAME -> Res.string.library_viewer_frame_failed
                            },
                        ),
                        modifier = Modifier.padding(16.dp),
                        onRetry = onRetry.takeIf { state.problem != SharedArtifactProblem.GONE },
                    )
                    url == null -> LoadingIndicator()
                    else -> frame(url, Modifier.fillMaxSize())
                }
            }
        }
    }
    state.pendingLink?.let { link ->
        OpenLinkDialog(
            link = link,
            onOpen = {
                onDismissLink()
                onOpenLink(link)
            },
            onDismiss = onDismissLink,
        )
    }
}
