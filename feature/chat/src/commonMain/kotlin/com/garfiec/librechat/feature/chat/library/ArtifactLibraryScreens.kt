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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.model.exhibits.SharedArtifactSource
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.components.share.LocalExternalUriHandler
import com.garfiec.librechat.core.ui.glass.OpaqueOverlays
import com.garfiec.librechat.core.ui.mcp.McpVariablesSheet
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.components.rememberMcpSignIn
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.library_error_connect
import com.garfiec.librechat.feature.chat.resources.library_error_delete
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
import com.garfiec.librechat.feature.chat.viewmodel.McpSignInViewModel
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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshOnReturn() }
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
    /** Ends this session and opens the sign-in for the same account, whose provider renews its sign-in. */
    onSignInAgain: () -> Unit,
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
    LifecycleStartEffect(viewModel) {
        viewModel.live.setSeen(true)
        onStopOrDispose { viewModel.live.setSeen(false) }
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
            sharing = sharingActions(viewModel, onCopy = { url -> clipboard.copy(url, "") }),
            links = LibraryPageLinkActions(
                onOpen = { url -> runCatching { uriHandler.openUri(url) } },
                onDismiss = viewModel::dismissLink,
                onOpenWeb = { url -> runCatching { browser.openUri(url) } },
            ),
        )
    }
    val live by viewModel.live.ui.collectAsStateWithLifecycle()
    val sharing by viewModel.sharing.ui.collectAsStateWithLifecycle()
    OpaqueOverlays {
        LibraryArtifactViewerContent(
            state = state,
            actions = actions,
            modifier = modifier,
            live = live,
            liveActions = rememberLiveDataActions(viewModel, onSignInAgain),
            sharing = sharing,
            snackbarHost = { AdaptiveSnackbarHost(snackbar) },
            frame = { url, frameModifier ->
                LibraryArtifactPageFrame(
                    url = url,
                    round = state.round,
                    live = viewModel.live.isServed,
                    onMessage = viewModel::onFrameMessage,
                    onPageEnd = viewModel.live::cancelCalls,
                    modifier = frameModifier,
                )
            },
        )
        LiveConnectionHost(viewModel.connector, snackbar)
    }
}

@Composable
fun SharedArtifactScreen(
    source: SharedArtifactSource,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SharedArtifactViewModel = koinViewModel(key = "shared:$source") { parametersOf(source) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.linkRefused) {
        if (!state.linkRefused) return@LaunchedEffect
        snackbar.showSnackbar(getString(Res.string.library_error_link_refused))
        viewModel.consumeRefusal()
    }
    OpaqueOverlays {
        SharedArtifactContent(
            state = state,
            onBack = onBack,
            onRetry = viewModel::load,
            onOpenLink = { url -> runCatching { uriHandler.openUri(url) } },
            onDismissLink = viewModel::dismissLink,
            modifier = modifier,
            snackbarHost = { AdaptiveSnackbarHost(snackbar) },
            frame = { url, frameModifier ->
                LibraryArtifactPageFrame(url = url, round = state.round, onMessage = viewModel::onFrameMessage, modifier = frameModifier)
            },
        )
    }
}

