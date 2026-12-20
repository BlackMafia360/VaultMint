package com.example.data.models

import kotlinx.serialization.Serializable

enum class ThemeMode(val label: String) {
    SYSTEM("Follow System"),
    DARK("Dark Mode"),
    LIGHT("Light Mode")
}

enum class AutoLockTimeout(val seconds: Long, val label: String) {
    IMMEDIATE(0L, "Immediately"),
    ONE_MINUTE(60L, "1 minute"),
    FIVE_MINUTES(300L, "5 minutes"),
    FIFTEEN_MINUTES(900L, "15 minutes"),
    THIRTY_MINUTES(1800L, "30 minutes"),
    NEVER(-1L, "Never (Manual Lock)")
}

enum class ClipboardTimeout(val seconds: Int, val label: String) {
    FIFTEEN_SECONDS(15, "15 seconds"),
    THIRTY_SECONDS(30, "30 seconds"),
    SIXTY_SECONDS(60, "60 seconds"),
    OFF(0, "Do not clear")
}

@Serializable
enum class VaultCategory(val displayName: String, val shortLabel: String) {
    PASSWORD("Passwords & Accounts", "Passwords"),
    AUTHENTICATOR("2FA Authenticator", "2FA Codes"),
    PASSKEY("Passkeys", "Passkeys"),
    BANK_CARD("Bank Cards", "Cards"),
    CRYPTO_WALLET("Crypto Wallets", "Crypto"),
    SOFTWARE_LICENSE("Software Licenses", "Licenses"),
    RECOVERY_CODES("Recovery Codes", "Recovery"),
    API_KEY("API Keys & Tokens", "API Keys"),
    COOKIE("Website Cookies", "Cookies"),
    SECURE_NOTE("Secure Notes", "Notes"),
    WIFI("Wi-Fi & Network", "Wi-Fi"),
    PERSONAL_INFO("Personal Information", "Personal")
}

@Serializable
enum class TotpAlgorithm {
    SHA1,
    SHA256,
    SHA512
}

@Serializable
data class RecoveryCodeEntry(
    val code: String,
    val used: Boolean = false
)

@Serializable
data class PasswordHistoryEntry(
    val password: String,
    val changedAtMillis: Long
)

@Serializable
data class CustomFieldEntry(
    val label: String,
    val value: String,
    val isHidden: Boolean = false
)

