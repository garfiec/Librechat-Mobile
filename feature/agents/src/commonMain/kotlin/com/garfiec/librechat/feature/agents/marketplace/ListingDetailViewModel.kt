package com.garfiec.librechat.feature.agents.marketplace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.repository.httpStatus
import com.garfiec.librechat.core.data.repository.marketplaceError
import com.garfiec.librechat.core.model.marketplace.InstallListingRequest
import com.garfiec.librechat.core.model.marketplace.InstallState
import com.garfiec.librechat.core.model.marketplace.ListingDetail
import com.garfiec.librechat.core.model.marketplace.ListingErrorCode
import com.garfiec.librechat.core.model.marketplace.ListingInstall
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingState
import com.garfiec.librechat.core.model.marketplace.RequirementState
import com.garfiec.librechat.core.model.marketplace.UninstallListingRequest
import com.garfiec.librechat.core.model.marketplace.UpdateListingInstallRequest
import com.garfiec.librechat.feature.agents.util.ProfileNameReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * One Marketplace v2 listing (`GET /listings/:slug`) and the caller's install of it, with install,
 * update and uninstall as the web client's install dialog runs them: each dependency is applied at
 * the version the server listed it at, and an install sends an idempotency key that a retry after a
 * timeout or a 5xx keeps, so the server installs once. A pending install is followed every 2 s for
 * up to a minute; after that it keeps going on the server and "Check status" reads it again. The
 * owner can unlist and relist a listing; relisting needs MARKETPLACE PUBLISH and cannot undo a
 * moderator's unlist.
 */
