package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactDraft
import com.garfiec.librechat.core.data.repository.ArtifactDraftFile
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.SentVersion
import com.garfiec.librechat.core.data.repository.artifactError
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactFileText
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** What a look at the server, or a publishing, found. */
internal data class DraftOutcome(
    /** The draft asked about, brought up to date with what the server has. Its texts are as they were. */
    val draft: ArtifactDraft,
    /** The artifact's newest version, when it could be asked. */
    val newest: LibraryArtifactVersion? = null,
    /** The version in which text of the user's was found, or went, out. */
    val version: Int? = null,
    /** What stands in the way of publishing, or is still unknown. */
    val notice: LibraryEditorNotice? = null,
) {
    /** Publishing can't go on. A version that didn't arrive yet is no reason: the server takes only one of the two. */
    val isStopped: Boolean get() = (notice != null && notice !is LibraryEditorNotice.NotYet) || draft.changed.isEmpty()
}

/** The files whose text differs from what the user knows to be out. The others wait for an answer. */
internal val ArtifactDraft.changed: List<ArtifactDraftFile> get() = files.filter { it.sha() != it.baseSha }

/**
 * Publishes the drafts of one artifact as new versions. Each file carries the content the user started from,
 * published or agreed to replace ([ArtifactDraftFile.baseSha]), and goes out only over that, whatever version
 * the draft follows. A version whose answer never came is looked for before anything is sent again.
 */
