package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import com.garfiec.librechat.core.ui.theme.uppercaseInAppLocale

/** Where a row sits in a grouped section; decides which corners round and whether a separator follows. */
enum class GroupPosition {
    FIRST,
    MIDDLE,
    LAST,
    ONLY,
    ;

    val isLast: Boolean get() = this == LAST || this == ONLY
}

/** The position of the grouped cell being composed, or null outside a grouped section. */
internal val LocalGroupPosition = staticCompositionLocalOf<GroupPosition?> { null }

class AdaptiveSectionScope internal constructor() {
    internal class Row(val key: Any, val contentType: Any?, val content: @Composable () -> Unit)

    internal val rows = mutableListOf<Row>()

    /**
     * One row. Pass [contentType] where a list mixes kinds of row (rule 9), so rows of a kind reuse
     * each other's compositions as they scroll.
     */
    fun row(key: Any, contentType: Any? = null, content: @Composable () -> Unit) {
        rows += Row(key, contentType, content)
    }
}

/** One lazy item per row. Positions are computed here so conditional rows can't leave a stray corner. */
fun LazyListScope.adaptiveSection(content: AdaptiveSectionScope.() -> Unit) {
    val rows = AdaptiveSectionScope().apply(content).rows
    rows.forEachIndexed { index, row ->
        val position = when {
            rows.size == 1 -> GroupPosition.ONLY
            index == 0 -> GroupPosition.FIRST
            index == rows.lastIndex -> GroupPosition.LAST
            else -> GroupPosition.MIDDLE
        }
        item(key = row.key, contentType = row.contentType) { AdaptiveGroupedCell(position) { row.content() } }
    }
}

@Composable
internal fun AdaptiveGroupedCell(
    position: GroupPosition,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cell = Modifier
        .padding(horizontal = GroupInset)
        .clip(position.shape(if (isLiquidGlass) GlassGroupRadius else GroupRadius))
        .background(GlassControlColors.cell)
    CompositionLocalProvider(LocalGroupPosition provides position) {
        // A Column, not a Box: a lazy item stacks several root children vertically, and so must its cell.
        Column(modifier = modifier.then(cell)) { content() }
    }
}

/**
 * The background for a row's own `Surface`: transparent inside a grouped cell, so the cell colour
 * shows through, and the M3 surface default everywhere else.
 */
val adaptiveRowColor: Color
    @Composable @ReadOnlyComposable
    get() = if (LocalGroupPosition.current != null) Color.Transparent else MaterialTheme.colorScheme.surface

/** A page of grouped sections: rounded cells inset on the grouped-background colour, in both styles. */
@Composable
fun AdaptiveGroupedPage(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.background(GlassControlColors.groupedBackground)) { content() }
}

/**
 * The title above an [adaptiveSection], aligned with the cell text: an accent `titleSmall` in
 * Material, the iOS grouped header (semibold, in the label colour) in Liquid Glass.
 * [horizontalInset] is the text's start and end inset; outside a grouped list (a sheet whose
 * rows sit at another inset) pass that inset so the header lines up with them.
 */
@Composable
fun AdaptiveSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = GroupInset * 2,
) {
    if (isLiquidGlass) {
        GlassSectionHeader(title, horizontalInset, modifier)
        return
    }
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = horizontalInset, end = horizontalInset, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun GlassSectionHeader(
    title: String,
    horizontalInset: Dp,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text = title,
        style = MaterialTheme.typography.titleSmall.copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(start = horizontalInset, end = horizontalInset, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** The title over a small block inside a card or panel: capitals in Material, as written in Liquid Glass. */
@Composable
fun adaptiveCaptionTitle(title: String): String = if (isLiquidGlass) title else title.uppercaseInAppLocale()

/** The least height of a one-line row in a grouped section. */
val adaptiveRowMinHeight: Dp
    @Composable @ReadOnlyComposable
    get() = if (isLiquidGlass) 52.dp else 48.dp

private val GroupInset = 16.dp
private val GroupRadius = 12.dp
private val GlassGroupRadius = 24.dp

private fun GroupPosition.shape(radius: Dp): Shape {
    val top = if (this == GroupPosition.FIRST || this == GroupPosition.ONLY) radius else 0.dp
    val bottom = if (isLast) radius else 0.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}
