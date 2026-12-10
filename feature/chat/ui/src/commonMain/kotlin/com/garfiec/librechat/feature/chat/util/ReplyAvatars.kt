package com.garfiec.librechat.feature.chat.util

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.core.model.media.iconEndpoint
import com.garfiec.librechat.core.model.media.iconImageUrl
import com.garfiec.librechat.core.model.media.isImageUrl
import com.garfiec.librechat.core.model.media.resolveIconSource

/**
 * The avatar a reply draws. A message with no endpoint of its own takes [fallbackEndpoint]. An agents
 * reply finds its agent among [agents] by its `model` (the agent id), else by [fallbackAgentId] (the
 * chat's agent), as web's `useMessageActions` does. Null for the user's own messages.
 */
fun Message.replyAvatar(
    fallbackEndpoint: String?,
    serverUrl: String,
    endpointConfigs: Map<String, EndpointConfig>?,
    agents: List<Agent> = emptyList(),
    fallbackAgentId: String? = null,
): IconSource? {
    if (isCreatedByUser) return null
    val replyEndpoint = endpoint ?: fallbackEndpoint
    val agentAvatar = if (replyEndpoint == EndpointConstants.AGENTS) {
        val agentId = model?.takeIf { it.isNotEmpty() } ?: fallbackAgentId
        agents.find { it.id == agentId }?.avatarUrl?.takeIf { it.isNotBlank() }
    } else {
        null
    }
    return replyIconSource(iconURL, replyEndpoint, serverUrl, endpointConfigs, agentAvatar)
}

/**
 * What a reply with [iconURL] on [endpoint] draws, as web's `MessageIcon`
 * (`client/src/components/Chat/Messages/MessageIcon.tsx`, registered as `message-icon-rule`): an image
 * [iconURL] is loaded; any other value counts only as an endpoint key ([iconEndpoint]), drawn with the
 * reply's [agentAvatar], else that endpoint's configured image `iconURL`, else its brand, including a
 * custom endpoint's served `providerId`. So a spec icon naming a provider (`groq`) draws the reply's
 * endpoint, unlike the picker, and an agent's reply keeps the avatar it streamed with.
 */
internal fun replyIconSource(
    iconURL: String?,
    endpoint: String?,
    serverUrl: String,
    endpointConfigs: Map<String, EndpointConfig>?,
    agentAvatar: String? = null,
): IconSource {
    if (isImageUrl(iconURL)) return resolveIconSource(iconURL, endpoint, serverUrl, endpointConfigs)
    val drawn = iconEndpoint(iconURL, endpoint, endpointConfigs)
    if (agentAvatar != null) return IconSource(drawn, iconImageUrl(agentAvatar, serverUrl))
    val endpointImage = drawn?.let { endpointConfigs?.get(it)?.iconURL }?.takeIf(::isImageUrl)
    return resolveIconSource(endpointImage, drawn, serverUrl, endpointConfigs)
}

/**
 * The author the header's selector names, whose replies leave out their author row under
 * `interface.messageAuthor: "whenDifferent"`: the chat's agent ([endpoint] `agents`, [model] its id), or
 * the spec or endpoint and model it runs with the [sender] that selection writes (null when unknown).
 */
@Immutable
data class SelectedAuthor(val endpoint: String, val model: String, val sender: String? = null)

/**
 * Whether this reply leaves out its author row: [selected] wrote it. MIRRORED from `packages/chat`
 * `ContentRow`'s `isSelectedAuthor` (registered as `message-author-when-different`): an agents reply
 * by the chat's agent (its `model`, else the chat's); otherwise a reply on the selected endpoint and
 * model, not a Compare reply, whose sender matches when both sides have one, so a reply written under
 * another spec on the same model keeps its author.
 */
internal fun Message.authorHiddenFor(selected: SelectedAuthor?): Boolean {
    if (selected == null || isCreatedByUser) return false
    val replyModel = model?.takeIf { it.isNotEmpty() } ?: selected.model
    if (selected.endpoint == EndpointConstants.AGENTS) return replyModel == selected.model
    val replySender = sender?.takeIf { it.isNotEmpty() }
    return (endpoint ?: selected.endpoint) == selected.endpoint &&
        replyModel == selected.model &&
        !hasParallelParts(this) &&
        (replySender == null || selected.sender == null || replySender == selected.sender)
}

/**
 * Each node with its [MessageNode.avatar] resolved ([replyAvatar]) and [MessageNode.authorHidden]
 * ([authorHiddenFor]). A node whose mapping is unchanged is kept as is, and so is the list when none changed.
 */
@Suppress("LongParameterList")
fun List<MessageNode>.withReplyAvatars(
    fallbackEndpoint: String?,
    serverUrl: String,
    endpointConfigs: Map<String, EndpointConfig>?,
    agents: List<Agent> = emptyList(),
    fallbackAgentId: String? = null,
    selectedAuthor: SelectedAuthor? = null,
): List<MessageNode> {
    var changed = false
    val mapped = map { node ->
        val avatar = node.message.replyAvatar(fallbackEndpoint, serverUrl, endpointConfigs, agents, fallbackAgentId)
        val authorHidden = node.message.authorHiddenFor(selectedAuthor)
        if (avatar == node.avatar && authorHidden == node.authorHidden) {
            node
        } else {
            changed = true
            node.copy(avatar = avatar, authorHidden = authorHidden)
        }
    }
    return if (changed) mapped else this
}

/**
 * [withReplyAvatars] that returns its last result while the inputs are the same, so the per-token
 * emissions of a streaming reply don't walk the whole path. Nodes, configs and agents compare by identity:
 * a rebuilt path is a new list. One collector only.
 */
class ReplyAvatarMemo {
    private var nodes: List<MessageNode>? = null
    private var fallbackEndpoint: String? = null
    private var serverUrl: String? = null
    private var endpointConfigs: Map<String, EndpointConfig>? = null
    private var agents: List<Agent>? = null
    private var fallbackAgentId: String? = null
    private var selectedAuthor: SelectedAuthor? = null
    private var result: List<MessageNode> = emptyList()

    @Suppress("LongParameterList")
    fun resolve(
        nodes: List<MessageNode>,
        fallbackEndpoint: String?,
        serverUrl: String,
        endpointConfigs: Map<String, EndpointConfig>?,
        agents: List<Agent> = emptyList(),
        fallbackAgentId: String? = null,
        selectedAuthor: SelectedAuthor? = null,
    ): List<MessageNode> {
        val same = nodes === this.nodes &&
            endpointConfigs === this.endpointConfigs &&
            agents === this.agents &&
            fallbackEndpoint == this.fallbackEndpoint &&
            fallbackAgentId == this.fallbackAgentId &&
            selectedAuthor == this.selectedAuthor &&
            serverUrl == this.serverUrl
        if (!same) {
            result = nodes.withReplyAvatars(
                fallbackEndpoint,
                serverUrl,
                endpointConfigs,
                agents,
                fallbackAgentId,
                selectedAuthor,
            )
            this.nodes = nodes
            this.fallbackEndpoint = fallbackEndpoint
            this.serverUrl = serverUrl
            this.endpointConfigs = endpointConfigs
            this.agents = agents
            this.fallbackAgentId = fallbackAgentId
            this.selectedAuthor = selectedAuthor
        }
        return result
    }
}
