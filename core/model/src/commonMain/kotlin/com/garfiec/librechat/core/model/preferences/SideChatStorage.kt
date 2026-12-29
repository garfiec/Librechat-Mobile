package com.garfiec.librechat.core.model.preferences

/**
 * Where a side chat's questions go.
 *
 * - [TEMPORARY]: Switchboard's own, a hidden copy of the chat, deleted when the chat is left. The default.
 * - [SAVED]: LibreChat web's, an ordinary fork of the chat, kept in the chat list. Runs only where
 *   the server offers side chats (`savedSideChatsAvailable`); elsewhere [TEMPORARY] is used.
 */
enum class SideChatStorage(val storageValue: String) {
    TEMPORARY("temporary"),
    SAVED("saved"),
    ;

    companion object {
        fun fromStorage(value: String): SideChatStorage? = entries.firstOrNull { it.storageValue == value }
    }
}