@Serializable
sealed interface VaultSecretPayload {
    @Serializable
    data class PasswordAccount(
        val serviceName: String,
        val username: String = "",
        val email: String = "",
        val password: String = "",
        val websiteUrl: String = "",
        val notes: String = "",
        val categoryLabel: String = "General",
        val passwordUpdatedAt: Long = 0L,
        val passwordHistory: List<PasswordHistoryEntry> = emptyList(),
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class AuthenticatorAccount(
        val accountName: String,
        val issuer: String = "",
        val secretBase32: String,
        val algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
        val digits: Int = 6,
        val periodSeconds: Int = 30,
        val folderName: String = ""
    ) : VaultSecretPayload

    @Serializable
    data class PasskeyCredential(
        val relyingPartyId: String,
        val relyingPartyName: String = "",
        val userName: String = "",
        val userDisplayName: String = "",
        val userHandleBase64: String,
        val credentialIdBase64: String,
        val privateKeyPkcs8Base64: String,
        val publicKeySpkiBase64: String,
        val signCount: Long = 0L,
        val origin: String = "",
        val packageName: String = "",
        val notes: String = ""
    ) : VaultSecretPayload

    @Serializable
    data class BankCard(
        val cardName: String,
        val cardholderName: String = "",
        val cardNumber: String = "",
        val expiryMonth: String = "",
        val expiryYear: String = "",
        val cvv: String = "",
        val pin: String = "",
        val billingZip: String = "",
        val notes: String = "",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class CryptoWallet(
        val walletName: String,
        val network: String = "",
        val seedPhrase: String = "",
        val privateKey: String = "",
        val publicAddress: String = "",
        val notes: String = "",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class SoftwareLicense(
        val productName: String,
        val licenseKey: String = "",
        val registeredEmail: String = "",
        val edition: String = "",
        val expiryDate: String = "",
        val notes: String = "",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class RecoveryCodes(
        val serviceName: String,
        val codes: List<RecoveryCodeEntry> = emptyList(),
        val notes: String = ""
    ) : VaultSecretPayload

    @Serializable
    data class ApiKeyToken(
        val serviceName: String,
        val apiKey: String = "",
        val accessToken: String = "",
        val secret: String = "",
        val endpointUrl: String = "",
        val notes: String = "",
        val categoryLabel: String = "Development",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class SecureNote(
        val title: String,
        val content: String = "",
        val categoryLabel: String = "Private"
    ) : VaultSecretPayload

    @Serializable
    data class WifiNetwork(
        val networkName: String,
        val password: String = "",
        val securityType: String = "WPA2/WPA3",
        val notes: String = ""
    ) : VaultSecretPayload

    @Serializable
    data class PersonalInfo(
        val title: String,
        val fullName: String = "",
        val email: String = "",
        val phone: String = "",
        val address: String = "",
        val additionalInfo: String = "",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload

    @Serializable
    data class CookieSession(
        val serviceName: String,
        val websiteUrl: String = "",
        val accountLabel: String = "",
        val cookiesData: String = "",
        val formatLabel: String = "JSON / Netscape",
        val expiresAt: String = "",
        val notes: String = "",
        val customFields: List<CustomFieldEntry> = emptyList()
    ) : VaultSecretPayload
}

enum class AccountStatus(val key: String, val label: String) {
    NONE("", "No Status"),
    ACTIVE("ACTIVE", "Active"),
    MAIN("MAIN", "Main"),
    BACKUP("BACKUP", "Backup"),
    LIMITED("LIMITED", "Limited"),
    SUSPENDED("SUSPENDED", "Suspended");

    companion object {
        fun fromKey(raw: String): AccountStatus {
            val clean = raw.trim().uppercase()
            return entries.firstOrNull { it.key == clean } ?: NONE
        }

        val selectable: List<AccountStatus> = listOf(ACTIVE, MAIN, BACKUP, LIMITED, SUSPENDED)
    }
}

data class VaultItemSummary(
    val id: String,
    val category: VaultCategory,
    val title: String,
    val subtitle: String,
    val isFavorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val folderName: String = "",
    val accountStatus: String = "",
    val linkedParentId: String? = null
)

data class DecryptedVaultItem(
    val id: String,
    val category: VaultCategory,
    val title: String,
    val subtitle: String,
    val isFavorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val payload: VaultSecretPayload,
    val folderName: String = "",
    val accountStatus: String = "",
    val linkedParentId: String? = null
)

@Serializable
enum class BackupSyncState {
    NOT_CONNECTED,
    CONNECTED_IDLE,
    QUEUED_OFFLINE,
    SYNCING,
    SYNCED,
    FAILED
}

data class BackupHistoryEntry(
    val fileId: String,
    val fileName: String,
    val modifiedTimeMillis: Long,
    val sizeBytes: Long,
    val versionId: String
)

data class VaultBackupStatus(
    val driveConnected: Boolean = false,
    val accountEmail: String? = null,
    val syncState: BackupSyncState = BackupSyncState.NOT_CONNECTED,
    val lastSuccessTimestamp: Long? = null,
    val lastVersionId: String? = null,
    val lastErrorMessage: String? = null,
    val lastRestoreTimestamp: Long? = null,
    val lastRestoreItemCount: Int? = null
)

data class MergeImportResult(
    val addedCount: Int,
    val updatedCount: Int,
    val skippedCount: Int
) {
    val importedCount: Int get() = addedCount + updatedCount
}

