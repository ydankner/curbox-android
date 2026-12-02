package neth.iecal.curbox.topics

import neth.iecal.curbox.topics.exchange.ExchangeCrypto
import neth.iecal.curbox.topics.exchange.RecoveryCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class ExchangeCryptoTest {
    private val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val recovery = ExchangeCrypto.randomBytes(32)

    private fun seal(text: String, purpose: String = "digest:2026-12-01") = ExchangeCrypto.seal(
        text.toByteArray(),
        purpose,
        listOf(
            ExchangeCrypto.Recipient.Rsa(ExchangeCrypto.KID_ROUTINE, rsa.public),
            ExchangeCrypto.Recipient.Secret(ExchangeCrypto.KID_RECOVERY, recovery),
        )
    )

    @Test
    fun everyRecipientCanOpen() {
        val sealed = seal("hello")
        assertEquals("hello", ExchangeCrypto.openWithPrivateKey(sealed, ExchangeCrypto.KID_ROUTINE, rsa.private, "digest:2026-12-01").decodeToString())
        assertEquals("hello", ExchangeCrypto.openWithSecret(sealed, ExchangeCrypto.KID_RECOVERY, recovery, "digest:2026-12-01").decodeToString())
    }

    @Test(expected = SecurityException::class)
    fun wrongPurposeIsRefused() {
        ExchangeCrypto.openWithSecret(seal("x", "backup:library"), ExchangeCrypto.KID_RECOVERY, recovery, "suggestions")
    }

    @Test(expected = Exception::class)
    fun tamperedPurposeFailsTheTag() {
        val sealed = seal("x", "backup:library").replace("backup:library", "suggestions")
        ExchangeCrypto.openWithSecret(sealed, ExchangeCrypto.KID_RECOVERY, recovery, "suggestions")
    }

    @Test(expected = Exception::class)
    fun wrongRecoveryKeyFails() {
        ExchangeCrypto.openWithSecret(seal("x"), ExchangeCrypto.KID_RECOVERY, ExchangeCrypto.randomBytes(32), "digest:2026-12-01")
    }

    @Test
    fun signaturesVerify() {
        val signed = ExchangeCrypto.sign("{\"a\":1}", ec.private)
        assertEquals("{\"a\":1}", ExchangeCrypto.verify(signed, ec.public))
    }

    @Test(expected = SecurityException::class)
    fun changedMessageFailsVerification() {
        val signed = ExchangeCrypto.sign("{\"a\":1}", ec.private).replace("{\\\"a\\\":1}", "{\\\"a\\\":2}")
        ExchangeCrypto.verify(signed, ec.public)
    }

    @Test
    fun pemRoundTrips() {
        val pem = ExchangeCrypto.publicKeyToPem(rsa.public)
        assertEquals(rsa.public, ExchangeCrypto.publicKeyFromPem(pem, "RSA"))
    }

    @Test
    fun recoveryCodeRoundTripsAndForgivesTypos() {
        val code = RecoveryCode.format(recovery)
        assertArrayEquals(recovery, RecoveryCode.parse(code))
        assertArrayEquals(recovery, RecoveryCode.parse(code.lowercase().replace("-", " ").replace('0', 'o')))
        assertNull(RecoveryCode.parse(code.dropLast(1)))
    }

    @Test
    fun searchQueriesAndMainDomains() {
        assertEquals("iran news", WebText.searchQuery("google.com/search?q=iran+news&oq=iran"))
        assertEquals("מניות", WebText.searchQuery("www.google.co.il/search?q=%D7%9E%D7%A0%D7%99%D7%95%D7%AA"))
        assertEquals("cats", WebText.searchQuery("youtube.com/results?search_query=cats"))
        assertNull(WebText.searchQuery("ynet.co.il/news/article/123"))
        assertEquals("ynet.co.il", WebText.mainDomain("www.news.ynet.co.il/path?x=1"))
        assertEquals("google.com", WebText.mainDomain("mail.google.com"))
    }
}
