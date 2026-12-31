package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_collapse
import com.garfiec.librechat.feature.chat.resources.cd_expand
import com.garfiec.librechat.feature.chat.resources.library_fix
import com.garfiec.librechat.feature.chat.resources.library_problem_addresses
import com.garfiec.librechat.feature.chat.resources.library_problem_blank
import com.garfiec.librechat.feature.chat.resources.library_problem_blocked_by
import com.garfiec.librechat.feature.chat.resources.library_problem_errors
import com.garfiec.librechat.feature.chat.resources.library_problem_file_absent
import com.garfiec.librechat.feature.chat.resources.library_problem_file_not_loaded
import com.garfiec.librechat.feature.chat.resources.library_problem_file_refused
import com.garfiec.librechat.feature.chat.resources.library_problem_files
import com.garfiec.librechat.feature.chat.resources.library_problem_unknown
import com.garfiec.librechat.feature.chat.resources.state_collapsed
import com.garfiec.librechat.feature.chat.resources.state_expanded
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Below a page that reports problems: how many of each kind, and each of them on a tap. Takes at most half the height. */
@Composable
internal fun LibraryProblemsBar(
    problems: LibraryProblems,
    /** Null for whoever can't have the artifact changed from here. */
    onFix: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val expanded = open && problems.items.isNotEmpty()
    Column(modifier.fillMaxWidth().atMostHalfTheHeight().verticalScroll(rememberScrollState())) {
        AdaptiveDivider()
        // Fix goes below when a large font leaves the summary too little width beside it.
        FlowRow(horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
            Summary(problems, expanded, onToggle = { open = !expanded }, Modifier.weight(1f).widthIn(min = 200.dp))
            onFix?.let { AdaptiveTextButton(onClick = it) { Text(stringResource(Res.string.library_fix)) } }
        }
        if (expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                problems.items.forEach { ProblemRow(it) }
            }
        }
    }
}

@Composable
private fun Summary(problems: LibraryProblems, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val state = stringResource(if (expanded) Res.string.state_expanded else Res.string.state_collapsed)
    val toggle = if (problems.items.isEmpty()) {
        Modifier
    } else {
        Modifier.clickable(
            onClickLabel = stringResource(if (expanded) Res.string.cd_collapse else Res.string.cd_expand),
            role = Role.Button,
            onClick = onToggle,
        ).semantics { stateDescription = state }
    }
    Row(
        modifier.then(toggle).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, Modifier.size(16.dp), tint = statusColors().warning)
        Text(
            text = problems.summary(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (problems.items.isNotEmpty()) {
            Icon(
                if (expanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LibraryProblems.summary(): String {
    val counts = items.groupingBy { it.kind }.eachCount()
    if (counts.isEmpty()) return stringResource(Res.string.library_problem_blank)
    return LibraryProblemKind.entries.mapNotNull { kind ->
        val count = counts[kind] ?: return@mapNotNull null
        val text = when (kind) {
            LibraryProblemKind.ERROR -> Res.plurals.library_problem_errors
            LibraryProblemKind.FILE -> Res.plurals.library_problem_files
            LibraryProblemKind.ADDRESS -> Res.plurals.library_problem_addresses
        }
        pluralStringResource(text, count, count)
    }.joinToString(", ")
}

@Composable
private fun ProblemRow(problem: LibraryProblem) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        // The page's own words have a direction of their own, whichever way the app reads.
        val style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content)
        Text(
            text = problem.text.ifEmpty { stringResource(Res.string.library_problem_unknown) },
            style = style.copy(fontFamily = FontFamily.Monospace),
        )
        problem.explanation()?.let { Text(it, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LibraryProblem.explanation(): String? = when (kind) {
    LibraryProblemKind.ERROR -> detail
    LibraryProblemKind.FILE -> when (detail) {
        "not_in_artifact" -> stringResource(Res.string.library_problem_file_absent)
        null, "not_loaded" -> stringResource(Res.string.library_problem_file_not_loaded)
        else -> stringResource(Res.string.library_problem_file_refused, detail)
    }
    LibraryProblemKind.ADDRESS -> detail?.let { stringResource(Res.string.library_problem_blocked_by, it) }
}

private fun Modifier.atMostHalfTheHeight() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = constraints.maxHeight / 2))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
