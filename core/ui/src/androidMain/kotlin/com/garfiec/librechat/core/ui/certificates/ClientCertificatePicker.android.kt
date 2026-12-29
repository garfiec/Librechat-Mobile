package com.garfiec.librechat.core.ui.certificates

import android.security.KeyChain
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.garfiec.librechat.core.ui.platform.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
actual fun rememberSystemClientCertPicker(
    host: String?,
    port: Int,
    onPick: (alias: String?) -> Unit,
): (() -> Unit)? {
    val activity = LocalContext.current.findActivity() ?: return null
    val scope = rememberCoroutineScope()
    val currentHost by rememberUpdatedState(host)
    val currentPort by rememberUpdatedState(port)
    val currentOnPick by rememberUpdatedState(onPick)
    return remember(activity) {
        {
            KeyChain.choosePrivateKeyAlias(
                activity,
                { alias ->
                    // KeyChain invokes its callback on a binder thread; hop back to Main for Compose/VM state.
                    scope.launch(Dispatchers.Main) { currentOnPick(alias) }
                },
                null,
                null,
                currentHost,
                currentPort,
                null,
            )
        }
    }
}
