package com.example.core.backup

import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.OtpAuthUriParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets

@Serializable
data class PortableJsonExportDocument(
    val exportedBy: String = "VaultMint",
    val version: Int = 1,
    val exportedAtMillis: Long,
    val unencryptedWarning: String = "WARNING: This portable export is unencrypted. Keep safe and delete after migrating.",
    val itemCount: Int,
    val items: List<BackupItemRecord>
)

/**
 * Generates unencrypted portable CSV (Chrome/Bitwarden/CsvVaultImporter-compatible) and JSON exports.
 * Callers MUST gate usage behind explicit Master Password verification and user warning confirmation.
 */
object VaultPortableExporter {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun exportCsvBytes(items: List<DecryptedVaultItem>): ByteArray {
        val sb = StringBuilder()
        sb.appendLine("type,name,url,username,email,password,totp,folder,note,favorite")
        items.forEach { item ->
            val fav = if (item.isFavorite) "true" else "false"
            val row: List<String> = when (val p = item.payload) {
                is VaultSecretPayload.PasswordAccount -> listOf(
                    "login",
                    p.serviceName,
                    p.websiteUrl,
                    p.username,
                    p.email,
                    p.password,
                    "",
                    p.categoryLabel,
                    p.notes,
                    fav
                )
                is VaultSecretPayload.AuthenticatorAccount -> listOf(
                    "totp",
                    p.issuer.ifBlank { p.accountName },
                    "",
                    p.accountName,
                    "",
                    "",
                    OtpAuthUriParser.toUriString(p),
                    p.folderName,
                    "",
                    fav
                )
                is VaultSecretPayload.SecureNote -> listOf(
                    "note",
                    p.title,
                    "",
                    "",
                    "",
                    "",
                    "",
                    p.categoryLabel,
                    p.content,
                    fav
                )
                is VaultSecretPayload.WifiNetwork -> listOf(
                    "wifi",
                    p.networkName,
                    "",
                    "",
                    "",
                    p.password,
                    "",
                    p.securityType,
                    p.notes,
                    fav
                )
                is VaultSecretPayload.ApiKeyToken -> listOf(
                    "api_key",
                    p.serviceName,
                    p.endpointUrl,
                    "",
                    "",
                    p.apiKey.ifBlank { p.accessToken }.ifBlank { p.secret },
                    "",
                    p.categoryLabel,
                    buildString {
                        if (p.apiKey.isNotBlank()) appendLine("API Key: ${p.apiKey}")
                        if (p.accessToken.isNotBlank()) appendLine("Token: ${p.accessToken}")
                        if (p.secret.isNotBlank()) appendLine("Secret: ${p.secret}")
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.RecoveryCodes -> listOf(
                    "recovery",
                    p.serviceName,
                    "",
                    "",
                    "",
                    "",
                    "",
                    "Recovery",
                    buildString {
                        appendLine(p.codes.joinToString("; ") { it.code })
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.PersonalInfo -> listOf(
                    "identity",
                    p.title,
                    "",
                    p.fullName,
                    p.email,
                    "",
                    "",
                    "Personal",
                    buildString {
                        if (p.phone.isNotBlank()) appendLine("Phone: ${p.phone}")
                        if (p.address.isNotBlank()) appendLine("Address: ${p.address}")
                        if (p.additionalInfo.isNotBlank()) append(p.additionalInfo)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.BankCard -> listOf(
                    "card",
                    p.cardName,
                    "",
                    p.cardholderName,
                    "",
                    p.cardNumber,
                    "",
                    "Cards",
                    buildString {
                        if (p.expiryMonth.isNotBlank() || p.expiryYear.isNotBlank()) {
                            appendLine("Expiry: ${p.expiryMonth}/${p.expiryYear}")
                        }
                        if (p.cvv.isNotBlank()) appendLine("CVV: ${p.cvv}")
                        if (p.pin.isNotBlank()) appendLine("PIN: ${p.pin}")
                        if (p.billingZip.isNotBlank()) appendLine("ZIP: ${p.billingZip}")
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.CryptoWallet -> listOf(
                    "note",
                    "${p.walletName} (${p.network.ifBlank { "Crypto" }})",
                    "",
                    p.publicAddress,
                    "",
                    "",
                    "",
                    "Crypto",
                    buildString {
                        if (p.publicAddress.isNotBlank()) appendLine("Address: ${p.publicAddress}")
                        if (p.seedPhrase.isNotBlank()) appendLine("Seed Phrase: ${p.seedPhrase}")
                        if (p.privateKey.isNotBlank()) appendLine("Private Key: ${p.privateKey}")
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.SoftwareLicense -> listOf(
                    "note",
                    p.productName,
                    "",
                    p.edition,
                    p.registeredEmail,
                    p.licenseKey,
                    "",
                    "Licenses",
                    buildString {
                        if (p.licenseKey.isNotBlank()) appendLine("License Key: ${p.licenseKey}")
                        if (p.expiryDate.isNotBlank()) appendLine("Expiry: ${p.expiryDate}")
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
                is VaultSecretPayload.PasskeyCredential -> listOf(
                    "note",
                    "Passkey: ${p.relyingPartyName.ifBlank { p.relyingPartyId }}",
                    p.origin.ifBlank { "https://${p.relyingPartyId}" },
                    p.userName,
                    "",
                    "",
                    "",
                    "Passkeys",
                    "Relying Party: ${p.relyingPartyId}\nCredential ID: ${p.credentialIdBase64}\nSign Count: ${p.signCount}",
                    fav
                )
                is VaultSecretPayload.CookieSession -> listOf(
                    "cookie",
                    p.serviceName,
                    p.websiteUrl,
                    p.accountLabel,
                    "",
                    p.cookiesData,
                    "",
                    p.formatLabel,
                    buildString {
                        if (p.expiresAt.isNotBlank()) appendLine("Expires: ${p.expiresAt}")
                        if (p.notes.isNotBlank()) append(p.notes)
                    }.trim(),
                    fav
                )
            }
            sb.appendLine(row.joinToString(",") { escapeCsvCell(it) })
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    fun exportJsonBytes(
        items: List<DecryptedVaultItem>,
        nowMillis: Long = System.currentTimeMillis()
    ): ByteArray {
        val doc = PortableJsonExportDocument(
            exportedAtMillis = nowMillis,
            itemCount = items.size,
            items = items.map { item ->
                BackupItemRecord(
                    id = item.id,
                    category = item.category,
                    isFavorite = item.isFavorite,
                    createdAt = item.createdAt,
                    updatedAt = item.updatedAt,
                    payload = item.payload
                )
            }
        )
        return json.encodeToString(doc).toByteArray(StandardCharsets.UTF_8)
    }

    private fun escapeCsvCell(raw: String): String {
        val needsQuotes = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return raw
        return "\"" + raw.replace("\"", "\"\"") + "\""
    }
}
