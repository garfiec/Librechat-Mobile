package com.garfiec.librechat.core.ui.components.marketplace

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingPreviewFile
import com.garfiec.librechat.core.model.marketplace.ListingScanFinding
import com.garfiec.librechat.core.model.marketplace.MarketplacePublishState
import com.garfiec.librechat.core.model.marketplace.PublishDraft
import com.garfiec.librechat.core.model.marketplace.PublishOutcome
import com.garfiec.librechat.core.model.marketplace.PublishPreview
import com.garfiec.librechat.core.model.marketplace.PublishSharing
import com.garfiec.librechat.core.model.marketplace.PublishStep
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.components.AdaptiveSheetSurface
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val details = MarketplacePublishState.Open(
    kind = ListingKind.SKILL,
    step = PublishStep.DETAILS,
    draft = PublishDraft(name = "Quarterly report writer", summary = "Drafts a quarterly report from notes", tags = "writing, finance"),
    canShareEveryone = true,
)

private val review = details.copy(
    step = PublishStep.REVIEW,
    preview = PublishPreview(
        digest = "d",
        capabilities = listOf("network:api.example.com", "alwaysApply", "tools:web_search"),
        files = listOf(ListingPreviewFile("SKILL.md", 2048), ListingPreviewFile("scripts/format.py", 512)),
        warnings = listOf(ListingScanFinding("scripts/format.py", "api-key")),
    ),
)

private val done = details.copy(
    step = PublishStep.DONE,
    outcome = PublishOutcome.PUBLISHED,
    sharing = PublishSharing.FAILED,
)

@PreviewNarrowScreens
@Composable
private fun PublishDetailsPreview() = PublishPreview(UiStyle.MATERIAL, details)

@PreviewNarrowScreens
@Composable
private fun PublishReviewPreview() = PublishPreview(UiStyle.MATERIAL, review)

@PreviewNarrowScreens
@Composable
private fun PublishAudienceGlassPreview() = PublishPreview(UiStyle.LIQUID_GLASS, details.copy(step = PublishStep.AUDIENCE))

@PreviewNarrowScreens
@Composable
private fun PublishDoneGlassPreview() = PublishPreview(UiStyle.LIQUID_GLASS, done)

@PreviewNarrowScreens
@Composable
private fun PublishAwaitingApprovalPreview() = PublishPreview(
    UiStyle.MATERIAL,
    done.copy(outcome = PublishOutcome.PENDING_REVIEW, sharing = PublishSharing.AFTER_APPROVAL),
)

@Composable
private fun PublishPreview(style: UiStyle, state: MarketplacePublishState.Open) {
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) {
        AdaptiveSheetSurface(Modifier.fillMaxWidth()) {
            MarketplacePublishContent(state, MarketplacePublishActions.None)
        }
    }
}
