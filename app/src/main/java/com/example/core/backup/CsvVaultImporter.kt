package com.example.core.backup

import com.example.data.models.DecryptedVaultItem
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.domain.repository.category
import com.example.domain.repository.nonSecretDisplayMetadata
import com.example.features.authenticator.Base32Codec
import com.example.features.authenticator.OtpAuthUriParser
import com.example.features.vault.CookieParserHelper
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

enum class CsvImportFormat(val displayName: String) {
    CHROME("Google Chrome / Chromium CSV"),
    BITWARDEN("Bitwarden CSV"),
    GENERIC("Password / Vault CSV")
}

data class CsvImportPreview(
    val format: CsvImportFormat,
    val items: List<DecryptedVaultItem>,
    val passwordCount: Int,
    val authenticatorCount: Int,
    val noteCount: Int,
    val skippedRows: Int,
    val wifiCount: Int = 0,
    val apiKeyCount: Int = 0,
    val recoveryCount: Int = 0,
    val personalInfoCount: Int = 0,
    val cardCount: Int = 0,
    val cryptoCount: Int = 0,
    val licenseCount: Int = 0,
    val cookieCount: Int = 0
)

object CsvVaultImporter {

    private const val MAX_ROWS = 10_000
    private const val MAX_FIELD_CHARS = 32_768

    /**
     * Decodes raw file bytes into text, supporting UTF-8 (with or without BOM),
     * UTF-16LE, and UTF-16BE (common when CSVs are saved from Excel/Windows/mobile tools),
     * while rejecting genuine binary files (ZIP, PDF, images, etc.).
     */
    fun decodeCsvBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""

