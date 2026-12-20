package com.garfiec.librechat.core.data.repository

/**
 * A file download answered `503 Archived file storage is unavailable`: an Assistants file stored with
 * OpenAI or Azure that the server has no usable key for. [keySlots] are the `archiveFileKeys` slots
 * (`assistants`, `azureAssistants`) the user can fill with their own key; empty when none is theirs.
 */
class ArchivedFileUnavailableException(val keySlots: List<String>) : Exception(ARCHIVED_FILE_UNAVAILABLE) {
    companion object {
        /** Upstream's exact body for that 503 (`packages/api/src/files/archive.ts`). */
        const val ARCHIVED_FILE_UNAVAILABLE = "Archived file storage is unavailable"
    }
}
