package com.garfiec.librechat.core.model.config

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder

@Serializable
data class ModelSpecs(
    @Serializable(with = ModelSpecListSerializer::class)
    val list: List<ModelSpec> = emptyList(),
    val enforce: Boolean = false,
    val addedEndpoints: List<String> = emptyList(),
    /**
     * Whether new chats open on the default spec rather than the user's last selection. The
     * server's schema defaults it to true, so a parsed config normally carries it; an absent
     * value reads as off, as web's `prioritize === true` does.
     */
    val prioritize: Boolean? = null,
)

/** These specs with labels and descriptions resolved for [locales]. See [ModelSpec.localized]. */
fun ModelSpecs.localized(locales: List<String>): ModelSpecs = copy(list = list.map { it.localized(locales) })

/** [StartupConfig] with its model specs resolved for [locales]. */
fun StartupConfig.withLocalizedSpecs(locales: List<String>): StartupConfig =
    modelSpecs?.let { copy(modelSpecs = it.localized(locales)) } ?: this

/** Resolves only an explicit spec identity, never an ambiguous endpoint/model match. */
fun ModelSpecs.labelFor(specName: String?): String? {
    val spec = list.find { it.name == specName } ?: return null
    return spec.displayLabel.takeIf(String::isNotBlank)
}

val ModelSpec.displayLabel: String
    get() = label?.takeIf(String::isNotBlank) ?: name

/**
 * Decodes `modelSpecs.list` one spec at a time and skips any spec that fails, so one malformed entry
 * can't fail the whole `/api/config` decode (and with it every interface flag the server sends).
 */
object ModelSpecListSerializer : KSerializer<List<ModelSpec>> {
    private val delegate = ListSerializer(ModelSpec.serializer())

    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: List<ModelSpec>) = delegate.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<ModelSpec> {
        val json = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val array = json.decodeJsonElement() as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            try {
                json.json.decodeFromJsonElement(ModelSpec.serializer(), element)
            } catch (_: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException.
                null
            }
        }
    }
}
