package com.garfiec.librechat.core.network.client

/** iOS errors carry no certificates; [CertificateTrustDarwin] reports the chain from the challenge. */
internal actual fun certificatesCarriedBy(failure: Throwable): List<ByteArray>? = null
