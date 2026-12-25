package com.garfiec.librechat.core.network.client

import android.content.Context
import android.security.KeyChain
import android.security.KeyChainException
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import okhttp3.HttpUrl
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.PrivateKey
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.BadPaddingException

internal actual class ReadinessLatch {
    private val latch = CountDownLatch(1)

    actual fun signal() {
        latch.countDown()
    }

    actual fun awaitBlocking(timeoutMillis: Long) {
        try {
            latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}

/** OkHttp's own spelling, since its handshakes and requests are what stored endpoints are looked up from. */
internal actual fun canonicalHost(host: String): String =
    runCatching { HttpUrl.Builder().scheme("https").host(host).build().host }.getOrDefault(host.lowercase())

internal actual fun parsePkcs12Identity(bytes: ByteArray, password: String): Pkcs12ParseResult {
    return when (val loaded = loadPkcs12Identity(bytes, password)) {
        is Pkcs12LoadResult.Loaded -> {
            val summary = summarizeCertificate(loaded.identity.chain.first().encoded)
                ?: return Pkcs12ParseResult.Invalid(ClientCertificateImportError.NoIdentity)
            Pkcs12ParseResult.Valid(summary)
        }
        is Pkcs12LoadResult.Failed -> Pkcs12ParseResult.Invalid(loaded.error)
    }
}

internal sealed interface Pkcs12LoadResult {
    data class Loaded(val identity: ClientIdentity) : Pkcs12LoadResult
    data class Failed(val error: ClientCertificateImportError) : Pkcs12LoadResult
}

internal fun loadPkcs12Identity(bytes: ByteArray, password: String): Pkcs12LoadResult {
    val chars = password.toCharArray()
    val keyStore = try {
        KeyStore.getInstance("PKCS12").apply { load(bytes.inputStream(), chars) }
    } catch (e: IOException) {
        return Pkcs12LoadResult.Failed(classifyPkcs12Error(e))
    } catch (e: GeneralSecurityException) {
        return Pkcs12LoadResult.Failed(classifyPkcs12Error(e))
    } catch (_: RuntimeException) {
        // Android 8 and 9 throw these for other DER files, such as a .cer.
        return Pkcs12LoadResult.Failed(ClientCertificateImportError.InvalidFile)
    }
    val aliases = keyStore.aliases()
    while (aliases.hasMoreElements()) {
        val alias = aliases.nextElement()
        if (!keyStore.isKeyEntry(alias)) continue
        val key = try {
            keyStore.getKey(alias, chars) as? PrivateKey
        } catch (e: GeneralSecurityException) {
            return Pkcs12LoadResult.Failed(classifyPkcs12Error(e))
        } ?: continue
        val chain = keyStore.getCertificateChain(alias)
            ?.filterIsInstance<X509Certificate>()
            ?.takeIf { it.isNotEmpty() }
            ?: (keyStore.getCertificate(alias) as? X509Certificate)?.let(::listOf)
            ?: continue
        return Pkcs12LoadResult.Loaded(ClientIdentity(key, chain.toTypedArray()))
    }
    return Pkcs12LoadResult.Failed(ClientCertificateImportError.NoIdentity)
}

internal fun classifyPkcs12Error(error: Throwable): ClientCertificateImportError {
    var current: Throwable? = error
    repeat(ERROR_CHAIN_LIMIT) {
        val cause = current ?: return ClientCertificateImportError.InvalidFile
        if (cause is UnrecoverableKeyException || cause is BadPaddingException) {
            return ClientCertificateImportError.WrongPassword
        }
        val msg = cause.message.orEmpty().lowercase()
        // Android 11 names the missing cipher only in the message of a causeless IOException.
        if (cause is NoSuchAlgorithmException || "nosuchalgorithm" in msg) {
            return ClientCertificateImportError.UnsupportedEncryption
        }
        if (WRONG_PASSWORD_HINTS.any { it in msg }) {
            return ClientCertificateImportError.WrongPassword
        }
        current = cause.cause?.takeIf { it !== cause }
    }
    return ClientCertificateImportError.InvalidFile
}

private val WRONG_PASSWORD_HINTS = listOf(
    "password",
    "mac invalid",
    "wrong key",
    "bad decrypt",
    "bad padding",
)

/** Loads a client certificate from Android's system KeyChain (must be called off the main thread). */
internal fun loadAndroidSystemClientIdentity(context: Context, alias: String): ClientIdentity? = try {
    val key = KeyChain.getPrivateKey(context, alias)
    val chain = KeyChain.getCertificateChain(context, alias)
    if (key != null && !chain.isNullOrEmpty()) {
        ClientIdentity(key, chain)
    } else {
        null
    }
} catch (e: KeyChainException) {
    Diag.w("TLS", throwable = e) { "Android KeyChain could not load client certificate" }
    null
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    null
} catch (e: SecurityException) {
    Diag.w("TLS", throwable = e) { "Android KeyChain denied client certificate access" }
    null
}

/** Inspects an Android system KeyChain alias to verify it has a usable key and extract its summary. */
internal class AndroidSystemClientCertInspector(private val context: Context) : SystemClientCertInspector {
    override fun inspect(alias: String): SystemAliasInspectResult {
        val identity = loadAndroidSystemClientIdentity(context, alias)
            ?: return SystemAliasInspectResult.Invalid(ClientCertificateImportError.KeyChainUnavailable)
        val summary = summarizeCertificate(identity.chain.first().encoded)
            ?: return SystemAliasInspectResult.Invalid(ClientCertificateImportError.NoIdentity)
        return SystemAliasInspectResult.Valid(summary)
    }
}

private const val ERROR_CHAIN_LIMIT = 8
