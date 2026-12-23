package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.model.server.CertificateSummary
import okio.ByteString.Companion.toByteString

/**
 * Reads what a person can check from a DER-encoded X.509 certificate: names, issuer, validity,
 * fingerprint. Display only: nothing here decides trust, so a certificate this can't read is
 * skipped (null), never rejected. Common code because iOS has no API for a certificate's dates or
 * alternative names.
 */
internal fun summarizeCertificate(der: ByteArray): CertificateSummary? = try {
    parseCertificate(der)
} catch (_: IllegalArgumentException) {
    null
} catch (_: IndexOutOfBoundsException) {
    null
}

private fun parseCertificate(der: ByteArray): CertificateSummary {
    val tbs = Der(der).next().children().next().children()
    var field = tbs.next()
    if (field.tag == TAG_VERSION) field = tbs.next()
    // field is the serial number; the signature algorithm follows.
    tbs.next()
    val issuer = tbs.next()
    val validity = tbs.next().children()
    val notBefore = validity.next().time()
    val notAfter = validity.next().time()
    val subject = tbs.next()
    val publicKey = tbs.next()
    var names = emptyList<String>()
    var isAuthority = false
    while (tbs.hasMore()) {
        val optional = tbs.next()
        if (optional.tag != TAG_EXTENSIONS) continue
        val extensions = optional.children().next().children()
        while (extensions.hasMore()) {
            val extension = extensions.next().children()
            val oid = extension.next()
            var value = extension.next()
            if (value.tag == TAG_BOOLEAN) value = extension.next()
            when {
                oid.contentEquals(OID_SUBJECT_ALT_NAME) -> names = value.children().next().alternativeNames()
                oid.contentEquals(OID_BASIC_CONSTRAINTS) -> {
                    val constraints = value.children().next().children()
                    isAuthority = constraints.hasMore() && constraints.next().let { it.tag == TAG_BOOLEAN && it.byteAt(0) != 0 }
                }
            }
        }
    }
    return CertificateSummary(
        subject = subject.displayName(),
        names = names,
        issuer = issuer.displayName(),
        notBeforeMillis = notBefore,
        notAfterMillis = notAfter,
        sha256 = der.toByteString().sha256().hex().uppercase(),
        isAuthority = isAuthority,
        keySha256 = publicKey.sha256(),
    )
}

/** One TLV: [tag], and its content at [start] until [end] in [bytes]. */
private class Tlv(val bytes: ByteArray, val tag: Int, val start: Int, val end: Int) {
    fun children() = Der(bytes, start, end)
    fun sha256(): String = bytes.toByteString(start, end - start).sha256().hex().uppercase()
    fun byteAt(index: Int): Int = bytes[start + index].toInt() and BYTE
    fun contentEquals(other: ByteArray): Boolean =
        end - start == other.size && other.indices.all { bytes[start + it] == other[it] }
    fun text(): String = when (tag) {
        TAG_BMP_STRING -> buildString {
            for (i in 0 until end - start - 1 step 2) append(((byteAt(i) shl 8) or byteAt(i + 1)).toChar())
        }
        else -> bytes.decodeToString(start, end)
    }
}

/** A cursor over DER content. Single-byte tags only, which is all X.509 uses. */
private class Der(private val bytes: ByteArray, private var position: Int = 0, private val end: Int = bytes.size) {
    fun hasMore() = position < end

    fun next(): Tlv {
        require(position + 2 <= end)
        val tag = bytes[position++].toInt() and BYTE
        var length = bytes[position++].toInt() and BYTE
        if (length and LONG_FORM != 0) {
            val count = length and LONG_FORM.inv() and BYTE
            require(count in 1..MAX_LENGTH_BYTES && position + count <= end)
            length = 0
            repeat(count) { length = (length shl 8) or (bytes[position++].toInt() and BYTE) }
        }
        require(length >= 0 && position + length <= end)
        val start = position
        position += length
        return Tlv(bytes, tag, start, position)
    }
}

