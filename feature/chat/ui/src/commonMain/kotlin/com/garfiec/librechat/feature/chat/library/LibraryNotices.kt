package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.library_archived
import com.garfiec.librechat.feature.chat.resources.library_error_archive
import com.garfiec.librechat.feature.chat.resources.library_error_connect
import com.garfiec.librechat.feature.chat.resources.library_error_copy
import com.garfiec.librechat.feature.chat.resources.library_error_copy_blocked
import com.garfiec.librechat.feature.chat.resources.library_error_copy_denied
import com.garfiec.librechat.feature.chat.resources.library_error_copy_limit
import com.garfiec.librechat.feature.chat.resources.library_error_delete
import com.garfiec.librechat.feature.chat.resources.library_error_link_refused
import com.garfiec.librechat.feature.chat.resources.library_error_outdated
import com.garfiec.librechat.feature.chat.resources.library_error_restore
import com.garfiec.librechat.feature.chat.resources.library_error_unarchive
import com.garfiec.librechat.feature.chat.resources.library_unarchived
import com.garfiec.librechat.feature.chat.resources.library_updated
import com.garfiec.librechat.feature.chat.resources.shared_artifact_gone
import com.garfiec.librechat.feature.chat.screen.showNotice
import com.garfiec.librechat.feature.chat.screen.showUndo
import org.jetbrains.compose.resources.getString

/** What a screen of the library says in its snackbar. Each is said once, also when the screen goes away meanwhile. */
@Composable
fun LibraryNotices(
    snackbar: SnackbarHostState,
    error: LibraryActionError?,
    onErrorEnd: (LibraryActionError) -> Unit,
    archived: LibraryArchiveNotice?,
    onArchivedEnd: (LibraryArchiveNotice) -> Unit,
    onUndo: (LibraryArchiveNotice) -> Unit,
    /** The version a page on screen has moved on to. */
    updatedTo: Int? = null,
    onUpdateEnd: (version: Int) -> Unit = {},
) {
    val currentOnErrorEnd by rememberUpdatedState(onErrorEnd)
    val currentOnArchivedEnd by rememberUpdatedState(onArchivedEnd)
    val currentOnUndo by rememberUpdatedState(onUndo)
    val currentOnUpdateEnd by rememberUpdatedState(onUpdateEnd)
    LaunchedEffect(updatedTo) {
        if (updatedTo == null) return@LaunchedEffect
        try {
            snackbar.showNotice(getString(Res.string.library_updated, updatedTo))
        } finally {
            currentOnUpdateEnd(updatedTo)
        }
    }
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        try {
            snackbar.showNotice(getString(error.message()))
        } finally {
            currentOnErrorEnd(error)
        }
    }
    LaunchedEffect(archived) {
        if (archived == null) return@LaunchedEffect
        try {
            val title = archived.title?.let(::isolated) ?: getString(Res.string.exhibit_untitled)
            val text = if (archived.archived) Res.string.library_archived else Res.string.library_unarchived
            if (snackbar.showUndo(getString(text, title))) currentOnUndo(archived)
        } finally {
            currentOnArchivedEnd(archived)
        }
    }
}

private fun LibraryActionError.message() = when (this) {
    LibraryActionError.DELETE -> Res.string.library_error_delete
    LibraryActionError.RESTORE -> Res.string.library_error_restore
    LibraryActionError.LINK_REFUSED -> Res.string.library_error_link_refused
    LibraryActionError.OUTDATED -> Res.string.library_error_outdated
    LibraryActionError.CONNECT -> Res.string.library_error_connect
    LibraryActionError.ARCHIVE -> Res.string.library_error_archive
    LibraryActionError.UNARCHIVE -> Res.string.library_error_unarchive
    LibraryActionError.COPY -> Res.string.library_error_copy
    LibraryActionError.COPY_LIMIT -> Res.string.library_error_copy_limit
    LibraryActionError.COPY_DENIED -> Res.string.library_error_copy_denied
    LibraryActionError.COPY_BLOCKED -> Res.string.library_error_copy_blocked
    LibraryActionError.GONE -> Res.string.shared_artifact_gone
}

/**
 * The snackbar of a scaffold that shows an artifact's page. It rises above the keyboard by itself: padding
 * the scaffold instead would resize the page while the user types in it.
 */
@Composable
fun LibraryPageSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    // The scaffold already keeps it off the system bars, which the keyboard's height includes.
    val keyboard = WindowInsets.ime.exclude(ScaffoldDefaults.contentWindowInsets).only(WindowInsetsSides.Bottom)
    AdaptiveSnackbarHost(hostState, modifier.windowInsetsPadding(keyboard))
}
