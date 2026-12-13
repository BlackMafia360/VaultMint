package com.example.core.security

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class BreachCheckSummary(
    val breachedItemIds: Set<String>,
    val breachCountsByItemId: Map<String, Int>,
    val checkedCount: Int,
    val checkedAtMillis: Long
)

/**
 * Privacy-preserving k-Anonymity data breach check using Have I Been Pwned Pwned Passwords v3 range API.
 * Only the first 5 uppercase hex characters of a password's SHA-1 hash leave the device, with
 * `Add-Padding: true` enabled so response sizes are padded against traffic analysis.
 */
object BreachCheckClient {

    private const val RANGE_ENDPOINT = "https://api.pwnedpasswords.com/range/"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun sha1HexUpper(password: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(password.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02X".format(it) }
    }

    fun parseRangeResponse(prefix5: String, body: String, fullHashUpper: String): Int {
        val cleanPrefix = prefix5.trim().uppercase(Locale.US)
        val cleanTarget = fullHashUpper.trim().uppercase(Locale.US)
        if (cleanPrefix.length != 5 || cleanTarget.length != 40 || !cleanTarget.startsWith(cleanPrefix)) {
            return 0
        }
        val expectedSuffix = cleanTarget.substring(5)
        body.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val colonIdx = trimmed.indexOf(':')
            if (colonIdx > 0) {
                val suffix = trimmed.substring(0, colonIdx).trim().uppercase(Locale.US)
                if (suffix == expectedSuffix) {
                    return trimmed.substring(colonIdx + 1).trim().toIntOrNull() ?: 1
                }
            }
        }
        return 0
    }

    suspend fun checkItems(
        itemIdToPassword: List<Pair<String, String>>,
        nowMillis: Long = System.currentTimeMillis()
    ): Result<BreachCheckSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val nonBlank = itemIdToPassword.filter { it.second.isNotEmpty() }
            if (nonBlank.isEmpty()) {
                return@runCatching BreachCheckSummary(
                    breachedItemIds = emptySet(),
                    breachCountsByItemId = emptyMap(),
                    checkedCount = 0,
                    checkedAtMillis = nowMillis
                )
            }

            val hashesByItemId = nonBlank.associate { (id, pw) -> id to sha1HexUpper(pw) }
            val uniquePrefixes = hashesByItemId.values.map { it.substring(0, 5) }.distinct()
            val prefixBodies = LinkedHashMap<String, String>(uniquePrefixes.size)

            for (prefix in uniquePrefixes) {
                val req = Request.Builder()
                    .url("$RANGE_ENDPOINT$prefix")
                    .header("Add-Padding", "true")
                    .header("User-Agent", "VaultMint-Android")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Breach check API returned HTTP ${resp.code}")
                    }
                    prefixBodies[prefix] = resp.body?.string().orEmpty()
                }
            }

            val breachedIds = LinkedHashSet<String>()
            val countsByItemId = LinkedHashMap<String, Int>()
            hashesByItemId.forEach { (id, fullHash) ->
                val prefix = fullHash.substring(0, 5)
                val body = prefixBodies[prefix].orEmpty()
                val count = parseRangeResponse(prefix, body, fullHash)
                if (count > 0) {
                    breachedIds += id
                    countsByItemId[id] = count
                }
            }

            BreachCheckSummary(
                breachedItemIds = breachedIds,
                breachCountsByItemId = countsByItemId,
                checkedCount = nonBlank.size,
                checkedAtMillis = nowMillis
            )
        }
    }
}
