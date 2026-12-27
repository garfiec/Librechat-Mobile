package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.selection_ask_beside
import com.garfiec.librechat.feature.chat.resources.selection_dictate_reply
import com.garfiec.librechat.feature.chat.resources.selection_quote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Keys of the items [selectionMenuItems] adds. */
enum class SelectionMenuKey { QUOTE, ASK_BESIDE, DICTATE }

internal actual val selectionMenuTakesItems: Boolean = true

/**
 * **Must stay a modifier, not a provider wrapper.** Foundation collects a menu's components by
 * walking the toolbar handler's ANCESTORS (`collectTextContextMenuData` → `traverseAncestors`),
 * and every `SelectionContainer` installs the platform toolbar provider *inside itself*
 * (`CommonContextMenuArea` → `ProvideDefaultPlatformTextContextMenuProviders`) — so a
 * `LocalTextContextMenuToolbarProvider` published above the thread is null when read there and
 * shadowed if written, and the items silently never reach the toolbar.
 *
 * An item needs the SELECTED TEXT, and a menu item's own session carries none. The built-in Copy
 * item's onClick has it, so an added item drives that and lifts the text off the clipboard,
 * restoring the previous clip afterwards. The filter is how Copy is reached — a builder cannot read
 * what has already been collected — and it drops the items from any menu that has no Copy, so a text
 * field's paste-only menu cannot stage a stale clipboard.
 */
@Composable
internal actual fun Modifier.selectionMenuItems(actions: SelectionActions?): Modifier {
    if (actions == null) return this
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val quoteLabel = stringResource(Res.string.selection_quote)
    val askLabel = stringResource(Res.string.selection_ask_beside)
    val dictateLabel = stringResource(Res.string.selection_dictate_reply)
    val capture = remember(clipboard, scope) { SelectionCapture(clipboard, scope) }
    return this
        .appendTextContextMenuComponents {
            capture.onMenuRebuilt()
            item(key = SelectionMenuKey.QUOTE, label = quoteLabel) {
                capture.take(this, actions.onQuote)
            }
            actions.onAskBeside?.let { ask ->
                item(key = SelectionMenuKey.ASK_BESIDE, label = askLabel) { capture.take(this, ask) }
            }
            actions.onDictate?.let { dictate ->
                item(key = SelectionMenuKey.DICTATE, label = dictateLabel) { capture.take(this, dictate) }
            }
        }
        .filterTextContextMenuComponents { component ->
            when {
                component !is TextContextMenuItem -> true
                component.key == TextContextMenuKeys.CopyKey -> {
                    capture.copyItem = component
                    true
                }
                component.key is SelectionMenuKey -> capture.copyItem != null
                else -> true
            }
        }
}

/** Lifts the current selection off the clipboard by driving the menu's own Copy item. */
private class SelectionCapture(
    private val clipboard: Clipboard,
    private val scope: CoroutineScope,
) {
    var copyItem: TextContextMenuItem? = null

    /** Called once per menu build, before the filters see anything. */
    fun onMenuRebuilt() {
        copyItem = null
    }

    fun take(session: TextContextMenuSession, onTaken: (String) -> Unit) {
        val copyItem = copyItem ?: return
        scope.launch {
            val previous = suspendRunCatching { clipboard.getClipEntry() }.getOrNull()
            val startedAt = System.currentTimeMillis()
            with(copyItem) { session.onClick() }
            // The copy lands on the clipboard asynchronously; bounded poll for it. The write's own
            // timestamp is what identifies it — comparing against the PREVIOUS TEXT cannot tell
            // "the copy landed and happens to equal the old clip" from "the copy never landed",
            // and resolving that ambiguity by staging whatever the clipboard holds at timeout
            // quotes the user's unrelated previous clip (a password, an old snippet) into the
            // chat. ClipDescription.getTimestamp is API 26, which is minSdk.
            var captured: String? = null
            for (ignored in 0 until CAPTURE_POLLS) {
                delay(CAPTURE_POLL_MS)
                val entry = suspendRunCatching { clipboard.getClipEntry() }.getOrNull()
                val text = entry?.firstText()
                val writtenAt = entry?.clipData?.description?.timestamp ?: 0L
                if (!text.isNullOrEmpty() && writtenAt >= startedAt) {
                    captured = text
                    break
                }
            }
            // Timed out: the copy never observably landed, so there is nothing of the user's
            // selection to stage. Staging the stale clip instead would quote text they never
            // selected — say nothing rather than the wrong thing.
            if (captured == null) return@launch
            onTaken(captured)
            suspendRunCatching { clipboard.setClipEntry(previous) }
        }
    }

    private fun androidx.compose.ui.platform.ClipEntry.firstText(): String? =
        clipData.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    private companion object {
        const val CAPTURE_POLLS = 20
        const val CAPTURE_POLL_MS = 25L
    }
}
