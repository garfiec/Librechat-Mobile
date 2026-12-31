package com.garfiec.librechat.feature.chat.screen

import androidx.compose.animation.core.animate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Summarize
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.common.ChatLayoutConstants
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.common.identity.ArtifactLink
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveInputChip
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveSuggestionChip
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.components.LocalSheetTopInsets
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.feature.chat.components.LocalOpenLibraryArtifact
import com.garfiec.librechat.feature.chat.components.MessageBubble
import com.garfiec.librechat.feature.chat.components.QUOTE_CD_CHARS
import com.garfiec.librechat.feature.chat.components.StreamingMessageBubble
import com.garfiec.librechat.feature.chat.components.artifact.LocalArtifactOrigin
import com.garfiec.librechat.feature.chat.components.artifact.LocalOpenArtifact
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_remove_quote_named
import com.garfiec.librechat.feature.chat.resources.cd_send_message
import com.garfiec.librechat.feature.chat.resources.cd_stop_generation
import com.garfiec.librechat.feature.chat.resources.side_chat_changed
import com.garfiec.librechat.feature.chat.resources.side_chat_empty
import com.garfiec.librechat.feature.chat.resources.side_chat_empty_saved
import com.garfiec.librechat.feature.chat.resources.side_chat_ended
import com.garfiec.librechat.feature.chat.resources.side_chat_ended_placeholder
import com.garfiec.librechat.feature.chat.resources.side_chat_error_busy
import com.garfiec.librechat.feature.chat.resources.side_chat_error_failed
import com.garfiec.librechat.feature.chat.resources.side_chat_error_not_started
import com.garfiec.librechat.feature.chat.resources.side_chat_new
import com.garfiec.librechat.feature.chat.resources.side_chat_open_main
import com.garfiec.librechat.feature.chat.resources.side_chat_placeholder
import com.garfiec.librechat.feature.chat.resources.side_chat_preparing
import com.garfiec.librechat.feature.chat.resources.side_chat_recap
import com.garfiec.librechat.feature.chat.resources.side_chat_recap_prompt
import com.garfiec.librechat.feature.chat.resources.side_chat_running_tool
import com.garfiec.librechat.feature.chat.resources.side_chat_saved
import com.garfiec.librechat.feature.chat.resources.side_chat_switch
import com.garfiec.librechat.feature.chat.resources.side_chat_title
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.SideChatError
import com.garfiec.librechat.feature.chat.viewmodel.SideChatPhase
import com.garfiec.librechat.feature.chat.viewmodel.SideChatState
import com.garfiec.librechat.feature.chat.viewmodel.SideChatSummary
import com.garfiec.librechat.feature.settings.screen.SideChatStorageDialog
import com.garfiec.librechat.feature.settings.screen.SideChatStorageName
import com.garfiec.librechat.feature.settings.screen.sideChatStorageSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** How the chat draws its messages, so a side chat looks the same. */
data class SideChatLook(
    val senderName: String,
    val avatar: IconSource?,
    val baseUrl: String,
    val fontSizeMultiplier: Float = 1f,
    val chatLayoutStyle: String = ChatLayoutConstants.THREAD,
    val showAvatars: Boolean = true,
    val showBubbles: Boolean = false,
    val useKatex: Boolean = false,
)

/**
 * Collects the side chat here, below the screen, so a side reply streaming recomposes only the sheet.
 */
