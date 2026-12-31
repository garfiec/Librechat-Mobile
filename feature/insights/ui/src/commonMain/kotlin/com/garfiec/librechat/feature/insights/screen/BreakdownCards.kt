package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.contextusage.MeterPiece
import com.garfiec.librechat.core.ui.contextusage.SegmentedMeter
import com.garfiec.librechat.core.ui.contextusage.SwatchDot
import com.garfiec.librechat.core.ui.theme.SeriesColors
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_agent_people
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_failed_responses
import com.garfiec.librechat.feature.insights.resources.insights_failed_split
import com.garfiec.librechat.feature.insights.resources.insights_no_agent_activity
import com.garfiec.librechat.feature.insights.resources.insights_positive_feedback
import com.garfiec.librechat.feature.insights.resources.insights_positive_split
import com.garfiec.librechat.feature.insights.resources.insights_quality
import com.garfiec.librechat.feature.insights.resources.insights_top_agents
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun InsightsCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    AdaptiveCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

/**
 * For the texts of a `FlowRow` inside a card. The cards take their height from intrinsics, and a
 * `FlowRow` reports one as if its texts could break at every word, so a wrapped line would be cut off.
 */
internal fun Modifier.flowText(): Modifier = width(IntrinsicSize.Max)

@Composable
internal fun CardNote(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun SharesCard(shares: InsightsShares, modifier: Modifier = Modifier) {
    InsightsCard(stringResource(shares.title), modifier) {
        if (shares.rows.isEmpty()) {
            CardNote(stringResource(Res.string.insights_empty))
            return@InsightsCard
        }
        SegmentedMeter(shares.rows.map { MeterPiece(it.share, shareColor(it)) }, Modifier.fillMaxWidth())
        shares.rows.forEach { row ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            ) {
                SwatchDot(shareColor(row), hatched = false)
                Text(
                    row.label?.let { stringResource(it) } ?: row.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(row.value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    row.percent,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 40.dp),
                )
            }
        }
    }
}

@Composable
private fun shareColor(share: InsightsShare): Color = share.slot?.let { SeriesColors.slot(it) } ?: MaterialTheme.colorScheme.outline

@Composable
internal fun AgentsCard(agents: List<InsightsAgentRow>, modifier: Modifier = Modifier) {
    InsightsCard(stringResource(Res.string.insights_top_agents), modifier) {
        if (agents.isEmpty()) CardNote(stringResource(Res.string.insights_no_agent_activity))
        val server = LocalServerUrl.current.orEmpty()
        agents.forEach { agent ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            ) {
                InitialTile(seed = agent.id, label = agent.name, imageUrl = resolveAvatarUrl(agent.avatar, server), size = 32.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            agent.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(agent.conversations, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                    ShareBar(agent.share, SeriesColors.slot(1))
                    Text(
                        stringResource(Res.string.insights_agent_people, agent.people),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun QualityCard(quality: InsightsQualityFigures, modifier: Modifier = Modifier) {
    InsightsCard(stringResource(Res.string.insights_quality), modifier) {
        val (positive, failed) = quality
        RateRow(
            label = stringResource(Res.string.insights_positive_feedback),
            rate = positive,
            note = stringResource(Res.string.insights_positive_split, positive.part, positive.rest),
            color = statusColors().success,
        )
        RateRow(
            label = stringResource(Res.string.insights_failed_responses),
            rate = failed,
            note = stringResource(Res.string.insights_failed_split, failed.part, failed.whole),
            color = statusColors().error,
        )
    }
}

@Composable
private fun RateRow(label: String, rate: InsightsRate, note: String, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(rate.percent ?: "–", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        ShareBar(rate.share, color)
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Where a bar or a cell has nothing; translucent, because the card under it differs by UI style. */
@Composable
internal fun emptyMark(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)

/** Anything above nothing shows, however small. */
@Composable
internal fun ShareBar(share: Float, color: Color) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(CircleShape)
            .background(emptyMark()),
    ) {
        if (share > 0) {
            Box(Modifier.fillMaxWidth(share.coerceIn(MIN_SHARE, 1f)).fillMaxHeight().background(color, CircleShape))
        }
    }
}

private const val MIN_SHARE = 0.02f
