package neth.iecal.curbox.topics.exchange

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import neth.iecal.curbox.R
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The keys the phone uses to talk to the daily review.
 *
 * - The review's public key and its signing key ship inside the app (res/raw). Their private
 *   halves live only in the review's cloud environment.
 * - The phone's own RSA key pair lives in Android Keystore and never leaves the phone. The review
 *   encrypts suggestions to it.
 * - The recovery key is random. The user writes down its code once; the phone keeps it encrypted
 *   by a Keystore key. Backups and digests are also encrypted to it, so the user can restore.
 */
class ExchangeKeys(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("topic_exchange", Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    val routineKey: PublicKey by lazy { readPem(R.raw.exchange_routine_pub, "RSA") }
    val signingKey: PublicKey by lazy { readPem(R.raw.exchange_signing_pub, "EC") }

    val phonePublicKey: PublicKey
        get() {
            ensurePhoneKey()
            return keyStore.getCertificate(PHONE_ALIAS).publicKey
        }

    val phonePrivateKey: PrivateKey
        get() {
            ensurePhoneKey()
            return keyStore.getKey(PHONE_ALIAS, null) as PrivateKey
        }

    val hasRecoveryKey: Boolean get() = prefs.contains(PREF_RECOVERY)

    /** The recovery key, created on first use. */
    fun recoveryKey(): ByteArray {
        prefs.getString(PREF_RECOVERY, null)?.let { return unwrap(it) }
        val key = ExchangeCrypto.randomBytes(32)
        storeRecoveryKey(key)
        return key
    }

    fun storeRecoveryKey(key: ByteArray) {
        require(key.size == 32)
        prefs.edit { putString(PREF_RECOVERY, wrap(key)) }
    }

    /** Recipients for anything the review should read and the user should be able to restore. */
    fun reviewAndRecoveryRecipients(): List<ExchangeCrypto.Recipient> = listOf(
        ExchangeCrypto.Recipient.Rsa(ExchangeCrypto.KID_ROUTINE, routineKey),
        ExchangeCrypto.Recipient.Secret(ExchangeCrypto.KID_RECOVERY, recoveryKey()),
    )

    private fun ensurePhoneKey() {
        if (keyStore.containsAlias(PHONE_ALIAS)) return
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(PHONE_ALIAS, KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(3072)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build()
        )
        generator.generateKeyPair()
    }

    private fun wrappingKey(): SecretKey {
        (keyStore.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun wrap(secret: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val sealed = cipher.iv + cipher.doFinal(secret)
        return Base64.getEncoder().encodeToString(sealed)
    }

    private fun unwrap(stored: String): ByteArray {
        val sealed = Base64.getDecoder().decode(stored)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    private fun readPem(resId: Int, algorithm: String): PublicKey {
        val pem = appContext.resources.openRawResource(resId).bufferedReader().use { it.readText() }
        return ExchangeCrypto.publicKeyFromPem(pem, algorithm)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val PHONE_ALIAS = "curbox_topic_exchange_phone"
        private const val WRAP_ALIAS = "curbox_topic_exchange_wrap"
        private const val PREF_RECOVERY = "recovery_key"
    }
}
