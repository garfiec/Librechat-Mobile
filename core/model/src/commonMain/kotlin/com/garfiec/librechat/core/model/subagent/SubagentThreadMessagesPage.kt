package com.garfiec.librechat.core.model.subagent

import com.garfiec.librechat.core.model.Message
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject

/**
 * One page of a child thread's messages (`GET /api/convos/:parent/subagents/:threadId/messages`,
 * v0.8.10-rc1): rows shaped and previewed as a conversation load, oldest first. [earlier] reads the
 * page before this one; null when this page holds the thread's first row.
 *
 * A request naming `limit` or `cursor` gets this object; a server that predates paging answers the
 * whole thread as a bare list, which decodes as one page with nothing earlier.
 */
@Serializable(with = SubagentThreadMessagesPageSerializer::class)
data class SubagentThreadMessagesPage(
    val messages: List<Message> = emptyList(),
    val earlier: String? = null,
)

@Serializable
private data class SubagentThreadMessagesPageWire(
    val messages: List<Message> = emptyList(),
    val earlier: String? = null,
)

internal object SubagentThreadMessagesPageSerializer : KSerializer<SubagentThreadMessagesPage> {
    private val wire = SubagentThreadMessagesPageWire.serializer()

    override val descriptor: SerialDescriptor = wire.descriptor

    override fun deserialize(decoder: Decoder): SubagentThreadMessagesPage {
        val json = decoder as? JsonDecoder
            ?: return wire.deserialize(decoder).let { SubagentThreadMessagesPage(it.messages, it.earlier) }
        val element = json.decodeJsonElement()
        val obj = if (element is JsonArray) {
            buildJsonObject {
                put("messages", element)
                put("earlier", JsonNull)
            }
        } else {
            element
        }
        val decoded = json.json.decodeFromJsonElement(wire, obj)
        return SubagentThreadMessagesPage(decoded.messages, decoded.earlier)
    }

    override fun serialize(encoder: Encoder, value: SubagentThreadMessagesPage) =
        wire.serialize(encoder, SubagentThreadMessagesPageWire(value.messages, value.earlier))
}
