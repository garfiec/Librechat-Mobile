package com.garfiec.librechat.core.common.identity

/** A library artifact's page in the web client; [version] null is the newest. */
data class ArtifactLink(val artifactId: String, val version: Int?) {
    companion object {
        private const val SEGMENT = "/a/"
        private const val VERSION = "v="

        /** [url] as `<serverUrl>/a/<id>?v=<version>`, or null when it isn't one on [serverUrl]'s deployment. */
        fun parse(url: String, serverUrl: String): ArtifactLink? {
            val link = parseWebIdLink(url, SEGMENT) ?: return null
            val server = normalizedOrNull(link.serverUrl) ?: return null
            if (server != normalizedOrNull(cleanServerUrl(serverUrl))) return null
            val version = link.query.split('&').firstOrNull { it.startsWith(VERSION) }?.removePrefix(VERSION)
            return ArtifactLink(link.id, version?.toIntOrNull()?.takeIf { it > 0 })
        }
    }
}
