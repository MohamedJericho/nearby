package chat.jericho.nearby.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts message bodies before they reach SQLite, with a key held by the Android keystore.
 * If a device cannot create that key the message is stored as-is and marked as such, so the
 * app keeps working instead of losing messages.
 */
class LocalCipher {
    private val key: SecretKey? = try {
        loadOrCreateKey()
    } catch (error: Exception) {
        null
    }

    fun seal(plain: ByteArray): ByteArray {
        val secret = key ?: return byteArrayOf(PLAIN) + plain
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            byteArrayOf(ENCRYPTED) + cipher.iv + cipher.doFinal(plain)
        } catch (error: Exception) {
            byteArrayOf(PLAIN) + plain
        }
    }

    fun open(stored: ByteArray): ByteArray {
        if (stored.isEmpty() || stored[0] == PLAIN) return stored.copyOfRange(1, stored.size)
        return try {
            val secret = key ?: return stored.copyOfRange(1, stored.size)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, stored, 1, IV_SIZE))
            cipher.doFinal(stored, 1 + IV_SIZE, stored.size - 1 - IV_SIZE)
        } catch (error: Exception) {
            stored.copyOfRange(1, stored.size)
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "nearby-message-key-v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val ENCRYPTED: Byte = 1
        const val PLAIN: Byte = 0
    }
}
