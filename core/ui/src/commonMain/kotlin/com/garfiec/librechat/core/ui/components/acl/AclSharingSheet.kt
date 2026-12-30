package com.garfiec.librechat.core.ui.components.acl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.acl_public_off_hint
import org.jetbrains.compose.resources.stringResource

/** [AclSharingSection] as a bottom sheet of its own, up while [state] is not [AclState.Closed]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AclSharingSheet(
    state: AclState,
    title: String,
    publicLabel: String,
    actions: AclSharingActions,
    onDismiss: () -> Unit,
    notice: String? = null,
    selfId: String? = null,
    publicHint: String = stringResource(Res.string.acl_public_off_hint),
) {
    if (state == AclState.Closed) return
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val scroll = rememberScrollState()
        // The section says what went wrong at its top, which a tap further down has out of view.
        val error = (state as? AclState.Ready)?.error
        LaunchedEffect(error) { if (error != null) scroll.animateScrollTo(0) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(scroll)
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (notice != null) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AclSharingSection(state, publicLabel, actions, selfId = selfId, publicHint = publicHint)
        }
    }
}
