package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.network.sse.nwparams.librechat_evaluate_with_anchors
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Security.SecTrustRef

/**
 * Whether [trust], which the platform refused, is vouched for by a certificate the user trusted in
 * the app for `host:port`. The trust's SSL policy still checks the host name and dates. Every iOS
 * stack that answers a server-trust challenge itself (Darwin, the sign-in web view, video) asks
 * this, so a server trusted in the app works the same everywhere.
 */
@OptIn(ExperimentalForeignApi::class)
fun ServerTrustStore.accepts(host: String, port: Int, trust: SecTrustRef): Boolean {
    val anchors = forEndpoint(host, port).map { it.encoded().toNSData() }
    return anchors.isNotEmpty() && librechat_evaluate_with_anchors(trust, anchors)
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }
}
