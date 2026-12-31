package com.garfiec.librechat.core.model.events

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A field's type, with the comparisons a condition on it may make, in the order they are offered. */
enum class EventFieldType(val comparisons: List<String>) {
    TEXT(
        listOf(
            EventComparison.IS, EventComparison.IS_NOT, EventComparison.IN, EventComparison.NOT_IN, EventComparison.CONTAINS,
            EventComparison.NOT_CONTAINS, EventComparison.LIKE, EventComparison.EXISTS, EventComparison.MISSING,
        ),
    ),
    CHOICE(
        listOf(
            EventComparison.IS, EventComparison.IS_NOT, EventComparison.IN, EventComparison.NOT_IN, EventComparison.EXISTS,
            EventComparison.MISSING,
        ),
    ),
    NUMBER(
        listOf(
            EventComparison.IS, EventComparison.IS_NOT, EventComparison.GREATER, EventComparison.LESS, EventComparison.EXISTS,
            EventComparison.MISSING,
        ),
    ),
    YES_NO(listOf(EventComparison.IS, EventComparison.EXISTS, EventComparison.MISSING)),
    LIST(
        listOf(
            EventComparison.CONTAINS, EventComparison.NOT_CONTAINS, EventComparison.LIKE, EventComparison.EXISTS,
            EventComparison.MISSING,
        ),
    ),
}

/** How a condition compares a field with its value, as stored. `like` takes `*` for any text. */
object EventComparison {
    const val IS = "is"
    const val IS_NOT = "is_not"
    const val IN = "in"
    const val NOT_IN = "not_in"
    const val CONTAINS = "contains"
    const val NOT_CONTAINS = "not_contains"
    const val LIKE = "like"
    const val GREATER = "gt"
    const val LESS = "lt"
    const val EXISTS = "exists"
    const val MISSING = "missing"

    fun takesNoValue(comparison: String): Boolean = comparison == EXISTS || comparison == MISSING

    fun takesList(comparison: String): Boolean = comparison == IN || comparison == NOT_IN
}

data class EventField(
    /** As stored in conditions and between the braces of an inserted field. */
    val name: String,
    val type: EventFieldType,
    /** Text people write. The server refuses instructions that insert it: its author would be writing them. */
    val isWritten: Boolean = false,
    /** Kept with the run, where an inserted field gets its value. Any other can only be tested. */
    val isKept: Boolean = true,
    /** The values a [EventFieldType.CHOICE] takes. */
    val values: List<String> = emptyList(),
)

/**
 * What each event carries that conditions can test and instructions can insert. The whole file is
 * MIRRORED from upstream `events/fields.ts` (scripts/mirrors.json: event-fields).
 */
object EventFields {

    /** Most conditions one automation holds where the server doesn't say. */
    const val RULES_DEFAULT = 20
    const val VALUE_MAX_LENGTH = 256
    const val VALUES_MAX = 50

    private val GITHUB = listOf(
        EventField("repo", EventFieldType.TEXT),
        EventField("number", EventFieldType.NUMBER),
        EventField("actor", EventFieldType.TEXT),
        EventField("bot", EventFieldType.YES_NO),
        EventField("url", EventFieldType.TEXT),
        EventField("title", EventFieldType.TEXT, isWritten = true),
        EventField("labels", EventFieldType.LIST, isWritten = true),
    )
    private val BASE = EventField("base", EventFieldType.TEXT)
    private val CODE = listOf(BASE, EventField("sha", EventFieldType.TEXT))
    private val BODY = EventField("body", EventFieldType.TEXT, isWritten = true)
    private val ASSOCIATION = EventField(
        name = "actor.association",
        type = EventFieldType.CHOICE,
        isKept = false,
        values = listOf(
            "owner", "member", "collaborator", "contributor", "first_time_contributor", "first_timer", "mannequin", "none",
        ),
    )
    private val LINEAR = listOf(
        EventField("identifier", EventFieldType.TEXT),
        EventField("url", EventFieldType.TEXT),
        EventField("actor", EventFieldType.TEXT, isWritten = true),
        EventField("state", EventFieldType.TEXT, isWritten = true),
        EventField("title", EventFieldType.TEXT, isWritten = true),
        EventField("labels", EventFieldType.LIST, isWritten = true),
        EventField("team", EventFieldType.TEXT, isWritten = true, isKept = false),
        BODY,
    )

