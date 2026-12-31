package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.failureKind
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.exhibits.ArtifactPlace
import com.garfiec.librechat.core.model.exhibits.CopyLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.DeclineArtifactDisplay
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactDetail
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactError
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactErrorBody
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLink
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactLinkState
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactList
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersionList
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactView
import com.garfiec.librechat.core.model.exhibits.LibraryHiddenPlaces
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.model.exhibits.PublishLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.RestoreLibraryArtifactRequest
import com.garfiec.librechat.core.model.exhibits.SaveLibraryArtifactLinkRequest
import com.garfiec.librechat.core.model.exhibits.SeenLink
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.core.network.api.ArtifactsApi
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.concurrent.Volatile

data class ArtifactVersionRef(val artifactId: String, val version: Int)

/**
 * The artifact library (`/api/artifacts`, 0.9.0-rc1): the server's `exhibitsEnabled` and ARTIFACTS
 * USE. Also answers the run's `on_artifact_version` question: a version the library viewer shows
 * is answered by the viewer's own report, any other one is declined at once, so the agent's call
 * never waits for a display nobody sees.
 */
@Suppress("TooManyFunctions") // one per route of the library
interface ArtifactsRepository {
    /** Null while the config or role is unknown. */
    val available: Flow<Boolean?>

    /** Artifacts may have public links on this server. */
    val publicLinks: Flow<Boolean>

    /** Pages may read live data on this server. */
    val liveData: Flow<Boolean>

    /** Bytes one file of an artifact may hold on this server, or null when it doesn't say. */
    val fileSizeLimit: Flow<Long?>

    /**
     * Versions made in the editor or by a run whose stream is followed, for the screens showing the
     * artifact. One may be heard of twice, or be an older one that a call read.
     */
    val published: SharedFlow<ArtifactVersionRef>

    suspend fun list(scope: String, query: String?, archived: Boolean, cursor: String?): Result<LibraryArtifactList>
    suspend fun get(artifactId: String): Result<LibraryArtifactView>

    /**
     * Changes the title, the description or both. Finishes even when the caller is cancelled. A failure
     * isn't logged, as a conflict quotes them.
     */
    suspend fun update(artifactId: String, request: UpdateLibraryArtifactRequest): Result<LibraryArtifact>

    /** Sets the note of the version, or removes it when null. Finishes even when the caller is cancelled. */
    suspend fun setNote(ref: ArtifactVersionRef, note: String?): Result<LibraryArtifactVersion>

    /** Finishes even when the caller is cancelled. */
    suspend fun delete(artifactId: String): Result<Unit>

    /** Archives for everyone with access, or takes it back. Finishes even when the caller is cancelled. */
    suspend fun setArchived(artifactId: String, archived: Boolean): Result<LibraryArtifact>

    /**
     * A new artifact of the user's from [ref]; [title] null keeps the original's. [key] names the copy,
     * so that a repeat after a lost answer makes no second one. Finishes even when the caller is cancelled.
     */
    suspend fun copy(ref: ArtifactVersionRef, title: String?, key: String): Result<LibraryArtifactDetail>
    suspend fun versions(artifactId: String, before: Int?): Result<LibraryArtifactVersionList>

    /** A new live version with [from]'s files, made from live version [base]. */
    suspend fun restore(artifactId: String, base: Int, from: Int): Result<LibraryArtifactDetail>

    /**
     * A new live version with the files of [request]. Finishes even when the caller is cancelled. A
     * failure isn't logged, as a refused build quotes the files.
     */
    suspend fun publish(artifactId: String, request: PublishLibraryArtifactRequest): Result<LibraryArtifactDetail>

    fun announce(ref: ArtifactVersionRef)

    /** [ref] with the list of its files. */
    suspend fun version(ref: ArtifactVersionRef): Result<LibraryArtifactDetail>

    /** The bytes of the file of [ref] at [path]. A failure isn't logged, as its message names the file. */
    suspend fun file(ref: ArtifactVersionRef, path: String): Result<ByteArray>

    /** The signed address of [version], or of the newest when null. */
    suspend fun view(artifactId: String, version: Int?): Result<LibraryArtifactAddress>

