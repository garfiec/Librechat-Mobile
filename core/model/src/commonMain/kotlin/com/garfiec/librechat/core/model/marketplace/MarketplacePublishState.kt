package com.garfiec.librechat.core.model.marketplace

/** The publish sheet's steps: the card, the dry run, who may find it, and the result. */
enum class PublishStep { DETAILS, REVIEW, AUDIENCE, DONE }

/** Why a preview or a publish was refused, by the server's stable code. */
enum class MarketplacePublishError {
    GENERIC,
    SECRET,
    BLOCKED,
    LIMIT,
    NAME_RESERVED,
    KIND_DISABLED,
    SOURCE_UNAVAILABLE,
    NO_ACCESS,
    PREVIEW_CHANGED,
    SERVER_CHECK,
    ;

    companion object {
        fun fromCode(code: String?): MarketplacePublishError = when (code) {
            ListingErrorCode.SECRET_DETECTED -> SECRET
            ListingErrorCode.CONTENT_BLOCKED -> BLOCKED
            ListingErrorCode.LIMIT_REACHED -> LIMIT
            ListingErrorCode.NAME_RESERVED -> NAME_RESERVED
            ListingErrorCode.KIND_DISABLED -> KIND_DISABLED
            ListingErrorCode.SOURCE_UNAVAILABLE -> SOURCE_UNAVAILABLE
            ListingErrorCode.FORBIDDEN -> NO_ACCESS
            ListingErrorCode.PREVIEW_CHANGED -> PREVIEW_CHANGED
            ListingErrorCode.SERVER_UNAVAILABLE -> SERVER_CHECK
            else -> GENERIC
        }
    }
}

/** What a finished publish did. */
enum class PublishOutcome { PENDING_REVIEW, PUBLISHED, PUBLISHED_PRIVATE, VERSION_PUBLISHED, VERSION_PENDING }

/** Sharing a listing with everyone. [AFTER_APPROVAL]: the server does it once a moderator approves. */
enum class PublishSharing { NONE, PENDING, APPLIED, FAILED, AFTER_APPROVAL }

data class PublishDraft(
    val name: String = "",
    val summary: String = "",
    val category: String = "",
    val tags: String = "",
    val changelog: String = "",
) {
    /** Comma-separated, as the web client takes them; at most 10 tags of 32 characters. */
    val tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val tagsInvalid: Boolean get() = tagList.size > MAX_TAGS || tagList.any { it.length > MAX_TAG }
    val nameInvalid: Boolean get() = name.isBlank()

    private companion object {
        const val MAX_TAGS = 10
        const val MAX_TAG = 32
    }
}

/** What the `:core:ui` publish sheet renders. */
sealed interface MarketplacePublishState {
    data object Hidden : MarketplacePublishState

    data class Open(
        val kind: ListingKind,
        val step: PublishStep,
        val draft: PublishDraft,
        /** A listing for this source exists: this publishes a new version of it. */
        val versionMode: Boolean = false,
        val preview: PublishPreview? = null,
        val previewLoading: Boolean = false,
        val previewError: MarketplacePublishError? = null,
        val findings: List<ListingScanFinding> = emptyList(),
        val acknowledged: Boolean = false,
        /**
         * Whether this publish decides who finds the listing, as the last preview said: a first
         * publish, and on a server that says so any version until one is approved.
         */
        val choosesAudience: Boolean = true,
        /** The role may offer a listing of this kind to everyone (the kind's SHARE_PUBLIC). */
        val canShareEveryone: Boolean = false,
        val everyone: Boolean = false,
        val busy: Boolean = false,
        val error: MarketplacePublishError? = null,
        val outcome: PublishOutcome? = null,
        val sharing: PublishSharing = PublishSharing.NONE,
    ) : MarketplacePublishState {
        val warned: Boolean get() = preview?.warnings?.isNotEmpty() == true

        /** Whether the step's primary action can run. */
        val canContinue: Boolean get() = !busy && when (step) {
            PublishStep.DETAILS -> !draft.nameInvalid && !draft.tagsInvalid
            PublishStep.REVIEW -> preview != null && (!warned || acknowledged)
            PublishStep.AUDIENCE -> true
            PublishStep.DONE -> false
        }

        /** The review step publishes when no audience step follows it. */
        val reviewPublishes: Boolean get() = !choosesAudience || !canShareEveryone
    }
}
