package com.garfiec.librechat.feature.conversations.viewmodel

import com.garfiec.librechat.core.common.datetime.DateGroup
import com.garfiec.librechat.core.common.datetime.toDateGroup
import com.garfiec.librechat.core.common.extensions.RelativeTimeReference
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.EventChatSource
import com.garfiec.librechat.feature.conversations.components.ConversationDisplayData
import com.garfiec.librechat.feature.conversations.components.toDisplayData

/**
 * Buckets conversations by [DateGroup] (Today / Yesterday / Previous 7 Days / … / month-year),
 * preserving order within each bucket. The key is localized at render, via `DateGroup.resolve()`.
 *
 * The drawer keeps the raw conversations and the full-screen list maps them to display rows, so the
 * two differ only in that trailing map — the bucketing itself lives here once.
 *
 * [reference] is a parameter rather than a `Clock.System.now()` read so that (a) the whole list
 * buckets against one instant instead of one per row, and (b) callers can re-run grouping from
 * `dayBoundaryReferences()` when the date changes underneath an open list.
 */
internal fun List<Conversation>.groupedByDateBucket(
    reference: RelativeTimeReference = RelativeTimeReference.current(),
): List<Pair<DateGroup, List<Conversation>>> =
    groupBy { it.updatedAt?.toDateGroup(reference) ?: DateGroup.Unknown }.toList()

/**
 * Flattens conversations into date-grouped display rows. Shared by the all-conversations list and
 * the project-filtered browse screen so the grouping logic isn't forked.
 */
internal fun groupConversationsByDate(
    conversations: List<Conversation>,
    endpointConfigs: Map<String, EndpointConfig>,
    serverUrl: String,
    reference: RelativeTimeReference = RelativeTimeReference.current(),
    agentNames: Map<String, String> = emptyMap(),
    eventSources: Map<String, EventChatSource> = emptyMap(),
): List<Pair<DateGroup, List<ConversationDisplayData>>> =
    conversations.groupedByDateBucket(reference).map { (group, convos) ->
        group to convos.map { it.toDisplayData(endpointConfigs, serverUrl, agentNames, eventSources) }
    }