@Composable
fun SideChatSheetHost(stateFlow: StateFlow<SideChatState>, look: SideChatLook, actions: ChatActions) {
    val state by stateFlow.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    // The side chat [draft] was typed for.
    var draftOf by rememberSaveable { mutableIntStateOf(state.currentId) }
    if (!state.open) return
    // The draft follows a switch made in the sheet, but not to one the sheet opens on: another was
    // started while it was closed, or the draft was restored after the side chats were lost.
    LaunchedEffect(Unit) {
        if (draftOf != state.currentId) draft = ""
        snapshotFlow { state.currentId }.collect { draftOf = it }
    }
    val openArtifact = LocalOpenArtifact.current
    val openLibraryArtifact = LocalOpenLibraryArtifact.current
    val links = LocalUriHandler.current
    val serverUrl = LocalServerUrl.current
    CompositionLocalProvider(
        // The library viewer can hand the chat a text for its composer, which this sheet would cover.
        LocalOpenLibraryArtifact provides openLibraryArtifact?.let { open ->
            { artifactId, version ->
                actions.closeSideChat()
                open(artifactId, version)
            }
        },
        LocalUriHandler provides remember(links, serverUrl, actions) {
            object : UriHandler {
                override fun openUri(uri: String) {
                    if (serverUrl != null && ArtifactLink.parse(uri, serverUrl) != null) actions.closeSideChat()
                    links.openUri(uri)
                }
            }
        },
        // The viewer opens in the chat's window, under this sheet, so the sheet goes first.
        LocalOpenArtifact provides openArtifact?.let { open ->
            { artifact, versions ->
                actions.closeSideChat()
                open(artifact, versions)
            }
        },
        // The tapped card goes with the sheet, so there is nothing to grow out of.
        LocalArtifactOrigin provides null,
    ) {
        SideChatSheet(
            state = state,
            look = look,
            draft = draft,
            onDraftChange = { draft = it },
            onAsk = actions::askSideChat,
            onStop = actions::stopSideChat,
            onNewSideChat = actions::newSideChat,
            onOpenAsMain = actions::openSideChatAsMain,
            onSelectSideChat = actions::selectSideChat,
            onStorageChange = actions::setSideChatStorage,
            onRemoveQuote = actions::removeSideChatQuote,
            onDismiss = actions::closeSideChat,
        )
    }
}

/**
 * The side chat sheet: its turns drawn as the chat draws its own, with a text-only composer. Open
 * while [SideChatState.open]; any dismissal (drag, Back, the scrim) calls [onDismiss], and the side
 * chats stay until the chat is left. It rests part way up and grows to full height as its header
 * is dragged up ([SheetGrowth]), keeping the composer on screen at either height.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SideChatSheet(
    state: SideChatState,
    look: SideChatLook,
    draft: String,
    onDraftChange: (String) -> Unit,
    onAsk: (String) -> Unit,
    onStop: () -> Unit,
    onNewSideChat: () -> Unit,
    onOpenAsMain: () -> Unit,
    onSelectSideChat: (Int) -> Unit,
    onStorageChange: (SideChatStorage) -> Unit,
    onRemoveQuote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentOnDraftChange by rememberUpdatedState(onDraftChange)
    // A question that couldn't be answered comes back to the field, unless something new is typed.
    LaunchedEffect(state.failedQuestion) {
        val failed = state.failedQuestion
        if (failed != null && draft.isBlank()) currentOnDraftChange(failed)
    }
    val scope = rememberCoroutineScope()
    val growth = remember(scope) { SheetGrowth(scope) }
    val recapPrompt = stringResource(Res.string.side_chat_recap_prompt)
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Drawn in the header, where a drag reaches [growth].
        dragHandle = null,
        insetContentTop = false,
    ) {
        val topInsets = LocalSheetTopInsets.current
        // The header and the composer float over the thread, which scrolls under both and fades
        // out there.
        Box(Modifier.fillMaxWidth().then(remember(topInsets) { growth.heightModifier(topInsets) })) {
            var headerPx by remember { mutableIntStateOf(0) }
            var composerPx by remember { mutableIntStateOf(0) }
            // Here a drag up grows the sheet, but only the header shrinks or closes it: a downward
            // drag the thread doesn't scroll stops here, so reading back up never closes it.
            val bodyDrag = rememberScrollableState { 0f }
            Box(
                Modifier
                    .fillMaxSize()
                    .nestedScroll(KeepDragsInBody)
                    .nestedScroll(growth.growOnly)
                    .scrollable(bodyDrag, Orientation.Vertical),
            ) {
                SideChatThread(
                    state = state,
                    look = look,
                    topPx = headerPx,
                    bottomPx = composerPx,
                    modifier = Modifier.fillMaxSize(),
                )
                SideChatComposer(
                    draft = draft,
                    onDraftChange = onDraftChange,
                    busy = state.busy,
                    readOnly = state.readOnly,
                    onSend = {
                        onAsk(draft)
                        onDraftChange("")
                    },
                    onStop = onStop,
                    quotes = state.quotes,
                    onRemoveQuote = onRemoveQuote,
                    // Offered before a side chat's first question: a recap is of the chat, not of its side turns.
                    onRecap = if (state.turns.isEmpty() && !state.busy && state.quotes.isEmpty()) {
                        { onAsk(recapPrompt) }
                    } else {
                        null
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { composerPx = it.height },
                )
            }
            SideChatHeader(
                state = state,
                growth = growth,
                onNewSideChat = onNewSideChat,
                onOpenAsMain = onOpenAsMain,
                onSelectSideChat = onSelectSideChat,
                onStorageChange = onStorageChange,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { headerPx = it.height },
            )
        }
    }
}

/**
 * Rests [REST_HEIGHT] of the way up and grows to full height. On the header an upward drag grows it
 * and a downward one shrinks it before it drags the sheet away; elsewhere ([growOnly]) a drag only
 * grows it. A fling, or letting go part way, settles it at one height or the other.
 */
