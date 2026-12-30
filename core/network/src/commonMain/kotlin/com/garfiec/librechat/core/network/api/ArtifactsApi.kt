package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.exhibits.ArtifactPlace
import com.garfiec.librechat.core.model.exhibits.CopyLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.DeclineArtifactDisplay
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactList
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersionList
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlaces
import com.garfiec.librechat.core.model.exhibits.LiveCallsRequest
import com.garfiec.librechat.core.model.exhibits.LiveConsentRequest
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.garfiec.librechat.core.model.exhibits.LiveWithdrawal
import com.garfiec.librechat.core.model.exhibits.OpenArtifactPlaceRequest
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.RestoreLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.SaveLibraryArtifactLinkRequest
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.WithdrawLiveRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The artifact library (`/api/artifacts`, 0.9.0-rc1, upstream `api/server/routes/exhibits.js`).
 * Every route answers 404 unless `/api/config` serves `exhibitsEnabled: true`, and needs ARTIFACTS
 * USE. A refusal carries `{error: {code}}`.
 */
class ArtifactsApi(private val client: HttpClient) {
    suspend fun list(scope: String, query: String?, archived: Boolean, cursor: String?): LibraryArtifactList =
        client.get {
            url { appendPathSegments("api", "artifacts") }
            parameter("scope", scope)
            query?.takeIf { it.isNotBlank() }?.let { parameter("query", it) }
            if (archived) parameter("archived", "true")
            cursor?.let { parameter("cursor", it) }
        }.body()

    suspend fun get(artifactId: String): LibraryArtifactView = client.get { url { artifact(artifactId) } }.body()

    suspend fun update(artifactId: String, request: UpdateLibraryArtifactRequest): LibraryArtifact =
        client.patch {
            url { artifact(artifactId) }
            setBody(request)
        }.body()

    suspend fun delete(artifactId: String) {
        client.delete { url { artifact(artifactId) } }
    }

    /** Needs ARTIFACTS CREATE; 403 `artifact_limit` when the caller has as many as the server allows. */
    suspend fun copy(artifactId: String, request: CopyLibraryArtifactRequest): LibraryArtifactDetail =
        client.post {
            url { artifact(artifactId, "copy") }
            setBody(request)
        }.body()

    /** Archives for everyone, and stops the public link until [unarchive]. */
    suspend fun archive(artifactId: String): LibraryArtifact =
        client.post { url { artifact(artifactId, "archive") } }.body()

    suspend fun unarchive(artifactId: String): LibraryArtifact =
        client.delete { url { artifact(artifactId, "archive") } }.body()

    suspend fun versions(artifactId: String, before: Int?): LibraryArtifactVersionList = client.get {
        url { artifact(artifactId, "versions") }
        before?.let { parameter("before", it) }
    }.body()

    suspend fun restore(artifactId: String, request: RestoreLibraryArtifactRequest): LibraryArtifactDetail =
        client.post {
            url { artifact(artifactId, "versions") }
            setBody(request)
        }.body()

    /** Answers once the version is built, which the server gives 30 seconds unless its admin changed that. */
    suspend fun publish(artifactId: String, request: PublishLibraryArtifactRequest): LibraryArtifactDetail =
        client.post {
            url { artifact(artifactId, "versions") }
            timeout { requestTimeoutMillis = PUBLISH_TIMEOUT_MS }
            setBody(request)
        }.body()

    /** The signed address that shows [version] (`live` for the newest) to this caller. */
    suspend fun view(artifactId: String, version: String): LibraryArtifactAddress =
        client.get { url { artifact(artifactId, "versions", version, "view") } }.body()

    /** Version [number] with the list of its files. */
    suspend fun version(artifactId: String, number: Int): LibraryArtifactDetail =
        client.get { url { artifact(artifactId, "versions", number.toString()) } }.body()

    /** Sets the note of version [number], or removes it when [label] is null; the server refuses a blank one. */
    suspend fun label(artifactId: String, number: Int, label: String?): LibraryArtifactVersion =
        client.patch {
            url { artifact(artifactId, "versions", number.toString()) }
            // The key must be there, and the shared `Json` would drop a null one.
            setBody(buildJsonObject { put("label", label) })
        }.body()