/** The common name, else the organisation, else null. */
private fun Tlv.displayName(): String? {
    val attributes = mutableMapOf<String, String>()
    val rdns = children()
    while (rdns.hasMore()) {
        val set = rdns.next().children()
        while (set.hasMore()) {
            val pair = set.next().children()
            val oid = pair.next()
            val value = pair.next()
            when {
                oid.contentEquals(OID_COMMON_NAME) -> attributes["cn"] = value.text()
                oid.contentEquals(OID_ORGANIZATION) -> attributes["o"] = value.text()
            }
        }
    }
    return attributes["cn"] ?: attributes["o"]
}

private fun Tlv.alternativeNames(): List<String> {
    val names = mutableListOf<String>()
    val general = children()
    while (general.hasMore()) {
        val name = general.next()
        when (name.tag) {
            TAG_DNS_NAME -> names += name.text()
            TAG_IP_ADDRESS -> name.ipAddress()?.let(names::add)
        }
    }
    return names
}

private fun Tlv.ipAddress(): String? = when (end - start) {
    IPV4_BYTES -> (0 until IPV4_BYTES).joinToString(".") { byteAt(it).toString() }
    IPV6_BYTES -> (0 until IPV6_BYTES step 2).joinToString(":") { ((byteAt(it) shl 8) or byteAt(it + 1)).toString(HEX) }
    else -> null
}

/** UTCTime or GeneralizedTime, `Z` form, as epoch milliseconds. */
private fun Tlv.time(): Long {
    val text = bytes.decodeToString(start, end).removeSuffix("Z")
    val (year, rest) = when (tag) {
        TAG_UTC_TIME -> text.take(2).toInt().let { if (it < UTC_PIVOT) 2000 + it else 1900 + it } to text.drop(2)
        TAG_GENERALIZED_TIME -> text.take(4).toInt() to text.drop(4)
        else -> throw IllegalArgumentException("not a time")
    }
    val parts = rest.take(SECOND_DIGITS).chunked(2).map(String::toInt)
    require(parts.size >= MINUTE_PARTS)
    val days = daysFromCivil(year, parts[0], parts[1])
    val seconds = days * SECONDS_PER_DAY + parts[2] * SECONDS_PER_HOUR + parts[3] * 60L + (parts.getOrNull(4) ?: 0)
    return seconds * MILLIS
}

/** Days since 1970-01-01 for a proleptic Gregorian date (Howard Hinnant's algorithm). */
private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146097L + dayOfEra - 719468
}

private const val BYTE = 0xFF
private const val LONG_FORM = 0x80
private const val MAX_LENGTH_BYTES = 4
private const val TAG_BOOLEAN = 0x01
private const val TAG_UTC_TIME = 0x17
private const val TAG_GENERALIZED_TIME = 0x18
private const val TAG_BMP_STRING = 0x1E
private const val TAG_VERSION = 0xA0
private const val TAG_EXTENSIONS = 0xA3
private const val TAG_DNS_NAME = 0x82
private const val TAG_IP_ADDRESS = 0x87
private const val IPV4_BYTES = 4
private const val IPV6_BYTES = 16
private const val HEX = 16
private const val UTC_PIVOT = 50
private const val SECOND_DIGITS = 10
private const val MINUTE_PARTS = 4
private const val SECONDS_PER_DAY = 86_400L
private const val SECONDS_PER_HOUR = 3_600L
private const val MILLIS = 1_000L
private val OID_COMMON_NAME = byteArrayOf(0x55, 0x04, 0x03)
private val OID_ORGANIZATION = byteArrayOf(0x55, 0x04, 0x0A)
private val OID_SUBJECT_ALT_NAME = byteArrayOf(0x55, 0x1D, 0x11)
private val OID_BASIC_CONSTRAINTS = byteArrayOf(0x55, 0x1D, 0x13)
