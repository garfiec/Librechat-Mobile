package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
internal fun LiveConsentLightMaterialPreview() = LiveConsentPreview(dark = false, style = UiStyle.MATERIAL, isAsked = true)

@PreviewNarrowScreens
@Composable
internal fun LiveConsentReviewDarkGlassPreview() = LiveConsentPreview(dark = true, style = UiStyle.LIQUID_GLASS, isAsked = false)

@PreviewNarrowScreens
@Composable
internal fun LiveDataBarLightMaterialPreview() = LiveDataBarsPreview(dark = false, style = UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
internal fun LiveDataBarDarkGlassPreview() = LiveDataBarsPreview(dark = true, style = UiStyle.LIQUID_GLASS)

private val sampleQuestion = LiveQuestionUi(
    stamp = "s",
    made = LiveMaker.SOMEONE,
    page = "Quarterly sales by region and product line",
    isInside = false,
    outer = null,
    maker = LivePersonUi(isYou = false, name = "Ana Maria Fernandez"),
    publisher = LivePersonUi(isYou = true, name = null),
    publishedAt = "2026-12-20T10:00:00Z",
    offers = listOf(
        LiveOfferUi(
            name = "sales",
            server = "company-crm",
            tool = "query_sales_by_region",
            owner = LiveOwner.DEPLOYMENT,
            ownerName = null,
            isShared = false,
            getsSignIn = true,
            isSilent = false,
            isNew = false,
            isSuggested = true,
            fixed = listOf(LiveValueUi("region", "emea")),
            chosen = listOf(
                LiveChoiceUi("day", LiveChoice.DAY, min = "2026-01-01", max = "2026-12-31"),
                LiveChoiceUi("currency", LiveChoice.ONE_OF, values = listOf("EUR", "USD", "GBP")),
            ),
        ),
        LiveOfferUi(
            name = "stock",
            server = "warehouse",
            tool = "stock",
            owner = LiveOwner.SOMEONE,
            ownerName = "Jo",
            isShared = true,
            getsSignIn = false,
            isSilent = true,
            isNew = true,
            isSuggested = false,
            fixed = emptyList(),
            chosen = emptyList(),
        ),
    ),
    missing = listOf(LiveMissingUi("hr-records", needsSignIn = true)),
    readsAsUser = true,
)

@Composable
private fun LiveConsentPreview(dark: Boolean, style: UiStyle, isAsked: Boolean) {
    LibreChatTheme(darkTheme = dark, uiStyle = style) {
        Surface(color = MaterialTheme.colorScheme.background) {
            LiveConsentSheetContent(
                state = LiveConsentUi("a1:3", isAsked, sampleQuestion, trouble = LiveTrouble.CHANGED.takeIf { isAsked }),
                actions = LiveDataActions(),
            )
        }
    }
}

@Composable
private fun LiveDataBarsPreview(dark: Boolean, style: UiStyle) {
    val readers = listOf(LiveReaderRow("a1:3", "Sales"))
    LibreChatTheme(darkTheme = dark, uiStyle = style) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                LiveDataBar(LiveDataUi(LiveLine.READ, readAt = 1_798_000_000_000, readers = readers, canRefresh = true), LiveDataActions())
                LiveDataBar(LiveDataUi(LiveLine.WAITING, readers = readers), LiveDataActions())
                LiveDataBar(
                    LiveDataUi(LiveLine.CONNECT, "company-crm", remedy = LiveRemedy.CONNECT, readers = readers, canRefresh = true),
                    LiveDataActions(),
                )
                LiveDataBar(LiveDataUi(LiveLine.OFF, readers = readers), LiveDataActions())
            }
        }
    }
}
