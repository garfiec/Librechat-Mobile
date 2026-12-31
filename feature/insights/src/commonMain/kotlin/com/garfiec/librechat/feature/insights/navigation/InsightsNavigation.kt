package com.garfiec.librechat.feature.insights.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.ui.navigation.FullWidthRoute
import com.garfiec.librechat.feature.insights.screen.InsightsConversationsScreen
import com.garfiec.librechat.feature.insights.screen.InsightsPeopleScreen
import com.garfiec.librechat.feature.insights.screen.InsightsScreen
import com.garfiec.librechat.feature.insights.screen.UsageScreen
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable sealed interface InsightsRoute : NavKey

/** [scope] and [agentId] are what a link asked for; null keeps the last choice. */
@Serializable data class Insights(val scope: String? = null, val agentId: String? = null) : InsightsRoute, FullWidthRoute

@Serializable data class InsightsPeople(val quiet: Boolean) : InsightsRoute, FullWidthRoute

@Serializable data object InsightsConversations : InsightsRoute, FullWidthRoute

@Serializable data object InsightsUsage : InsightsRoute, FullWidthRoute

fun EntryProviderScope<NavKey>.insightsEntries(onNavigate: (NavKey) -> Unit, onBack: () -> Unit) {
    entry<Insights> { route ->
        InsightsScreen(
            focus = route.scope?.let { InsightsFocus(it, route.agentId) },
            onBack = onBack,
            onOpenPeople = { onNavigate(InsightsPeople(it)) },
            onOpenConversations = { onNavigate(InsightsConversations) },
            onOpenUsage = { onNavigate(InsightsUsage) },
        )
    }
    entry<InsightsPeople> { route -> InsightsPeopleScreen(startQuiet = route.quiet, onBack = onBack) }
    entry<InsightsConversations> { InsightsConversationsScreen(onBack = onBack) }
    entry<InsightsUsage> { UsageScreen(onBack = onBack) }
}

val insightsSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(Insights::class, Insights.serializer())
        subclass(InsightsPeople::class, InsightsPeople.serializer())
        subclass(InsightsConversations::class, InsightsConversations.serializer())
        subclass(InsightsUsage::class, InsightsUsage.serializer())
    }
}
