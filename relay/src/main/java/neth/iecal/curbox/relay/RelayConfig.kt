package neth.iecal.curbox.relay

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where to sync and with what token. The token is encrypted by a key in Android Keystore. */
class RelayConfig(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("relay", Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** "owner/name" of the private repository. */
    var repository: String
        get() = prefs.getString("repository", "").orEmpty()
        set(value) = prefs.edit().putString("repository", value.trim()).apply()

    val hasToken: Boolean get() = prefs.contains("token")

    var token: String
        get() = prefs.getString("token", null)?.let(::decrypt).orEmpty()
        set(value) = prefs.edit().putString("token", encrypt(value.trim())).apply()

    var lastStatus: String
        get() = prefs.getString("last_status", "").orEmpty()
        set(value) = prefs.edit().putString("last_status", value).apply()

    /** Git blob sha of the last suggestions file handed to Curbox, so it is passed on once. */
    var lastSuggestionsSha: String
        get() = prefs.getString("last_suggestions_sha", "").orEmpty()
        set(value) = prefs.edit().putString("last_suggestions_sha", value).apply()

    val isComplete: Boolean get() = repository.contains('/') && hasToken

    private fun key(): SecretKey {
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    }

    private fun decrypt(stored: String): String? = runCatching {
        val sealed = Base64.getDecoder().decode(stored)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        String(cipher.doFinal(sealed, 12, sealed.size - 12))
    }.getOrNull()

    companion object {
        private const val ALIAS = "curbox_relay_token"
    }
}