internal class LibraryArtifactPublisher(
    private val repository: ArtifactsRepository,
    private val artifactId: String,
    private val dispatcher: CoroutineDispatcher,
) {
    /** Compares [draft] with the artifact as it is now, and sends nothing. */
    suspend fun check(draft: ArtifactDraft): DraftOutcome {
        val view = when (val result = repository.get(artifactId)) {
            is Result.Success -> result.data
            is Result.Error -> return DraftOutcome(draft, notice = result.refusal().unless(draft))
            Result.Loading -> return DraftOutcome(draft, notice = LibraryEditorNotice.Unclear)
        }
        val newest = view.version ?: return DraftOutcome(draft, notice = LibraryEditorNotice.Refused(LibraryEditorRefusal.GONE))
        val landed = findSent(draft, newest.number) ?: return DraftOutcome(draft, newest, notice = LibraryEditorNotice.Unclear)
        val mayEdit = PermissionBits.has(view.artifact.permissions, PermissionBits.EDIT)
        return withContext(dispatcher) { compare(landed, newest, mayEdit, wasSent = draft.unanswered.isNotEmpty()) }
    }

    private fun compare(landed: Landed, newest: LibraryArtifactVersion, mayEdit: Boolean, wasSent: Boolean): DraftOutcome {
        val shas = newest.shas()
        val wanted = landed.draft.changed.filter { it.sha() == shas[it.path] }.map { it.path }
        val draft = landed.draft.copy(files = landed.draft.files.map { if (it.path in wanted) it.copy(baseSha = shas[it.path]) else it })
        if (draft.changed.isEmpty()) {
            val version = landed.version ?: newest.number.takeIf { wanted.isNotEmpty() }
            val notice = when {
                draft.unanswered.isNotEmpty() -> LibraryEditorNotice.NotYet(newest.number)
                wasSent && version == null -> LibraryEditorNotice.NotMade(newest.number)
                else -> null
            }
            return DraftOutcome(draft.copy(base = newest.number), newest, version, notice)
        }
        val notice = when {
            !mayEdit -> LibraryEditorNotice.Refused(LibraryEditorRefusal.MAY_NOT_EDIT)
            else -> conflict(draft, newest)
                ?: LibraryEditorNotice.NotYet(newest.number).takeIf { draft.unanswered.isNotEmpty() }
        }
        return DraftOutcome(draft, newest, landed.version, notice)
    }

    /** [store] keeps the draft it is given before anything is sent, so that an answer nobody received is looked for later. */
    suspend fun publish(draft: ArtifactDraft, store: suspend (ArtifactDraft) -> Unit): DraftOutcome {
        var current = draft
        repeat(MAX_TRIES) {
            val now = check(current)
            if (now.isStopped) return now
            current = now.draft
            val request = withContext(dispatcher) { requestOf(current) }
            tooLarge(request)?.let { return now.copy(notice = it) }
            val shas = withContext(dispatcher) { current.changed.associate { it.path to it.sha() } }
            val sent = SentVersion(current.base, shas)
            val pending = current.copy(unanswered = (current.unanswered + sent).distinct())
            store(pending)
            val result = repository.publish(artifactId, request)
            if (result is Result.Success) {
                val version = result.data.version?.number ?: result.data.artifact.currentVersion
                // The server takes one version after each, so nothing else sent after the same one can still arrive.
                return DraftOutcome(current.following(sent.files, version).copy(unanswered = emptyList()), version = version)
            }
            val error = result as? Result.Error
            val isConflict = error?.artifactError()?.code == LibraryRefusal.VERSION_CONFLICT
            if (error != null && error.isRefused && !isConflict) return now.copy(notice = error.refusal())
            val after = check(pending)
            // After a conflict, the version in the way can be the user's own from before, which this one goes on top of.
            if (!isConflict || after.isStopped) return after
            current = after.draft
        }
        val notice = LibraryEditorNotice.Refused(LibraryEditorRefusal.OTHER).unless(current)
        return DraftOutcome(current, notice = notice)
    }

    private val Result.Error.isRefused: Boolean
        get() = (exception as? ApiException)?.let { it.statusCode < SERVER_FAULT || artifactError()?.code == BUILD_UNAVAILABLE } == true

    /** [draft] made to follow [newest], in whose place it may put its text in the files at [agreed]. */
    fun rebase(draft: ArtifactDraft, newest: LibraryArtifactVersion, agreed: Collection<String>): ArtifactDraft {
        val shas = newest.shas()
        return draft.copy(
            base = newest.number,
            files = draft.files.map { if (it.path in agreed) it.copy(baseSha = shas[it.path]) else it },
        )
    }

    /** What [newest] has that the user hasn't seen, or null when the changes of [draft] can follow it unasked. */
    fun conflict(draft: ArtifactDraft, newest: LibraryArtifactVersion): LibraryEditorNotice.Conflict? {
        val shas = newest.shas()
        val changed = draft.changed
        val paths = changed.filter { shas[it.path] != it.baseSha }.map { it.path }
        return LibraryEditorNotice.Conflict(newest.number, paths)
            .takeIf { changed.isNotEmpty() && (paths.isNotEmpty() || newest.number != draft.base) }
    }

    private fun requestOf(draft: ArtifactDraft) = PublishLibraryArtifactRequest(
        baseVersion = draft.base,
        files = draft.changed.map { LibraryArtifactFileText(it.path, it.stored()) },
        label = draft.note.trim().takeIf(String::isNotEmpty),
    )

    private suspend fun tooLarge(request: PublishLibraryArtifactRequest): LibraryEditorNotice? {
        val limit = repository.fileSizeLimit.first()
        return withContext(dispatcher) {
            val file = request.files.find { limit != null && it.content.encodeToByteArray().size > limit }
            when {
                file != null -> LibraryEditorNotice.FileTooLarge(file.path, limit)
                Json.encodeToString(request).encodeToByteArray().size > MAX_REQUEST_BYTES ->
                    LibraryEditorNotice.Refused(LibraryEditorRefusal.REQUEST_TOO_LARGE)
                else -> null
            }
        }
    }

    /** [draft] following [version], the one that was sent and did arrive; or as it was, without [version]. */
    private class Landed(val draft: ArtifactDraft, val version: Int?)

    /**
     * Looks for the versions of [draft] that got no answer. One can only be the first after its base, as the
     * server takes nothing made from an older version. It may be someone else's with the same text in it, so
     * it says nothing about the files that weren't sent. Null when the server couldn't be asked.
     */
    private suspend fun findSent(draft: ArtifactDraft, newest: Int): Landed? {
        val open = draft.unanswered.filter { it.base >= newest }
        for ((base, sent) in (draft.unanswered - open.toSet()).groupBy { it.base }) {
            val next = versionAfter(base, newest) ?: return null
            val shas = next.shas()
            // What one version made also matches a smaller one that was sent, so the files of all that match are out.
            val arrived = sent.filter { version -> version.files.all { (path, sha) -> shas[path] == sha } }.map { it.files }
            if (arrived.isEmpty()) continue
            return Landed(draft.following(arrived.reduce { all, files -> all + files }, next.number).copy(unanswered = open), next.number)
        }
        return Landed(draft.copy(unanswered = open), version = null)
    }

    /** The draft after the files with the SHA-256 in [sent] went into [version]. */
    private fun ArtifactDraft.following(sent: Map<String, String>, version: Int) =
        copy(base = version, files = files.map { file -> sent[file.path]?.let { file.copy(baseSha = it) } ?: file })

    private suspend fun versionAfter(base: Int, newest: Int): LibraryArtifactVersion? {
        // Numbers can skip, so the list says which one came next.
        var next = newest
        var before: Int? = null
        do {
            val page = (repository.versions(artifactId, before) as? Result.Success)?.data ?: return null
            page.data.forEach { if (it.number > base && it.number < next) next = it.number }
            before = page.nextBefore
        } while (before != null && before > base + 1)
        return (repository.version(ArtifactVersionRef(artifactId, next)) as? Result.Success)?.data?.version
    }

    private fun LibraryArtifactVersion.shas() = files.associate { it.path to it.sha256 }

    /** With a version of [draft] unanswered, a look that fails for now doesn't mean that nothing is published. */
    private fun LibraryEditorNotice.unless(draft: ArtifactDraft): LibraryEditorNotice =
        if (draft.unanswered.isNotEmpty() && this is LibraryEditorNotice.Refused && reason in PASSING) LibraryEditorNotice.Unclear else this

    private companion object {
        /** Upstream `REQUEST_LIMIT` (`client/src/components/Exhibit/edit/save.ts`). */
        const val MAX_REQUEST_BYTES = 3 * 1024 * 1024
        const val MAX_TRIES = 3
        const val SERVER_FAULT = 500
        const val BUILD_UNAVAILABLE = "build_unavailable"
        val PASSING = setOf(
            LibraryEditorRefusal.OFFLINE,
            LibraryEditorRefusal.SIGNED_OUT,
            LibraryEditorRefusal.TOO_OFTEN,
            LibraryEditorRefusal.OTHER,
        )
    }
}

