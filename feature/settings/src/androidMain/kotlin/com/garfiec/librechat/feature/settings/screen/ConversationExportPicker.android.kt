package com.garfiec.librechat.feature.settings.screen

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
internal actual fun rememberConversationExportPicker(onPick: (PickedExport) -> Unit): () -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val callback = rememberUpdatedState(onPick)
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            } catch (e: SecurityException) {
                Logger.w(e) { "Couldn't read a picked export's name" }
                null
            } ?: uri.lastPathSegment ?: "export"
            val bytes = withContext(Dispatchers.IO) {
                try {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (e: IOException) {
                    Logger.w(e) { "Couldn't read a picked export" }
                    null
                } catch (e: SecurityException) {
                    Logger.w(e) { "Lost access to a picked export" }
                    null
                } catch (e: OutOfMemoryError) {
                    Logger.w(e) { "A picked export is too large to hold" }
                    null
                }
            }
            callback.value(PickedExport(name, resolver.getType(uri) ?: EXPORT_FALLBACK_MIME_TYPE, bytes))
        }
    }
    return remember(launcher) { { launcher.launch(arrayOf("application/json", "application/zip", "*/*")) } }
}
