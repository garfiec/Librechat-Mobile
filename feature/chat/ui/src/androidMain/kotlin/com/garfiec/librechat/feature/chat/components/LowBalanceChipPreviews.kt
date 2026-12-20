package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import kotlin.time.Instant

@Preview(fontScale = 1f)
@Preview(fontScale = 2f)
@Composable
private fun LowBalanceChipPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    Column(
        Modifier.width(320.dp).background(MaterialTheme.colorScheme.background).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val reset = BalanceReset(Instant.parse("2027-01-01T00:00:00Z"), reset = true)
        LowBalanceChip(LowBalanceChipUi(empty = false, resetsAt = reset, percentLeft = 12), onDismiss = {})
        LowBalanceChip(LowBalanceChipUi(empty = true, resetsAt = reset.copy(reset = false)), onDismiss = {})
        LowBalanceChip(LowBalanceChipUi(empty = false, resetsAt = null), onDismiss = {})
    }
}
