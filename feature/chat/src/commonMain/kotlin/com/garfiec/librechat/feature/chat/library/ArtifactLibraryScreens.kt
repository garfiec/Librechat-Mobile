package com.garfiec.librechat.feature.chat.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.garfiec.librechat.core.ui.platform.ClipboardWriter
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.components.rememberMcpSignIn
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.library_change_request
import com.garfiec.librechat.feature.chat.resources.library_copy_title
import com.garfiec.librechat.feature.chat.resources.library_error_link_refused
import com.garfiec.librechat.feature.chat.resources.library_fix_request
import com.garfiec.librechat.feature.chat.resources.library_link_copied
import com.garfiec.librechat.feature.chat.resources.library_place_absent
import com.garfiec.librechat.feature.chat.resources.library_place_failed
import com.garfiec.librechat.feature.chat.resources.library_place_nested
import com.garfiec.librechat.feature.chat.resources.library_place_strict
import com.garfiec.librechat.feature.chat.resources.retry
import com.garfiec.librechat.feature.chat.screen.showNotice
import com.garfiec.librechat.feature.chat.viewmodel.McpSignInViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ArtifactLibraryScreen(
    onBack: () -> Unit,
    onOpen: (artifactId: String) -> Unit,
    onOpenArchive: () -> Unit,
    modifier: Modifier = Modifier,
    /** The archived artifacts instead of the others. */
    archive: Boolean = false,
    viewModel: ArtifactLibraryViewModel = koinViewModel(key = "library:$archive") { parametersOf(archive) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sharing by viewModel.sharing.ui.collectAsStateWithLifecycle()
    val clipboard = rememberClipboardWriter()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val currentOnOpen by rememberUpdatedState(onOpen)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshOnReturn() }
    LaunchedEffect(viewModel) { viewModel.opened.collect { currentOnOpen(it) } }
    LibraryNotices(snackbar, state.actionError, viewModel::endError, state.archiveNotice, viewModel::endNotice, viewModel::undoArchive)
    val actions = remember(viewModel, onBack, onOpen, onOpenArchive) {
        ArtifactLibraryActions(
            onBack = onBack,
            onSelectTab = viewModel::selectTab,
            onQueryChange = viewModel::setQuery,
            onRetry = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onRetryLoadMore = viewModel::retryLoadMore,
            onOpen = onOpen,
            onOpenArchive = onOpenArchive,
            row = LibraryRowActions(
                onCopyLink = { id -> scope.launch { copyLink(clipboard, snackbar, viewModel.linkTo(id)) } },
                onShare = viewModel::share,
                onMakeCopy = { id -> viewModel.copy(id, ::copyTitle) },
                onEditDetails = viewModel::editDetails,
                onArchive = viewModel::archive,
                onDelete = viewModel::delete,
            ),
        )
    }
    ArtifactLibraryContent(
        state = state,
        actions = actions,
        modifier = modifier,
        snackbarHost = { AdaptiveSnackbarHost(snackbar) },
    )
    LibraryDetailsHost(viewModel.details)
    sharing?.let { ui ->
        LibrarySharingSheet(ui, remember(viewModel) { sharingActions(viewModel.sharing, onCopy = { url -> clipboard.copy(url, "") }) })
    }
}

private suspend fun copyLink(clipboard: ClipboardWriter, snackbar: SnackbarHostState, url: String) {
    clipboard.copy(url, "")
    snackbar.showNotice(getString(Res.string.library_link_copied))
}

private suspend fun copyTitle(original: String): String = getString(Res.string.library_copy_title, original)

/** Never holds what the page says about itself: that could tell the agent to do anything. */
internal suspend fun fixRequest(artifactId: String, state: LibraryArtifactViewerUiState): String =
    getString(Res.string.library_fix_request, titleInRequest(state), state.version ?: 0, artifactId)

/** Ends in a space, for the user to go on. */
internal suspend fun changeRequest(artifactId: String, state: LibraryArtifactViewerUiState): String =
    getString(Res.string.library_change_request, titleInRequest(state), artifactId) + " "

private suspend fun titleInRequest(state: LibraryArtifactViewerUiState): String =
    quotableTitle(state.title) ?: getString(Res.string.exhibit_untitled)

