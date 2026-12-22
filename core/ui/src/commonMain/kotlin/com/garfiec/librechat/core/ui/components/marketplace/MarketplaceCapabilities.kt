package com.garfiec.librechat.core.ui.components.marketplace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.marketplace_cap_action
import com.garfiec.librechat.core.ui.resources.marketplace_cap_always_apply
import com.garfiec.librechat.core.ui.resources.marketplace_cap_credentials
import com.garfiec.librechat.core.ui.resources.marketplace_cap_executable
import com.garfiec.librechat.core.ui.resources.marketplace_cap_instructions
import com.garfiec.librechat.core.ui.resources.marketplace_cap_model
import com.garfiec.librechat.core.ui.resources.marketplace_cap_network
import com.garfiec.librechat.core.ui.resources.marketplace_cap_none
import com.garfiec.librechat.core.ui.resources.marketplace_cap_oauth
import com.garfiec.librechat.core.ui.resources.marketplace_cap_oauth_mismatch
import com.garfiec.librechat.core.ui.resources.marketplace_cap_server
import com.garfiec.librechat.core.ui.resources.marketplace_cap_skill
import com.garfiec.librechat.core.ui.resources.marketplace_cap_tool
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What a listing version can do, one line per capability string (upstream `describeCapabilities`):
 * `name` or `name:value`, the value shown in the line.
 */
@Composable
fun MarketplaceCapabilities(capabilities: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (capabilities.isEmpty()) {
            Text(
                stringResource(Res.string.marketplace_cap_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        capabilities.forEach { capability ->
            val name = capability.substringBefore(':')
            val value = capability.substringAfter(':', "")
            Text(stringResource(capabilityLabel(name), value), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun capabilityLabel(name: String): StringResource = when (name) {
    "network" -> Res.string.marketplace_cap_network
    "oauth" -> Res.string.marketplace_cap_oauth
    "oauthMismatch" -> Res.string.marketplace_cap_oauth_mismatch
    "tools", "allowedTools" -> Res.string.marketplace_cap_tool
    "actions" -> Res.string.marketplace_cap_action
    "skills" -> Res.string.marketplace_cap_skill
    "servers" -> Res.string.marketplace_cap_server
    "needsCredentials" -> Res.string.marketplace_cap_credentials
    "alwaysApply" -> Res.string.marketplace_cap_always_apply
    "executableFiles" -> Res.string.marketplace_cap_executable
    "modelInvocation" -> Res.string.marketplace_cap_model
    else -> Res.string.marketplace_cap_instructions
}
