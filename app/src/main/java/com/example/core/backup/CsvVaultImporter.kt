package com.example.core.backup

import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.domain.repository.category
import com.example.domain.repository.nonSecretDisplayMetadata
import com.example.features.authenticator.Base32Codec
import com.example.features.authenticator.OtpAuthUriParser
import java.util.Locale
import java.util.UUID

enum class CsvImportFormat(val displayName: String) {
    CHROME("Google Chrome / Chromium CSV"),
    BITWARDEN("Bitwarden CSV"),
    GENERIC("Generic Password CSV")
}

data class CsvImportPreview(
    val format: CsvImportFormat,
    val items: List<DecryptedVaultItem>,
    val passwordCount: Int,
    val authenticatorCount: Int,
    val noteCount: Int,
    val skippedRows: Int
)

object CsvVaultImporter {

    private const val MAX_ROWS = 10_000
    private const val MAX_FIELD_CHARS = 32_768

    fun parseCsv(rawCsv: String, nowMillis: Long = System.currentTimeMillis()): CsvImportPreview {
        val cleanedInput = rawCsv.removePrefix("\uFEFF")
        require(cleanedInput.isNotBlank()) { "Selected CSV file is empty." }
        require(!looksBinary(cleanedInput)) {
            "This file does not appear to be a readable text CSV. Please export a .csv file from Google Chrome, Bitwarden, or another password manager."
        }

        val delimiter = detectDelimiter(cleanedInput)
        val rows = parseCsvRows(cleanedInput, delimiter)
            .filter { row -> row.any { it.isNotBlank() } }

        require(rows.size >= 2) {
            "CSV must include a header row and at least one entry."
        }

        val rawHeaders = rows.first()
        val headerIndex = rawHeaders.mapIndexedNotNull { index, header ->
            val key = header.removePrefix("\uFEFF").trim().lowercase(Locale.US)
            if (key.isNotEmpty()) key to index else null
        }.toMap()

        val format = detectFormat(headerIndex)
        require(format != null) {
            "Unrecognized CSV columns. Supported formats: Google Chrome (name, url, username, password) or Bitwarden CSV."
        }

        val items = mutableListOf<DecryptedVaultItem>()
        var passwordCount = 0
        var authenticatorCount = 0
        var noteCount = 0
        var skippedRows = 0

        for (rowIdx in 1 until rows.size) {
            val row = rows[rowIdx]
            when (format) {
                CsvImportFormat.BITWARDEN -> {
                    val result = parseBitwardenRow(row, headerIndex, nowMillis)
                    if (result.isEmpty()) {
                        skippedRows++
                    } else {
                        result.forEach { item ->
                            items += item
                            when (item.category) {
                                VaultCategory.PASSWORD -> passwordCount++
                                VaultCategory.AUTHENTICATOR -> authenticatorCount++
                                VaultCategory.SECURE_NOTE -> noteCount++
                                else -> Unit
                            }
                        }
                    }
                }

                CsvImportFormat.CHROME,
                CsvImportFormat.GENERIC -> {
                    val item = parseChromeOrGenericRow(row, headerIndex, nowMillis)
                    if (item == null) {
                        skippedRows++
                    } else {
                        items += item
                        passwordCount++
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
            skippedRows = skippedRows
        )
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
        val commaCount = firstLine.count { it == ',' }
        val semicolonCount = firstLine.count { it == ';' }
        return if (commaCount == 0 && semicolonCount > 0) ';' else ','
    }

    private fun detectFormat(headerIndex: Map<String, Int>): CsvImportFormat? {
        val keys = headerIndex.keys
        if ("login_username" in keys || "login_password" in keys || "login_totp" in keys ||
            ("type" in keys && "login_uri" in keys)
        ) {
            return CsvImportFormat.BITWARDEN
        }
        if (("url" in keys || "origin_url" in keys) &&
            ("username" in keys || "username_value" in keys) &&
            ("password" in keys || "password_value" in keys)
        ) {
            return CsvImportFormat.CHROME
        }
        val hasPasswordCol = "password" in keys || "pass" in keys || "password_value" in keys
        val hasUserOrUrl = "username" in keys || "user" in keys || "email" in keys ||
            "url" in keys || "website" in keys || "name" in keys || "title" in keys || "service" in keys
        return if (hasPasswordCol && hasUserOrUrl) CsvImportFormat.GENERIC else null
    }

    private fun parseChromeOrGenericRow(
        row: List<String>,
        headerIndex: Map<String, Int>,
        nowMillis: Long
    ): DecryptedVaultItem? {
        val rawName = row.valueFor(headerIndex, "name", "title", "service", "account").trim()
        val rawUrl = row.valueFor(headerIndex, "url", "origin_url", "website", "uri", "site").trim()
        val rawUser = row.valueFor(headerIndex, "username", "username_value", "user", "login").trim()
        val rawEmail = row.valueFor(headerIndex, "email").trim()
        val rawPassword = row.valueFor(headerIndex, "password", "password_value", "pass")
        val rawNote = row.valueFor(headerIndex, "note", "notes", "comments", "comment").trim()
        val rawFolder = row.valueFor(headerIndex, "folder", "group", "category").trim()

        if (rawPassword.isEmpty() && rawUser.isEmpty() && rawEmail.isEmpty() && rawNote.isEmpty()) {
            return null
        }

        val host = extractHost(rawUrl)
        val appPkg = extractAndroidPackageName(rawUrl)
        val serviceName = rawName.ifBlank { host }.ifBlank { appPkg.orEmpty() }.ifBlank { "Imported Login" }
        val (username, email) = splitUsernameAndEmail(rawUser, rawEmail)

        val payload = VaultSecretPayload.PasswordAccount(
            serviceName = serviceName,
            username = username,
            email = email,
            password = rawPassword,
            websiteUrl = rawUrl,
            notes = rawNote,
            categoryLabel = rawFolder.ifBlank { "Imported" }
        )
        return buildItem(payload, isFavorite = false, nowMillis = nowMillis)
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

        if (itemType == "note") {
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

        val hasLoginFields = rawUsername.isNotEmpty() || rawPassword.isNotEmpty() ||
            primaryUrl.isNotEmpty() || combinedNotes.isNotEmpty()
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

        if (rawTotp.isNotBlank()) {
            parseTotpField(
                rawTotp = rawTotp,
                fallbackIssuer = serviceName,
                fallbackAccount = rawUsername,
                folderName = folder
            )?.let { totpPayload ->
                imported += buildItem(
                    payload = totpPayload,
                    isFavorite = isFavorite,
                    nowMillis = nowMillis
                )
            }
        }

        return imported
    }

    private fun parseTotpField(
        rawTotp: String,
        fallbackIssuer: String,
        fallbackAccount: String,
        folderName: String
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
        return VaultSecretPayload.AuthenticatorAccount(
            accountName = fallbackAccount.ifBlank { fallbackIssuer.ifBlank { "Imported 2FA" } },
            issuer = fallbackIssuer,
            secretBase32 = normalizedSecret,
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
}
