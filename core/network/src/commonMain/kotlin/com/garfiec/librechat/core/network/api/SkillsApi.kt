package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.Skill
import com.garfiec.librechat.core.model.SkillFile
import com.garfiec.librechat.core.model.request.CreateSkillRequest
import com.garfiec.librechat.core.model.request.UpdateSkillRequest
import com.garfiec.librechat.core.model.request.UpdateSkillStatesRequest
import com.garfiec.librechat.core.model.response.DeleteSkillFileResponse
import com.garfiec.librechat.core.model.response.DeleteSkillResponse
import com.garfiec.librechat.core.model.response.SkillFileContentResponse
import com.garfiec.librechat.core.model.response.SkillFileListResponse
import com.garfiec.librechat.core.model.response.SkillListResponse
import com.garfiec.librechat.core.model.skills.GitHubSkillChoice
import com.garfiec.librechat.core.model.skills.GitHubSkillChoices
import com.garfiec.librechat.core.model.skills.GitHubSkillImport
import com.garfiec.librechat.core.model.skills.RestoreSkillRevisionRequest
import com.garfiec.librechat.core.model.skills.SkillRevision
import com.garfiec.librechat.core.model.skills.SkillRevisionsResponse
import com.garfiec.librechat.core.model.skills.SkillSuggestionRecord
import com.garfiec.librechat.core.model.skills.SkillSuggestionsResponse
import com.garfiec.librechat.core.network.di.librechatJson
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.path
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Read-only access to the Skills catalog (`GET /api/skills`). Used by the
 * agent-editor skills selector to populate the picker and resolve saved skill
 * `_id`s to display names. The router is gated server-side behind
 * `PermissionTypes.SKILLS` / `Permissions.USE` (403 when denied).
 */