@Composable
fun LibraryArtifactViewerScreen(
    artifactId: String,
    version: Int?,
    onBack: () -> Unit,
    onOpen: (artifactId: String) -> Unit,
    onOpenCode: (artifactId: String, version: Int) -> Unit,
    /** Ends this session and opens the sign-in for the same account, whose provider renews its sign-in. */
    onSignInAgain: () -> Unit,
    /** Goes back to the chat the artifact was opened from with a text for its composer, or null for none. */
    onAskAgent: ((text: String) -> Unit)?,
    modifier: Modifier = Modifier,
    viewModel: LibraryArtifactViewerViewModel = koinViewModel(key = "library:$artifactId:$version") {
        parametersOf(artifactId, version)
    },
) {
    val shown by viewModel.state.collectAsStateWithLifecycle()
    val state = remember(shown, onAskAgent != null) { shown.copy(fromChat = onAskAgent != null) }
    val uriHandler = LocalUriHandler.current
    val browser = LocalExternalUriHandler.current ?: uriHandler
    val clipboard = rememberClipboardWriter()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnOpenCode by rememberUpdatedState(onOpenCode)
    val currentOnAskAgent by rememberUpdatedState(onAskAgent)

    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    LifecycleStartEffect(viewModel) {
        viewModel.setStarted(true)
        onStopOrDispose { viewModel.setStarted(false) }
    }
    LaunchedEffect(state.deleted) { if (state.deleted) currentOnBack() }
    LaunchedEffect(viewModel) { viewModel.opened.collect { currentOnOpen(it) } }
    LibraryNotices(
        snackbar = snackbar,
        error = state.actionError,
        onErrorEnd = viewModel::endError,
        archived = state.archiveNotice,
        onArchivedEnd = viewModel::endNotice,
        onUndo = { viewModel.setArchived(!it.archived, announced = false) },
        updatedTo = state.updatedTo,
        onUpdateEnd = viewModel::endUpdate,
    )

    val actions = remember(viewModel, onBack, uriHandler, browser) {
        LibraryArtifactViewerActions(
            onBack = onBack,
            onRetry = viewModel::retry,
            onShowVersion = viewModel::show,
            onRestore = viewModel::restoreShown,
            onOpenVersions = viewModel.versions::open,
            onEditDetails = viewModel::editDetails,
            onDelete = viewModel::delete,
            sharing = sharingActions(viewModel.sharing, onOpen = viewModel::openSharing, onCopy = { url -> clipboard.copy(url, "") }),
            links = LibraryPageLinkActions(
                onOpen = { url -> runCatching { uriHandler.openUri(url) } },
                onDismiss = viewModel::dismissLink,
                onOpenWeb = { url -> runCatching { browser.openUri(url) } },
            ),
            manage = LibraryManageActions(
                onCopyLink = { scope.launch { copyLink(clipboard, snackbar, viewModel.link) } },
                onMakeCopy = { viewModel.copy(::copyTitle) },
                onSetArchived = { viewModel.setArchived(it) },
                onViewCode = { viewModel.state.value.version?.let { currentOnOpenCode(artifactId, it) } },
                onFix = { scope.launch { currentOnAskAgent?.invoke(fixRequest(artifactId, viewModel.state.value)) } },
                onAskChange = { scope.launch { currentOnAskAgent?.invoke(changeRequest(artifactId, viewModel.state.value)) } },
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
            snackbarHost = { LibraryPageSnackbarHost(snackbar) },
            frame = { url, frameModifier ->
                LibraryArtifactPageFrame(
                    url = url,
                    round = state.round,
                    live = state.next?.takeIf { it.url == url }?.live ?: viewModel.live.isServed,
                    onMessage = { raw, reply, whenPainted ->
                        viewModel.onFrameMessage(raw, from = url, whenPainted = whenPainted, reply = reply)
                    },
                    onPageEnd = { viewModel.onPageEnd(url) },
                    modifier = frameModifier,
                )
            },
        )
        LibraryDetailsHost(viewModel.details)
        LibraryVersionsHost(viewModel.versions, shown = state.version, canEdit = state.canEdit, onShow = viewModel::show)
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
            snackbarHost = { LibraryPageSnackbarHost(snackbar) },
            frame = { url, frameModifier ->
                LibraryArtifactPageFrame(
                    url = url,
                    round = state.round,
                    onMessage = { raw, reply, _ -> viewModel.onFrameMessage(raw, reply) },
                    modifier = frameModifier,
                )
            },
        )
    }
}

/** The page at the signed [url], in a web view on the server's origin. */
@Composable
private fun LibraryArtifactPageFrame(
    url: String,
    round: Int,
    onMessage: LibraryFrameListener,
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

private fun sharingActions(
    sharing: LibraryArtifactSharing,
    onCopy: (String) -> Unit,
    onOpen: () -> Unit = {},
): LibrarySharingActions {
    val access = sharing.access
    return LibrarySharingActions(
        onOpen = onOpen,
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

@Composable
private fun LibraryDetailsHost(editor: LibraryDetailsEditor) {
    val details by editor.ui.collectAsStateWithLifecycle()
    details?.let { LibraryDetailsDialog(it, onSave = editor::save, onDismiss = editor::close) }
}

@Composable
private fun LibraryVersionsHost(list: LibraryArtifactVersions, shown: Int?, canEdit: Boolean, onShow: (version: Int) -> Unit) {
    val versions by list.ui.collectAsStateWithLifecycle()
    val currentOnShow by rememberUpdatedState(onShow)
    val actions = remember(list) {
        LibraryVersionsActions(
            onClose = list::close,
            onShow = { currentOnShow(it) },
            onLoadMore = list::loadMore,
            onRetry = list::retry,
            onEditNote = list::editNote,
            onSaveNote = list::saveNote,
            onCloseNote = list::closeNote,
        )
    }
    versions?.let { LibraryVersionsSheet(it, shown, canEdit, actions) }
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
