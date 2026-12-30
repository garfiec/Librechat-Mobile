package com.garfiec.librechat.feature.insights.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.ui.navigation.FullWidthRoute
import com.garfiec.librechat.feature.insights.screen.InsightsScreen
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable sealed interface InsightsRoute : NavKey

@Serializable data object Insights : InsightsRoute, FullWidthRoute

fun EntryProviderScope<NavKey>.insightsEntries(onBack: () -> Unit) {
    entry<Insights> { InsightsScreen(onBack = onBack) }
}

val insightsSerializersModule = SerializersModule {
    polymorphic(NavKey::class) { subclass(Insights::class, Insights.serializer()) }
}
