package com.garfiec.librechat.feature.conversations.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.extensions.formatLocalizedNumber
import com.garfiec.librechat.core.model.balance.BalanceDisplay
import com.garfiec.librechat.core.model.balance.BalanceTone
import com.garfiec.librechat.core.model.balance.CREDITS_PER_USD
import com.garfiec.librechat.core.model.balance.UsageFigure
import com.garfiec.librechat.core.model.balance.UsageUnit
import com.garfiec.librechat.core.model.config.CurrencyConfig
import com.garfiec.librechat.core.ui.components.AdaptiveLinearProgressIndicator
import com.garfiec.librechat.core.ui.components.dragSelectRow
import com.garfiec.librechat.core.ui.contextusage.formatCost
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.usage_credits_used
import com.garfiec.librechat.feature.conversations.resources.usage_empty
import com.garfiec.librechat.feature.conversations.resources.usage_refills_on
import com.garfiec.librechat.feature.conversations.resources.usage_remaining
import com.garfiec.librechat.feature.conversations.resources.usage_resets_on
import com.garfiec.librechat.feature.conversations.resources.usage_title
import com.garfiec.librechat.feature.conversations.resources.usage_unavailable
import com.garfiec.librechat.feature.conversations.resources.usage_used
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** The drawer's Usage row (web's sidebar `Balance/Credits`), mapped from the balance summary. */
@Immutable
data class DrawerUsageUi(
    /** Null when there is nothing to read (a percent with no allowance). */
    val figure: UsageFigure?,
    val display: BalanceDisplay,
    val currency: CurrencyConfig?,
    /** Drawn as the meter; null hides it. */
    val usedPercent: Int?,
    val tone: BalanceTone,
    val nextReset: Instant?,
    /** `refillMode: reset`: the allowance replaces the balance, so "Resets" rather than "Refills". */
    val reset: Boolean,
)

/** One figure, a thin meter and when it resets; a tap opens the account's usage. */
@Composable
fun DrawerUsageRow(usage: DrawerUsageUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val format = LocalDateTimeFormat.current
    val localeTag = format.localeTag
    val figure = usage.figure
    val amount = remember(figure, usage.display, usage.currency, localeTag) {
        when {
            figure == null -> null
            figure.percent != null -> "${figure.percent}%"
            usage.display == BalanceDisplay.CURRENCY -> formatCost(figure.amount / CREDITS_PER_USD, usage.currency, localeTag)
            else -> formatLocalizedNumber(figure.amount, localeTag)
        }
    }
    val reading = when {
        figure == null || amount == null -> stringResource(Res.string.usage_unavailable)
        figure.unit == UsageUnit.CREDITS_USED -> stringResource(Res.string.usage_credits_used, amount)
        figure.unit == UsageUnit.REMAINING -> stringResource(Res.string.usage_remaining, amount)
        else -> stringResource(Res.string.usage_used, amount)
    }
    val resetAt = remember(usage.nextReset, format) { usage.nextReset?.let(format::formatAbsolute) }
    val resetLine = resetAt?.let {
        stringResource(if (usage.reset) Res.string.usage_resets_on else Res.string.usage_refills_on, it)
    }
    val emptyLine = if (usage.tone == BalanceTone.DANGER) stringResource(Res.string.usage_empty) else null
    val title = stringResource(Res.string.usage_title)
    val toneColor: Color? = when (usage.tone) {
        BalanceTone.NORMAL -> null
        BalanceTone.WARNING -> statusColors().warning
        BalanceTone.DANGER -> statusColors().error
    }
    val spoken = listOfNotNull(title, reading, emptyLine, resetLine).joinToString(". ")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .dragSelectRow(state = null, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Default.DataUsage,
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = reading,
                    style = MaterialTheme.typography.bodySmall,
                    color = toneColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            usage.usedPercent?.let { percent ->
                AdaptiveLinearProgressIndicator(
                    progress = { percent / FULL_PERCENT },
                    color = toneColor ?: MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                )
            }
            val line = listOfNotNull(emptyLine, resetLine).joinToString(" · ")
            if (line.isNotEmpty()) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (emptyLine != null) statusColors().error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val FULL_PERCENT = 100f
