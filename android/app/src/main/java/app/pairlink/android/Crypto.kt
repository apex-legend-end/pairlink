package app.pairlink.android

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Everything sent between phone and Mac is encrypted with AES-256-GCM.
 * The key comes from the pairing code plus two fresh random numbers per connection, so an old
 * recording of the connection can never be replayed. See PROTOCOL.md.
 */
object Crypto {
    const val PHONE_TO_MAC = "p2m"
    const val MAC_TO_PHONE = "m2p"

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val random = SecureRandom()

    fun randomBytes(count: Int): ByteArray {
        val out = ByteArray(count)
        random.nextBytes(out)
        return out
    }

    /** Turns "ABCD-EFGH-IJKL-MNOP" into 10 bytes, or null if it isn't a valid code. */
    fun decodeCode(input: String): ByteArray? {
        val clean = input.uppercase().filter { it != '-' && it != ' ' }
        if (clean.length != 16) return null
        var buffer = 0
        var bits = 0
        val out = ByteArray(10)
        var index = 0
        for (ch in clean) {
            val value = ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out[index] = ((buffer shr bits) and 0xFF).toByte()
                index++
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return if (index == 10) out else null
    }

    fun normalizeCode(input: String): String = input.uppercase().filter { it != '-' && it != ' ' }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** HKDF-SHA256 (RFC 5869), producing one 32-byte key. */
    fun sessionKey(secret: ByteArray, clientNonce: ByteArray, serverNonce: ByteArray): ByteArray {
        val salt = clientNonce + serverNonce
        val prk = hmac(salt, secret)
        val info = "pairlink-session".toByteArray(Charsets.UTF_8)
        return hmac(prk, info + byteArrayOf(1))
    }

    /** Returns nonce (12 bytes) followed by the encrypted data and its 16-byte check value. */
    fun seal(key: ByteArray, plain: ByteArray, direction: String): ByteArray {
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(direction.toByteArray(Charsets.UTF_8))
        return nonce + cipher.doFinal(plain)
    }

    /** Returns the original bytes, or null if the data was changed or the key is wrong. */
    fun open(key: ByteArray, frame: ByteArray, direction: String): ByteArray? {
        if (frame.size < 12 + 16) return null
        return try {
            val nonce = frame.copyOfRange(0, 12)
            val body = frame.copyOfRange(12, frame.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(direction.toByteArray(Charsets.UTF_8))
            cipher.doFinal(body)
        } catch (e: Exception) {
            null
        }
    }
}