@Stable
private class SheetGrowth(private val scope: CoroutineScope) : NestedScrollConnection {
    /** 0 at rest, 1 at full height. */
    private var growth by mutableFloatStateOf(0f)
    private var spanPx = 0f

    /**
     * Reads [growth] in layout only, so a drag re-lays out the sheet without recomposing it. The part
     * of the sheet under [topInsets] stays empty, worked out from the height in this same pass: the
     * sheet's own inset trails the height by a frame and jitters the header.
     */
    fun heightModifier(topInsets: WindowInsets): Modifier = Modifier.layout { measurable, constraints ->
        val full = constraints.maxHeight
        val rest = (full * REST_HEIGHT).roundToInt()
        spanPx = (full - rest).toFloat()
        val height = rest + (spanPx * growth).roundToInt()
        val under = (topInsets.getTop(this) - (full - height)).coerceIn(0, height)
        val placeable = measurable.measure(constraints.copy(minHeight = height - under, maxHeight = height - under))
        layout(placeable.width, height) { placeable.place(0, under) }
    }

    /** Grows by [deltaPx] (shrinks when negative) as far as it can; returns the pixels taken. */
    private fun grow(deltaPx: Float): Float {
        if (spanPx <= 0f) return 0f
        val before = growth
        growth = (growth + deltaPx / spanPx).coerceIn(0f, 1f)
        return (growth - before) * spanPx
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y < 0f && growth < 1f) {
            Offset(0f, -grow(-available.y))
        } else {
            Offset.Zero
        }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y > 0f && growth > 0f) {
            Offset(0f, -grow(-available.y))
        } else {
            Offset.Zero
        }

    /** Grows the sheet before the thread scrolls up, and never shrinks it. */
    val growOnly: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            this@SheetGrowth.onPreScroll(available, source)

        override suspend fun onPreFling(available: Velocity): Velocity = this@SheetGrowth.onPreFling(available)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (growth <= 0f || growth >= 1f) return Velocity.Zero
        val target = when {
            available.y < -SETTLE_VELOCITY -> 1f
            available.y > SETTLE_VELOCITY -> 0f
            else -> if (growth > HALF) 1f else 0f
        }
        scope.launch { animate(growth, target) { value, _ -> growth = value } }
        return available
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SideChatHeader(
    state: SideChatState,
    growth: SheetGrowth,
    onNewSideChat: () -> Unit,
    onOpenAsMain: () -> Unit,
    onSelectSideChat: (Int) -> Unit,
    onStorageChange: (SideChatStorage) -> Unit,
    modifier: Modifier = Modifier,
) {
    // A scroll that keeps nothing, so a drag here reaches the sheet's growth and then the sheet.
    val passThrough = rememberScrollableState { 0f }
    Column(modifier.fillMaxWidth().nestedScroll(growth).scrollable(passThrough, Orientation.Vertical)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { BottomSheetDefaults.DragHandle() }
        Row(
            modifier = Modifier.padding(start = 20.dp, end = 8.dp, bottom = 4.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            SideChatSwitcher(state = state, onSelectSideChat = onSelectSideChat, onStorageChange = onStorageChange)
            Spacer(Modifier.weight(1f))
            if (state.turns.isNotEmpty() && !state.busy) {
                if (state.saved) {
                    AdaptiveIconButton(onClick = onOpenAsMain) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(Res.string.side_chat_open_main),
                        )
                    }
                }
                AdaptiveTextButton(onClick = onNewSideChat) { Text(stringResource(Res.string.side_chat_new)) }
            }
        }
    }
}

/**
 * "Side chat" and a chevron that lists this chat's side chats, the shown one checked, then the type
 * new ones get where the user can change it.
 */