/** The page at the signed [url], in a web view on the server's origin. */
@Composable
private fun LibraryArtifactPageFrame(
    url: String,
    round: Int,
    onMessage: (raw: String, reply: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    onPageEnd: () -> Unit = {},
) {
    val origin = LocalServerUrl.current?.let(LibraryArtifactPage::originOf) ?: return
    val dark = isSurfaceDark()
    val words = LibraryPlaceWords(
        absent = stringResource(Res.string.library_place_absent),
        failed = stringResource(Res.string.library_place_failed),
        again = stringResource(Res.string.retry),
        strict = stringResource(Res.string.library_place_strict),
        nested = stringResource(Res.string.library_place_nested),
    )
    val currentOnPageEnd by rememberUpdatedState(onPageEnd)
    // A new address (another version) or round is a new page in a new web view.
    key(url, origin, dark, round) {
        DisposableEffect(Unit) { onDispose { currentOnPageEnd() } }
        LibraryArtifactFrame(
            page = remember { LibraryArtifactPage(url, origin, dark, words, live) },
            onMessage = onMessage,
            modifier = modifier,
        )
    }
}

private fun sharingActions(viewModel: LibraryArtifactViewerViewModel, onCopy: (String) -> Unit): LibrarySharingActions {
    val sharing = viewModel.sharing
    val access = sharing.access
    return LibrarySharingActions(
        onOpen = viewModel::openSharing,
        onClose = sharing::close,
        onPage = sharing::showPage,
        onCopy = onCopy,
        onRetryLink = sharing::retryLink,
        onDraftVersionChange = sharing::setDraftVersion,
        onDraftEndChange = sharing::setDraftEnd,
        onCreateLink = sharing::createLink,
        onVersionChange = sharing::changeVersion,
        onEndChange = sharing::changeEnd,
        onReplaceAddress = sharing::replaceAddress,
        onTurnOffLink = sharing::turnOffLink,
        people = AclSharingActions(
            onPublicChange = access::setPublic,
            onSearchQueryChange = access::onSearchQueryChange,
            onGrant = access::grant,
            onRevoke = sharing::revoke,
            onRoleChange = sharing::setRole,
            onGrantRoleChange = access::setGrantRole,
            onRetry = access::retry,
        ),
    )
}

@Composable
private fun rememberLiveDataActions(viewModel: LibraryArtifactViewerViewModel, onSignInAgain: () -> Unit): LiveDataActions {
    val currentSignInAgain by rememberUpdatedState(onSignInAgain)
    return remember(viewModel) {
        val live = viewModel.live
        LiveDataActions(
            onRefresh = live::refresh,
            onRemedy = { remedy ->
                when (remedy) {
                    LiveRemedy.CHECK_AGAIN -> live.checkAgain()
                    LiveRemedy.CONNECT -> viewModel.connect()
                    LiveRemedy.SIGN_IN -> currentSignInAgain()
                }
            },
            onReview = live::review,
            onAllow = live::allow,
            onWithdraw = live::withdraw,
            onDismiss = live::dismiss,
        )
    }
}

/** What a connection to a server needs from the user: its values, or its sign-in. */
@Composable
private fun LiveConnectionHost(
    connector: LiveConnector,
    snackbar: SnackbarHostState,
    signIn: McpSignInViewModel = koinViewModel(),
) {
    val connection by connector.connection.collectAsStateWithLifecycle()
    rememberMcpSignIn(
        viewModel = signIn,
        snackbarHostState = snackbar,
        onSignInEnd = connector::end,
        serverTitles = connection?.let { mapOf(it.server to it.label) }.orEmpty(),
    )
    connection?.vars?.let { vars ->
        McpVariablesSheet(
            serverLabel = connection?.label.orEmpty(),
            vars = vars,
            loadFlags = connector::flags,
            onSave = connector::save,
            onRemove = connector::removeVars,
            onDismiss = connector::closeForm,
        )
    }
    LaunchedEffect(connection?.signInUrl) {
        val url = connection?.signInUrl ?: return@LaunchedEffect
        if (!signIn.signIn(connection?.server.orEmpty(), url)) connector.end()
    }
}

private fun LibraryActionError.message() = when (this) {
    LibraryActionError.RENAME -> Res.string.library_error_rename
    LibraryActionError.DELETE -> Res.string.library_error_delete
    LibraryActionError.RESTORE -> Res.string.library_error_restore
    LibraryActionError.VERSIONS -> Res.string.library_error_versions
    LibraryActionError.LINK_REFUSED -> Res.string.library_error_link_refused
    LibraryActionError.OUTDATED -> Res.string.library_error_outdated
    LibraryActionError.CONNECT -> Res.string.library_error_connect
}
