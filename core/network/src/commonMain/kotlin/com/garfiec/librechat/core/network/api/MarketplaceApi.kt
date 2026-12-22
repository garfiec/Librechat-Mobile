package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.marketplace.InstallListingRequest
import com.garfiec.librechat.core.model.marketplace.ListingDetail
import com.garfiec.librechat.core.model.marketplace.ListingInstall
import com.garfiec.librechat.core.model.marketplace.ListingPage
import com.garfiec.librechat.core.model.marketplace.PromotedListings
import com.garfiec.librechat.core.model.marketplace.PublishListingRequest
import com.garfiec.librechat.core.model.marketplace.PublishListingResponse
import com.garfiec.librechat.core.model.marketplace.PublishPreview
import com.garfiec.librechat.core.model.marketplace.UninstallListingRequest
import com.garfiec.librechat.core.model.marketplace.UninstallListingResponse
import com.garfiec.librechat.core.model.marketplace.UpdateListingInstallRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.appendPathSegments

/**
 * Marketplace v2 (`/api/marketplace`, 0.8.10-rc1, upstream `packages/api/src/marketplace`). Every
 * route answers 404 unless `/api/config` serves `marketplaceV2: true`, and needs MARKETPLACE USE.
 * Bodies are not `arg`-wrapped. A refusal carries `{code, findings?, listingId?}`.
 */
class MarketplaceApi(private val client: HttpClient) {
    /** `GET /listings`: `q` orders by relevance; `mine` lists the caller's own in any state. */
    @Suppress("LongParameterList")
    suspend fun list(
        kind: String? = null,
        query: String? = null,
        sort: String? = null,
        cursor: String? = null,
        mine: Boolean = false,
        shared: Boolean = false,
    ): ListingPage = client.get {
        url { appendPathSegments("api", "marketplace", "listings") }
        kind?.let { parameter("kind", it) }
        query?.takeIf { it.isNotBlank() }?.let { parameter("q", it) }
        sort?.let { parameter("sort", it) }
        cursor?.let { parameter("cursor", it) }
        if (mine) parameter("mine", "true")
        if (shared) parameter("shared", "true")
    }.body()

    suspend fun detail(slug: String): ListingDetail =
        client.get { url { appendPathSegments("api", "marketplace", "listings", slug) } }.body()

    suspend fun promoted(): PromotedListings =
        client.get { url { appendPathSegments("api", "marketplace", "promoted") } }.body()

    suspend fun install(listingId: String): ListingInstall =
        client.get { url { installPath(listingId) } }.body()

    suspend fun install(listingId: String, request: InstallListingRequest): ListingInstall =
        client.post {
            url { installPath(listingId) }
            setBody(request)
        }.body()

    suspend fun update(listingId: String, request: UpdateListingInstallRequest): ListingInstall =
        client.post {
            url { appendPathSegments("api", "marketplace", "listings", listingId, "install", "update") }
            setBody(request)
        }.body()

    suspend fun uninstall(listingId: String, request: UninstallListingRequest): UninstallListingResponse =
        client.delete {
            url { installPath(listingId) }
            setBody(request)
        }.body()

    /** `POST /listings` (201): the first version of a listing for a source. */
    suspend fun publish(request: PublishListingRequest): PublishListingResponse =
        client.post {
            url { appendPathSegments("api", "marketplace", "listings") }
            setBody(request.copy(dryRun = null))
        }.body()

    /** `POST /listings/:id/versions` (201): a new version of a listing the caller owns. */
    suspend fun publishVersion(listingId: String, request: PublishListingRequest): PublishListingResponse =
        client.post {
            url { appendPathSegments("api", "marketplace", "listings", listingId, "versions") }
            setBody(request.copy(source = null, dryRun = null))
        }.body()

    /** The same routes with `dryRun: true`: what would be published, stored nowhere. */
    suspend fun preview(listingId: String?, request: PublishListingRequest): PublishPreview =
        client.post {
            url {
                if (listingId == null) {
                    appendPathSegments("api", "marketplace", "listings")
                } else {
                    appendPathSegments("api", "marketplace", "listings", listingId, "versions")
                }
            }
            setBody(request.copy(source = request.source.takeIf { listingId == null }, dryRun = true))
        }.body()

    /** `POST /listings/:id/unlist`: the owner takes a listing out of browse; installs keep working. */
    suspend fun unlist(listingId: String) {
        client.post { url { appendPathSegments("api", "marketplace", "listings", listingId, "unlist") } }
    }

    /** `POST /listings/:id/relist`: needs MARKETPLACE PUBLISH; cannot undo a moderator's unlist. */
    suspend fun relist(listingId: String) {
        client.post { url { appendPathSegments("api", "marketplace", "listings", listingId, "relist") } }
    }

    private fun io.ktor.http.URLBuilder.installPath(listingId: String) {
        appendPathSegments("api", "marketplace", "listings", listingId, "install")
    }
}