@OptIn(ExperimentalUuidApi::class)
class ListingDetailViewModel(
    private val repository: MarketplaceRepository,
    userRepository: UserRepository,
    private val slug: String,
    private val newKey: () -> String = { Uuid.random().toString() },
) : ViewModel() {
    private val profileName = ProfileNameReader(userRepository)
    private val _uiState = MutableStateFlow(ListingDetailUiState())
    val uiState: StateFlow<ListingDetailUiState> = _uiState.asStateFlow()

    private var detail: ListingDetail? = null
    private var install: ListingInstall? = null
    private var idempotencyKey = newKey()
    private var pollJob: Job? = null

    init {
        load()
    }

    fun retry() = load()

    fun confirm(which: ListingConfirm) = _uiState.update { it.copy(confirm = which, deleteCopy = false, error = null) }

    fun dismissConfirm() = _uiState.update { it.copy(confirm = null) }

    fun setDeleteCopy(value: Boolean) = _uiState.update { it.copy(deleteCopy = value) }

    fun noticeShown() = _uiState.update { it.copy(notice = null) }

    /** Runs the confirmed action. */
    fun run() {
        val which = _uiState.value.confirm ?: return
        val listing = detail?.listing ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(confirm = null, busy = true, error = null) }
        viewModelScope.launch {
            when (which) {
                ListingConfirm.INSTALL -> applyInstall(
                    repository.install(
                        listing.id,
                        InstallListingRequest(idempotencyKey, detail?.version?.id, dependencies()),
                    ),
                    keyed = true,
                )
                ListingConfirm.UPDATE -> applyInstall(
                    repository.update(listing.id, UpdateListingInstallRequest(detail?.version?.id, dependencies())),
                    keyed = false,
                )
                ListingConfirm.UNINSTALL -> uninstall(listing.id)
                ListingConfirm.UNLIST -> ownerAction(repository.unlist(listing.id), ListingNotice.UNLISTED)
            }
        }
    }

    fun relist() {
        val listing = detail?.listing ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch { ownerAction(repository.relist(listing.id), ListingNotice.RELISTED) }
    }

    /** Reads the install again, after the wait gave up on a pending one. */
    fun checkStatus() {
        val listing = detail?.listing ?: return
        viewModelScope.launch {
            val result = repository.install(listing.id)
            if (result is Result.Success) setInstall(result.data, slow = result.data.state == InstallState.PENDING)
        }
    }

    private fun load() {
        _uiState.update { it.copy(loading = true, failed = false, notFound = false) }
        viewModelScope.launch {
            when (val result = repository.detail(slug)) {
                is Result.Success -> {
                    detail = result.data
                    val name = profileName.nameFor(listOf(result.data.listing.card.summary))
                    _uiState.update { it.withDetail(result.data, name).copy(loading = false) }
                    val status = repository.install(result.data.listing.id)
                    if (status is Result.Success) {
                        setInstall(status.data, slow = false)
                        if (status.data.state == InstallState.PENDING) follow(result.data.listing.id)
                    }
                }
                is Result.Error -> _uiState.update {
                    it.copy(loading = false, failed = true, notFound = result.httpStatus() == HTTP_NOT_FOUND)
                }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun applyInstall(result: Result<ListingInstall>, keyed: Boolean) {
        val listing = detail?.listing ?: return
        when (result) {
            is Result.Success -> {
                if (keyed) idempotencyKey = newKey()
                setInstall(result.data, slow = false)
                _uiState.update {
                    it.copy(busy = false, error = if (result.data.state == InstallState.FAILED) ListingActionError.SERVER else null)
                }
                if (result.data.state == InstallState.PENDING) follow(listing.id)
            }
            is Result.Error -> {
                val status = result.httpStatus()
                // A refusal is final; a timeout or a 5xx may have been accepted, so a retry keeps the key.
                if (keyed && status != null && status < HTTP_SERVER_ERROR) idempotencyKey = newKey()
                val code = result.marketplaceError()?.code
                _uiState.update { it.copy(busy = false, error = actionError(code)) }
                if (code == ListingErrorCode.VERSION_CHANGED) load()
            }
            Result.Loading -> Unit
        }
    }

    private suspend fun uninstall(listingId: String) {
        val asked = _uiState.value.keepsCopy && _uiState.value.deleteCopy
        val result = repository.uninstall(listingId, UninstallListingRequest(deleteCopy = asked, targetId = install?.targetId))
        when (result) {
            is Result.Success -> {
                pollJob?.cancel()
                val notice = if (asked && result.data.copy == COPY_KEPT) ListingNotice.COPY_KEPT else ListingNotice.UNINSTALLED
                setInstall(ListingInstall(installed = false, requirements = install?.requirements.orEmpty()), slow = false)
                _uiState.update { it.copy(busy = false, notice = notice) }
            }
            is Result.Error -> _uiState.update { it.copy(busy = false, error = actionError(result.marketplaceError()?.code)) }
            Result.Loading -> Unit
        }
    }

    private fun ownerAction(result: Result<Unit>, notice: ListingNotice) {
        when (result) {
            is Result.Success -> {
                _uiState.update { it.copy(busy = false, notice = notice) }
                load()
            }
            is Result.Error -> _uiState.update { it.copy(busy = false, error = actionError(result.marketplaceError()?.code)) }
            Result.Loading -> Unit
        }
    }

    /** Polls a pending install until it settles or the wait gives up. */
    private fun follow(listingId: String) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            repeat(POLL_ATTEMPTS) {
                delay(POLL_MS)
                val result = repository.install(listingId)
                if (result is Result.Success) {
                    setInstall(result.data, slow = false)
                    if (result.data.state != InstallState.PENDING) {
                        if (result.data.state == InstallState.FAILED) {
                            _uiState.update { it.copy(error = ListingActionError.SERVER) }
                        }
                        return@launch
                    }
                }
            }
            _uiState.update { it.copy(install = it.install.copy(slow = true)) }
        }
    }

    private fun setInstall(value: ListingInstall, slow: Boolean) {
        install = value
        _uiState.update {
            it.copy(
                install = InstallView(
                    installed = value.installed,
                    state = value.state,
                    version = value.version,
                    updateAvailable = value.updateAvailable,
                    slow = slow,
                ),
                requirements = value.requirements.map { req ->
                    RequirementRow(name = req.name ?: req.listingId, minVersion = req.minVersion, state = req.state)
                },
                blocked = value.requirements.any { req -> req.state == RequirementState.UNAVAILABLE },
            )
        }
    }

    /** Each dependency at the version the server listed it at. */
    private fun dependencies(): Map<String, String>? =
        install?.requirements.orEmpty().mapNotNull { req -> req.versionId?.let { req.listingId to it } }.toMap().ifEmpty { null }

    private suspend fun ListingDetailUiState.withDetail(detail: ListingDetail, profileName: String?): ListingDetailUiState {
        val listing = detail.listing
        val canPublish = repository.canPublish.first()
        return copy(
            name = listing.card.name,
            summary = listing.summaryFor(profileName),
            kind = listing.listingKind,
            author = listing.author?.name,
            installs = listing.installs,
            category = listing.card.category,
            tags = listing.card.tags,
            state = listing.state,
            mine = listing.mine,
            version = detail.version?.version,
            capabilities = detail.version?.capabilities.orEmpty(),
            versions = detail.versions.map { VersionRow(it.version, it.changelog, it.createdAt) },
            removalReason = detail.removal?.reason,
            canRelist = listing.mine && listing.state == ListingState.UNLISTED &&
                detail.unlistedByModerator != true && canPublish,
            keepsCopy = listing.listingKind != ListingKind.MCP_SERVER,
        )
    }

    private companion object {
        const val POLL_MS = 2_000L
        const val POLL_ATTEMPTS = 30
        const val HTTP_NOT_FOUND = 404
        const val HTTP_SERVER_ERROR = 500
        const val COPY_KEPT = "kept"

        fun actionError(code: String?): ListingActionError = when (code) {
            ListingErrorCode.INSTALL_CONFLICT -> ListingActionError.CONFLICT
            ListingErrorCode.DEPENDENCY_MISSING -> ListingActionError.DEPENDENCY
            ListingErrorCode.NAME_CONFLICT -> ListingActionError.NAME_CONFLICT
            ListingErrorCode.VERSION_CHANGED -> ListingActionError.VERSION_CHANGED
            ListingErrorCode.FORBIDDEN -> ListingActionError.FORBIDDEN
            ListingErrorCode.NOT_PUBLISHED -> ListingActionError.NOT_PUBLISHED
            ListingErrorCode.REMOVED -> ListingActionError.REMOVED
            ListingErrorCode.DISABLED, ListingErrorCode.KIND_DISABLED -> ListingActionError.DISABLED
            ListingErrorCode.SERVER_UNAVAILABLE -> ListingActionError.SERVER
            else -> ListingActionError.GENERIC
        }
    }
}
