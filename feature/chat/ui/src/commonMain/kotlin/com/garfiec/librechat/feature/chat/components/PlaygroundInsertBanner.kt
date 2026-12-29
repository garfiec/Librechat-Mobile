package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_playground_cancel
import com.garfiec.librechat.feature.chat.resources.playground_inserting_below
import com.garfiec.librechat.feature.chat.resources.playground_inserting_below_untitled
import com.garfiec.librechat.feature.chat.resources.playground_role_assistant
import com.garfiec.librechat.feature.chat.resources.playground_role_user
import com.garfiec.librechat.feature.chat.viewmodel.InsertRole
import com.garfiec.librechat.feature.chat.viewmodel.PlaygroundInsert
import org.jetbrains.compose.resources.stringResource

/**
 * Above the composer while it writes a turn into the history: which message the turn goes below,
 * who it speaks as, and the way out (which puts the earlier draft back).
 */
@Composable
internal fun PlaygroundInsertBanner(
    insert: PlaygroundInsert,
    onSetRole: (InsertRole) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (insert.anchorSnippet.isBlank()) {
                    stringResource(Res.string.playground_inserting_below_untitled)
                } else {
                    stringResource(Res.string.playground_inserting_below, insert.anchorSnippet)
                },
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!insert.ready || insert.saving) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.padding(horizontal = 8.dp).size(16.dp), strokeWidth = 2.dp)
            }
            AdaptiveIconButton(onClick = onCancel, enabled = !insert.saving) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(Res.string.cd_playground_cancel),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        AdaptiveSegmentedChoice(
            options = listOf(stringResource(Res.string.playground_role_user), stringResource(Res.string.playground_role_assistant)),
            selectedIndex = if (insert.role == InsertRole.USER) 0 else 1,
            onSelect = { onSetRole(if (it == 0) InsertRole.USER else InsertRole.ASSISTANT) },
            enabled = !insert.saving,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}
