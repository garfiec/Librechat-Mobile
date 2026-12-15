package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAssistChip
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.balance_low
import com.garfiec.librechat.feature.chat.resources.balance_low_dismiss
import com.garfiec.librechat.feature.chat.resources.balance_out
import com.garfiec.librechat.feature.chat.resources.balance_percent_left
import com.garfiec.librechat.feature.chat.resources.balance_refills_on
import com.garfiec.librechat.feature.chat.resources.balance_resets_on
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** When the balance next refills or resets, as the chat says it where the user runs out. */
@Immutable
data class BalanceReset(val at: Instant, val reset: Boolean)

/** The chat's [BalanceReset], for the out-of-balance error; null says nothing about a reset. */
val LocalBalanceReset = staticCompositionLocalOf<BalanceReset?> { null }

/**
 * The composer's low-balance chip: under 15% of the balance left, or none at all. [percentLeft] is
 * the share of the period's allotment left, null when there is none to measure against.
 */
@Immutable
data class LowBalanceChipUi(val empty: Boolean, val resetsAt: BalanceReset?, val percentLeft: Int? = null)

/** "Resets <date>" for [reset]; null without one. */
@Composable
fun balanceResetText(reset: BalanceReset?): String? {
    val format = LocalDateTimeFormat.current
    val at = remember(reset, format) { reset?.at?.let(format::formatAbsolute) } ?: return null
    return stringResource(if (reset?.reset == true) Res.string.balance_resets_on else Res.string.balance_refills_on, at)
}

/** One line above the composer; a tap dismisses it until the balance next resets. */
@Composable
fun LowBalanceChip(chip: LowBalanceChipUi, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val headline = when {
        chip.empty -> stringResource(Res.string.balance_out)
        chip.percentLeft != null -> stringResource(Res.string.balance_percent_left, chip.percentLeft)
        else -> stringResource(Res.string.balance_low)
    }
    val text = listOfNotNull(headline, balanceResetText(chip.resetsAt)).joinToString(" · ")
    val dismissLabel = stringResource(Res.string.balance_low_dismiss)
    val tint = if (chip.empty) statusColors().error else statusColors().warning
    AdaptiveAssistChip(
        onClick = onDismiss,
        label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Warning, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)) },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp)) },
        modifier = modifier.semantics { onClick(label = dismissLabel) { onDismiss(); true } },
    )
}