    private val BY_EVENT: Map<String, List<EventField>> = mapOf(
        "github.pull_request_review.submitted" to GITHUB + CODE + EventField(
            name = "review.state",
            type = EventFieldType.CHOICE,
            values = listOf("approved", "changes_requested", "commented", "dismissed"),
        ) + BODY + ASSOCIATION,
        "github.pull_request_review_comment.created" to GITHUB + CODE + BODY + ASSOCIATION,
        "github.issue_comment.created" to GITHUB + BODY + ASSOCIATION,
        "github.check_suite.completed" to GITHUB + CODE + EventField(
            name = "check.conclusion",
            type = EventFieldType.CHOICE,
            values = listOf(
                "success", "failure", "neutral", "cancelled", "skipped", "timed_out", "action_required", "stale", "startup_failure",
            ),
        ),
        "github.pull_request.closed" to GITHUB + BASE +
            EventField("outcome", EventFieldType.CHOICE, values = listOf("merged", "closed")),
        "github.issues.opened" to GITHUB + BODY + ASSOCIATION,
        "github.issues.reopened" to GITHUB + BODY + ASSOCIATION,
        "github.issues.commented" to GITHUB + BODY + ASSOCIATION,
        "webhook.received" to listOf(
            EventField("type", EventFieldType.TEXT),
            BODY,
            EventField("bytes", EventFieldType.NUMBER, isKept = false),
        ),
        "linear.issue.create" to LINEAR,
        "linear.issue.update" to LINEAR,
        "linear.comment.create" to LINEAR,
        "linear.agent_session.created" to LINEAR,
        "linear.agent_session.prompted" to LINEAR,
    )

    /** A field has one type and one set of values in every event that carries it. */
    private val BY_NAME: Map<String, EventField> = BY_EVENT.values.flatten().associateBy { it.name }

    fun named(name: String): EventField? = BY_NAME[name]

    /** What a condition on [events] may test: any field one of them carries. */
    fun testable(events: List<String>): List<EventField> =
        events.flatMap { BY_EVENT[it].orEmpty() }.distinctBy { it.name }

    /** What instructions for [events] may insert. An event without one of them fills it in with nothing. */
    fun insertable(events: List<String>): List<EventField> = testable(events).filter { it.isKept && !it.isWritten }

    /** The fields [prompt] inserts that the server refuses to save for [provider]. */
    fun refusedIn(prompt: String, provider: String): List<String> {
        val written = ofProvider(provider).filter { it.isWritten }.map { it.name }.toSet()
        return insertedIn(prompt).filter { it in written }
    }

    /** The fields [prompt] inserts that none of [events] carries, though others of [provider]'s do. */
    fun emptyIn(prompt: String, provider: String, events: List<String>): List<String> {
        val known = ofProvider(provider).filter { !it.isWritten }.map { it.name }.toSet()
        val carried = insertable(events).map { it.name }.toSet()
        return insertedIn(prompt).filter { it in known && it !in carried }
    }

    fun inserted(field: EventField): String = "{{${field.name}}}"

    private fun insertedIn(prompt: String): List<String> =
        INSERTED_FIELD.findAll(prompt).map { it.groupValues[1] }.distinct().toList()

    private fun ofProvider(provider: String): List<EventField> =
        testable(BY_EVENT.keys.filter { it.startsWith("$provider.") }).filter { it.isKept }
}

/** Upstream `PLACEHOLDER` (scripts/mirrors.json: event-placeholder). The closing braces are escaped: Android's regex engine rejects them bare. */
internal val INSERTED_FIELD = Regex("""\{\{\s*([a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)*)\s*\}\}""")

/**
 * One stored condition. Kept as the server sent it, so one this app can't show goes back unchanged;
 * [EventCondition.of] reads it.
 */
