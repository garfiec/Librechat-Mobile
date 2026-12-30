package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_people
import com.garfiec.librechat.feature.insights.resources.insights_quiet_note
import com.garfiec.librechat.feature.insights.resources.insights_top_note
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState
import org.jetbrains.compose.resources.stringResource

/** Everyone the server names, by who wrote most or by who stopped writing. */
@Composable
fun InsightsPeopleContent(
    uiState: InsightsUiState,
    figures: InsightsFigures?,
    quiet: Boolean,
    onQuietChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    InsightsPage(
        title = stringResource(Res.string.insights_people),
        subtitle = coverage(uiState.filter, uiState.focus, uiState.agents),
        isRefreshing = uiState.isRefreshing,
        onBack = onBack,
        onRefresh = onRefresh,
        modifier = modifier,
    ) { barPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = barPadding + PagePadding,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            overviewItems(
                uiState = uiState,
                figures = figures,
                onRetry = onRetry,
                header = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        PeopleChoice(quiet, onQuietChange)
                        CardNote(stringResource(if (quiet) Res.string.insights_quiet_note else Res.string.insights_top_note))
                    }
                },
                loading = { PageSpinner() },
            ) { shown, shade ->
                val people = if (quiet) shown.people.quiet else shown.people.top
                if (people.isEmpty()) item(key = "nobody") { NoPeople(quiet) }
                items(people, key = { it.id }) { PersonRow(it, shade) }
            }
        }
    }
}

@Composable
internal fun PageSpinner() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { AdaptiveCircularProgressIndicator() }
}