class SkillsApi(
    private val client: HttpClient,
) {

    /**
     * Lists available skill summaries. All filters are optional; web calls bare
     * `/api/skills?limit=100`.
     *
     * @param limit max results, always sent: upstream `parseLimit` clamps it to 1..100 and
     *   defaults an absent one to 20
     * @param search free-text filter on skill name
     * @param category category filter
     * @param cursor pagination cursor (`after` from a prior response)
     */
    suspend fun listSkills(
        limit: Int = 100,
        search: String? = null,
        category: String? = null,
        cursor: String? = null,
    ): SkillListResponse =
        client.get {
            url { path("api/skills") }
            parameter("limit", limit)
            if (search != null) parameter("search", search)
            if (category != null) parameter("category", category)
            if (cursor != null) parameter("cursor", cursor)
        }.body()

    /** Full skill incl. body + frontmatter (`GET /api/skills/:id`). ACL VIEW. */
    suspend fun getSkill(id: String): Skill =
        client.get {
            url { path("api/skills/$id") }
        }.body()

    /** Creates a skill (`POST /api/skills`). SKILLS.USE+CREATE. No arg-wrap. */
    suspend fun createSkill(request: CreateSkillRequest): Skill =
        client.post {
            url { path("api/skills") }
            setBody(request)
        }.body()

    /**
     * Updates a skill (`PATCH /api/skills/:id`). [UpdateSkillRequest.expectedVersion]
     * is mandatory; a stale value yields a 409 (the client converts non-2xx to
     * ApiException, so the repository detects statusCode==409 and refetches the
     * authoritative skill rather than clobbering). SKILLS.USE+CREATE, ACL EDIT.
     */
    suspend fun updateSkill(id: String, request: UpdateSkillRequest): Skill =
        client.patch {
            url { path("api/skills/$id") }
            setBody(request)
        }.body()

    /** Deletes a skill (`DELETE /api/skills/:id`). SKILLS.USE+CREATE, ACL DELETE. */
    suspend fun deleteSkill(id: String): DeleteSkillResponse =
        client.delete {
            url { path("api/skills/$id") }
        }.body()

    /**
     * Per-user skill active/inactive overrides
     * (`GET /api/user/settings/skills/active`) → `Record<skillId, boolean>`.
     * Behind `requireJwtAuth` only (no SKILLS perm gate at the route level).
     */
    suspend fun getSkillStates(): Map<String, Boolean> =
        client.get {
            url { path("api/user/settings/skills/active") }
        }.body()

    /**
     * Persists active/inactive overrides (`POST /api/user/settings/skills/active`,
     * body `{ skillStates }`) → the pruned `Record<skillId, boolean>`.
     */
    suspend fun updateSkillStates(states: Map<String, Boolean>): Map<String, Boolean> =
        client.post {
            url { path("api/user/settings/skills/active") }
            setBody(UpdateSkillStatesRequest(states))
        }.body()

    // --- Skill files (flat; NOT the file-tree, which is not implemented upstream) ---

    /** `GET /api/skills/:id/files` → `{ files }`. ACL VIEW. */
    suspend fun listSkillFiles(skillId: String): SkillFileListResponse =
        client.get {
            url { path("api/skills/$skillId/files") }
        }.body()

    /**
     * `POST /api/skills/:id/files` (multipart `file` + form `relativePath`) →
     * the created [SkillFile]. ACL EDIT. The server rejects `SKILL.md`, absolute
     * paths, and traversal with 400.
     */
    suspend fun uploadSkillFile(
        skillId: String,
        relativePath: String,
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): SkillFile =
        client.post {
            url { path("api/skills/$skillId/files") }
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("file", bytes, Headers.build {
                            append(HttpHeaders.ContentDisposition, "filename=\"${filename.replace("\"", "\\\"")}\"")
                            append(HttpHeaders.ContentType, mimeType)
                        })
                        append("relativePath", relativePath)
                    },
                ),
            )
        }.body()

    /**
     * `GET /api/skills/:id/files/:relativePath` (JSON mode) → content metadata;
     * [SkillFileContentResponse.content] is omitted for binary files. The
     * relativePath may contain `/`, encoded as a single path part. ACL VIEW.
     */
    suspend fun getSkillFileContent(skillId: String, relativePath: String): SkillFileContentResponse =
        client.get {
            url { skillFilePath(skillId, relativePath) }
        }.body()

    /**
     * `GET /api/skills/:id/files/:relativePath?raw=true` → the stored bytes, streamed with the
     * file's own Content-Type. The JSON route leaves `content` out of binary files and of text
     * over its 1 MB cap; this is how those are read. ACL VIEW. Not for `SKILL.md`, which has no
     * stored file (the JSON route answers it from the skill body).
     */
    suspend fun getSkillFileRaw(skillId: String, relativePath: String): ByteArray =
        client.get {
            url { skillFilePath(skillId, relativePath) }
            parameter("raw", "true")
        }.body()

    /**
     * The first [maxBytes] of [getSkillFileRaw]'s bytes, or fewer when the file is shorter. The
     * body is streamed and the read stops there, so a file of any size costs at most [maxBytes] in
     * memory; the rest of the response is discarded with the connection.
     */
    suspend fun getSkillFileRawPrefix(skillId: String, relativePath: String, maxBytes: Long): ByteArray =
        client.prepareGet {
            url { skillFilePath(skillId, relativePath) }
            parameter("raw", "true")
        }.execute { response -> response.bodyAsChannel().readRemaining(maxBytes).readByteArray() }

    /**
     * `POST /api/skills/:id/files/:relativePath` (v0.8.8) — replace one file's bytes only if its
     * revision is still [expectedFileId]. Multipart `file` + form `relativePath` (must equal the
     * path param) + `expectedFileId`. 409 `SKILL_FILE_CONFLICT` means another edit landed first;
     * 403 means the skill is externally managed. A dedicated route on purpose: an older server
     * rejects it instead of ignoring `expectedFileId` and replacing unconditionally.
     */
    suspend fun editSkillFile(
        skillId: String,
        relativePath: String,
        expectedFileId: String,
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): SkillFile =
        client.post {
            url { skillFilePath(skillId, relativePath) }
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("relativePath", relativePath)
                        append("expectedFileId", expectedFileId)
                        append("file", bytes, Headers.build {
                            append(HttpHeaders.ContentDisposition, "filename=\"${filename.replace("\"", "\\\"")}\"")
                            append(HttpHeaders.ContentType, mimeType)
                        })
                    },
                ),
            )
        }.body()

    /** `DELETE /api/skills/:id/files/:relativePath`. ACL EDIT. */
    suspend fun deleteSkillFile(skillId: String, relativePath: String): DeleteSkillFileResponse =
        client.delete {
            url { skillFilePath(skillId, relativePath) }
        }.body()

    /**
     * `POST /api/skills/import` (multipart `file`: `.md`/`.zip`/`.skill`) →
     * the created [Skill]. SKILLS.USE+CREATE.
     */
    suspend fun importSkill(
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): Skill =
        client.post {
            url { path("api/skills/import") }
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("file", bytes, Headers.build {
                            append(HttpHeaders.ContentDisposition, "filename=\"${filename.replace("\"", "\\\"")}\"")
                            append(HttpHeaders.ContentType, mimeType)
                        })
                    },
                ),
            )
        }.body()

    /**
     * `POST /api/skills/import/github` (0.8.10-rc1): installs a skill from a public repository,
     * named as `owner/repo`, a GitHub URL or a `npx skills add` command. A source holding several
     * skills answers with [GitHubSkillChoices]; the repeat names one with [selection].
     */
    suspend fun importGitHubSkill(source: String, selection: GitHubSkillChoice?, commit: String?): GitHubSkillImport {
        val body: JsonObject = client.post {
            url { path("api/skills/import/github") }
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("source", source)
                    if (selection != null && commit != null) {
                        putJsonObject("selection") {
                            put("commit", commit)
                            put("path", selection.path)
                        }
                    }
                },
            )
        }.body()
        return if ("choices" in body) {
            GitHubSkillImport.Choose(librechatJson.decodeFromJsonElement(GitHubSkillChoices.serializer(), body))
        } else {
            GitHubSkillImport.Installed(librechatJson.decodeFromJsonElement(Skill.serializer(), body))
        }
    }

    // --- Adaptive skills (0.8.10-rc1): the author's revisions and an agent's held suggestions ---

    /** `GET /api/skills/:id/revisions`, newest first, without the content they keep. */
    suspend fun listRevisions(skillId: String): SkillRevisionsResponse =
        client.get { url { appendPathSegments("api", "skills", skillId, "revisions") } }.body()

    /** `GET /api/skills/:id/revisions/:revisionId`, with the content it keeps. */
    suspend fun getRevision(skillId: String, revisionId: String): SkillRevision =
        client.get { url { appendPathSegments("api", "skills", skillId, "revisions", revisionId) } }.body()

    /** `POST …/revisions/:revisionId/restore`: writes the kept content back if the skill is still at [expectedVersion]. */
    suspend fun restoreRevision(skillId: String, revisionId: String, expectedVersion: Int): Skill =
        client.post {
            url { appendPathSegments("api", "skills", skillId, "revisions", revisionId, "restore") }
            setBody(RestoreSkillRevisionRequest(expectedVersion))
        }.body()

    suspend fun deleteRevision(skillId: String, revisionId: String) {
        client.delete { url { appendPathSegments("api", "skills", skillId, "revisions", revisionId) } }
    }

    suspend fun listSuggestions(skillId: String): SkillSuggestionsResponse =
        client.get { url { appendPathSegments("api", "skills", skillId, "suggestions") } }.body()

    suspend fun getSuggestion(skillId: String, suggestionId: String): SkillSuggestionRecord =
        client.get { url { appendPathSegments("api", "skills", skillId, "suggestions", suggestionId) } }.body()

    /** `POST …/suggestions/:suggestionId/approve`: applies it if the skill is still at the version it was made against. */
    suspend fun approveSuggestion(skillId: String, suggestionId: String): Skill =
        client.post {
            url { appendPathSegments("api", "skills", skillId, "suggestions", suggestionId, "approve") }
            contentType(ContentType.Application.Json)
            setBody(JsonObject(emptyMap()))
        }.body()

    suspend fun dismissSuggestion(skillId: String, suggestionId: String) {
        client.delete { url { appendPathSegments("api", "skills", skillId, "suggestions", suggestionId) } }
    }

    private companion object {
        /**
         * Builds `/api/skills/:id/files/:relativePath` where [relativePath] is a
         * SINGLE path param: its `/` is encoded to `%2F` (encodeSlash=true), the
         * structural separators are not. This matches the web client's
         * encodeURIComponent. Appending the structural segments first
         * (encodeSlash=false) keeps them as real separators.
         */
        fun URLBuilder.skillFilePath(skillId: String, relativePath: String) {
            appendPathSegments("api", "skills", skillId, "files")
            appendPathSegments(listOf(relativePath), encodeSlash = true)
        }
    }
}
