package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.marketplace.InstallListingRequest
import com.garfiec.librechat.core.model.marketplace.ListingDetail
import com.garfiec.librechat.core.model.marketplace.ListingInstall
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingPage
import com.garfiec.librechat.core.model.marketplace.MarketplaceErrorBody
import com.garfiec.librechat.core.model.marketplace.PromotedListings
import com.garfiec.librechat.core.model.marketplace.PublishListingRequest
import com.garfiec.librechat.core.model.marketplace.PublishListingResponse
import com.garfiec.librechat.core.model.marketplace.PublishPreview
import com.garfiec.librechat.core.model.marketplace.UninstallListingRequest
import com.garfiec.librechat.core.model.marketplace.UninstallListingResponse
import com.garfiec.librechat.core.model.marketplace.UpdateListingInstallRequest
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.canPublishToMarketplace
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.network.api.MarketplaceApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json

/** A browse request: [mine] lists the caller's own listings in any state. */
data class ListingQuery(
    val kind: ListingKind? = null,
    val query: String = "",
    val sort: String? = null,
    val mine: Boolean = false,
)

/**
 * Marketplace v2 (`/api/marketplace`). Network-direct, never cached: listings, installs and reviews
 * change on the server. Availability follows the web client: the startup `marketplaceV2` flag and
 * the role's MARKETPLACE USE; publishing also needs MARKETPLACE PUBLISH. Both read the role strictly.
 */
interface MarketplaceRepository {
    /**
     * Marketplace v2 is on for this user; false keeps the v1 agent marketplace. Null until it can be
     * told: the startup config, and with the flag on the role, not loaded yet.
     */
    val available: Flow<Boolean?>

    /** The user may publish (startup flag, MARKETPLACE USE and PUBLISH). */
    val canPublish: Flow<Boolean>

    suspend fun list(query: ListingQuery, cursor: String? = null): Result<ListingPage>
    suspend fun detail(slug: String): Result<ListingDetail>
    suspend fun promoted(): Result<PromotedListings>
    suspend fun install(listingId: String): Result<ListingInstall>
    suspend fun install(listingId: String, request: InstallListingRequest): Result<ListingInstall>
    suspend fun update(listingId: String, request: UpdateListingInstallRequest): Result<ListingInstall>
    suspend fun uninstall(listingId: String, request: UninstallListingRequest): Result<UninstallListingResponse>
    suspend fun preview(listingId: String?, request: PublishListingRequest): Result<PublishPreview>
    suspend fun publish(listingId: String?, request: PublishListingRequest): Result<PublishListingResponse>
    suspend fun unlist(listingId: String): Result<Unit>
    suspend fun relist(listingId: String): Result<Unit>
}

class MarketplaceRepositoryImpl(
    private val api: MarketplaceApi,
    configRepository: ConfigRepository,
    roleRepository: RoleRepository,
) : MarketplaceRepository {
    override val available: Flow<Boolean?> =
        combine(configRepository.startupConfig, roleRepository.userPermissions) { config, role ->
            when {
                config == null -> null
                config.marketplaceV2 != true -> false
                role == null -> null
                else -> role.hasAccessStrictOrDenied(PermissionType.MARKETPLACE, Permission.USE)
            }
        }.distinctUntilChanged()

    override val canPublish: Flow<Boolean> =
        combine(available, roleRepository.userPermissions) { on, role -> on == true && role.canPublishToMarketplace() }
            .distinctUntilChanged()

    override suspend fun list(query: ListingQuery, cursor: String?): Result<ListingPage> = safeApiCall {
        api.list(
            kind = query.kind?.wire,
            query = query.query.trim(),
            sort = query.sort,
            cursor = cursor,
            mine = query.mine,
        )
    }

    override suspend fun detail(slug: String): Result<ListingDetail> = safeApiCall { api.detail(slug) }

    override suspend fun promoted(): Result<PromotedListings> = safeApiCall { api.promoted() }

    override suspend fun install(listingId: String): Result<ListingInstall> = safeApiCall { api.install(listingId) }

    override suspend fun install(listingId: String, request: InstallListingRequest): Result<ListingInstall> =
        safeApiCall { api.install(listingId, request) }

    override suspend fun update(listingId: String, request: UpdateListingInstallRequest): Result<ListingInstall> =
        safeApiCall { api.update(listingId, request) }

    override suspend fun uninstall(
        listingId: String,
        request: UninstallListingRequest,
    ): Result<UninstallListingResponse> = safeApiCall { api.uninstall(listingId, request) }

    override suspend fun preview(listingId: String?, request: PublishListingRequest): Result<PublishPreview> =
        safeApiCall { api.preview(listingId, request) }

    override suspend fun publish(listingId: String?, request: PublishListingRequest): Result<PublishListingResponse> =
        safeApiCall { if (listingId == null) api.publish(request) else api.publishVersion(listingId, request) }

    override suspend fun unlist(listingId: String): Result<Unit> = safeApiCall { api.unlist(listingId) }

    override suspend fun relist(listingId: String): Result<Unit> = safeApiCall { api.relist(listingId) }
}

private val errorJson = Json { ignoreUnknownKeys = true }

/** The `{code, findings, listingId}` a marketplace route refused with, or null for any other failure. */
fun Result.Error.marketplaceError(): MarketplaceErrorBody? =
    (exception as? ApiException)?.body?.let { runCatching { errorJson.decodeFromString<MarketplaceErrorBody>(it) }.getOrNull() }

/** The HTTP status of a failed request, or null when none came back (a timeout, no network). */
fun Result.Error.httpStatus(): Int? = (exception as? ApiException)?.statusCode
