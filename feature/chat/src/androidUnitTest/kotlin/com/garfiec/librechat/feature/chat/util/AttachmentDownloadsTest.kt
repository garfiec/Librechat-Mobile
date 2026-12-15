package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArchivedFileUnavailableException
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.feature.chat.components.AttachmentDownload
import com.garfiec.librechat.feature.chat.components.bytes
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AttachmentDownloadsTest {

    private fun archived(vararg slots: String) = Result.Error(ArchivedFileUnavailableException(slots.toList()))

    @Test
    fun `an archived file asks for the key of its own provider when the user can add it`() {
        assertThat(archived("assistants", "azureAssistants").toAttachmentDownload(Attachment(source = "openai")))
            .isEqualTo(AttachmentDownload.NeedsArchiveKey("OpenAI"))
        assertThat(archived("assistants", "azureAssistants").toAttachmentDownload(Attachment(source = "azure")))
            .isEqualTo(AttachmentDownload.NeedsArchiveKey("Azure OpenAI"))
    }

    @Test
    fun `no slot for the file's provider is a plain failure`() {
        assertThat(archived("azureAssistants").toAttachmentDownload(Attachment(source = "openai")))
            .isEqualTo(AttachmentDownload.Failed)
        assertThat(archived().toAttachmentDownload(Attachment(source = "openai")))
            .isEqualTo(AttachmentDownload.Failed)
    }

    @Test
    fun `a file without a provider source takes the one slot offered`() {
        assertThat(archived("azureAssistants").toAttachmentDownload(Attachment()))
            .isEqualTo(AttachmentDownload.NeedsArchiveKey("Azure OpenAI"))
        assertThat(archived("assistants", "azureAssistants").toAttachmentDownload(Attachment()))
            .isEqualTo(AttachmentDownload.Failed)
    }

    @Test
    fun `bytes and other failures map through`() {
        val bytes = byteArrayOf(1)
        assertThat(Result.Success(bytes).toAttachmentDownload(Attachment()).bytes).isEqualTo(bytes)
        assertThat(Result.Error(IllegalStateException()).toAttachmentDownload(Attachment())).isEqualTo(AttachmentDownload.Failed)
    }
}
