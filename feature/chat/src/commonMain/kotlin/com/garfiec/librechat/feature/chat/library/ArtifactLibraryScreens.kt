package com.garfiec.librechat.feature.chat.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.components.share.LocalExternalUriHandler
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.library_error_delete
import com.garfiec.librechat.feature.chat.resources.library_error_link
import com.garfiec.librechat.feature.chat.resources.library_error_link_refused
import com.garfiec.librechat.feature.chat.resources.library_error_outdated
import com.garfiec.librechat.feature.chat.resources.library_error_rename
import com.garfiec.librechat.feature.chat.resources.library_error_restore
import com.garfiec.librechat.feature.chat.resources.library_error_versions
import com.garfiec.librechat.feature.chat.resources.library_place_absent
import com.garfiec.librechat.feature.chat.resources.library_place_failed
import com.garfiec.librechat.feature.chat.resources.library_place_nested
import com.garfiec.librechat.feature.chat.resources.library_place_strict
import com.garfiec.librechat.feature.chat.resources.retry
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ArtifactLibraryScreen(
    onBack: () -> Unit,
    onOpen: (artifactId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ArtifactLibraryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = remember(viewModel, onBack, onOpen) {
        ArtifactLibraryActions(
            onBack = onBack,
            onSelectTab = viewModel::selectTab,
            onQueryChange = viewModel::setQuery,
            onRetry = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onRetryLoadMore = viewModel::retryLoadMore,
            onOpen = onOpen,
        )
    }
    ArtifactLibraryContent(state = state, actions = actions, modifier = modifier)
}

@Composable
fun LibraryArtifactViewerScreen(
    artifactId: String,
    version: Int?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryArtifactViewerViewModel = koinViewModel(key = "library:$artifactId:$version") {
        parametersOf(artifactId, version)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val browser = LocalExternalUriHandler.current ?: uriHandler
    val clipboard = rememberClipboardWriter()
    val snackbar = remember { SnackbarHostState() }
    val currentOnBack by rememberUpdatedState(onBack)

    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    LaunchedEffect(state.deleted) { if (state.deleted) currentOnBack() }
    LaunchedEffect(state.actionError) {
        val error = state.actionError ?: return@LaunchedEffect
        snackbar.showSnackbar(getString(error.message()))
        // After the snackbar: consuming restarts this effect, which would take it down.
        viewModel.consumeError()
    }

    val actions = remember(viewModel, onBack, uriHandler, browser) {
        LibraryArtifactViewerActions(
            onBack = onBack,
            onRetry = viewModel::retry,
            onShowVersion = viewModel::show,
            onRestore = viewModel::restoreShown,
            onOpenVersions = viewModel::loadVersions,
            onCloseVersions = viewModel::closeVersions,
            onRename = viewModel::rename,
            onDelete = viewModel::delete,
            sharing = LibraryLinkActions(
                onOpen = viewModel::openSharing,
                onClose = viewModel::closeSharing,
                onPublicLinkChange = viewModel::setPublicLink,
                onCopy = { url -> clipboard.copy(url, "") },
            ),
            links = LibraryPageLinkActions(
                onOpen = { url -> runCatching { uriHandler.openUri(url) } },
                onDismiss = viewModel::dismissLink,
                onOpenWeb = { url -> runCatching { browser.openUri(url) } },
            ),
        )
    }
    val serverUrl = LocalServerUrl.current
    val dark = isSurfaceDark()
    val words = LibraryPlaceWords(
        absent = stringResource(Res.string.library_place_absent),
        failed = stringResource(Res.string.library_place_failed),
        again = stringResource(Res.string.retry),
        strict = stringResource(Res.string.library_place_strict),
        nested = stringResource(Res.string.library_place_nested),
    )
    LibraryArtifactViewerContent(
        state = state,
        actions = actions,
        modifier = modifier,
        snackbarHost = { AdaptiveSnackbarHost(snackbar) },
        frame = { url, frameModifier ->
            val origin = serverUrl?.let(LibraryArtifactPage::originOf)
            if (origin != null) {
                // A new address (another version) is a new page in a new web view.
                key(url, origin, dark) {
                    LibraryArtifactFrame(
                        page = remember { LibraryArtifactPage(url, origin, dark, words) },
                        onMessage = viewModel::onFrameMessage,
                        modifier = frameModifier,
                    )
                }
            }
        },
    )
}

private fun LibraryActionError.message() = when (this) {
    LibraryActionError.RENAME -> Res.string.library_error_rename
    LibraryActionError.DELETE -> Res.string.library_error_delete
    LibraryActionError.RESTORE -> Res.string.library_error_restore
    LibraryActionError.VERSIONS -> Res.string.library_error_versions
    LibraryActionError.LINK -> Res.string.library_error_link
    LibraryActionError.LINK_REFUSED -> Res.string.library_error_link_refused
    LibraryActionError.OUTDATED -> Res.string.library_error_outdated
}
