package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.retry
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Asks for the next page while the end of the list is near. [reloading]: the whole list is being replaced. */
@Composable
internal fun LoadMoreAtEnd(listState: LazyListState, hasMore: Boolean, reloading: Boolean, onLoadMore: () -> Unit) {
    val currentHasMore by rememberUpdatedState(hasMore)
    val currentReloading by rememberUpdatedState(reloading)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState) {
        // The count and the reload, so that a list replaced while its end stays in view asks again.
        snapshotFlow {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index
            layout.totalItemsCount.takeIf { !currentReloading && last != null && last >= it - LOAD_MORE_THRESHOLD }
        }.collect { countNearEnd -> if (countNearEnd != null && currentHasMore) currentOnLoadMore() }
    }
}

/** The last row of a list whose next page is being read, or could not be. */
internal fun LazyListScope.loadMoreFooter(loading: Boolean, failed: Boolean, failure: StringResource, onRetry: () -> Unit) {
    if (loading) {
        item(key = "loading") {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                AdaptiveCircularProgressIndicator()
            }
        }
    } else if (failed) {
        item(key = "failed") {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(failure), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.retry)) }
            }
        }
    }
}

private const val LOAD_MORE_THRESHOLD = 3
