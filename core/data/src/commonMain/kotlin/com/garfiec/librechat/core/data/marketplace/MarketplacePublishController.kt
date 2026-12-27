package com.garfiec.librechat.core.data.marketplace

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.PermissionsRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.marketplaceError
import com.garfiec.librechat.core.model.AccessRoleIds
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.UpdateResourcePermissionsRequest
import com.garfiec.librechat.core.model.marketplace.ListingAudience
import com.garfiec.librechat.core.model.marketplace.ListingCard
import com.garfiec.librechat.core.model.marketplace.ListingCardInput
import com.garfiec.librechat.core.model.marketplace.ListingErrorCode
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingSource
import com.garfiec.librechat.core.model.marketplace.ListingState
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishError
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishState
import com.garfiec.librechat.core.model.marketplace.PublishDraft
import com.garfiec.librechat.core.model.marketplace.PublishListingRequest
import com.garfiec.librechat.core.model.marketplace.PublishListingResponse
import com.garfiec.librechat.core.model.marketplace.PublishOutcome
import com.garfiec.librechat.core.model.marketplace.PublishSharing
import com.garfiec.librechat.core.model.marketplace.PublishStep
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MarketplacePublishControllerFactory(
    private val marketplaceRepository: MarketplaceRepository,
    private val permissionsRepository: PermissionsRepository,
    private val roleRepository: RoleRepository,
) {
    fun create(scope: CoroutineScope): MarketplacePublishController =
        MarketplacePublishController(marketplaceRepository, permissionsRepository, roleRepository, scope)
}

/**
 * The "Publish to Marketplace" flow of one prompt, skill, MCP server or agent, as the web client's
 * publish dialog runs it: card details, a dry run (capabilities and scan warnings, which must be
 * acknowledged), then who may find it, then the publish. A source that already has a listing
 * (`LISTING_ALREADY_LISTED`) publishes a new version of it instead, keeping the stored card except
 * for the fields the author changes.
 *
 * A server whose preview carries `published` takes the audience with the publish, and shares the
 * listing itself when the version is approved. On an older one sharing with everyone is a separate
 * ACL write, made only once the listing is published.
 *
 * [available] is whether the entry is offered: Marketplace v2 with MARKETPLACE PUBLISH, and SHARE on
 * the source. Results that land after the sheet closed or moved to another source are dropped.
 */
