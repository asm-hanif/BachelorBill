package com.asmhanif.bachelorbill.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The join code IS the group secret (80 random bits, shown as XXXX-XXXX-XXXX-XXXX and encoded in the QR).
 * Everything else is derived from it:
 *  - groupId : stable id of the group (also the folder name of its data)
 *  - tag     : short public label used to find group devices over Bluetooth / the relay room
 *  - key     : AES-256-GCM key. Every message that leaves the phone is sealed with it, so only people
 *              who know the code can read or inject data (works the same over Bluetooth and internet).
 */
class GroupSecret private constructor(val bytes: ByteArray) {
    val code: String get() = JoinCode.format(bytes)
    val groupId: String by lazy { hex(sha("id", bytes)).take(16) }
    val tag: String by lazy { hex(sha("tag", bytes)).take(8) }
    private val key: SecretKeySpec by lazy { SecretKeySpec(sha("key", bytes), "AES") }

    fun seal(plain: ByteArray): String {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return b64.encodeToString(iv + c.doFinal(plain))
    }

    /** Returns null if the data was not sealed with this group's key. */
    fun open(text: String): ByteArray? = try {
        val raw = Base64.getUrlDecoder().decode(text)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        c.doFinal(raw, 12, raw.size - 12)
    } catch (e: Exception) {
        null
    }

    companion object {
        private val rng = SecureRandom()
        private val b64 = Base64.getUrlEncoder().withoutPadding()

        fun generate(): GroupSecret = GroupSecret(ByteArray(10).also { rng.nextBytes(it) })
        fun fromCode(code: String): GroupSecret? = JoinCode.parse(code)?.let { GroupSecret(it) }

        private fun sha(label: String, b: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(label.toByteArray() + b)

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}

object JoinCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford base32

    fun format(bytes: ByteArray): String {
        var buffer = 0
        var bits = 0
        val sb = StringBuilder()
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        return sb.toString().chunked(4).joinToString("-")
    }

    /** Accepts lower case, spaces, dashes, a bb://join/ prefix, web links (?code=...), and look-alike letters. */
    fun parse(input: String): ByteArray? {
        val cleanCode = when {
            input.contains("code=") -> input.substringAfter("code=").substringBefore("&")
            else -> input.substringAfterLast('/')
        }
        val s = cleanCode.trim().uppercase()
            .filter { it != '-' && !it.isWhitespace() }
            .replace('I', '1').replace('L', '1').replace('O', '0')
        if (s.length != 16) return null
        var buffer = 0
        var bits = 0
        val out = ArrayList<Byte>()
        for (ch in s) {
            val v = ALPHABET.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.add(((buffer shr (bits - 8)) and 0xFF).toByte())
                bits -= 8
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return if (out.size == 10) out.toByteArray() else null
    }

    fun toLink(code: String) = "https://bachelorbill.app/join?code=$code"
}
