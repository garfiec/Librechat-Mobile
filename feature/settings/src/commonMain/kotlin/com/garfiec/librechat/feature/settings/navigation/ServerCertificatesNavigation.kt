package com.garfiec.librechat.feature.settings.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.settings.screen.ServerCertificatesScreen
import kotlinx.serialization.Serializable

/** Settings › Advanced › Server certificates: every saved server's certificate. */
@Serializable data object ServerCertificates : SettingsRoute

fun EntryProviderScope<NavKey>.serverCertificatesEntry(onBack: () -> Unit) {
    entry<ServerCertificates> {
        ServerCertificatesScreen(onNavigateBack = onBack)
    }
}