internal fun Result.Error.refusal(): LibraryEditorNotice {
    val error = artifactError()
    val refused = exception as? ApiException
    val reason = when {
        error?.code == "build_failed" -> return LibraryEditorNotice.BuildFailed(
            error.errors.map { LibraryBuildProblem(it.message, it.path, it.line, it.column) },
        )
        error?.code == "file_too_large" && error.path != null -> return LibraryEditorNotice.FileTooLarge(error.path.orEmpty(), limit = null)
        error?.code == "build_unavailable" -> LibraryEditorRefusal.BUILD_UNAVAILABLE
        error?.code == "version_too_large" -> LibraryEditorRefusal.VERSION_TOO_LARGE
        error?.code == "too_many_labels" -> LibraryEditorRefusal.NOTE_LIMIT
        ServerErrorCode.from(refused?.body) in CONTENT_FILTER_CODES -> LibraryEditorRefusal.BLOCKED
        refused?.statusCode == HTTP_UNAUTHORIZED -> LibraryEditorRefusal.SIGNED_OUT
        refused?.statusCode == HTTP_FORBIDDEN -> LibraryEditorRefusal.MAY_NOT_EDIT
        refused?.statusCode == HTTP_NOT_FOUND -> LibraryEditorRefusal.GONE
        refused?.statusCode == HTTP_TOO_LARGE -> LibraryEditorRefusal.REQUEST_TOO_LARGE
        refused?.statusCode == HTTP_TOO_OFTEN -> LibraryEditorRefusal.TOO_OFTEN
        kind == FailureKind.Network || kind == FailureKind.Timeout -> LibraryEditorRefusal.OFFLINE
        else -> LibraryEditorRefusal.OTHER
    }
    return LibraryEditorNotice.Refused(reason)
}

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_LARGE = 413
private const val HTTP_TOO_OFTEN = 429
