package com.garfiec.librechat.feature.settings.screen

import androidx.compose.runtime.Composable

/** A conversation export the user picked: read at pick time; null bytes means it could not be read. */
class PickedExport(val name: String, val mimeType: String, val bytes: ByteArray?)

/** The device's document picker for one conversation export (a ZIP or JSON file). Returns the launcher. */
@Composable
internal expect fun rememberConversationExportPicker(onPick: (PickedExport) -> Unit): () -> Unit

/** The upload's MIME type when the platform names none. */
internal const val EXPORT_FALLBACK_MIME_TYPE = "application/octet-stream"
