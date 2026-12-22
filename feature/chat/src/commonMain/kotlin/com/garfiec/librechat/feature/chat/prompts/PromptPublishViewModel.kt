package com.garfiec.librechat.feature.chat.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.data.marketplace.MarketplacePublishControllerFactory
import com.garfiec.librechat.core.ui.components.marketplace.MarketplacePublishActions

/** Holds a prompt's "Publish to marketplace" flow across configuration changes. */
class PromptPublishViewModel(factory: MarketplacePublishControllerFactory) : ViewModel() {
    val publish = factory.create(viewModelScope)
    val actions = with(publish) {
        MarketplacePublishActions(::updateDraft, ::next, ::back, ::setAcknowledged, ::setEveryone, ::retryPreview, ::close)
    }
}
