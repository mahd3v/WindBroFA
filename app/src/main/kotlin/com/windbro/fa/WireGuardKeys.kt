package com.windbro.fa

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/*
 * Minimal X25519 (RFC 7748) for WireGuard key generation, written for this
 * app so it works on every supported Android version. The private key never
 * leaves the device; only the public key is registered with Windscribe.
 */

object WireGuardKeys {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    private val A24: BigInteger = BigInteger.valueOf(121665)

    fun generatePrivateKey(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        bytes[0] = (bytes[0].toInt() and 248).toByte()
        bytes[31] = ((bytes[31].toInt() and 127) or 64).toByte()
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun publicKey(privateKeyBase64: String): String {
        val bytes = Base64.getDecoder().decode(privateKeyBase64)
        bytes[0] = (bytes[0].toInt() and 248).toByte()
        bytes[31] = ((bytes[31].toInt() and 127) or 64).toByte()
        val scalar = decodeLittleEndian(bytes)
        val result = x25519(scalar, BigInteger.valueOf(9))
        return Base64.getEncoder().encodeToString(encodeLittleEndian(result))
    }

    /** Deterministic tunnel IPv4 address inside [cidr], derived from the public key. */
    fun tunnelAddress(publicKeyBase64: String, cidr: String): String {
        val parts = cidr.split("/")
        require(parts.size == 2) { "CIDR نامعتبر: $cidr" }
        val prefix = parts[1].toInt()
        val network = parts[0].split(".").fold(0L) { acc, octet -> (acc shl 8) or octet.toLong() }
        val hostMask = if (prefix == 0) 0xFFFFFFFFL else (1L shl (32 - prefix)) - 1
        val networkMask = hostMask.inv() and 0xFFFFFFFFL
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(Base64.getDecoder().decode(publicKeyBase64))
        val hash = digest.take(4).fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
        val ip = (network and networkMask) or (hash and hostMask)
        return listOf(24, 16, 8, 0).joinToString(".") { shift -> ((ip shr shift) and 0xFF).toString() } + "/32"
    }

    private fun x25519(scalar: BigInteger, uCoordinate: BigInteger): BigInteger {
        var x1 = uCoordinate
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = uCoordinate
        var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val bit = if (scalar.testBit(t)) 1 else 0
            swap = swap xor bit
            if (swap == 1) {
                val tmpX = x2; x2 = x3; x3 = tmpX
                val tmpZ = z2; z2 = z3; z3 = tmpZ
            }
            swap = bit
            val a = (x2 + z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = (x2 - z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = (aa - bb).mod(P)
            val c = (x3 + z3).mod(P)
            val d = (x3 - z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            x3 = (da + cb).let { it.multiply(it).mod(P) }
            z3 = x1.multiply((da - cb).let { it.multiply(it).mod(P) }).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa + A24.multiply(e)).mod(P)
        }
        if (swap == 1) {
            val tmpX = x2; x2 = x3; x3 = tmpX
            val tmpZ = z2; z2 = z3; z3 = tmpZ
        }
        return x2.multiply(z2.modPow(P - BigInteger.TWO, P)).mod(P)
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        var result = BigInteger.ZERO
        for (index in bytes.indices.reversed()) {
            result = result.shiftLeft(8).or(BigInteger.valueOf(bytes[index].toLong() and 0xFF))
        }
        return result
    }

    private fun encodeLittleEndian(value: BigInteger): ByteArray {
        val bytes = ByteArray(32)
        var remaining = value
        for (index in 0 until 32) {
            bytes[index] = remaining.and(BigInteger.valueOf(0xFF)).toByte()
            remaining = remaining.shiftRight(8)
        }
        return bytes
    }
}
