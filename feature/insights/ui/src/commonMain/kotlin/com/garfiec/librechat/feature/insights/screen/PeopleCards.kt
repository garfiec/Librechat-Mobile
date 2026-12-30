package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_conversations
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_gone_quiet
import com.garfiec.librechat.feature.insights.resources.insights_in_period
import com.garfiec.librechat.feature.insights.resources.insights_last_seen
import com.garfiec.librechat.feature.insights.resources.insights_message_count
import com.garfiec.librechat.feature.insights.resources.insights_nobody_quiet
import com.garfiec.librechat.feature.insights.resources.insights_people
import com.garfiec.librechat.feature.insights.resources.insights_see_all
import com.garfiec.librechat.feature.insights.resources.insights_top_people
import com.garfiec.librechat.feature.insights.resources.insights_unknown_user
import org.jetbrains.compose.resources.stringResource

/** The first few people of either list; the rest are a tap away. */
@Composable
internal fun PeopleCard(people: InsightsPeople, onSeeAll: (quiet: Boolean) -> Unit, modifier: Modifier = Modifier) {
    var quiet by rememberSaveable { mutableStateOf(false) }
    InsightsCard(stringResource(Res.string.insights_people), modifier) {
        PeopleChoice(quiet, onSelect = { quiet = it })
        val shown = if (quiet) people.quiet else people.top
        if (shown.isEmpty()) NoPeople(quiet)
        shown.take(PEOPLE_SHOWN).forEach { PersonRow(it) }
        if (maxOf(people.top.size, people.quiet.size) > PEOPLE_SHOWN) {
            AdaptiveTextButton(onClick = { onSeeAll(quiet) }, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(Res.string.insights_see_all))
            }
        }
    }
}

@Composable
internal fun PeopleChoice(quiet: Boolean, onSelect: (quiet: Boolean) -> Unit) = AdaptiveSegmentedChoice(
    options = listOf(stringResource(Res.string.insights_top_people), stringResource(Res.string.insights_gone_quiet)),
    selectedIndex = if (quiet) 1 else 0,
    onSelect = { onSelect(it == 1) },
    modifier = Modifier.fillMaxWidth(),
)

@Composable
internal fun NoPeople(quiet: Boolean) =
    CardNote(stringResource(if (quiet) Res.string.insights_nobody_quiet else Res.string.insights_empty))

@Composable
internal fun PersonRow(person: InsightsPerson, modifier: Modifier = Modifier) {
    val name = person.name ?: stringResource(Res.string.insights_unknown_user)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    ) {
        InitialTile(seed = person.id, label = name, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            person.email?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            person.lastSeen?.let {
                Text(
                    stringResource(Res.string.insights_last_seen, it) + " · " +
                        stringResource(Res.string.insights_message_count, person.messages),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        }
        if (person.percent != null) {
            Column(horizontalAlignment = Alignment.End) {
                Text(person.messages, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(person.percent, style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
}

@Composable
internal fun ConversationsCard(count: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    AdaptiveCard(onClick = onOpen, modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.insights_conversations), style = MaterialTheme.typography.titleMedium)
                CardNote(stringResource(Res.string.insights_in_period, count))
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val PEOPLE_SHOWN = 2