    /** A source file of [version] as it was saved. */
    suspend fun file(artifactId: String, version: Int, path: String): ByteArray {
        // An HTTP engine resolves "..", which would send the request to another route.
        require(path.split('/', '\\').none { it.isEmpty() || it == "." || it == ".." }) { "Not a path of a file" }
        return client.get { url { artifact(artifactId, "versions", version.toString(), "files", path) } }.body()
    }

    suspend fun report(artifactId: String, version: Int, body: JsonObject) {
        client.post {
            url { artifact(artifactId, "versions", version.toString(), "report") }
            setBody(body)
        }
    }

    suspend fun decline(artifactId: String, version: Int, body: DeclineArtifactDisplay) {
        client.post {
            url { artifact(artifactId, "versions", version.toString(), "report") }
            setBody(body)
        }
    }

    suspend fun link(artifactId: String): LibraryArtifactLinkState =
        client.get { url { artifact(artifactId, "link") } }.body()

    suspend fun saveLink(artifactId: String, request: SaveLibraryArtifactLinkRequest): LibraryArtifactLink =
        client.put {
            url { artifact(artifactId, "link") }
            setBody(saveLinkBody(request))
        }.body()

    /** What visitors of a public link to [version] (`live` for the newest) would not see in it (0.9.0-rc1). */
    suspend fun hiddenPlaces(artifactId: String, version: String): LibraryHiddenPlaces =
        client.get { url { artifact(artifactId, "versions", version, "embeds") } }.body()

    /** What the caller may see in the place of a page that holds [ticket] (0.9.0-rc1). */
    suspend fun openPlace(ticket: String): ArtifactPlace = client.post {
        url { appendPathSegments("api", "artifacts", "embeds") }
        setBody(OpenArtifactPlaceRequest(ticket))
    }.body()

    /** What the page of [version] wants to read as the caller; 403 `live_disabled` while live data is off (0.9.0-rc1). */
    suspend fun liveQuestion(artifactId: String, version: Int): LiveQuestion =
        client.get {
            url { artifact(artifactId, "versions", version.toString(), "consent") }
            waitForServers()
        }.body()

    /** 409 `live_changed` carries the question to look at instead. */
    suspend fun answerLiveQuestion(artifactId: String, version: Int, request: LiveConsentRequest): LiveQuestion =
        client.post {
            url { artifact(artifactId, "versions", version.toString(), "consent") }
            waitForServers()
            setBody(request)
        }.body()

    /** Works while live data is off. */
    suspend fun withdrawLiveConsent(artifactId: String, request: WithdrawLiveRequest): LiveWithdrawal =
        client.delete {
            url { artifact(artifactId, "consent") }
            setBody(request)
        }.body()

    /** The NDJSON lines of a page's calls, each as it arrives. */
    fun liveCalls(artifactId: String, version: Int, request: LiveCallsRequest): Flow<String> = flow {
        client.preparePost {
            url { artifact(artifactId, "versions", version.toString(), "calls") }
            waitForServers()
            setBody(request)
        }.execute { response ->
            val body = response.bodyAsChannel()
            while (true) {
                val line = body.readUTF8Line() ?: break
                if (line.isNotEmpty()) emit(line)
            }
        }
    }

    suspend fun withdrawLink(artifactId: String) {
        client.delete { url { artifact(artifactId, "link") } }
    }

    /**
     * For routes that first open the page's MCP servers: LibreChat gives up on a slow one by itself,
     * and the client's own limit would lose what the others answered.
     */
    private fun HttpRequestBuilder.waitForServers() = timeout { requestTimeoutMillis = Long.MAX_VALUE }

    private fun URLBuilder.artifact(artifactId: String, vararg rest: String) {
        appendPathSegments("api", "artifacts", artifactId, *rest)
    }

    private companion object {
        const val PUBLISH_TIMEOUT_MS = 90_000L
    }
}

/**
 * The strict link body: `seen` and `version` stay even when null, which the shared `Json` would drop,
 * and so does `days`, where null means no end and an absent one keeps it.
 */
internal fun saveLinkBody(request: SaveLibraryArtifactLinkRequest): JsonObject = buildJsonObject {
    put(
        "seen",
        request.seen?.let { buildJsonObject { put("linkId", it.linkId); put("revision", it.revision) } } ?: JsonNull,
    )
    put("version", request.version?.let(::JsonPrimitive) ?: JsonNull)
    request.end?.let { put("days", it.days?.let(::JsonPrimitive) ?: JsonNull) }
    if (request.replace) put("replace", true)
}
