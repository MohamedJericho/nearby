package chat.jericho.nearby.net

import android.content.Context
import android.util.Base64
import chat.jericho.nearby.crypto.Crypto
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * The device's long-term identity key. Generated once, kept in app-private storage, and used as the
 * key the other phone verifies when the two pair.
 */
object Identity {

    private const val PREFS = "nearby-identity"
    private const val KEY_PUBLIC = "public"
    private const val KEY_PRIVATE = "private"

    @Synchronized
    fun load(context: Context): KeyPair {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedPublic = prefs.getString(KEY_PUBLIC, null)
        val storedPrivate = prefs.getString(KEY_PRIVATE, null)
        if (storedPublic != null && storedPrivate != null) {
            try {
                val factory = KeyFactory.getInstance("EC")
                val publicKey = factory.generatePublic(X509EncodedKeySpec(Base64.decode(storedPublic, Base64.NO_WRAP)))
                val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(storedPrivate, Base64.NO_WRAP)))
                return KeyPair(publicKey, privateKey)
            } catch (error: Exception) {
                // fall through and make a new identity
            }
        }
        val fresh = Crypto.newKeyPair()
        prefs.edit()
            .putString(KEY_PUBLIC, Base64.encodeToString(fresh.public.encoded, Base64.NO_WRAP))
            .putString(KEY_PRIVATE, Base64.encodeToString(fresh.private.encoded, Base64.NO_WRAP))
            .apply()
        return fresh
    }
}
