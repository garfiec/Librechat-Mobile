package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.common.EndpointConstants.AGENTS
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.config.CurrencyConfig
import com.garfiec.librechat.core.model.usage.ContextUsageTotals
import com.garfiec.librechat.core.model.usage.UsageAmount
import com.garfiec.librechat.feature.chat.viewmodel.ConversationInfo
import com.garfiec.librechat.feature.chat.viewmodel.TurnUsageView

/** What the chat knows when "Conversation info" opens; the conversation row may not be cached. */
data class ConversationInfoInputs(
    val conversationId: String,
    val title: String?,
    val conversation: Conversation?,
    val messages: List<Message>,
    val totals: ContextUsageTotals,
    /** The live selection, for a chat whose row isn't cached. */
    val endpoint: String?,
    val model: String?,
    val spec: String?,
    /** The gauge's resolved window, when the conversation stores no `maxContextTokens`. */
    val window: Int?,
    val usageShown: Boolean,
    val costShown: Boolean,
    val currency: CurrencyConfig?,
)

/**
 * Web's `Chat/Info.tsx` `Details`, read once: counts across every branch held, the conversation's
 * model and settings, and its usage across branches (the session's subagent calls apart).
 */
fun conversationInfoOf(inputs: ConversationInfoInputs): ConversationInfo {
    val convo = inputs.conversation
    val total = inputs.totals.total
    // Without a cached row the live selection stands in; an agents chat's "model" is its agent.
    val liveAgent = convo == null && inputs.endpoint == AGENTS
    return ConversationInfo(
        conversationId = inputs.conversationId,
        title = inputs.title ?: convo?.title,
        createdAt = convo?.createdAt?.toString(),
        updatedAt = convo?.updatedAt?.toString(),
        messages = inputs.messages.size,
        responses = inputs.messages.count { !it.isCreatedByUser },
        endpoint = convo?.endpoint ?: inputs.endpoint,
        model = if (convo != null) convo.model ?: convo.modelLabel else inputs.model.takeUnless { liveAgent },
        agentId = if (convo != null) convo.agentId else inputs.model.takeIf { liveAgent },
        spec = convo?.spec ?: inputs.spec,
        contextLimit = convo?.maxContextTokens ?: inputs.window?.takeIf { it > 0 },
        maxOutputTokens = convo?.maxOutputTokens ?: convo?.maxTokensSnake ?: convo?.maxTokensCamel,
        temperature = convo?.temperature,
        topP = convo?.topPCamel ?: convo?.topPSnake,
        usage = total.takeIf { inputs.usageShown },
        cost = total.cost.takeIf { inputs.usageShown && inputs.costShown && total.costKnown && total.tokens > 0 && it.isFinite() },
        subagentTokens = if (inputs.usageShown) inputs.totals.subagent.tokens else 0,
        currency = inputs.currency,
    )
}

/**
 * One reply's usage for "Turn usage" (web's `TokenUsage/Turn.tsx`): what the server saved on it, or
 * the run's usage when the final frame named this reply and the server saved none.
 */
fun turnUsageOf(message: Message, pending: PendingUsage, costShown: Boolean, currency: CurrencyConfig?): TurnUsageView {
    val usage = message.persistedUsage()
        ?: pending.usage.takeIf { !pending.isEmpty && pending.anchorResponseId == message.messageId }
    return TurnUsageView(
        messageId = message.messageId,
        usage = usage,
        cost = usage?.takeIf { costShown && it.costKnown && it.cost.isFinite() }?.cost,
        currency = currency,
    )
}

/**
 * The replies "Turn usage" is offered on: those carrying saved usage. A key check, not a decode, so
 * it is cheap enough to run on each change of the message list.
 */
fun repliesWithUsage(messages: List<Message>): Set<String> =
    messages.filter { !it.isCreatedByUser && it.metadata?.get("usage") != null }.mapTo(HashSet()) { it.messageId }

/** A conversation whose figures were all zero is shown as one with none recorded. */
val UsageAmount.recorded: Boolean get() = tokens > 0 || cost > 0