    /** What the page found out when it displayed [ref], answering any run waiting on it. */
    suspend fun report(ref: ArtifactVersionRef, findings: JsonObject, renderId: String): Result<Unit>

    suspend fun link(artifactId: String): Result<LibraryArtifactLinkState>

    /** Makes the link, or changes [seen]; see [SaveLibraryArtifactLinkRequest]. */
    suspend fun saveLink(
        artifactId: String,
        seen: LibraryArtifactLink?,
        version: Int?,
        end: LibraryLinkEnd? = null,
        replace: Boolean = false,
    ): Result<LibraryArtifactLink>
    suspend fun withdrawLink(artifactId: String): Result<Unit>

    /** What visitors of a public link to [version] (the newest when null) would not see in it. */
    suspend fun hiddenPlaces(artifactId: String, version: Int?): Result<LibraryHiddenPlaces>

    /** What the user may see in the place of a page that holds [ticket]. */
    suspend fun openPlace(ticket: String): Result<ArtifactPlace>

    /** `<server>/share/artifact/<linkId>`, which opens without an account. */
    fun publicLinkUrl(linkId: String): String

    /** `<server>/a/<id>`, the artifact's page in the web client, with `?v=<version>` unless it is null. */
    fun webUrl(artifactId: String, version: Int?): String

    /** The version the library viewer shows now, or null. With [follows] it moves on to each newer one. */
    fun setShown(ref: ArtifactVersionRef?, follows: Boolean = false)

    /** Answers a run's question about a version: declined unless the viewer shows it, or is about to. */
    fun answerDisplay(event: StreamEvent.ArtifactVersion)
}

