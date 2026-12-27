package com.horadoremedio.app.data.local

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object PinHasher {
    private val random = SecureRandom()

    fun hash(pin: String): String {
        val salt = ByteArray(16)
        random.nextBytes(salt)
        val digest = computeDigest(salt, pin)
        val saltB64 = Base64.getEncoder().encodeToString(salt)
        val hashB64 = Base64.getEncoder().encodeToString(digest)
        return "$saltB64:$hashB64"
    }

    fun verify(pin: String, stored: String): Boolean {
        if (pin.length != 4 || !pin.all { it.isDigit() }) return false
        val parts = stored.split(":")
        if (parts.size != 2) return false
        return runCatching {
            val salt = Base64.getDecoder().decode(parts[0])
            val expected = Base64.getDecoder().decode(parts[1])
            val actual = computeDigest(salt, pin)
            MessageDigest.isEqual(expected, actual)
        }.getOrDefault(false)
    }

    private fun computeDigest(salt: ByteArray, pin: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return md.digest()
    }
}
