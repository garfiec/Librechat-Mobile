package com.garfiec.librechat.core.common.identity

import okio.ByteString.Companion.encodeUtf8

private const val OPAQUE_KEY_HEX_LENGTH = 32

/** 32 hex digits standing for [parts] together, which can't be read back or made to match on purpose. */
fun opaqueKey(vararg parts: String): String =
    parts.joinToString("\u0000").encodeUtf8().sha256().hex().take(OPAQUE_KEY_HEX_LENGTH)
