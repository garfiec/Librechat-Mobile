package com.garfiec.librechat.core.model.config

import com.garfiec.librechat.core.model.preferences.DEFAULT_LANGUAGE
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An admin-written config string that is either plain text or a map of language tag to text
 * (upstream `localizedStringSchema`: `string | Record<string, string>`), such as a model spec's
 * label. Read it through [resolve]; both forms re-encode as they arrived.
 */
@Serializable(with = LocalizedStringSerializer::class)
sealed interface LocalizedString {

    data class Plain(val text: String) : LocalizedString

    data class ByLocale(val values: Map<String, String>) : LocalizedString

    /**
     * The text for [locales], most preferred first. MIRRORED from upstream `resolveLocalizedString`
     * (`packages/data-provider/src/schemas.ts`, registered in `scripts/mirrors.json` as
     * `localized-string-resolve`): each locale exactly, then each one's base language, then `en`,
     * then the first non-empty entry, then [fallback]. Keys match case-insensitively.
     */
    fun resolve(locales: List<String>, fallback: String = ""): String = when (this) {
        is Plain -> text
        is ByLocale -> resolveIn(values, locales) ?: fallback
    }
}

private fun resolveIn(values: Map<String, String>, locales: List<String>): String? {
    fun lookup(key: String): String? =
        values[key]?.takeIf { it.isNotEmpty() }
            ?: values.entries.firstOrNull { it.key.equals(key, ignoreCase = true) && it.value.isNotEmpty() }?.value
    val candidates = locales.filter { it.isNotEmpty() }
    return candidates.firstNotNullOfOrNull(::lookup)
        ?: candidates.firstNotNullOfOrNull { lookup(it.split('-', '_').first()) }
        ?: lookup("en")
        ?: values.values.firstOrNull { it.isNotEmpty() }
}

/**
 * The locales to resolve a [LocalizedString] against: the in-app language when the user picked one
 * ([appLanguage], [DEFAULT_LANGUAGE] for "follow the device"), then the device's languages in order.
 * Each tag also appears hyphenated, and a Chinese tag with its script (`zh-TW` → `zh-Hant`), as web's
 * `resolveClientLocales` adds them.
 */
fun localeCandidates(appLanguage: String?, deviceTags: List<String>): List<String> {
    val requested = listOfNotNull(appLanguage?.takeIf { it.isNotBlank() && it != DEFAULT_LANGUAGE }) + deviceTags
    return requested.flatMap { tag ->
        val hyphenated = tag.replace('_', '-')
        listOfNotNull(tag, hyphenated, chineseScriptTag(hyphenated))
    }.filter { it.isNotBlank() }.distinct()
}

private fun chineseScriptTag(tag: String): String? {
    val parts = tag.split('-').map { it.lowercase() }
    if (parts.first() != "zh") return null
    val traditional = parts.any { it == "hant" || it == "tw" || it == "hk" || it == "mo" }
    return if (traditional) "zh-Hant" else "zh-Hans"
}

/** Decodes a JSON string as [LocalizedString.Plain] and an object's string entries as [LocalizedString.ByLocale]. */
object LocalizedStringSerializer : KSerializer<LocalizedString> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): LocalizedString {
        val input = decoder as? JsonDecoder ?: throw SerializationException("LocalizedString needs JSON")
        return when (val element = input.decodeJsonElement()) {
            is JsonObject -> LocalizedString.ByLocale(
                element.mapNotNull { (key, value) ->
                    (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let { key to it }
                }.toMap(),
            )
            is JsonPrimitive -> LocalizedString.Plain(element.content)
            else -> throw SerializationException("Expected a string or an object of strings")
        }
    }

    override fun serialize(encoder: Encoder, value: LocalizedString) {
        val output = encoder as? JsonEncoder ?: throw SerializationException("LocalizedString needs JSON")
        output.encodeJsonElement(
            when (value) {
                is LocalizedString.Plain -> JsonPrimitive(value.text)
                is LocalizedString.ByLocale -> JsonObject(value.values.mapValues { JsonPrimitive(it.value) })
            },
        )
    }
}
