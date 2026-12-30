package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Codes of a refused request that a screen acts on. */
internal object LibraryRefusal {
    const val NOT_FOUND = "not_found"
    const val VERSION_NOT_FOUND = "version_not_found"
    const val FORBIDDEN = "forbidden"
    const val REVISION_CONFLICT = "revision_conflict"
    const val VERSION_CONFLICT = "version_conflict"
    const val NOTE_LIMIT = "too_many_labels"
    const val ARTIFACT_LIMIT = "artifact_limit"
}

internal val LibraryArtifact.isArchived: Boolean get() = archivedAt != null

/** Copies of artifacts, where trying again after a lost answer finds the copy that was made. */
@OptIn(ExperimentalUuidApi::class)
internal class LibraryArtifactCopies(private val repository: ArtifactsRepository) {
    private val unanswered = mutableMapOf<ArtifactVersionRef, String>()

    /** [titleOf] words the copy's title from [title]; without a title, or when too long, it keeps the original's. */
    suspend fun copy(ref: ArtifactVersionRef, title: String?, titleOf: suspend (String) -> String): Result<LibraryArtifactDetail> {
        val copyTitle = title?.takeIf(String::isNotBlank)?.let { titleOf(it) }?.takeIf { it.length <= MAX_TITLE_CHARS }
        val key = unanswered.getOrPut(ref) { Uuid.random().toString() }
        val result = repository.copy(ref, copyTitle, key)
        if (result is Result.Success || (result as? Result.Error)?.exception is ApiException) unanswered -= ref
        return result
    }
}

internal fun Result.Error.copyError(): LibraryActionError {
    val refusal = exception as? ApiException
    return when {
        artifactErrorCode() == LibraryRefusal.NOT_FOUND -> LibraryActionError.GONE
        artifactErrorCode() == LibraryRefusal.ARTIFACT_LIMIT -> LibraryActionError.COPY_LIMIT
        ServerErrorCode.from(refusal?.body) in CONTENT_FILTER_CODES -> LibraryActionError.COPY_BLOCKED
        refusal?.statusCode == HTTP_FORBIDDEN -> LibraryActionError.COPY_DENIED
        else -> LibraryActionError.COPY
    }
}

internal fun Result.Error.saveProblem(): LibrarySaveProblem {
    val refusal = exception as? ApiException
    return when {
        artifactErrorCode() == LibraryRefusal.NOT_FOUND -> LibrarySaveProblem.GONE
        artifactErrorCode() == LibraryRefusal.NOTE_LIMIT -> LibrarySaveProblem.NOTE_LIMIT
        ServerErrorCode.from(refusal?.body) in CONTENT_FILTER_CODES -> LibrarySaveProblem.BLOCKED
        refusal?.statusCode == HTTP_FORBIDDEN -> LibrarySaveProblem.MAY_NOT_EDIT
        else -> LibrarySaveProblem.FAILED
    }
}

internal val CONTENT_FILTER_CODES = setOf(ServerErrorCode.CONTENT_FILTER_BLOCK, "content_filter_uninspectable")
private const val HTTP_FORBIDDEN = 403