@Serializable(with = EventRuleSerializer::class)
data class EventRule internal constructor(internal val json: JsonObject)

internal object EventRuleSerializer : KSerializer<EventRule> {
    private val delegate = JsonElement.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder) =
        EventRule(decoder.decodeSerializableValue(delegate) as? JsonObject ?: JsonObject(emptyMap()))

    override fun serialize(encoder: Encoder, value: EventRule) = encoder.encodeSerializableValue(delegate, value.json)
}

/** A condition as the editor holds it. */
data class EventCondition(
    /** An [EventField.name]. */
    val field: String,
    /** One of [EventComparison]. */
    val comparison: String,
    /** The value as text, or the entry being typed where the comparison takes a list. */
    val value: String = "",
    val values: List<String> = emptyList(),
) {
    private val type: EventFieldType? get() = EventFields.named(this.field)?.type

    /** The value is kept where the new comparison takes the same kind. */
    fun comparedBy(next: String): EventCondition {
        val sameKind = EventComparison.takesList(comparison) == EventComparison.takesList(next) &&
            EventComparison.takesNoValue(comparison) == EventComparison.takesNoValue(next)
        return copy(
            comparison = next,
            value = if (sameKind) value else firstValue(type, next),
            values = if (sameKind) values else emptyList(),
        )
    }

    /** Moves the typed entry into [values]. */
    fun withTypedAdded(): EventCondition {
        val typed = value.trim()
        if (!EventComparison.takesList(comparison)) return this
        val hasRoom = values.size < EventFields.VALUES_MAX
        return copy(value = "", values = if (typed.isEmpty() || !hasRoom) values else (values + typed).distinct())
    }

    /** As a save would send it. */
    val settled: EventCondition get() = withTypedAdded().run { copy(value = value.trim()) }

    /** Null while its value isn't one the comparison takes. */
    fun toRule(): EventRule? {
        val done = settled
        val stored: JsonElement? = when {
            EventComparison.takesNoValue(comparison) -> null
            EventComparison.takesList(comparison) ->
                done.values.ifEmpty { return null }.let { JsonArray(it.map(::JsonPrimitive)) }
            type == EventFieldType.NUMBER -> done.value.asNumber() ?: return null
            type == EventFieldType.YES_NO -> JsonPrimitive(done.value.toBooleanStrictOrNull() ?: return null)
            else -> JsonPrimitive(done.value.ifEmpty { return null })
        }
        return EventRule(
            buildJsonObject {
                put("field", field)
                put("op", comparison)
                stored?.let { put("value", it) }
            },
        )
    }

    companion object {
        fun on(field: EventField): EventCondition {
            val comparison = field.type.comparisons.first()
            return EventCondition(field.name, comparison, value = firstValue(field.type, comparison))
        }

        /** Null for a rule this app can't show, or couldn't send back the way it is stored. */
        fun of(rule: EventRule): EventCondition? {
            fun text(key: String) = (rule.json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val field = text("field")?.let(EventFields::named) ?: return null
            val comparison = text("op")?.takeIf { it in field.type.comparisons } ?: return null
            val condition = when (val value = rule.json["value"]) {
                null -> EventCondition(field.name, comparison)
                is JsonPrimitive -> EventCondition(field.name, comparison, value = value.content)
                is JsonArray -> EventCondition(
                    field = field.name,
                    comparison = comparison,
                    values = value.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null },
                )
                is JsonObject -> return null
            }
            return condition.takeIf { it.toRule() == rule }
        }

        private fun firstValue(type: EventFieldType?, comparison: String): String =
            if (type == EventFieldType.YES_NO && !EventComparison.takesNoValue(comparison)) true.toString() else ""

        private fun String.asNumber(): JsonPrimitive? = when {
            !NUMBER.matches(this) -> null
            '.' in this -> JsonPrimitive(toDouble())
            else -> JsonPrimitive(toLong())
        }

        /** Within what a double holds exactly, which is what the server reads. */
        private val NUMBER = Regex("""-?\d{1,15}(\.\d{1,6})?""")
    }
}
