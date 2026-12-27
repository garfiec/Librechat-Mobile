package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.ArtifactCallOutcome
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.core.model.exhibits.liveToolLabel
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_created
import com.garfiec.librechat.feature.chat.resources.exhibit_creating
import com.garfiec.librechat.feature.chat.resources.exhibit_locked
import com.garfiec.librechat.feature.chat.resources.exhibit_open
import com.garfiec.librechat.feature.chat.resources.exhibit_problems
import com.garfiec.librechat.feature.chat.resources.exhibit_read
import com.garfiec.librechat.feature.chat.resources.exhibit_reads
import com.garfiec.librechat.feature.chat.resources.exhibit_refused
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_build
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_builder
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_conflict
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_edits
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_embeds
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_embeds_off
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_forbidden
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_gone
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_live
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_live_off
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_size
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_syntax
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.exhibit_updated
import com.garfiec.librechat.feature.chat.resources.exhibit_updating
import com.garfiec.librechat.feature.chat.resources.exhibit_version
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Opens a library artifact at a version; null where the host has no artifact viewer. */
val LocalOpenLibraryArtifact = staticCompositionLocalOf<((artifactId: String, version: Int) -> Unit)?> { null }

/** The artifact's title in a writer's arguments, readable while its files still arrive. */
internal fun parseArtifactTitle(raw: JsonElement?): String? = when (raw) {
    is JsonObject -> raw.stringField(ARTIFACT_TITLE_KEY)?.trim()?.takeIf { it.isNotEmpty() }
    is JsonPrimitive -> if (raw.isString) parseArtifactTitle(raw.content) else null
    else -> null
}

internal fun parseArtifactTitle(raw: String?): String? =
    parseJsonField(raw, ARTIFACT_TITLE_KEY).trim().takeIf { it.isNotEmpty() }

private const val ARTIFACT_TITLE_KEY = "title"

/** Upstream `REFUSALS` in `ArtifactCall.tsx`, plus the live and embeds codes it leaves generic: why a writer saved nothing. */
private val REFUSALS: Map<String, StringResource> = mapOf(
    "not_found" to Res.string.exhibit_refused_gone,
    "content_too_large" to Res.string.exhibit_refused_size,
    "edits_failed" to Res.string.exhibit_refused_edits,
    "syntax_error" to Res.string.exhibit_refused_syntax,
    "build_failed" to Res.string.exhibit_refused_build,
    "build_unavailable" to Res.string.exhibit_refused_builder,
    "version_conflict" to Res.string.exhibit_refused_conflict,
    "forbidden" to Res.string.exhibit_refused_forbidden,
    "invalid_live" to Res.string.exhibit_refused_live,
    "live_disabled" to Res.string.exhibit_refused_live_off,
    "invalid_embeds" to Res.string.exhibit_refused_embeds,
    "embeds_disabled" to Res.string.exhibit_refused_embeds_off,
)

/**
 * A create, update or read of a library artifact (upstream `ArtifactCall` / `ArtifactLink` /
 * `LockedArtifact`): what was done to which artifact, its version, and Open while [outcome]
 * names one this chat may open. A refusal reads "not saved" with its reason; in a shared chat an
 * artifact not shared with it reads "Not shared with this chat." A page that reads live data names
 * its tools.
 *
 * [title] is the artifact's title from the call's arguments, for a call that has not answered.
 */
@Composable
fun LibraryArtifactCallCard(
    toolName: String,
    outcome: ArtifactCallOutcome?,
    title: String?,
    modifier: Modifier = Modifier,
) {
    val done = (outcome as? ArtifactCallOutcome.Done)?.result
    val locked = outcome as? ArtifactCallOutcome.Locked
    val name = done?.title?.ifEmpty { null } ?: locked?.result?.title ?: title ?: stringResource(Res.string.exhibit_untitled)
    val finished = done != null || locked?.result != null
    val headline = when (toolName) {
        ArtifactTools.CREATE -> stringResource(if (finished) Res.string.exhibit_created else Res.string.exhibit_creating, name)
        ArtifactTools.UPDATE -> stringResource(if (finished) Res.string.exhibit_updated else Res.string.exhibit_updating, name)
        else -> stringResource(Res.string.exhibit_read, name)
    }
    val version = done?.version ?: locked?.result?.version
    val detail = when (outcome) {
        is ArtifactCallOutcome.Refused -> stringResource(REFUSALS[outcome.code] ?: Res.string.exhibit_refused)
        ArtifactCallOutcome.Unknown -> stringResource(Res.string.exhibit_refused)
        is ArtifactCallOutcome.Locked -> stringResource(Res.string.exhibit_locked)
        else -> listOfNotNull(
            version?.let { stringResource(Res.string.exhibit_version, it) },
            done?.problems?.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.exhibit_problems, it, it) },
        ).joinToString(" · ").ifEmpty { null }
    }
    val reads = remember(done?.live) {
        done?.live?.takeIf { it.isNotEmpty() }?.joinToString { liveToolLabel(server = it.server, tool = it.tool) }
    }
    val failed = outcome is ArtifactCallOutcome.Refused || outcome == ArtifactCallOutcome.Unknown
    val open = LocalOpenLibraryArtifact.current
    // A shared chat's reader opens nothing here: the library viewer is the owner's.
    val shared = (outcome as? ArtifactCallOutcome.Done)?.shared == true
    val artifactId = done?.artifactId?.takeUnless { shared }
    val onOpen = if (open != null && artifactId != null && done != null) ({ open(artifactId, done.version) }) else null

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = when {
                    failed -> Icons.Default.ErrorOutline
                    locked != null -> Icons.Default.Lock
                    else -> Icons.Outlined.Widgets
                },
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                detail?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (reads != null) {
                    Text(
                        text = stringResource(Res.string.exhibit_reads, reads),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onOpen != null) {
                val openLabel = stringResource(Res.string.exhibit_open)
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(40.dp)
                        .semantics { contentDescription = openLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
