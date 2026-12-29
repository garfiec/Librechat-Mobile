package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Web
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.artifactTypeLabel
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.stringResource

@Composable
fun ArtifactButton(
    artifact: Artifact,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    versionCount: Int = 1,
    onAddToHomeScreen: (() -> Unit)? = null,
    /** Replaces the type label under the title. */
    subtitle: String? = null,
    /** Square where the card heads an inline preview, whose own surface rounds the two as one block. */
    shape: Shape = RoundedCornerShape(12.dp),
) {
    val origin = LocalArtifactOrigin.current
    // A plain reference, not state: bounds are read from it only at the tap and when the viewer closes.
    val placed = remember { PlacedRef() }
    Card(
        onClick = {
            origin?.bounds = { placed.coordinates?.takeIf { it.isAttached }?.boundsInWindow() }
            onClick()
        },
        modifier = modifier
            .fillMaxWidth()
            .then(if (origin != null) Modifier.onPlaced { placed.coordinates = it } else Modifier),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = artifactTypeIcon(artifact.type),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artifact.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle ?: artifactTypeLabel(artifact.type),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (versionCount > 1) {
                Spacer(modifier = Modifier.width(8.dp))
                // As tall as the count's line, so the circle grows with a large font.
                val badgeStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
                val badgeSize = with(LocalDensity.current) { badgeStyle.lineHeight.toDp() }
                Box(
                    modifier = Modifier
                        .size(maxOf(20.dp, badgeSize))
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "$versionCount",
                        style = badgeStyle,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            if (onAddToHomeScreen != null) {
                AdaptiveIconButton(onClick = onAddToHomeScreen, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.AddToHomeScreen,
                        contentDescription = stringResource(Res.string.cd_add_artifact_to_home_screen),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = stringResource(Res.string.cd_open_artifact),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
            )
        }
    }
}

internal fun artifactTypeIcon(type: String): ImageVector =
    when (ArtifactType.from(type)) {
        ArtifactType.MERMAID -> Icons.Default.AccountTree
        ArtifactType.REACT -> Icons.Default.Widgets
        ArtifactType.HTML -> Icons.Default.Web
        ArtifactType.SVG -> Icons.Default.Image
        ArtifactType.MARKDOWN -> Icons.AutoMirrored.Filled.Article
        ArtifactType.PLAIN, ArtifactType.CODE -> Icons.Default.Code
    }

private class PlacedRef {
    var coordinates: LayoutCoordinates? = null
}
