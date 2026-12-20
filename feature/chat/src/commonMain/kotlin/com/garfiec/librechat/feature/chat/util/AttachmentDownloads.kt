package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArchivedFileUnavailableException
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.feature.chat.components.AttachmentDownload

/** A file download's result as [com.garfiec.librechat.feature.chat.components.LocalAttachmentDownloader] hands it back. */
fun Result<ByteArray>.toAttachmentDownload(attachment: Attachment): AttachmentDownload = when (this) {
    is Result.Success -> AttachmentDownload.Bytes(data)
    is Result.Error -> (exception as? ArchivedFileUnavailableException)
        ?.let { archiveKeyProvider(attachment.source, it.keySlots) }
        ?.let(AttachmentDownload::NeedsArchiveKey)
        ?: AttachmentDownload.Failed
    Result.Loading -> AttachmentDownload.Failed
}

/** Bytes downloaded without a reason for failure (the shared viewer, child threads). */
fun ByteArray?.toAttachmentDownload(): AttachmentDownload = this?.let(AttachmentDownload::Bytes) ?: AttachmentDownload.Failed

/**
 * The provider whose key would let the user download an archived file from [source], when the
 * server lets the user provide that key ([slots] = `archiveFileKeys` names); null otherwise. A file
 * whose source names no provider takes the one slot offered.
 */
internal fun archiveKeyProvider(source: String?, slots: List<String>): String? {
    val slot = when (source) {
        OPENAI_SOURCE -> OPENAI_SLOT.takeIf { it in slots }
        AZURE_SOURCE -> AZURE_SLOT.takeIf { it in slots }
        else -> slots.singleOrNull()
    }
    return when (slot) {
        OPENAI_SLOT -> "OpenAI"
        AZURE_SLOT -> "Azure OpenAI"
        else -> null
    }
}

private const val OPENAI_SOURCE = "openai"
private const val AZURE_SOURCE = "azure"
private const val OPENAI_SLOT = "assistants"
private const val AZURE_SLOT = "azureAssistants"
