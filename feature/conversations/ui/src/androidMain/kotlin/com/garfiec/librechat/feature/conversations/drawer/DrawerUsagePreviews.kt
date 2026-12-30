package com.garfiec.librechat.feature.conversations.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.balance.BalanceDisplay
import com.garfiec.librechat.core.model.balance.BalanceTone
import com.garfiec.librechat.core.model.balance.UsageFigure
import com.garfiec.librechat.core.model.balance.UsageUnit
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import kotlin.time.Instant

private val resetAt = Instant.parse("2027-01-01T00:00:00Z")

@Preview(fontScale = 1f)
@Preview(fontScale = 2f)
@Preview(fontScale = 2f, locale = "de")
@Composable
private fun DrawerUsageRowsPreview() = LibreChatTheme(darkTheme = false, uiStyle = UiStyle.MATERIAL) {
    Column(Modifier.width(300.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        DrawerUsageRow(
            DrawerUsageUi(
                figure = UsageFigure(UsageUnit.CREDITS_USED, amount = 412_500.0),
                display = BalanceDisplay.CREDITS,
                currency = null,
                usedPercent = 41,
                tone = BalanceTone.NORMAL,
                nextReset = resetAt,
                reset = true,
            ),
            onClick = {},
        )
        DrawerUsageRow(
            DrawerUsageUi(
                figure = UsageFigure(UsageUnit.USED, percent = 93),
                display = BalanceDisplay.PERCENT,
                currency = null,
                usedPercent = 93,
                tone = BalanceTone.WARNING,
                nextReset = resetAt,
                reset = false,
            ),
            onClick = {},
        )
        DrawerUsageRow(
            DrawerUsageUi(
                figure = UsageFigure(UsageUnit.USED, amount = 5_000_000.0),
                display = BalanceDisplay.CURRENCY,
                currency = null,
                usedPercent = 100,
                tone = BalanceTone.DANGER,
                nextReset = resetAt,
                reset = true,
            ),
            onClick = {},
        )
    }
}
