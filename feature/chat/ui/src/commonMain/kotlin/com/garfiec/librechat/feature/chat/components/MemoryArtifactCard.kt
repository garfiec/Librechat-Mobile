package com.garfiec.librechat.feature.chat.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.stringResource

/**
 * One memory write, from the call's `memory` attachment payload when the server sent one and from
 * the tool-call output otherwise. The fallback carries the tool's readable sentence as [content]
 * with no [title] — servers predating the payload, and any call whose artifact was dropped, still
 * render a card that way.
 */
data class MemoryArtifact(
    val title: String?,
    val content: String?,
    val key: String? = null,
    val kind: MemoryChangeKind = MemoryChangeKind.UPDATE,
    /** Set only when [kind] is [MemoryChangeKind.ERROR] and the failure blob parsed. */
    val error: MemoryErrorInfo? = null,
)

/**
 * The row for one memory write: which memory and the opening of its value, with the whole value and
 * Manage behind one tap. A refused write reads as an error.
 *
 * [onManage], when non-null, opens the Memories page; the caller passes null for a role that may
 * not read memories.
 *
 * [stateKey] ([memoryCardStateKey]) names the row on both sides of the hand-off: one opened while
 * the reply streams ([live]) stays open when the saved message replaces it.
 */
@Composable
fun MemoryArtifactCard(
    artifact: MemoryArtifact,
    modifier: Modifier = Modifier,
    onManage: (() -> Unit)? = null,
    stateKey: String = "",
    live: Boolean = false,
) {
    var isExpanded by rememberCarriedExpansion("memory", stateKey, live)
    val isError = artifact.kind == MemoryChangeKind.ERROR
    // A delete carries no value, so the card would otherwise be a bare key; an error artifact's
    // value is a JSON blob, which `memoryErrorMessage` turns into the sentence upstream shows. A
    // refusal the tool reported in prose carries that sentence as content instead.
    val body = when (artifact.kind) {
        MemoryChangeKind.ERROR -> artifact.content ?: memoryErrorMessage(artifact.error)
        MemoryChangeKind.DELETE -> artifact.content ?: stringResource(Res.string.memory_deleted)
        MemoryChangeKind.UPDATE -> artifact.content
    }

    val badge = stringResource(if (isError) Res.string.memory_error else Res.string.label_memory)

    ActivityRow(
        icon = Icons.Default.Bookmark,
        label = artifact.title?.takeIf { it.isNotBlank() }?.let { "$badge · $it" } ?: badge,
        modifier = modifier,
        verdict = if (isError) ToolCallVerdict.FAILED else ToolCallVerdict.COMPLETED,
        detail = body.takeIf { !isExpanded },
        describesVerdict = false,
        expanded = isExpanded,
        onToggle = if (!body.isNullOrBlank() || onManage != null) ({ isExpanded = !isExpanded }) else null,
    ) {
        ToolContentDisclosure(open = isExpanded)
        if (!body.isNullOrBlank()) {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (onManage != null) {
            val manageCd = stringResource(Res.string.cd_memory_manage)
            AdaptiveTextButton(onClick = onManage, modifier = Modifier.semantics { contentDescription = manageCd }) {
                Text(stringResource(Res.string.memory_manage), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
