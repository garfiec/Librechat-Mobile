package com.garfiec.librechat.feature.chat.components.artifact

import android.webkit.JavascriptInterface

/** Receives [ARTIFACT_DOWNLOAD_SCRIPT]'s files, on WebView's own thread, bound as [ARTIFACT_DOWNLOAD_ANDROID_BRIDGE]. */
internal class ArtifactDownloadJsBridge(private val downloads: ArtifactDownloads) {
    @JavascriptInterface
    fun save(name: String?, address: String?) = downloads.onDownload(name.orEmpty(), address.orEmpty())
}
