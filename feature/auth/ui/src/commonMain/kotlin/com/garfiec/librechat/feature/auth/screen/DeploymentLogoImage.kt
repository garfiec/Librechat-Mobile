package com.garfiec.librechat.feature.auth.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.garfiec.librechat.core.ui.theme.LocalDarkTheme
import com.garfiec.librechat.feature.auth.viewmodel.DeploymentLogo

/**
 * The deployment's logo above an auth screen's heading (web `AuthLayout`'s logo slot), the dark
 * variant in a dark theme. A logo that fails to load leaves no gap. Decorative: the heading names
 * the server.
 */
@Composable
internal fun DeploymentLogoImage(logo: DeploymentLogo?, modifier: Modifier = Modifier) {
    val url = logo?.forTheme(LocalDarkTheme.current) ?: return
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier.heightIn(max = 64.dp).widthIn(max = 240.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}