@Composable
private fun SideChatSwitcher(
    state: SideChatState,
    onSelectSideChat: (Int) -> Unit,
    onStorageChange: (SideChatStorage) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var choosingStorage by rememberSaveable { mutableStateOf(false) }
    val switchLabel = stringResource(Res.string.side_chat_switch)
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = switchLabel) { expanded = true }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = stringResource(Res.string.side_chat_title), style = MaterialTheme.typography.titleMedium)
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val newTitle = stringResource(Res.string.side_chat_new)
            val shownChat = SideChatSummary(
                id = state.currentId,
                title = state.currentTitle ?: newTitle,
                lastActivity = state.lastActivity,
                readOnly = state.readOnly,
                saved = state.saved,
            )
            val chats = (state.others + shownChat).sortedBy { it.id }
            chats.forEach { chat ->
                val shown = chat.id == state.currentId
                AdaptiveDropdownMenuItem(
                    text = {
                        Column(Modifier.widthIn(max = 260.dp)) {
                            Text(text = chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val detail = sideChatDetail(chat)
                            if (detail != null) {
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    },
                    leadingIcon = {
                        if (shown) Icon(Icons.Default.Check, contentDescription = null) else Spacer(Modifier.size(24.dp))
                    },
                    keepIconInGlass = true,
                    // A side chat can't be left while it answers: the reply would land out of sight.
                    enabled = shown || !state.busy,
                    onClick = {
                        expanded = false
                        onSelectSideChat(chat.id)
                    },
                    modifier = Modifier.semantics { selected = shown },
                )
            }
            val storage = state.storageChoice
            if (storage != null) {
                AdaptiveDivider(Modifier.padding(vertical = 4.dp))
                AdaptiveDropdownMenuItem(
                    text = {
                        Column(Modifier.widthIn(max = 260.dp)) {
                            SideChatStorageName(storage)
                            Text(
                                text = sideChatStorageSummary(storage),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                    keepIconInGlass = true,
                    onClick = {
                        expanded = false
                        choosingStorage = true
                    },
                )
            }
        }
    }
    val storage = state.storageChoice
    if (choosingStorage && storage != null) {
        SideChatStorageDialog(
            selected = storage,
            onSave = {
                choosingStorage = false
                onStorageChange(it)
            },
            onDismiss = { choosingStorage = false },
        )
    }
}

/**
 * The side thread, under the floating header and composer: [topPx] and [bottomPx] of padding keep
 * its ends clear of them, and what scrolls under either fades out, so they read over whichever
 * background the sheet has (opaque Material, translucent glass).
 */
@Composable
private fun SideChatThread(
    state: SideChatState,
    look: SideChatLook,
    topPx: Int,
    bottomPx: Int,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val density = LocalDensity.current
    val fadePx = with(density) { EDGE_FADE.toPx() }
    Column(
        modifier = modifier
            // On the viewport, before the scroll, so the fades stay put while the thread moves.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val h = size.height
                if (h <= 0f) return@drawWithContent
                fun at(y: Float) = (y / h).coerceIn(0f, 1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        at(topPx - fadePx) to Color.Transparent,
                        at(topPx + fadePx) to Color.Black,
                        // Gone by the composer's top, so nothing shows through its field; as deep as
                        // what is left to scroll, so the thread's last line never fades.
                        at(h - bottomPx - (scroll.maxValue - scroll.value).coerceIn(0, (fadePx * 2).toInt())) to
                            Color.Black,
                        at(h - bottomPx) to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .verticalScroll(scroll)
            .padding(
                top = with(density) { topPx.toDp() } + 8.dp,
                bottom = with(density) { bottomPx.toDp() } + 8.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val empty = state.turns.isEmpty() && state.pendingQuestion == null && state.error == null
        if (empty) {
            Text(
                text = stringResource(if (state.saved) Res.string.side_chat_empty_saved else Res.string.side_chat_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        state.turns.forEach { message -> SideChatMessage(message, look) }
        state.pendingQuestion?.let { question ->
            SideChatMessage(
                Message(
                    messageId = PENDING_ID,
                    conversationId = "",
                    text = question,
                    isCreatedByUser = true,
                    quotes = state.pendingQuotes.ifEmpty { null },
                ),
                look,
            )
        }
        when (state.phase) {
            SideChatPhase.PREPARING -> Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(Res.string.side_chat_preparing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SideChatPhase.ANSWERING -> {
                StreamingMessageBubble(
                    streamingContent = state.streamingText,
                    senderName = look.senderName,
                    avatar = look.avatar,
                    fontSizeMultiplier = look.fontSizeMultiplier,
                    chatLayoutStyle = look.chatLayoutStyle,
                    showAvatars = look.showAvatars,
                    showBubbles = look.showBubbles,
                    useKatex = look.useKatex,
                    waiting = state.streamingText.isEmpty() && state.runningTools.isEmpty(),
                )
                state.runningTools.forEach { tool ->
                    Text(
                        text = stringResource(Res.string.side_chat_running_tool, tool),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
            SideChatPhase.IDLE -> Unit
        }
        state.error?.let { error ->
            Text(
                text = stringResource(
                    when (error) {
                        SideChatError.NOT_STARTED -> Res.string.side_chat_error_not_started
                        SideChatError.BUSY -> Res.string.side_chat_error_busy
                        SideChatError.FAILED -> Res.string.side_chat_error_failed
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
    }
}

@Composable
private fun SideChatMessage(message: Message, look: SideChatLook) {
    MessageBubble(
        message = message,
        baseUrl = look.baseUrl,
        fontSizeMultiplier = look.fontSizeMultiplier,
        useKatex = look.useKatex,
        chatLayoutStyle = look.chatLayoutStyle,
        showAvatars = look.showAvatars,
        showBubbles = look.showBubbles,
        avatar = if (message.isCreatedByUser) null else look.avatar,
    )
}

@Composable
private fun SideChatComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    busy: Boolean,
    /** The chat moved on: the side chat can be read, not continued, and the field says why. */
    readOnly: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** Passages of the chat that go with the next question. */
    quotes: List<String>,
    onRemoveQuote: (String) -> Unit,
    onRecap: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
        if (onRecap != null) {
            AdaptiveSuggestionChip(
                onClick = onRecap,
                label = { Text(stringResource(Res.string.side_chat_recap)) },
                icon = { Icon(Icons.Outlined.Summarize, contentDescription = null, Modifier.size(SuggestionChipDefaults.IconSize)) },
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (quotes.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quotes.forEach { quote -> SideChatQuoteChip(quote, onRemove = { onRemoveQuote(quote) }) }
            }
        }
        if (readOnly) {
            Text(
                text = stringResource(Res.string.side_chat_changed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AdaptiveOutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                placeholder = {
                    Text(stringResource(if (readOnly) Res.string.side_chat_ended_placeholder else Res.string.side_chat_placeholder))
                },
                enabled = !readOnly,
                maxLines = COMPOSER_MAX_LINES,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f),
            )
            if (busy) {
                AdaptiveIconButton(onClick = onStop) {
                    Icon(Icons.Default.Stop, contentDescription = stringResource(Res.string.cd_stop_generation))
                }
            } else {
                AdaptiveIconButton(onClick = onSend, enabled = !readOnly && draft.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(Res.string.cd_send_message))
                }
            }
        }
    }
}

/** A passage the next question is about; a tap takes it off. */
@Composable
private fun SideChatQuoteChip(quote: String, onRemove: () -> Unit) {
    val description = stringResource(Res.string.cd_remove_quote_named, quote.take(QUOTE_CD_CHARS))
    AdaptiveInputChip(
        selected = false,
        onClick = onRemove,
        label = {
            Text(text = quote, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        },
        leadingIcon = { Icon(Icons.Default.FormatQuote, contentDescription = null, Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = description, Modifier.size(InputChipDefaults.IconSize)) },
    )
}

/** "5m ago · Ended" or "5m ago · Saved" under a side chat in the switcher; null for one not yet answered. */
@Composable
private fun sideChatDetail(chat: SideChatSummary): String? {
    val format = LocalDateTimeFormat.current
    val reference = LocalRelativeTimeReference.current
    val ago = chat.lastActivity?.let { at -> remember(at, format, reference) { at.listLabel(format, reference) }.resolve() }
    val ended = if (chat.readOnly) stringResource(Res.string.side_chat_ended) else null
    // An unanswered one may have no chat to its name yet.
    val saved = if (chat.saved && ago != null) stringResource(Res.string.side_chat_saved) else null
    return listOfNotNull(ago, ended, saved).joinToString(" · ").ifEmpty { null }
}

private val KeepDragsInBody = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

/** The sheet's height when it opens, as a share of the most it can take. */
private const val REST_HEIGHT = 0.65f
private const val HALF = 0.5f

/** Half the height of the fade where the thread passes under the header or the composer. */
private val EDGE_FADE = 16.dp
private const val SETTLE_VELOCITY = 600f
private const val COMPOSER_MAX_LINES = 5
private const val PENDING_ID = "side-chat-pending"
