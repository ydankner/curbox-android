package neth.iecal.curbox.topics.exchange

import com.google.gson.Gson
import java.security.Key
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts what the phone exchanges with the daily review. Python's `cryptography` package reads
 * and writes the same format (see `mailbox/routine/curbox_crypto.py`).
 *
 * An [Envelope] holds AES-256-GCM ciphertext. Its random content key is wrapped once per
 * recipient: with RSA-OAEP for public keys (the review, the phone) and with AES-GCM for the
 * user's recovery key. [Envelope.purpose] is bound into every GCM tag, so a backup cannot be
 * passed off as a digest.
 *
 * RSA-OAEP uses SHA-256 with MGF1 SHA-1, because that is what Android Keystore keys support.
 */
object ExchangeCrypto {

    data class WrappedKey(
        val kid: String = "",
        /** "RSA-OAEP-256" or "A256GCM". */
        val alg: String = "",
        val iv: String = "",
        val wk: String = "",
    )

    data class Envelope(
        val v: Int = 1,
        val purpose: String = "",
        val iv: String = "",
        val ct: String = "",
        val keys: List<WrappedKey> = emptyList(),
    )

    /** A review message: the envelope JSON and an ECDSA P-256 signature over its UTF-8 bytes. */
    data class Signed(val envelope: String = "", val sig: String = "")

    sealed class Recipient(val kid: String) {
        class Rsa(kid: String, val key: PublicKey) : Recipient(kid)
        class Secret(kid: String, val key: ByteArray) : Recipient(kid)
    }

    const val KID_ROUTINE = "routine"
    const val KID_RECOVERY = "recovery"
    const val KID_PHONE = "phone"

    private const val ALG_RSA = "RSA-OAEP-256"
    private const val ALG_AES = "A256GCM"
    private val gson = Gson()
    private val random = SecureRandom()
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()

    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

    fun seal(plaintext: ByteArray, purpose: String, recipients: List<Recipient>): String {
        require(recipients.isNotEmpty())
        val contentKey = randomBytes(32)
        val iv = randomBytes(12)
        val ct = aesGcm(Cipher.ENCRYPT_MODE, contentKey, iv, purpose, plaintext)
        val keys = recipients.map { recipient ->
            when (recipient) {
                is Recipient.Rsa -> WrappedKey(
                    recipient.kid,
                    ALG_RSA,
                    wk = b64.encodeToString(rsa(Cipher.ENCRYPT_MODE, recipient.key, contentKey))
                )
                is Recipient.Secret -> {
                    val wrapIv = randomBytes(12)
                    WrappedKey(
                        recipient.kid,
                        ALG_AES,
                        b64.encodeToString(wrapIv),
                        b64.encodeToString(aesGcm(Cipher.ENCRYPT_MODE, recipient.key, wrapIv, purpose, contentKey))
                    )
                }
            }
        }
        return gson.toJson(Envelope(1, purpose, b64.encodeToString(iv), b64.encodeToString(ct), keys))
    }

    /** Opens an envelope with an RSA private key, which may live in Android Keystore. */
    fun openWithPrivateKey(envelopeJson: String, kid: String, key: PrivateKey, expectedPurpose: String): ByteArray {
        val envelope = parse(envelopeJson, expectedPurpose)
        val wrapped = envelope.keys.firstOrNull { it.kid == kid && it.alg == ALG_RSA }
            ?: throw IllegalArgumentException("No key for $kid")
        val contentKey = rsa(Cipher.DECRYPT_MODE, key, unb64.decode(wrapped.wk))
        return openContent(envelope, contentKey)
    }

    fun openWithSecret(envelopeJson: String, kid: String, secret: ByteArray, expectedPurpose: String): ByteArray {
        val envelope = parse(envelopeJson, expectedPurpose)
        val wrapped = envelope.keys.firstOrNull { it.kid == kid && it.alg == ALG_AES }
            ?: throw IllegalArgumentException("No key for $kid")
        val contentKey = aesGcm(
            Cipher.DECRYPT_MODE, secret, unb64.decode(wrapped.iv), envelope.purpose, unb64.decode(wrapped.wk)
        )
        return openContent(envelope, contentKey)
    }

    /** Returns the envelope JSON when the signature is valid, or throws. */
    fun verify(signedJson: String, signingKey: PublicKey): String {
        val signed = gson.fromJson(signedJson, Signed::class.java)
            ?: throw IllegalArgumentException("Not a signed message")
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(signingKey)
        verifier.update(signed.envelope.toByteArray(Charsets.UTF_8))
        if (!verifier.verify(unb64.decode(signed.sig))) throw SecurityException("Bad signature")
        return signed.envelope
    }

    fun sign(envelopeJson: String, key: PrivateKey): String {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(key)
        signer.update(envelopeJson.toByteArray(Charsets.UTF_8))
        return gson.toJson(Signed(envelopeJson, b64.encodeToString(signer.sign())))
    }

    fun publicKeyFromPem(pem: String, algorithm: String): PublicKey {
        val body = pem.lines().filterNot { it.startsWith("-----") }.joinToString("").trim()
        return KeyFactory.getInstance(algorithm).generatePublic(X509EncodedKeySpec(unb64.decode(body)))
    }

    fun publicKeyToPem(key: PublicKey): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(key.encoded)
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
    }

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

    private fun parse(json: String, expectedPurpose: String): Envelope {
        val envelope = gson.fromJson(json, Envelope::class.java) ?: throw IllegalArgumentException("Empty envelope")
        if (envelope.v != 1) throw IllegalArgumentException("Unknown envelope version ${envelope.v}")
        if (envelope.purpose != expectedPurpose) {
            throw SecurityException("Expected ${expectedPurpose}, got ${envelope.purpose}")
        }
        return envelope
    }

    private fun openContent(envelope: Envelope, contentKey: ByteArray): ByteArray =
        aesGcm(Cipher.DECRYPT_MODE, contentKey, unb64.decode(envelope.iv), envelope.purpose, unb64.decode(envelope.ct))

    private fun aesGcm(mode: Int, key: ByteArray, iv: ByteArray, purpose: String, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(data)
    }

    private fun rsa(mode: Int, key: Key, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(mode, key, OAEP)
        return cipher.doFinal(data)
    }
}
