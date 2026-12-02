package com.example

import com.example.data.models.TotpAlgorithm
import com.example.features.authenticator.Base32Codec
import com.example.features.authenticator.OtpAuthUriParser
import com.example.features.authenticator.TotpEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TotpEngineTest {

    // RFC 6238 Appendix B test secrets (Base32 encoded)
    private val rfcSha1Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ" // 20 bytes
    private val rfcSha256Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA====" // 32 bytes
    private val rfcSha512Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA=" // 64 bytes

    @Test
    fun `rfc 6238 test vectors sha1 sha256 sha512`() {
        assertEquals(
            "94287082",
            TotpEngine.generateCode(rfcSha1Secret, timeMillis = 59L * 1000L, periodSeconds = 30, digits = 8, algorithm = TotpAlgorithm.SHA1).code
        )
        assertEquals(
            "07081804",
            TotpEngine.generateCode(rfcSha1Secret, timeMillis = 1111111109L * 1000L, periodSeconds = 30, digits = 8, algorithm = TotpAlgorithm.SHA1).code
        )
        assertEquals(
            "46119246",
            TotpEngine.generateCode(rfcSha256Secret, timeMillis = 59L * 1000L, periodSeconds = 30, digits = 8, algorithm = TotpAlgorithm.SHA256).code
        )
        assertEquals(
            "90693936",
            TotpEngine.generateCode(rfcSha512Secret, timeMillis = 59L * 1000L, periodSeconds = 30, digits = 8, algorithm = TotpAlgorithm.SHA512).code
        )
    }

    @Test
    fun `countdown calculation is accurate across step boundary`() {
        val startOfWindow = TotpEngine.generateCode(rfcSha1Secret, timeMillis = 60_000L, periodSeconds = 30, digits = 6)
        assertEquals(30, startOfWindow.remainingSeconds)

        val endOfWindow = TotpEngine.generateCode(rfcSha1Secret, timeMillis = 89_000L, periodSeconds = 30, digits = 6)
        assertEquals(1, endOfWindow.remainingSeconds)
        assertEquals(startOfWindow.code, endOfWindow.code)
    }

    @Test
    fun `otpauth uri parser extracts issuer account and parameters`() {
        val parsed = OtpAuthUriParser.parse(
            "otpauth://totp/ExampleProvider:alice@example.org?secret=JBSWY3DPEHPK3PXP&issuer=ExampleProvider&algorithm=SHA256&digits=6&period=30"
        )
        assertEquals("ExampleProvider", parsed.issuer)
        assertEquals("alice@example.org", parsed.accountName)
        assertEquals("JBSWY3DPEHPK3PXP", parsed.secretBase32)
        assertEquals(TotpAlgorithm.SHA256, parsed.algorithm)
        assertEquals(6, parsed.digits)
        assertEquals(30, parsed.periodSeconds)
    }

    @Test
    fun `otpauth uri parser handles unencoded spaces plus aliases and hyphenated values`() {
        val parsed = OtpAuthUriParser.parse(
            "otpauth://totp/My Service:alice+work@example.com?secret=jbsw-y3dp-ehpk-3pxp&issuer=My Service&algorithm=SHA-256"
        )
        assertEquals("My Service", parsed.issuer)
        assertEquals("alice+work@example.com", parsed.accountName)
        assertEquals("JBSWY3DPEHPK3PXP", parsed.secretBase32)
        assertEquals(TotpAlgorithm.SHA256, parsed.algorithm)
    }

    @Test
    fun `rejects invalid base32 secrets and non-totp uris`() {
        assertThrows(IllegalArgumentException::class.java) {
            Base32Codec.decode("INVALID!1890")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OtpAuthUriParser.parse("otpauth://hotp/Test:user?secret=JBSWY3DPEHPK3PXP&counter=1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OtpAuthUriParser.parse("https://example.org/?secret=JBSWY3DPEHPK3PXP")
        }
    }
}