class MarketplacePublishController(
    private val repository: MarketplaceRepository,
    private val permissionsRepository: PermissionsRepository,
    private val roleRepository: RoleRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<MarketplacePublishState>(MarketplacePublishState.Hidden)
    val state: StateFlow<MarketplacePublishState> = _state.asStateFlow()

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private var source: Pair<ListingKind, String>? = null
    private var listingId: String? = null
    private var prefill = PublishDraft()

    /**
     * An existing listing's stored category and tags, read from its first version preview. Null in
     * [Stored] marks a field the author had typed before that preview: its stored value is unknown,
     * so it is always sent as typed.
     */
    private var stored: Stored? = null
    private var generation = 0L
    private var bindJob: Job? = null
    private var previewJob: Job? = null

    /** Points the entry at a source; [available] follows. */
    fun bind(kind: ListingKind, sourceId: String?) {
        bindJob?.cancel()
        _available.value = false
        if (sourceId.isNullOrBlank()) return
        bindJob = scope.launch {
            if (repository.available.first { it != null } != true || !repository.canPublish.first()) return@launch
            val bits = permissionsRepository.getEffectivePermissions(kind.sourceType, sourceId)
            _available.value = bits is Result.Success && PermissionBits.has(bits.data, PermissionBits.SHARE)
        }
    }

    fun open(kind: ListingKind, sourceId: String, name: String, summary: String = "") {
        generation++
        previewJob?.cancel()
        source = kind to sourceId
        listingId = null
        stored = null
        prefill = PublishDraft(name = name.take(MAX_NAME), summary = summary.take(MAX_SUMMARY))
        val everyone = roleRepository.userPermissions.value.hasAccessStrictOrDenied(kind.permissionType, Permission.SHARE_PUBLIC)
        _state.value = MarketplacePublishState.Open(
            kind = kind,
            step = PublishStep.DETAILS,
            draft = prefill,
            canShareEveryone = everyone,
        )
    }

    fun close() {
        generation++
        previewJob?.cancel()
        _state.value = MarketplacePublishState.Hidden
    }

    fun updateDraft(draft: PublishDraft) {
        val open = current() ?: return
        val changelogChanged = draft.changelog != open.draft.changelog
        _state.value = open.copy(draft = draft)
        // The preview digest covers the changelog: an edit on the review step previews again.
        if (changelogChanged && open.step == PublishStep.REVIEW) {
            _state.update { (it as? MarketplacePublishState.Open)?.copy(preview = null) ?: it }
            schedulePreview(PREVIEW_DEBOUNCE_MS)
        }
    }

    fun setAcknowledged(value: Boolean) = edit { copy(acknowledged = value) }

    fun setEveryone(value: Boolean) = edit { copy(everyone = value && canShareEveryone) }

    /** The step's primary action: preview, go to the audience, or publish. */
    fun next() {
        val open = current() ?: return
        if (!open.canContinue) return
        when (open.step) {
            PublishStep.DETAILS -> {
                _state.value = open.copy(step = PublishStep.REVIEW, error = null)
                schedulePreview(0)
            }
            PublishStep.REVIEW -> if (open.reviewPublishes) publish() else _state.value = open.copy(step = PublishStep.AUDIENCE)
            PublishStep.AUDIENCE -> publish()
            PublishStep.DONE -> Unit
        }
    }

    fun back() {
        val open = current() ?: return
        generation++
        previewJob?.cancel()
        _state.value = when (open.step) {
            PublishStep.AUDIENCE -> open.copy(step = PublishStep.REVIEW, error = null)
            PublishStep.REVIEW -> open.copy(step = PublishStep.DETAILS, previewLoading = false, error = null)
            else -> open
        }
    }

    fun retryPreview() {
        if (current()?.step == PublishStep.REVIEW) schedulePreview(0)
    }

    private fun schedulePreview(delayMs: Long) {
        previewJob?.cancel()
        val gen = ++generation
        edit { copy(preview = null, previewLoading = true, previewError = null, findings = emptyList(), acknowledged = false) }
        previewJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            runPreview(gen)
        }
    }

    private suspend fun runPreview(gen: Long) {
        val open = current() ?: return
        val existing = listingId
        val sent = request(open, existing)
        val result = repository.preview(existing, sent)
        if (gen != generation) return
        when (result) {
            is Result.Success -> {
                val preview = result.data
                var draft = current()?.draft ?: return
                if (existing != null && stored == null) {
                    val held = preview.card.storedFor(sent.card)
                    stored = held
                    draft = draft.copy(category = held.category ?: draft.category, tags = held.tags ?: draft.tags)
                }
                edit {
                    copy(
                        preview = preview,
                        previewLoading = false,
                        draft = draft,
                        choosesAudience = preview.published?.not() ?: !versionMode,
                    )
                }
            }
            is Result.Error -> {
                val body = result.marketplaceError()
                if (body?.code == ListingErrorCode.ALREADY_LISTED && body.listingId != null && existing == null) {
                    listingId = body.listingId
                    edit { copy(versionMode = true, everyone = false) }
                    runPreview(gen)
                    return
                }
                edit {
                    copy(
                        previewLoading = false,
                        previewError = MarketplacePublishError.fromCode(body?.code),
                        findings = body?.findings.orEmpty(),
                    )
                }
            }
            Result.Loading -> Unit
        }
    }

    private fun publish() {
        val open = current() ?: return
        val gen = generation
        val existing = listingId
        _state.value = open.copy(busy = true, error = null)
        scope.launch {
            val body = request(open, existing).copy(previewDigest = open.preview?.digest, audience = open.audience())
            val result = repository.publish(existing, body)
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> onPublished(result.data, gen)
                is Result.Error -> onPublishFailed(result)
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun onPublished(response: PublishListingResponse, gen: Long) {
        val open = current() ?: return
        val approved = response.reviewState == REVIEW_APPROVED
        val outcome = when {
            approved && !open.choosesAudience -> PublishOutcome.VERSION_PUBLISHED
            !approved && open.versionMode -> PublishOutcome.VERSION_PENDING
            !approved -> PublishOutcome.PENDING_REVIEW
            open.everyone -> PublishOutcome.PUBLISHED
            else -> PublishOutcome.PUBLISHED_PRIVATE
        }
        val wantsEveryone = open.choosesAudience && open.everyone
        val live = response.listingState == ListingState.PUBLISHED
        val serverShares = open.audience() != null
        val share = wantsEveryone && live && !serverShares
        _state.value = open.copy(
            step = PublishStep.DONE,
            busy = false,
            outcome = outcome,
            sharing = when {
                share -> PublishSharing.PENDING
                !serverShares || !wantsEveryone -> PublishSharing.NONE
                live && response.shared != null -> if (response.shared == true) PublishSharing.APPLIED else PublishSharing.FAILED
                !approved -> PublishSharing.AFTER_APPROVAL
                else -> PublishSharing.NONE
            },
        )
        if (!share) return
        val shared = permissionsRepository.updateResourcePermissions(
            ResourceType.LISTING,
            response.listingId,
            UpdateResourcePermissionsRequest(public = true, publicAccessRoleId = AccessRoleIds.LISTING_VIEWER),
        )
        if (gen != generation) return
        edit { copy(sharing = if (shared is Result.Success) PublishSharing.APPLIED else PublishSharing.FAILED) }
    }

    private fun onPublishFailed(result: Result.Error) {
        val body = result.marketplaceError()
        when (body?.code) {
            ListingErrorCode.WARNINGS_UNACKNOWLEDGED -> edit {
                copy(
                    busy = false,
                    step = PublishStep.REVIEW,
                    acknowledged = false,
                    preview = preview?.copy(warnings = body.findings),
                )
            }
            ListingErrorCode.PREVIEW_CHANGED -> {
                edit { copy(busy = false, step = PublishStep.REVIEW, error = MarketplacePublishError.PREVIEW_CHANGED) }
                schedulePreview(0)
            }
            ListingErrorCode.ALREADY_LISTED -> if (body.listingId != null && listingId == null) {
                listingId = body.listingId
                edit { copy(busy = false, versionMode = true, everyone = false, step = PublishStep.REVIEW) }
                schedulePreview(0)
            } else {
                edit { copy(busy = false, error = MarketplacePublishError.GENERIC) }
            }
            else -> edit {
                copy(busy = false, error = MarketplacePublishError.fromCode(body?.code), findings = body?.findings.orEmpty())
            }
        }
    }

    /**
     * The card a request sends. A first publish sends what is filled in. A new version leaves out
     * an untouched prefilled name or summary and an unchanged stored category or tags, so they can't
     * overwrite the stored card; a changed field is sent as typed, so clearing it clears it.
     */
    private fun request(open: MarketplacePublishState.Open, existing: String?): PublishListingRequest {
        val draft = open.draft
        val known = stored
        val card = if (existing == null) {
            ListingCardInput(
                name = draft.name.trim().ifEmpty { null },
                summary = draft.summary.trim().ifEmpty { null },
                category = draft.category.trim().ifEmpty { null },
                tags = draft.tagList.ifEmpty { null },
            )
        } else {
            val category = draft.category.trim()
            ListingCardInput(
                name = draft.name.takeIf { it != prefill.name }?.trim(),
                summary = draft.summary.takeIf { it != prefill.summary }?.trim(),
                category = when {
                    known == null -> category.ifEmpty { null }
                    known.category != null && category == known.category -> null
                    else -> category
                },
                tags = when {
                    known == null -> draft.tagList.ifEmpty { null }
                    known.tags != null && draft.tagList.joinToString(", ") == known.tags -> null
                    else -> draft.tagList
                },
            )
        }
        val (kind, id) = source ?: (open.kind to "")
        return PublishListingRequest(
            source = if (existing == null) ListingSource(kind.sourceType, id) else null,
            card = card,
            changelog = draft.changelog.trim().ifEmpty { null },
            acknowledgeWarnings = if (open.acknowledged) true else null,
        )
    }

    /** What the publish sends as its audience; null once the listing's own sharing decides, or on a server that shares separately. */
    private fun MarketplacePublishState.Open.audience(): String? = when {
        preview?.published != false -> null
        everyone -> ListingAudience.TENANT
        else -> ListingAudience.PRIVATE
    }

    private fun current(): MarketplacePublishState.Open? = _state.value as? MarketplacePublishState.Open

    private inline fun edit(block: MarketplacePublishState.Open.() -> MarketplacePublishState.Open) {
        _state.update { (it as? MarketplacePublishState.Open)?.block() ?: it }
    }

    private data class Stored(val category: String?, val tags: String?)

    /** Only a field the preview did not send shows the stored value; a sent one keeps the author's edit. */
    private fun ListingCard.storedFor(sent: ListingCardInput?): Stored = Stored(
        category = if (sent?.category == null) category else null,
        tags = if (sent?.tags == null) tags.joinToString(", ") else null,
    )

    private companion object {
        const val MAX_NAME = 128
        const val MAX_SUMMARY = 512
        const val PREVIEW_DEBOUNCE_MS = 400L
        const val REVIEW_APPROVED = "approved"
    }
}