        // UTF-8 BOM: EF BB BF
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            val rest = bytes.copyOfRange(3, bytes.size)
            rejectIfBinary(rest)
            return String(rest, StandardCharsets.UTF_8)
        }

        // UTF-16LE BOM: FF FE (excluding UTF-32LE FF FE 00 00)
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte() &&
            !(bytes.size >= 4 && bytes[2] == 0.toByte() && bytes[3] == 0.toByte())
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }

        // UTF-16BE BOM: FE FF
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        // Heuristic UTF-16 without BOM (e.g. alternating ASCII + 0x00)
        detectBomlessUtf16Charset(bytes)?.let { utf16Charset ->
            return String(bytes, utf16Charset)
        }

        rejectIfBinary(bytes)
        return decodeUtf8OrWindows1252(bytes)
    }

    private fun decodeUtf8OrWindows1252(bytes: ByteArray): String {
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            val fallbackCharset = runCatching { Charset.forName("windows-1252") }
                .getOrDefault(StandardCharsets.ISO_8859_1)
            String(bytes, fallbackCharset)
        }
    }

    private fun rejectIfBinary(bytes: ByteArray) {
        val sampleSize = minOf(bytes.size, 4096)
        for (i in 0 until sampleSize) {
            if (bytes[i] == 0.toByte()) {
                throw IllegalArgumentException(
                    "This file appears to be binary, not a text .csv file. Export passwords as CSV from Google Chrome, Bitwarden, or another password manager."
                )
            }
        }
    }

    private fun detectBomlessUtf16Charset(bytes: ByteArray): java.nio.charset.Charset? {
        val sampleLen = (minOf(bytes.size, 512) / 2) * 2
        if (sampleLen < 6) return null
        val pairs = sampleLen / 2
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until sampleLen step 2) {
            if (bytes[i] == 0.toByte()) evenZeros++
            if (bytes[i + 1] == 0.toByte()) oddZeros++
        }
        return when {
            oddZeros * 10 >= pairs * 4 && evenZeros * 10 <= pairs -> Charsets.UTF_16LE
            evenZeros * 10 >= pairs * 4 && oddZeros * 10 <= pairs -> Charsets.UTF_16BE
            else -> null
        }
    }

    fun parseCsv(rawCsv: String, nowMillis: Long = System.currentTimeMillis()): CsvImportPreview {
        val cleanedRaw = rawCsv.removePrefix("\uFEFF")
        require(cleanedRaw.isNotBlank()) { "Selected CSV file is empty." }
        require(!looksBinary(cleanedRaw)) {
            "This file does not appear to be a readable text CSV. Please export a .csv file from Google Chrome, Bitwarden, or another password manager."
        }

        val (cleanedInput, explicitDelimiter) = stripExcelSepDirective(cleanedRaw)
        require(cleanedInput.isNotBlank()) { "Selected CSV file is empty." }

        val delimiter = explicitDelimiter ?: detectDelimiter(cleanedInput)
        val rows = parseCsvRows(cleanedInput, delimiter)
            .filter { row -> row.any { it.isNotBlank() } }

        require(rows.size >= 2) {
            "CSV must include a header row and at least one entry."
        }

        val headerIndex = buildHeaderIndex(rows.first())
        val format = detectFormat(headerIndex)
        require(format != null) {
            "Unrecognized CSV columns. Supported formats: Google Chrome, Bitwarden, 1Password, Proton Pass, LastPass, KeePass, or generic vault/2FA CSV."
        }

        val items = mutableListOf<DecryptedVaultItem>()
        var passwordCount = 0
        var authenticatorCount = 0
        var noteCount = 0
        var wifiCount = 0
        var apiKeyCount = 0
        var recoveryCount = 0
        var personalInfoCount = 0
        var cardCount = 0
        var cryptoCount = 0
        var licenseCount = 0
        var cookieCount = 0
        var skippedRows = 0

        for (rowIdx in 1 until rows.size) {
            val row = rows[rowIdx]
            val parsed = when (format) {
                CsvImportFormat.BITWARDEN -> parseBitwardenRow(row, headerIndex, nowMillis)
                CsvImportFormat.CHROME,
                CsvImportFormat.GENERIC -> parseUnifiedRow(row, headerIndex, nowMillis)
            }
            if (parsed.isEmpty()) {
                skippedRows++
            } else {
                parsed.forEach { item ->
                    items += item
                    when (item.category) {
                        VaultCategory.PASSWORD -> passwordCount++
                        VaultCategory.AUTHENTICATOR -> authenticatorCount++
                        VaultCategory.SECURE_NOTE -> noteCount++
                        VaultCategory.WIFI -> wifiCount++
                        VaultCategory.API_KEY -> apiKeyCount++
                        VaultCategory.RECOVERY_CODES -> recoveryCount++
                        VaultCategory.PERSONAL_INFO -> personalInfoCount++
                        VaultCategory.BANK_CARD -> cardCount++
                        VaultCategory.CRYPTO_WALLET -> cryptoCount++
                        VaultCategory.SOFTWARE_LICENSE -> licenseCount++
                        VaultCategory.COOKIE -> cookieCount++
                        VaultCategory.PASSKEY -> Unit
                    }
                }
            }
        }

        require(items.isNotEmpty()) {
            "No valid passwords, 2FA keys, or notes were found in this CSV file."
        }

        return CsvImportPreview(
            format = format,
            items = items,
            passwordCount = passwordCount,
            authenticatorCount = authenticatorCount,
            noteCount = noteCount,
            skippedRows = skippedRows,
            wifiCount = wifiCount,
            apiKeyCount = apiKeyCount,
            recoveryCount = recoveryCount,
            personalInfoCount = personalInfoCount,
            cardCount = cardCount,
            cryptoCount = cryptoCount,
            licenseCount = licenseCount,
            cookieCount = cookieCount
        )
    }

    private fun stripExcelSepDirective(text: String): Pair<String, Char?> {
        val firstNewlineIdx = text.indexOfFirst { it == '\n' || it == '\r' }
        val firstLine = (if (firstNewlineIdx >= 0) text.substring(0, firstNewlineIdx) else text)
            .trim()
            .removeSurrounding("\"")
        if (firstLine.startsWith("sep=", ignoreCase = true) && firstLine.length in 5..6) {
            val sepSpec = firstLine.substring(4)
            val parsedSep: Char? = when (sepSpec) {
                "," -> ','
                ";" -> ';'
                "\t", "\\t" -> '\t'
                else -> null
            }
            if (parsedSep != null && firstNewlineIdx >= 0) {
                var nextStart = firstNewlineIdx + 1
                if (text[firstNewlineIdx] == '\r' && nextStart < text.length && text[nextStart] == '\n') {
                    nextStart++
                }
                return text.substring(nextStart) to parsedSep
            }
        }
        return text to null
    }

    private fun looksBinary(text: String): Boolean {
        val sampleLimit = minOf(text.length, 4096)
        if (sampleLimit == 0) return false
        var controlChars = 0
        for (i in 0 until sampleLimit) {
            val ch = text[i]
            if (ch == '\u0000' || ch == '\uFFFD') return true
            if (ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') {
                controlChars++
            }
        }
        return controlChars > sampleLimit / 20
    }

    private fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        var inQuotes = false
        var commaCount = 0
        var semicolonCount = 0
        var tabCount = 0
        for (ch in firstLine) {
            when (ch) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) commaCount++
                ';' -> if (!inQuotes) semicolonCount++
                '\t' -> if (!inQuotes) tabCount++
            }
        }
        return when {
            commaCount == 0 && tabCount > 0 -> '\t'
            commaCount == 0 && semicolonCount > 0 -> ';'
            else -> ','
        }
    }

    private fun buildHeaderIndex(rawHeaders: List<String>): Map<String, Int> {
        val indexMap = LinkedHashMap<String, Int>(rawHeaders.size * 2)
        // Exact lowercase keys take precedence
        rawHeaders.forEachIndexed { index, raw ->
            val exact = raw.removePrefix("\uFEFF").trim().lowercase(Locale.US)
            if (exact.isNotEmpty() && !indexMap.containsKey(exact)) {
                indexMap[exact] = index
            }
        }
        // Space/hyphen -> underscore alias
        rawHeaders.forEachIndexed { index, raw ->
            val exact = raw.removePrefix("\uFEFF").trim().lowercase(Locale.US)
            if (exact.isNotEmpty()) {
                val underscore = exact.replace(Regex("[\\s\\-]+"), "_")
                if (!indexMap.containsKey(underscore)) {
                    indexMap[underscore] = index
                }
                val compact = exact.replace(Regex("[\\s_\\-]+"), "")
                if (!indexMap.containsKey(compact)) {
                    indexMap[compact] = index
                }
            }
        }
        return indexMap
    }

    private fun detectFormat(headerIndex: Map<String, Int>): CsvImportFormat? {
        val keys = headerIndex.keys
        if ("login_username" in keys || "login_password" in keys || "login_totp" in keys ||
            ("type" in keys && "login_uri" in keys)
        ) {
            return CsvImportFormat.BITWARDEN
        }
        if ("type" !in keys &&
            ("url" in keys || "origin_url" in keys) &&
            ("username" in keys || "username_value" in keys) &&
            ("password" in keys || "password_value" in keys)
        ) {
            return CsvImportFormat.CHROME
        }

        val hasPasswordCol = hasAnyKey(keys, PASSWORD_KEYS)
        val hasLoginTargetCol = hasAnyKey(keys, LOGIN_TARGET_KEYS)
        if (hasPasswordCol && hasLoginTargetCol) {
            return CsvImportFormat.GENERIC
        }

        val hasExplicitTotpCol = hasAnyKey(keys, EXPLICIT_TOTP_KEYS) ||
            ("secret" in keys && hasAnyKey(keys, TOTP_PAIRING_KEYS))
        if (hasExplicitTotpCol) {
            return CsvImportFormat.GENERIC
        }

        val hasWifiCol = "ssid" in keys || "network_name" in keys || "wifi_password" in keys
        val hasApiCol = "api_key" in keys || "access_token" in keys || "endpoint_url" in keys
        val hasRecoveryCol = "recovery_codes" in keys || "backup_codes" in keys
        val hasCookieCol = "cookies" in keys || "cookies_data" in keys
        if (hasWifiCol || hasApiCol || hasRecoveryCol || hasCookieCol) {
            return CsvImportFormat.GENERIC
        }

        val hasTypeCol = "type" in keys || "item_type" in keys || "entry_type" in keys
        val hasContentOrMetaCol = hasAnyKey(keys, NOTE_KEYS) || "name" in keys || "title" in keys || "service" in keys
        if (hasTypeCol && hasContentOrMetaCol) {
            return CsvImportFormat.GENERIC
        }

        val hasNotesCol = hasAnyKey(keys, NOTE_KEYS)
        val hasTitleCol = "title" in keys || "name" in keys || "service" in keys
        if (hasNotesCol && hasTitleCol) {
            return CsvImportFormat.GENERIC
        }

        return null
    }

    private fun parseUnifiedRow(
        row: List<String>,
        headerIndex: Map<String, Int>,
        nowMillis: Long
    ): List<DecryptedVaultItem> {
        val rawType = row.valueFor(headerIndex, "type", "item_type", "entry_type").trim().lowercase(Locale.US)
        val rawName = row.valueFor(headerIndex, "name", "title", "service", "service_name", "account_title", "app").trim()
        val rawUrl = row.valueFor(
            headerIndex,
            "url", "origin_url", "website", "website_url", "uri", "site", "site_url", "login_url", "login_uri", "hostname"
        ).trim()
        val rawUser = row.valueFor(
            headerIndex,
            "username", "username_value", "user_name", "user", "login", "login_username"
        ).trim()
        val rawEmail = row.valueFor(headerIndex, "email", "email_address").trim()
        val rawPassword = row.valueFor(headerIndex, "password", "password_value", "pass", "passphrase", "login_password")
        val rawNote = row.valueFor(headerIndex, "note", "notes", "comments", "comment", "extra", "content").trim()
        val rawFolder = row.valueFor(
            headerIndex,
            "folder", "vault", "grouping", "group", "tags", "category", "category_label"
        ).trim()
        val favoriteRaw = row.valueFor(headerIndex, "favorite", "fav", "starred").trim().lowercase(Locale.US)
        val isFavorite = favoriteRaw == "1" || favoriteRaw == "true" || favoriteRaw == "yes"

        val hasApiCols = "api_key" in headerIndex || "access_token" in headerIndex
        val totpCandidateKeys = if (hasApiCols || rawType in API_TYPE_NAMES) {
            EXPLICIT_TOTP_KEYS
        } else {
            EXPLICIT_TOTP_KEYS + "secret"
        }
        val rawTotp = row.valueFor(headerIndex, *totpCandidateKeys).trim()
        val rawIssuer = row.valueFor(headerIndex, "issuer", "provider").trim()
        val rawAccountName = row.valueFor(headerIndex, "account_name", "account").trim()
        val rawAlgo = row.valueFor(headerIndex, "algorithm", "algo").trim()
        val rawDigits = row.valueFor(headerIndex, "digits").trim().toIntOrNull()
        val rawPeriod = row.valueFor(headerIndex, "period", "period_seconds").trim().toIntOrNull()

        // 1. Wi-Fi Network
        val rawSsid = row.valueFor(headerIndex, "ssid", "network_name").trim()
        val rawWifiPass = row.valueFor(headerIndex, "wifi_password")
        if (rawType in WIFI_TYPE_NAMES || (rawType.isEmpty() && (rawSsid.isNotEmpty() || rawWifiPass.isNotEmpty()))) {
            val ssid = rawSsid.ifBlank { rawName }
            val wifiPass = rawWifiPass.ifEmpty { rawPassword }
            if (ssid.isBlank() && wifiPass.isBlank() && rawNote.isBlank()) return emptyList()
            val security = row.valueFor(headerIndex, "security", "security_type", "encryption")
                .trim()
                .ifBlank { "WPA2/WPA3" }
            val payload = VaultSecretPayload.WifiNetwork(
                networkName = ssid.ifBlank { "Imported Wi-Fi" },
                password = wifiPass,
                securityType = security,
                notes = rawNote
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 2. Recovery Codes
        val rawRecoveryCodes = row.valueFor(headerIndex, "recovery_codes", "backup_codes", "codes").trim()
        if (rawType in RECOVERY_TYPE_NAMES || (rawType.isEmpty() && rawRecoveryCodes.isNotEmpty())) {
            val source = rawRecoveryCodes.ifBlank { rawNote }.ifBlank { rawPassword }
            val entries = parseRecoveryCodesList(source)
            if (entries.isEmpty() && rawNote.isBlank()) return emptyList()
            val payload = VaultSecretPayload.RecoveryCodes(
                serviceName = rawName.ifBlank { extractHost(rawUrl) }.ifBlank { "Imported Recovery Codes" },
                codes = entries,
                notes = if (rawRecoveryCodes.isNotBlank()) rawNote else ""
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 3. API Keys & Tokens
        val rawApiKey = row.valueFor(headerIndex, "api_key").trim()
        val rawAccessToken = row.valueFor(headerIndex, "access_token", "token").trim()
        val rawEndpoint = row.valueFor(headerIndex, "endpoint", "endpoint_url").trim()
        val rawApiSecret = row.valueFor(headerIndex, "secret", "api_secret").trim()
        if (rawType in API_TYPE_NAMES ||
            (rawType.isEmpty() && (rawApiKey.isNotEmpty() || rawAccessToken.isNotEmpty() || rawEndpoint.isNotEmpty()))
        ) {
            val effectiveApiKey = rawApiKey.ifEmpty { if (rawType in API_TYPE_NAMES) rawPassword else "" }
            if (effectiveApiKey.isEmpty() && rawAccessToken.isEmpty() && rawApiSecret.isEmpty() && rawNote.isEmpty()) {
                return emptyList()
            }
            val payload = VaultSecretPayload.ApiKeyToken(
                serviceName = rawName.ifBlank { extractHost(rawEndpoint.ifBlank { rawUrl }) }.ifBlank { "Imported API Key" },
                apiKey = effectiveApiKey,
                accessToken = rawAccessToken,
                secret = rawApiSecret,
                endpointUrl = rawEndpoint.ifBlank { rawUrl },
                notes = rawNote,
                categoryLabel = rawFolder.ifBlank { "Development" }
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 4. Personal Info / Identity
        if (rawType in PERSONAL_TYPE_NAMES) {
            val fullName = row.valueFor(headerIndex, "full_name", "fullname").trim().ifBlank { rawUser }
            val phone = row.valueFor(headerIndex, "phone", "phone_number", "mobile").trim()
            val address = row.valueFor(headerIndex, "address", "street").trim()
            val extra = row.valueFor(headerIndex, "additional_info").trim().ifBlank { rawNote }
            val email = rawEmail.ifBlank { rawUser.takeIf { it.contains('@') && !it.contains(' ') }.orEmpty() }
            if (rawName.isBlank() && fullName.isBlank() && email.isBlank() && phone.isBlank() && address.isBlank() && extra.isBlank()) {
                return emptyList()
            }
            val payload = VaultSecretPayload.PersonalInfo(
                title = rawName.ifBlank { fullName }.ifBlank { "Imported Personal Info" },
                fullName = fullName,
                email = email,
                phone = phone,
                address = address,
                additionalInfo = extra
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 4b. Bank Cards
        if (rawType in CARD_TYPE_NAMES) {
            val cardNum = row.valueFor(headerIndex, "card_number", "number").trim()
                .ifBlank { rawPassword.trim() }
            val holder = row.valueFor(headerIndex, "cardholder", "cardholder_name", "holder").trim()
                .ifBlank { rawUser }
            val expMonth = row.valueFor(headerIndex, "expiry_month", "exp_month").trim()
            val expYear = row.valueFor(headerIndex, "expiry_year", "exp_year").trim()
            val cvv = row.valueFor(headerIndex, "cvv", "cvc", "security_code").trim()
            val pin = row.valueFor(headerIndex, "pin").trim()
            if (rawName.isBlank() && cardNum.isBlank() && holder.isBlank() && rawNote.isBlank()) {
                return emptyList()
            }
            var parsedMonth = expMonth
            var parsedYear = expYear
            var parsedCvv = cvv
            var parsedPin = pin
            val remainingNoteLines = mutableListOf<String>()
            rawNote.lines().forEach { line ->
                val trimmed = line.trim()
                when {
                    parsedMonth.isBlank() && parsedYear.isBlank() && trimmed.startsWith("Expiry:", ignoreCase = true) -> {
                        val expParts = trimmed.substringAfter(':').trim().split('/')
                        if (expParts.size == 2) {
                            parsedMonth = expParts[0].trim()
                            parsedYear = expParts[1].trim()
                        }
                    }
                    parsedCvv.isBlank() && trimmed.startsWith("CVV:", ignoreCase = true) -> {
                        parsedCvv = trimmed.substringAfter(':').trim()
                    }
                    parsedPin.isBlank() && trimmed.startsWith("PIN:", ignoreCase = true) -> {
                        parsedPin = trimmed.substringAfter(':').trim()
                    }
                    trimmed.isNotEmpty() -> remainingNoteLines += trimmed
                }
            }
            val payload = VaultSecretPayload.BankCard(
                cardName = rawName.ifBlank { "Imported Card" },
                cardholderName = holder,
                cardNumber = cardNum,
                expiryMonth = parsedMonth,
                expiryYear = parsedYear,
                cvv = parsedCvv,
                pin = parsedPin,
                notes = remainingNoteLines.joinToString("\n")
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 4c. Website Cookies
        val rawCookiesCol = row.valueFor(headerIndex, "cookies", "cookies_data", "cookie").trim()
        if (rawType in COOKIE_TYPE_NAMES || (rawType.isEmpty() && rawCookiesCol.isNotEmpty())) {
            val cookiesPayload = rawCookiesCol.ifBlank { rawPassword.trim() }.ifBlank { rawNote }
            if (rawName.isBlank() && cookiesPayload.isBlank()) return emptyList()
            val parsedSummary = CookieParserHelper.parse(cookiesPayload)
            var parsedExpiry = row.valueFor(headerIndex, "expires", "expires_at", "expiry").trim()
            val remainingNoteLines = mutableListOf<String>()
            if (rawCookiesCol.isNotBlank() || rawPassword.isNotBlank()) {
                rawNote.lines().forEach { line ->
                    val trimmedLine = line.trim()
                    if (parsedExpiry.isBlank() && trimmedLine.startsWith("Expires:", ignoreCase = true)) {
                        parsedExpiry = trimmedLine.substringAfter(':').trim()
                    } else if (trimmedLine.isNotEmpty()) {
                        remainingNoteLines += trimmedLine
                    }
                }
            }
            val effectiveUrl = rawUrl.ifBlank {
                parsedSummary.primaryDomain.takeIf { it.isNotBlank() }?.let { "https://$it" }.orEmpty()
            }
            val effectiveService = rawName
                .ifBlank { CookieParserHelper.inferServiceName(effectiveUrl) }
                .ifBlank { "Imported Cookies" }
            val effectiveFormat = rawFolder.ifBlank { parsedSummary.formatLabel }
            val payload = VaultSecretPayload.CookieSession(
                serviceName = effectiveService,
                websiteUrl = effectiveUrl,
                accountLabel = rawUser.ifBlank { rawEmail },
                cookiesData = cookiesPayload,
                formatLabel = effectiveFormat,
                expiresAt = parsedExpiry.ifBlank { parsedSummary.earliestExpiryIso },
                notes = remainingNoteLines.joinToString("\n")
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 5. Explicit Secure Note
        if (rawType in NOTE_TYPE_NAMES) {
            if (rawName.isBlank() && rawNote.isBlank()) return emptyList()
            val payload = VaultSecretPayload.SecureNote(
                title = rawName.ifBlank { "Imported Note" },
                content = rawNote,
                categoryLabel = rawFolder.ifBlank { "Private" }
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 6. Explicit 2FA / Authenticator row
        if (rawType in TOTP_TYPE_NAMES) {
            val totpSource = rawTotp.ifBlank { rawPassword.trim() }
            val issuerFallback = rawIssuer.ifBlank { rawName }.ifBlank { extractHost(rawUrl) }
            val accountFallback = rawAccountName.ifBlank { rawUser }.ifBlank { rawEmail }
            val totpPayload = parseTotpField(
                rawTotp = totpSource,
                fallbackIssuer = issuerFallback,
                fallbackAccount = accountFallback,
                folderName = rawFolder,
                overrideAlgorithm = rawAlgo,
                overrideDigits = rawDigits,
                overridePeriod = rawPeriod
            ) ?: return emptyList()
            return listOf(buildItem(totpPayload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        // 7. Standard Login + optional TOTP, 2FA-only, or Notes-only row
        if (rawPassword.isEmpty() && rawUser.isEmpty() && rawEmail.isEmpty() && rawNote.isEmpty() && rawTotp.isEmpty()) {
            return emptyList()
        }

        val host = extractHost(rawUrl)
        val appPkg = extractAndroidPackageName(rawUrl)
        val serviceName = rawName.ifBlank { rawIssuer }.ifBlank { host }.ifBlank { appPkg.orEmpty() }
            .ifBlank { "Imported Login" }

        val parsedTotp = if (rawTotp.isNotBlank()) {
            parseTotpField(
                rawTotp = rawTotp,
                fallbackIssuer = rawIssuer.ifBlank { serviceName },
                fallbackAccount = rawAccountName.ifBlank { rawUser }.ifBlank { rawEmail },
                folderName = rawFolder,
                overrideAlgorithm = rawAlgo,
                overrideDigits = rawDigits,
                overridePeriod = rawPeriod
            )
        } else {
            null
        }

        val imported = mutableListOf<DecryptedVaultItem>()

        // If row is strictly 2FA-only (valid TOTP, no password, no URL, no notes) -> put ONLY in Authenticator
        val isStrictlyTotpOnly = parsedTotp != null &&
            rawPassword.isEmpty() &&
            rawUrl.isEmpty() &&
            rawNote.isEmpty()

        // If CSV has no password column and row has note + no login/2FA fields -> put in Secure Notes
        val hasPasswordColumn = hasAnyKey(headerIndex.keys, PASSWORD_KEYS)
        val isNoteOnlyRow = !hasPasswordColumn &&
            parsedTotp == null &&
            rawPassword.isEmpty() &&
            rawUrl.isEmpty() &&
            rawUser.isEmpty() &&
            rawEmail.isEmpty() &&
            rawNote.isNotEmpty()

        when {
            isStrictlyTotpOnly -> {
                imported += buildItem(parsedTotp, isFavorite = isFavorite, nowMillis = nowMillis)
            }
            isNoteOnlyRow -> {
                val notePayload = VaultSecretPayload.SecureNote(
                    title = rawName.ifBlank { "Imported Note" },
                    content = rawNote,
                    categoryLabel = rawFolder.ifBlank { "Private" }
                )
                imported += buildItem(notePayload, isFavorite = isFavorite, nowMillis = nowMillis)
            }
            else -> {
                val effectiveUser = rawUser.ifBlank { rawAccountName }
                val hasLoginData = rawPassword.isNotEmpty() || effectiveUser.isNotEmpty() ||
                    rawEmail.isNotEmpty() || rawNote.isNotEmpty()
                if (hasLoginData) {
                    val (username, email) = splitUsernameAndEmail(effectiveUser, rawEmail)
                    val passwordPayload = VaultSecretPayload.PasswordAccount(
                        serviceName = serviceName,
                        username = username,
                        email = email,
                        password = rawPassword,
                        websiteUrl = rawUrl,
                        notes = rawNote,
                        categoryLabel = rawFolder.ifBlank { "Imported" }
                    )
                    imported += buildItem(passwordPayload, isFavorite = isFavorite, nowMillis = nowMillis)
                }
                if (parsedTotp != null) {
                    imported += buildItem(parsedTotp, isFavorite = isFavorite, nowMillis = nowMillis)
                }
            }
        }

        return imported
    }

    private fun parseBitwardenRow(
        row: List<String>,
        headerIndex: Map<String, Int>,
        nowMillis: Long
    ): List<DecryptedVaultItem> {
        val folder = row.valueFor(headerIndex, "folder").trim()
        val favoriteRaw = row.valueFor(headerIndex, "favorite").trim().lowercase(Locale.US)
        val isFavorite = favoriteRaw == "1" || favoriteRaw == "true" || favoriteRaw == "yes"
        val itemType = row.valueFor(headerIndex, "type").trim().lowercase(Locale.US)
        val rawName = row.valueFor(headerIndex, "name").trim()
        val rawNotes = row.valueFor(headerIndex, "notes", "note").trim()
        val rawFields = row.valueFor(headerIndex, "fields").trim()
        val rawUris = row.valueFor(headerIndex, "login_uri", "uri", "url").trim()
        val rawUsername = row.valueFor(headerIndex, "login_username", "username").trim()
        val rawPassword = row.valueFor(headerIndex, "login_password", "password")
        val rawTotp = row.valueFor(headerIndex, "login_totp", "totp").trim()

        if (itemType in NOTE_TYPE_NAMES) {
            val combinedNote = listOfNotNull(
                rawNotes.takeIf { it.isNotBlank() },
                rawFields.takeIf { it.isNotBlank() }?.let { "Custom fields:\n$it" }
            ).joinToString("\n\n")
            if (rawName.isBlank() && combinedNote.isBlank()) return emptyList()
            val payload = VaultSecretPayload.SecureNote(
                title = rawName.ifBlank { "Imported Note" },
                content = combinedNote,
                categoryLabel = folder.ifBlank { "Private" }
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        if (itemType in PERSONAL_TYPE_NAMES) {
            val parsedFields = parseKeyValueLines(rawFields)
            val fullName = parsedFields["name"].orEmpty()
                .ifBlank { parsedFields["full name"].orEmpty() }
                .ifBlank { rawUsername }
            val email = parsedFields["email"].orEmpty()
                .ifBlank { rawUsername.takeIf { it.contains('@') && !it.contains(' ') }.orEmpty() }
            val phone = parsedFields["phone"].orEmpty()
            val address = listOfNotNull(
                parsedFields["address1"]?.takeIf { it.isNotBlank() },
                parsedFields["address2"]?.takeIf { it.isNotBlank() },
                parsedFields["city"]?.takeIf { it.isNotBlank() },
                parsedFields["country"]?.takeIf { it.isNotBlank() }
            ).joinToString(", ").ifBlank { parsedFields["address"].orEmpty() }
            val combinedExtra = listOfNotNull(
                rawNotes.takeIf { it.isNotBlank() },
                rawFields.takeIf { it.isNotBlank() }
            ).joinToString("\n\n")
            if (combinedExtra.isBlank() && fullName.isBlank() && email.isBlank() && phone.isBlank() && address.isBlank()) {
                return emptyList()
            }
            val payload = VaultSecretPayload.PersonalInfo(
                title = rawName.ifBlank { fullName }.ifBlank { "Imported Identity" },
                fullName = fullName,
                email = email,
                phone = phone,
                address = address,
                additionalInfo = combinedExtra
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        if (itemType.isNotEmpty() && itemType != "login") {
            val fallbackText = listOfNotNull(
                rawNotes.takeIf { it.isNotBlank() },
                rawFields.takeIf { it.isNotBlank() }
            ).joinToString("\n\n")
            if (fallbackText.isBlank()) return emptyList()
            val payload = VaultSecretPayload.SecureNote(
                title = rawName.ifBlank { "Imported ${itemType.replaceFirstChar { it.uppercase() }}" },
                content = fallbackText,
                categoryLabel = folder.ifBlank { "Imported" }
            )
            return listOf(buildItem(payload, isFavorite = isFavorite, nowMillis = nowMillis))
        }

        val uriLines = rawUris.split('\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val primaryUrl = uriLines.firstOrNull().orEmpty()
        val extraUrlsNote = if (uriLines.size > 1) {
            "Additional URLs:\n" + uriLines.drop(1).joinToString("\n")
        } else {
            null
        }
        val combinedNotes = listOfNotNull(
            rawNotes.takeIf { it.isNotBlank() },
            extraUrlsNote,
            rawFields.takeIf { it.isNotBlank() }?.let { "Custom fields:\n$it" }
        ).joinToString("\n\n")

        val serviceName = rawName
            .ifBlank { extractHost(primaryUrl) }
            .ifBlank { extractAndroidPackageName(primaryUrl).orEmpty() }
            .ifBlank { "Imported Login" }
        val imported = mutableListOf<DecryptedVaultItem>()

        val parsedTotp = if (rawTotp.isNotBlank()) {
            parseTotpField(
                rawTotp = rawTotp,
                fallbackIssuer = serviceName,
                fallbackAccount = rawUsername,
                folderName = folder
            )
        } else {
            null
        }

        val hasLoginFields = rawPassword.isNotEmpty() ||
            primaryUrl.isNotEmpty() ||
            combinedNotes.isNotEmpty() ||
            (rawUsername.isNotEmpty() && parsedTotp == null)

        if (hasLoginFields) {
            val (username, email) = splitUsernameAndEmail(rawUsername, "")
            imported += buildItem(
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = serviceName,
                    username = username,
                    email = email,
                    password = rawPassword,
                    websiteUrl = primaryUrl,
                    notes = combinedNotes,
                    categoryLabel = folder.ifBlank { "Imported" }
                ),
                isFavorite = isFavorite,
                nowMillis = nowMillis
            )
        }

        if (parsedTotp != null) {
            imported += buildItem(
                payload = parsedTotp,
                isFavorite = isFavorite,
                nowMillis = nowMillis
            )
        }

        return imported
    }

    private fun parseRecoveryCodesList(raw: String): List<RecoveryCodeEntry> {
        if (raw.isBlank()) return emptyList()
        return raw.split('\n', '\r', ',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { RecoveryCodeEntry(code = it, used = false) }
    }

    private fun parseKeyValueLines(rawFields: String): Map<String, String> {
        if (rawFields.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        rawFields.lineSequence().forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val key = line.substring(0, colonIdx).trim().lowercase(Locale.US)
                val value = line.substring(colonIdx + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    private fun parseTotpField(
        rawTotp: String,
        fallbackIssuer: String,
        fallbackAccount: String,
        folderName: String,
        overrideAlgorithm: String = "",
        overrideDigits: Int? = null,
        overridePeriod: Int? = null
    ): VaultSecretPayload.AuthenticatorAccount? {
        val trimmed = rawTotp.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
            val parsed = runCatching { OtpAuthUriParser.parse(trimmed) }.getOrNull() ?: return null
            return parsed.copy(
                issuer = parsed.issuer.ifBlank { fallbackIssuer },
                accountName = parsed.accountName.ifBlank { fallbackAccount.ifBlank { fallbackIssuer } },
                folderName = folderName.ifBlank { parsed.folderName }
            )
        }
        val normalizedSecret = trimmed
            .replace(" ", "")
            .replace("-", "")
            .uppercase(Locale.US)
        if (!Base32Codec.isValid(normalizedSecret)) return null

        val algorithm = when (overrideAlgorithm.replace("-", "").trim().uppercase(Locale.US)) {
            "", "SHA1" -> TotpAlgorithm.SHA1
            "SHA256" -> TotpAlgorithm.SHA256
            "SHA512" -> TotpAlgorithm.SHA512
            else -> TotpAlgorithm.SHA1
        }
        val digits = if (overrideDigits == 8) 8 else 6
        val period = overridePeriod?.takeIf { it in 5..300 } ?: 30

        return VaultSecretPayload.AuthenticatorAccount(
            accountName = fallbackAccount.ifBlank { fallbackIssuer.ifBlank { "Imported 2FA" } },
            issuer = fallbackIssuer,
            secretBase32 = normalizedSecret,
            algorithm = algorithm,
            digits = digits,
            periodSeconds = period,
            folderName = folderName
        )
    }

    private fun buildItem(
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        nowMillis: Long
    ): DecryptedVaultItem {
        val (title, subtitle) = payload.nonSecretDisplayMetadata()
        return DecryptedVaultItem(
            id = UUID.randomUUID().toString(),
            category = payload.category(),
            title = title,
            subtitle = subtitle,
            isFavorite = isFavorite,
            createdAt = nowMillis,
            updatedAt = nowMillis,
            payload = payload
        )
    }

    private fun splitUsernameAndEmail(rawUser: String, rawEmail: String): Pair<String, String> {
        if (rawEmail.isNotBlank()) return rawUser to rawEmail
        val looksLikeEmail = rawUser.contains('@') && !rawUser.contains(' ')
        return if (looksLikeEmail) {
            "" to rawUser
        } else {
            rawUser to ""
        }
    }

    internal fun extractHost(rawUrl: String): String {
        val cleaned = rawUrl.trim()
        if (cleaned.isBlank() || cleaned.contains(' ')) return ""
        val schemeIdx = cleaned.indexOf("://")
        val withoutScheme = if (schemeIdx >= 0) {
            val scheme = cleaned.substring(0, schemeIdx).lowercase(Locale.US)
            if (scheme != "http" && scheme != "https") return ""
            cleaned.substring(schemeIdx + 3)
        } else {
            val beforeSlash = cleaned.substringBefore('/')
            val colonIdx = beforeSlash.indexOf(':')
            if (colonIdx >= 0) {
                val afterColon = beforeSlash.substring(colonIdx + 1)
                if (afterColon.isEmpty() || !afterColon.all { it.isDigit() }) return ""
            }
            cleaned
        }
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostOnly = authority.substringAfter('@', authority).substringBefore(':')
        return hostOnly.removePrefix("www.")
    }

    internal fun extractAndroidPackageName(rawUrl: String): String? {
        val cleaned = rawUrl.trim()
        val schemeIdx = cleaned.indexOf("://")
        if (schemeIdx <= 0) return null
        val scheme = cleaned.substring(0, schemeIdx).lowercase(Locale.US)
        if (scheme != "android" && scheme != "androidapp") return null
        val authority = cleaned.substring(schemeIdx + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        val pkg = authority.substringAfter('@', authority).trim().trimEnd('.')
        return pkg.takeIf { it.contains('.') && !it.contains(' ') }
    }

    private fun hasAnyKey(keys: Set<String>, candidates: Array<String>): Boolean {
        for (c in candidates) {
            if (c in keys) return true
        }
        return false
    }

    private fun List<String>.valueFor(
        headerIndex: Map<String, Int>,
        vararg candidateKeys: String
    ): String {
        for (key in candidateKeys) {
            val idx = headerIndex[key] ?: continue
            if (idx in indices) {
                return this[idx]
            }
        }
        return ""
    }

    /**
     * Strict RFC 4180 CSV parser supporting embedded newlines inside quoted fields,
     * escaped double quotes (`""`), CRLF/LF/CR line endings, and UTF-8 BOM.
     */
    internal fun parseCsvRows(rawCsv: String, delimiter: Char = ','): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val length = rawCsv.length

        fun appendChar(ch: Char) {
            require(field.length < MAX_FIELD_CHARS) {
                "CSV field is unexpectedly large and could not be imported safely."
            }
            field.append(ch)
        }

        fun finishRow() {
            currentRow.add(field.toString())
            field.clear()
            require(rows.size < MAX_ROWS) {
                "CSV exceeds the maximum supported limit of $MAX_ROWS rows."
            }
            rows.add(currentRow)
            currentRow = mutableListOf()
        }

        while (i < length) {
            val ch = rawCsv[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < length && rawCsv[i + 1] == '"') {
                        appendChar('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    appendChar(ch)
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (field.isEmpty()) {
                            inQuotes = true
                        } else {
                            appendChar(ch)
                        }
                    }
                    delimiter -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r' -> {
                        if (i + 1 < length && rawCsv[i + 1] == '\n') {
                            i++
                        }
                        finishRow()
                    }
                    '\n' -> finishRow()
                    else -> appendChar(ch)
                }
            }
            i++
        }

        require(!inQuotes) {
            "Malformed CSV file: unclosed quotation mark detected."
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            finishRow()
        }
        return rows
    }

    private val PASSWORD_KEYS = arrayOf("password", "pass", "password_value", "passphrase", "login_password")
    private val LOGIN_TARGET_KEYS = arrayOf(
        "username", "username_value", "user_name", "user", "login",
        "email", "email_address",
        "url", "origin_url", "website", "website_url", "uri", "site", "site_url", "login_url", "login_uri", "hostname",
        "name", "title", "service", "service_name", "account", "app"
    )
    private val EXPLICIT_TOTP_KEYS = arrayOf(
        "totp", "login_totp", "otpauth", "otp_auth", "otpauth_uri", "otp",
        "otp_secret", "otpsecret", "2fa", "2fa_secret", "totp_secret",
        "secret_base32", "base32", "two_factor", "authenticator"
    )
    private val TOTP_PAIRING_KEYS = arrayOf(
        "issuer", "account", "account_name", "service", "service_name", "name", "title",
        "algorithm", "digits", "period"
    )
    private val NOTE_KEYS = arrayOf("note", "notes", "comments", "comment", "extra", "content")

    private val WIFI_TYPE_NAMES = setOf("wifi", "wi-fi", "wireless", "network")
    private val RECOVERY_TYPE_NAMES = setOf("recovery", "recovery_codes", "recovery codes", "backup_codes", "backup codes")
    private val API_TYPE_NAMES = setOf("api", "api_key", "apikey", "token", "sshkey", "ssh_key")
    private val PERSONAL_TYPE_NAMES = setOf("identity", "personal", "personal_info", "personal info")
    private val CARD_TYPE_NAMES = setOf("card", "bank_card", "bank card", "credit_card", "credit card", "payment_card")
    private val COOKIE_TYPE_NAMES = setOf("cookie", "cookies", "session_cookie", "session_cookies", "website_cookies")
    private val NOTE_TYPE_NAMES = setOf("note", "secure_note", "securenote", "secure note")
    private val TOTP_TYPE_NAMES = setOf("totp", "2fa", "authenticator", "otp")
}
