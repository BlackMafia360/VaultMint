package com.example.features.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ParsedCookieSummary(
    val formatLabel: String,
    val cookieCount: Int,
    val primaryDomain: String,
    val earliestExpiryIso: String,
    val cookieNamesPreview: List<String>,
    val headerString: String
)

object CookieParserHelper {

    fun parse(raw: String): ParsedCookieSummary {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ParsedCookieSummary(
                formatLabel = "Empty",
                cookieCount = 0,
                primaryDomain = "",
                earliestExpiryIso = "",
                cookieNamesPreview = emptyList(),
                headerString = ""
            )
        }

        // 1. Try JSON array or object containing "cookies" array (e.g., Cookie-Editor / EditThisCookie)
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            parseJsonCookies(trimmed)?.let { return it }
        }

        // 2. Try Netscape cookies.txt (7 tab-separated columns; #HttpOnly_ prefix is valid)
        parseNetscapeCookies(trimmed)?.let { return it }

        // 3. Fallback: HTTP Cookie header ("name=value; name2=value2")
        parseHeaderCookies(trimmed)?.let { return it }

        return ParsedCookieSummary(
            formatLabel = "Raw Text",
            cookieCount = 0,
            primaryDomain = "",
            earliestExpiryIso = "",
            cookieNamesPreview = emptyList(),
            headerString = ""
        )
    }

    private fun parseJsonCookies(trimmed: String): ParsedCookieSummary? {
        val root = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        val cookieArray: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                val nested = root["cookies"] as? JsonArray
                if (nested != null) nested
                else if (root.containsKey("name") && root.containsKey("value")) JsonArray(listOf(root))
                else return null
            }
            else -> return null
        }

        val pairs = mutableListOf<Pair<String, String>>()
        val domainCounts = LinkedHashMap<String, Int>()
        var earliestExpiryMillis: Long? = null
        var earliestIsoFallback = ""

        for (elem in cookieArray) {
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: continue
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val value = obj["value"]?.jsonPrimitive?.contentOrNull ?: ""
            if (name.isEmpty()) continue

            pairs += name to value

            val domain = (obj["domain"] ?: obj["host"])
                ?.jsonPrimitive?.contentOrNull
                ?.trim()
                ?.removePrefix(".")
                ?.lowercase(Locale.US)
                .orEmpty()
            if (domain.isNotEmpty()) {
                domainCounts[domain] = (domainCounts[domain] ?: 0) + 1
            }

            val expNum = obj["expirationDate"]?.jsonPrimitive?.doubleOrNull
                ?: obj["expires"]?.jsonPrimitive?.doubleOrNull
                ?: obj["expiry"]?.jsonPrimitive?.doubleOrNull
            if (expNum != null && expNum > 0.0) {
                val millis = if (expNum > 1_000_000_000_000.0) {
                    expNum.toLong()
                } else {
                    (expNum * 1000.0).toLong()
                }
                if (earliestExpiryMillis == null || millis < earliestExpiryMillis) {
                    earliestExpiryMillis = millis
                }
            } else if (earliestIsoFallback.isEmpty()) {
                val expStr = (obj["expires"] ?: obj["expirationDate"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (expStr.length >= 10 && expStr[0].isDigit()) {
                    earliestIsoFallback = expStr.take(10)
                }
            }
        }

        if (pairs.isEmpty()) return null
        val primaryDomain = domainCounts.maxByOrNull { it.value }?.key.orEmpty()
        val expiryIso = earliestExpiryMillis?.let(::formatDateIso) ?: earliestIsoFallback
        return ParsedCookieSummary(
            formatLabel = "Cookie-Editor JSON",
            cookieCount = pairs.size,
            primaryDomain = primaryDomain,
            earliestExpiryIso = expiryIso,
            cookieNamesPreview = pairs.take(5).map { it.first },
            headerString = pairs.joinToString("; ") { "${it.first}=${it.second}" }
        )
    }

    private fun parseNetscapeCookies(trimmed: String): ParsedCookieSummary? {
        val pairs = mutableListOf<Pair<String, String>>()
        val domainCounts = LinkedHashMap<String, Int>()
        var earliestExpirySeconds: Long? = null

        trimmed.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val isHttpOnlyLine = line.startsWith("#HttpOnly_", ignoreCase = true)
            if (line.startsWith("#") && !isHttpOnlyLine) return@forEach

            val parts = line.split('\t')
            if (parts.size < 7) return@forEach
            val domain = parts[0]
                .removePrefix("#HttpOnly_")
                .removePrefix("#")
                .trim()
                .removePrefix(".")
                .lowercase(Locale.US)
            val expSec = parts[4].trim().toLongOrNull()
            val name = parts[5].trim()
            val value = parts[6]
            if (name.isEmpty()) return@forEach

            pairs += name to value
            if (domain.isNotEmpty()) {
                domainCounts[domain] = (domainCounts[domain] ?: 0) + 1
            }
            if (expSec != null && expSec > 0L) {
                if (earliestExpirySeconds == null || expSec < earliestExpirySeconds) {
                    earliestExpirySeconds = expSec
                }
            }
        }

        if (pairs.isEmpty()) return null
        val primaryDomain = domainCounts.maxByOrNull { it.value }?.key.orEmpty()
        val expiryIso = earliestExpirySeconds?.let { formatDateIso(it * 1000L) }.orEmpty()
        return ParsedCookieSummary(
            formatLabel = "Netscape cookies.txt",
            cookieCount = pairs.size,
            primaryDomain = primaryDomain,
            earliestExpiryIso = expiryIso,
            cookieNamesPreview = pairs.take(5).map { it.first },
            headerString = pairs.joinToString("; ") { "${it.first}=${it.second}" }
        )
    }

    private fun parseHeaderCookies(trimmed: String): ParsedCookieSummary? {
        val cleaned = trimmed
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()
        val tokens = cleaned.split(';', '\n', '\r')
        val pairs = mutableListOf<Pair<String, String>>()
        for (token in tokens) {
            val part = token.trim()
            if (part.isEmpty()) continue
            val eqIdx = part.indexOf('=')
            if (eqIdx <= 0) continue
            val name = part.substring(0, eqIdx).trim()
            val value = part.substring(eqIdx + 1).trim()
            if (name.isNotEmpty() && !name.any { it.isWhitespace() }) {
                pairs += name to value
            }
        }
        if (pairs.isEmpty()) return null
        return ParsedCookieSummary(
            formatLabel = "HTTP Cookie Header",
            cookieCount = pairs.size,
            primaryDomain = "",
            earliestExpiryIso = "",
            cookieNamesPreview = pairs.take(5).map { it.first },
            headerString = pairs.joinToString("; ") { "${it.first}=${it.second}" }
        )
    }

    fun inferServiceName(domainOrUrl: String): String {
        val clean = domainOrUrl.trim()
            .lowercase(Locale.US)
            .substringAfter("://", domainOrUrl.trim().lowercase(Locale.US))
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore(':')
            .removePrefix("www.")
            .removePrefix(".")
        if (clean.isBlank()) return ""
        val labels = clean.split('.').filter { it.isNotBlank() }
        val core = when {
            labels.size >= 3 && labels.last().length == 2 && labels[labels.size - 2] in setOf("co", "com", "org", "net") ->
                labels[labels.size - 3]
            labels.size >= 2 -> labels[labels.size - 2]
            else -> labels.first()
        }
        return core.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    private fun formatDateIso(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(millis))
    }
}
