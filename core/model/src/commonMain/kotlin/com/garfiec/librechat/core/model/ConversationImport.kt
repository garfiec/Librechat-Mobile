package com.garfiec.librechat.core.model

import kotlinx.serialization.Serializable

/**
 * A background conversation import (`/api/convos/import/jobs`, 0.8.10-rc1): the server inspects an
 * uploaded export into a preview, then imports it on confirm. One job per user; MIRRORED from
 * upstream `ConversationImportJob` (`packages/data-provider/src/types.ts`).
 */
@Serializable
data class ConversationImportJob(
    val id: String,
    /** See [ConversationImportStates]. */
    val state: String,
    /** The export's source (`chatgpt`, `claude`, `librechat`, …), once detected. */
    val format: String? = null,
    val total: Int = 0,
    val imported: Int = 0,
    val skipped: Int = 0,
    /** `invalid` | `limit` | `blocked` | `expired` | `failed`. */
    val error: String? = null,
) {
    /** The server is working on it: inspecting, importing or cancelling. */
    val isRunning: Boolean
        get() = state == ConversationImportStates.INSPECTING || state == ConversationImportStates.IMPORTING ||
            state == ConversationImportStates.CANCELLING
}

@Serializable
data class ConversationImportJobResponse(val job: ConversationImportJob? = null)

/** The legacy `POST /api/convos/import` answer: how many conversations were written and how many failed. */
@Serializable
data class ConversationImportSummary(
    val message: String? = null,
    val imported: Int? = null,
    val failed: Int? = null,
)

object ConversationImportStates {
    const val INSPECTING = "inspecting"
    const val READY = "ready"
    const val IMPORTING = "importing"
    const val CANCELLING = "cancelling"
    const val CANCELLED = "cancelled"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
}

/** The actions `POST /api/convos/import/jobs/:id {action}` takes. */
object ConversationImportActions {
    const val CONFIRM = "confirm"
    const val CANCEL = "cancel"
    const val DISMISS = "dismiss"
}
