package com.garfiec.librechat.core.model.request

import kotlinx.serialization.Serializable

@Serializable
data class CreateApiKeyRequest(
    val name: String,
    /** Only `true` is sent; the server fixes the choice at creation (0.9.0-rc1). */
    val ownChatsOnly: Boolean? = null,
)
