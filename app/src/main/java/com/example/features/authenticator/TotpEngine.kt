package com.example.features.authenticator

import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultSecretPayload
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

data class TotpCodeResult(
    val code: String,
    val remainingSeconds: Int,
    val progressFraction: Float,
    val periodSeconds: Int
)

object Base32Codec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val LOOKUP = IntArray(128) { -1 }.apply {
        ALPHABET.forEachIndexed { index, char -> this[char.code] = index }
    }

    fun decode(input: String): ByteArray {
        val cleaned = input.trim()
            .replace(" ", "")
            .replace("-", "")
            .uppercase(Locale.US)
            .trimEnd('=')

        require(cleaned.isNotEmpty()) { "Secret key cannot be empty" }

        val output = ArrayList<Byte>((cleaned.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0

        for (ch in cleaned) {
            val code = ch.code
            if (code >= LOOKUP.size || LOOKUP[code] == -1) {
                throw IllegalArgumentException("Invalid Base32 character in secret key")
            }
            buffer = (buffer shl 5) or LOOKUP[code]
            bitsLeft += 5
            if (bitsLeft >= 8) {
                output.add(((buffer ushr (bitsLeft - 8)) and 0xFF).toByte())
                bitsLeft -= 8
            }
        }
        require(output.isNotEmpty()) { "Secret key does not contain enough bits" }
        return output.toByteArray()
    }

    fun isValid(input: String): Boolean = runCatching { decode(input) }.isSuccess
}

object TotpEngine {

    fun generateCode(
        secretBase32: String,
        timeMillis: Long = System.currentTimeMillis(),
        periodSeconds: Int = 30,
        digits: Int = 6,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1
    ): TotpCodeResult {
        require(periodSeconds in 5..300) { "Unsupported TOTP period: $periodSeconds" }
        require(digits in 6..8) { "Unsupported TOTP digit count: $digits" }

        val keyBytes = Base32Codec.decode(secretBase32)
        return try {
            val epochSeconds = Math.floorDiv(timeMillis, 1000L)
            val counter = Math.floorDiv(epochSeconds, periodSeconds.toLong())
            val elapsedInStep = Math.floorMod(epochSeconds, periodSeconds.toLong()).toInt()
            val remainingSeconds = periodSeconds - elapsedInStep
            val progressFraction = remainingSeconds.toFloat() / periodSeconds.toFloat()

            val code = generateHotp(keyBytes, counter, digits, algorithm)
            TotpCodeResult(
                code = code,
                remainingSeconds = remainingSeconds,
                progressFraction = progressFraction,
                periodSeconds = periodSeconds
            )
        } finally {
            keyBytes.fill(0)
        }
    }

    fun generateHotp(
        keyBytes: ByteArray,
        counter: Long,
        digits: Int,
        algorithm: TotpAlgorithm
    ): String {
        val macName = when (algorithm) {
            TotpAlgorithm.SHA1 -> "HmacSHA1"
            TotpAlgorithm.SHA256 -> "HmacSHA256"
            TotpAlgorithm.SHA512 -> "HmacSHA512"
        }
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance(macName)
        mac.init(SecretKeySpec(keyBytes, macName))
        val hmac = mac.doFinal(counterBytes)

        val offset = hmac[hmac.size - 1].toInt() and 0x0F
        val binary = ((hmac[offset].toInt() and 0x7F) shl 24) or
            ((hmac[offset + 1].toInt() and 0xFF) shl 16) or
            ((hmac[offset + 2].toInt() and 0xFF) shl 8) or
            (hmac[offset + 3].toInt() and 0xFF)

        val mod = 10.0.pow(digits.toDouble()).toInt()
        val otp = binary % mod
        return otp.toString().padStart(digits, '0')
    }
}

object OtpAuthUriParser {

    fun parse(rawUri: String): VaultSecretPayload.AuthenticatorAccount {
        val trimmed = rawUri.trim()
        require(trimmed.startsWith("otpauth://", ignoreCase = true)) {
            "URI must begin with otpauth://"
        }
        val withoutScheme = trimmed.substring("otpauth://".length)
        val qIdx = withoutScheme.indexOf('?')
        val authorityAndPath = if (qIdx >= 0) withoutScheme.substring(0, qIdx) else withoutScheme
        val rawQuery = if (qIdx >= 0) withoutScheme.substring(qIdx + 1) else ""

        val slashIdx = authorityAndPath.indexOf('/')
        val typeHost = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
        val rawLabel = if (slashIdx >= 0) authorityAndPath.substring(slashIdx + 1) else ""

        require(typeHost.equals("totp", ignoreCase = true)) {
            "Only TOTP authenticator accounts are supported"
        }

        val params = parseQueryParams(rawQuery)

        val secret = params["secret"]
            ?.trim()
            ?.replace(" ", "")
            ?.replace("-", "")
            ?.uppercase(Locale.US)
            ?: throw IllegalArgumentException("Missing TOTP secret parameter")

        Base32Codec.decode(secret)

        val decodedLabel = percentDecodePath(rawLabel)
        val labelParts = decodedLabel.split(":", limit = 2)
        val labelIssuer = if (labelParts.size == 2) labelParts[0].trim() else ""
        val accountName = if (labelParts.size == 2) labelParts[1].trim() else decodedLabel.trim()

        val queryIssuer = params["issuer"]?.trim().orEmpty()
        val issuer = queryIssuer.ifBlank { labelIssuer }
        val finalAccount = accountName.ifBlank { issuer.ifBlank { "Authenticator Account" } }

        val algorithm = when (params["algorithm"]?.replace("-", "")?.uppercase(Locale.US)) {
            null, "", "SHA1" -> TotpAlgorithm.SHA1
            "SHA256" -> TotpAlgorithm.SHA256
            "SHA512" -> TotpAlgorithm.SHA512
            else -> throw IllegalArgumentException("Unsupported TOTP algorithm")
        }

        val digits = params["digits"]?.toIntOrNull() ?: 6
        require(digits == 6 || digits == 8) { "TOTP digits must be 6 or 8" }

        val period = params["period"]?.toIntOrNull() ?: 30
        require(period in 5..300) { "TOTP period must be between 5 and 300 seconds" }

        return VaultSecretPayload.AuthenticatorAccount(
            accountName = finalAccount,
            issuer = issuer,
            secretBase32 = secret,
            algorithm = algorithm,
            digits = digits,
            periodSeconds = period
        )
    }

    private fun percentDecodePath(input: String): String {
        if (!input.contains('%')) return input
        // Preserve literal '+' in email labels (e.g. alice+dev@gmail.com) by encoding '+' before URLDecoder
        return URLDecoder.decode(input.replace("+", "%2B"), StandardCharsets.UTF_8.name())
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else {
                    val key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                        .lowercase(Locale.US)
                    val value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                    key to value
                }
            }
            .toMap()
    }

    fun toUriString(account: VaultSecretPayload.AuthenticatorAccount): String {
        val issuerClean = account.issuer.trim()
        val accountClean = account.accountName.trim().ifBlank { issuerClean.ifBlank { "Account" } }
        val label = if (issuerClean.isNotBlank() && !accountClean.equals(issuerClean, ignoreCase = true)) {
            "${encodeUriComponent(issuerClean)}:${encodeUriComponent(accountClean)}"
        } else {
            encodeUriComponent(accountClean)
        }
        val secretClean = account.secretBase32.trim().replace(" ", "").replace("-", "").uppercase(Locale.US)
        return buildString {
            append("otpauth://totp/")
            append(label)
            append("?secret=").append(secretClean)
            if (issuerClean.isNotBlank()) {
                append("&issuer=").append(encodeUriComponent(issuerClean))
            }
            append("&algorithm=").append(account.algorithm.name)
            append("&digits=").append(account.digits)
            append("&period=").append(account.periodSeconds)
        }
    }

    private fun encodeUriComponent(value: String): String {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }
}
