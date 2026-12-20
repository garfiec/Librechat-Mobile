package com.garfiec.librechat.core.model.files

import kotlinx.serialization.Serializable

/**
 * `POST /api/convos/:id/files/exclusion` (0.8.10-rc1): leaves [fileIds] out of the conversation's
 * later turns ([excluded] true) or takes them back in. Not `arg`-wrapped.
 */
@Serializable
data class FileExclusionRequest(val fileIds: List<String>, val excluded: Boolean)

/** The ids the conversation leaves out, as the server holds them after the change. */
@Serializable
data class FileExclusionResponse(val excludedFiles: List<String> = emptyList())

/** 409 `{ code }` when the conversation already leaves out as many files as the server allows. */
const val FILE_EXCLUSION_LIMIT_CODE = "limit_exceeded"
