package com.garfiec.librechat.feature.settings.screen

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.resources.side_chats_desc
import com.garfiec.librechat.feature.settings.resources.side_chats_recommended
import com.garfiec.librechat.feature.settings.resources.side_chats_saved
import com.garfiec.librechat.feature.settings.resources.side_chats_saved_desc
import com.garfiec.librechat.feature.settings.resources.side_chats_saved_summary
import com.garfiec.librechat.feature.settings.resources.side_chats_temporary
import com.garfiec.librechat.feature.settings.resources.side_chats_temporary_desc
import com.garfiec.librechat.feature.settings.resources.side_chats_temporary_summary
import com.garfiec.librechat.feature.settings.resources.side_chats_title
import org.jetbrains.compose.resources.stringResource

/** Picks the type of side chat, from Advanced settings and from the side chat itself. */
@Composable
fun SideChatStorageDialog(selected: SideChatStorage, onSave: (SideChatStorage) -> Unit, onDismiss: () -> Unit) {
    RadioSelectionDialog(
        title = stringResource(Res.string.side_chats_title),
        description = stringResource(Res.string.side_chats_desc),
        options = SideChatStorage.entries,
        selected = selected,
        onSave = onSave,
        onDismiss = onDismiss,
        optionLabel = { sideChatStorageLabel(it) },
        optionTag = { sideChatStorageTag(it) },
        optionDescription = {
            when (it) {
                SideChatStorage.TEMPORARY -> stringResource(Res.string.side_chats_temporary_desc)
                SideChatStorage.SAVED -> stringResource(Res.string.side_chats_saved_desc)
            }
        },
    )
}

/** The type's name, tagged when it is the recommended one. */
@Composable
fun SideChatStorageName(storage: SideChatStorage) {
    TaggedLabel(text = sideChatStorageLabel(storage), tag = sideChatStorageTag(storage))
}

/** What the type is for, in a few words. */
@Composable
fun sideChatStorageSummary(storage: SideChatStorage): String = when (storage) {
    SideChatStorage.TEMPORARY -> stringResource(Res.string.side_chats_temporary_summary)
    SideChatStorage.SAVED -> stringResource(Res.string.side_chats_saved_summary)
}

@Composable
internal fun sideChatStorageLabel(storage: SideChatStorage): String = when (storage) {
    SideChatStorage.TEMPORARY -> stringResource(Res.string.side_chats_temporary)
    SideChatStorage.SAVED -> stringResource(Res.string.side_chats_saved)
}

@Composable
private fun sideChatStorageTag(storage: SideChatStorage): String? =
    if (storage == SideChatStorage.TEMPORARY) stringResource(Res.string.side_chats_recommended) else null