class ArtifactsRepositoryImpl(
    private val api: ArtifactsApi,
    private val serverUrlProvider: ServerUrlProvider,
    configRepository: ConfigRepository,
    roleRepository: RoleRepository,
    private val scope: CoroutineScope,
) : ArtifactsRepository {
    @Volatile
    private var shown: Shown? = null

    private class Shown(val ref: ArtifactVersionRef, val follows: Boolean)

    override val available: Flow<Boolean?> =
        combine(configRepository.startupConfig, roleRepository.userPermissions) { config, role ->
            when {
                config == null -> null
                config.exhibitsEnabled != true -> false
                role == null -> null
                else -> role.hasAccessOrPermissive(PermissionType.ARTIFACTS, Permission.USE)
            }
        }

    override val publicLinks: Flow<Boolean> = configRepository.startupConfig.map { it?.exhibitsPublicLinks == true }

    override val liveData: Flow<Boolean> = configRepository.startupConfig.map { it?.exhibitsLive != null }

    override val fileSizeLimit: Flow<Long?> = configRepository.startupConfig.map { it?.exhibitsFileSizeLimit }

    private val _published = MutableSharedFlow<ArtifactVersionRef>(extraBufferCapacity = 64)
    override val published: SharedFlow<ArtifactVersionRef> = _published.asSharedFlow()

    override suspend fun list(scope: String, query: String?, archived: Boolean, cursor: String?) =
        safeApiCall { api.list(scope, query, archived, cursor) }

    override suspend fun get(artifactId: String) = safeApiCall { api.get(artifactId) }

    override suspend fun update(artifactId: String, request: UpdateLibraryArtifactRequest) =
        scope.async { unloggedCall { api.update(artifactId, request) } }.await()

    override suspend fun setNote(ref: ArtifactVersionRef, note: String?) =
        scope.async { safeApiCall { api.label(ref.artifactId, ref.version, note) } }.await()

    override suspend fun delete(artifactId: String) = scope.async { safeApiCall { api.delete(artifactId) } }.await()

    override suspend fun setArchived(artifactId: String, archived: Boolean) = scope.async {
        safeApiCall { if (archived) api.archive(artifactId) else api.unarchive(artifactId) }
    }.await()

    override suspend fun copy(ref: ArtifactVersionRef, title: String?, key: String) = scope.async {
        safeApiCall { api.copy(ref.artifactId, CopyLibraryArtifactRequest(ref.version, title, key)) }
    }.await()

    override suspend fun versions(artifactId: String, before: Int?) = safeApiCall { api.versions(artifactId, before) }

    override suspend fun restore(artifactId: String, base: Int, from: Int) =
        safeApiCall { api.restore(artifactId, RestoreLibraryArtifactRequest(baseVersion = base, from = from)) }

    override suspend fun publish(artifactId: String, request: PublishLibraryArtifactRequest) =
        scope.async { unloggedCall { api.publish(artifactId, request) } }.await()

    override fun announce(ref: ArtifactVersionRef) {
        _published.tryEmit(ref)
    }

    override suspend fun version(ref: ArtifactVersionRef) = safeApiCall { api.version(ref.artifactId, ref.version) }

    override suspend fun file(ref: ArtifactVersionRef, path: String) =
        unloggedCall { api.file(ref.artifactId, ref.version, path) }

    override suspend fun view(artifactId: String, version: Int?) =
        safeApiCall { api.view(artifactId, version?.toString() ?: LIVE) }

    override suspend fun report(ref: ArtifactVersionRef, findings: JsonObject, renderId: String) = safeApiCall {
        api.report(ref.artifactId, ref.version, buildJsonObject {
            findings.forEach { (key, value) -> put(key, value) }
            put("renderId", JsonPrimitive(renderId))
        })
    }

    override suspend fun link(artifactId: String) = safeApiCall { api.link(artifactId) }

    override suspend fun saveLink(
        artifactId: String,
        seen: LibraryArtifactLink?,
        version: Int?,
        end: LibraryLinkEnd?,
        replace: Boolean,
    ) = safeApiCall {
        api.saveLink(
            artifactId,
            SaveLibraryArtifactLinkRequest(seen?.let { SeenLink(it.linkId, it.revision) }, version, end, replace),
        )
    }

    override suspend fun withdrawLink(artifactId: String) = safeApiCall { api.withdrawLink(artifactId) }

    override suspend fun hiddenPlaces(artifactId: String, version: Int?) =
        safeApiCall { api.hiddenPlaces(artifactId, version?.toString() ?: LIVE) }

    override suspend fun openPlace(ticket: String) = safeApiCall { api.openPlace(ticket) }

    override fun publicLinkUrl(linkId: String): String =
        "${cleanServerUrl(serverUrlProvider.getBaseUrl())}/share/artifact/$linkId"

    override fun webUrl(artifactId: String, version: Int?): String =
        "${cleanServerUrl(serverUrlProvider.getBaseUrl())}/a/$artifactId${version?.let { "?v=$it" }.orEmpty()}"

    override fun setShown(ref: ArtifactVersionRef?, follows: Boolean) {
        shown = ref?.let { Shown(it, follows) }
    }

    override fun answerDisplay(event: StreamEvent.ArtifactVersion) {
        val viewer = shown?.takeIf { it.ref.artifactId == event.artifactId }
        if (viewer != null) {
            val isNext = viewer.follows && !event.inspect && event.version > viewer.ref.version
            if (isNext || event.version == viewer.ref.version) return
        }
        scope.launch {
            safeApiCall {
                api.decline(event.artifactId, event.version, DeclineArtifactDisplay(renderId = event.ask, declined = true))
            }
        }
    }

    private suspend fun <T> unloggedCall(block: suspend () -> T): Result<T> =
        apiCallCatching<Result<T>>({ Result.Success(block()) }) { Result.Error(it, kind = it.failureKind()) }

    private companion object {
        const val LIVE = "live"
    }
}

private val errorJson = Json { ignoreUnknownKeys = true }

/** The `{error: {code}}` of a refused artifact request, or null. */
fun Result.Error.artifactErrorCode(): String? = artifactError()?.code

/** The `error` of a refused artifact request, or null. */
fun Result.Error.artifactError(): LibraryArtifactError? {
    val body = (exception as? ApiException)?.body ?: return null
    return runCatching { errorJson.decodeFromString(LibraryArtifactErrorBody.serializer(), body).error }.getOrNull()
}
