package com.vernierweather.app.data.provider

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure-Kotlin RFC 8032 Ed25519 JWT signer for QWeather authentication.
 *
 * Uses BigInteger + SHA-512 only so it executes identically across Android API 26-35
 * and JVM JUnit4 unit tests without external crypto dependencies or API 33 EdEC classes.
 */
class QWeatherJwtSigner(
    private val nowEpochSecondsProvider: () -> Long = { System.currentTimeMillis() / 1000L },
    private val tokenTtlSeconds: Long = DEFAULT_TTL_SECONDS,
    private val clockSkewSeconds: Long = DEFAULT_CLOCK_SKEW_SECONDS
) {
    private data class CachedJwt(
        val cacheKey: String,
        val token: String,
        val expEpochSeconds: Long
    )

    private val lock = Any()
    private var cachedJwt: CachedJwt? = null

    fun signJwt(
        keyId: String,
        projectId: String,
        privateKeyPem: String
    ): String {
        val cleanKid = keyId.trim()
        val cleanSub = projectId.trim()
        require(cleanKid.isNotEmpty()) { "QWeather JWT keyId is empty" }
        require(cleanSub.isNotEmpty()) { "QWeather JWT projectId is empty" }
        require(privateKeyPem.isNotBlank()) { "QWeather JWT private key is empty" }

        val now = nowEpochSecondsProvider()
        val keyFingerprint = sha256Hex("$cleanKid|$cleanSub|$privateKeyPem".encodeToByteArray())

        synchronized(lock) {
            val cached = cachedJwt
            if (cached != null && cached.cacheKey == keyFingerprint && now < cached.expEpochSeconds - REFRESH_MARGIN_SECONDS) {
                return cached.token
            }
        }

        val seed = extractEd25519SeedFromPem(privateKeyPem)
        val iat = now - clockSkewSeconds
        val exp = now + tokenTtlSeconds

        val headerJson = buildJsonObject {
            put("alg", "EdDSA")
            put("kid", cleanKid)
        }.toString()

        val payloadJson = buildJsonObject {
            put("sub", cleanSub)
            put("iat", iat)
            put("exp", exp)
        }.toString()

        val encoder = Base64.getUrlEncoder().withoutPadding()
        val headerPart = encoder.encodeToString(headerJson.encodeToByteArray())
        val payloadPart = encoder.encodeToString(payloadJson.encodeToByteArray())
        val signingInput = "$headerPart.$payloadPart"

        val signatureBytes = signEd25519(seed, signingInput.encodeToByteArray())
        val signaturePart = encoder.encodeToString(signatureBytes)
        val jwt = "$signingInput.$signaturePart"

        synchronized(lock) {
            cachedJwt = CachedJwt(
                cacheKey = keyFingerprint,
                token = jwt,
                expEpochSeconds = exp
            )
        }
        return jwt
    }

    fun invalidate() = synchronized(lock) {
        cachedJwt = null
    }

    companion object {
        private const val DEFAULT_TTL_SECONDS = 900L
        private const val DEFAULT_CLOCK_SKEW_SECONDS = 30L
        private const val REFRESH_MARGIN_SECONDS = 60L

        // RFC 8032 Ed25519 domain parameters
        private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
        private val L: BigInteger = BigInteger.ONE.shiftLeft(252).add(
            BigInteger("27742317777372353535851937790883648493")
        )
        private val D: BigInteger = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P))
            .mod(P)
        private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
        private val SQRT_MINUS_ONE: BigInteger = BigInteger.valueOf(2)
            .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

        private data class ExtPoint(
            val x: BigInteger,
            val y: BigInteger,
            val z: BigInteger,
            val t: BigInteger
        )

        private val IDENTITY = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

        private val BASE_POINT: ExtPoint by lazy {
            val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
            val by2 = by.multiply(by).mod(P)
            val u = by2.subtract(BigInteger.ONE).mod(P)
            val v = D.multiply(by2).add(BigInteger.ONE).mod(P)
            val uvInv = u.multiply(v.modInverse(P)).mod(P)
            val exp = P.add(BigInteger.valueOf(3)).shiftRight(3)
            var bx = uvInv.modPow(exp, P)
            val check = v.multiply(bx).multiply(bx).mod(P)
            if (check != u) {
                bx = bx.multiply(SQRT_MINUS_ONE).mod(P)
            }
            if (bx.testBit(0)) {
                bx = P.subtract(bx)
            }
            ExtPoint(bx, by, BigInteger.ONE, bx.multiply(by).mod(P))
        }

        private val ED25519_OID = byteArrayOf(0x2B, 0x65, 0x70) // 1.3.101.112

        fun extractEd25519SeedFromPem(pem: String): ByteArray {
            val base64Body = pem.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("-----") }
                .joinToString("")
                .replace(Regex("\\s+"), "")
            require(base64Body.isNotEmpty()) { "Empty PKCS#8 private key" }

            val der = Base64.getDecoder().decode(base64Body)
            return parsePkcs8Ed25519Der(der)
        }

        internal fun parsePkcs8Ed25519Der(der: ByteArray): ByteArray {
            val root = DerReader(der).readTlv(0x30) // PrivateKeyInfo SEQUENCE
            val reader = DerReader(root)
            reader.readTlv(0x02) // version INTEGER
            val algIdBytes = reader.readTlv(0x30) // AlgorithmIdentifier SEQUENCE
            val algReader = DerReader(algIdBytes)
            val oidBytes = algReader.readTlv(0x06) // OBJECT IDENTIFIER
            require(oidBytes.contentEquals(ED25519_OID)) {
                "Unsupported private key algorithm OID (expected Ed25519 1.3.101.112)"
            }
            val outerKeyOctets = reader.readTlv(0x04) // privateKey OCTET STRING
            val seed = DerReader(outerKeyOctets).readTlv(0x04) // CurvePrivateKey OCTET STRING
            require(seed.size == 32) { "Invalid Ed25519 seed length: ${seed.size}" }
            return seed
        }

        fun derivePublicKey(seed: ByteArray): ByteArray {
            require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
            val (s, _) = expandSeed(seed)
            return encodePoint(scalarMult(BASE_POINT, s))
        }

        fun signEd25519(seed: ByteArray, message: ByteArray): ByteArray {
            require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
            val (s, prefix) = expandSeed(seed)
            val publicKey = encodePoint(scalarMult(BASE_POINT, s))

            val rDigest = sha512(prefix, message)
            val r = fromLittleEndian(rDigest).mod(L)
            val rPoint = encodePoint(scalarMult(BASE_POINT, r))

            val kDigest = sha512(rPoint, publicKey, message)
            val k = fromLittleEndian(kDigest).mod(L)
            val sSig = r.add(k.multiply(s)).mod(L)
            val sBytes = toLittleEndian32(sSig)

            return ByteArray(64).apply {
                System.arraycopy(rPoint, 0, this, 0, 32)
                System.arraycopy(sBytes, 0, this, 32, 32)
            }
        }

        private fun expandSeed(seed: ByteArray): Pair<BigInteger, ByteArray> {
            val h = sha512(seed)
            h[0] = (h[0].toInt() and 0xF8).toByte()
            h[31] = ((h[31].toInt() and 0x7F) or 0x40).toByte()
            val s = fromLittleEndian(h.copyOfRange(0, 32))
            val prefix = h.copyOfRange(32, 64)
            return s to prefix
        }

        private fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
            val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
            val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
            val c = p1.t.multiply(TWO_D).multiply(p2.t).mod(P)
            val d = p1.z.shiftLeft(1).multiply(p2.z).mod(P)
            val e = b.subtract(a).mod(P)
            val f = d.subtract(c).mod(P)
            val g = d.add(c).mod(P)
            val h = b.add(a).mod(P)
            return ExtPoint(
                x = e.multiply(f).mod(P),
                y = g.multiply(h).mod(P),
                z = f.multiply(g).mod(P),
                t = e.multiply(h).mod(P)
            )
        }

        private fun scalarMult(point: ExtPoint, scalar: BigInteger): ExtPoint {
            var q = IDENTITY
            var temp = point
            var k = scalar
            while (k > BigInteger.ZERO) {
                if (k.testBit(0)) {
                    q = pointAdd(q, temp)
                }
                temp = pointAdd(temp, temp)
                k = k.shiftRight(1)
            }
            return q
        }

        private fun encodePoint(point: ExtPoint): ByteArray {
            val zInv = point.z.modInverse(P)
            val x = point.x.multiply(zInv).mod(P)
            val y = point.y.multiply(zInv).mod(P)
            val out = toLittleEndian32(y)
            if (x.testBit(0)) {
                out[31] = (out[31].toInt() or 0x80).toByte()
            }
            return out
        }

        private fun fromLittleEndian(bytes: ByteArray): BigInteger =
            BigInteger(1, bytes.reversedArray())

        private fun toLittleEndian32(value: BigInteger): ByteArray {
            require(value.signum() >= 0) { "Negative value cannot be encoded" }
            val be = value.toByteArray()
            val out = ByteArray(32)
            val copyLen = minOf(32, be.size)
            for (i in 0 until copyLen) {
                out[i] = be[be.size - 1 - i]
            }
            return out
        }

        private fun sha512(vararg parts: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-512")
            for (part in parts) md.update(part)
            return md.digest()
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        private class DerReader(private val data: ByteArray) {
            private var pos = 0

            fun readTlv(expectedTag: Int): ByteArray {
                require(pos < data.size) { "Unexpected end of DER input" }
                val tag = data[pos++].toInt() and 0xFF
                require(tag == expectedTag) { "Unexpected DER tag 0x${tag.toString(16)} (expected 0x${expectedTag.toString(16)})" }
                val len = readLength()
                require(len >= 0 && pos + len <= data.size) { "Invalid DER length $len" }
                val slice = data.copyOfRange(pos, pos + len)
                pos += len
                return slice
            }

            private fun readLength(): Int {
                require(pos < data.size) { "Unexpected end of DER length" }
                val first = data[pos++].toInt() and 0xFF
                if ((first and 0x80) == 0) return first
                val numBytes = first and 0x7F
                require(numBytes in 1..4 && pos + numBytes <= data.size) { "Invalid DER length octets" }
                var len = 0
                repeat(numBytes) {
                    len = (len shl 8) or (data[pos++].toInt() and 0xFF)
                }
                return len
            }
        }
    }
}
