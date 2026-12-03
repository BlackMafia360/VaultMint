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
    RECOVERY_CODES("Recovery Codes", "Recovery"),
    API_KEY("API Keys & Tokens", "API Keys"),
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
sealed interface VaultSecretPayload {
    @Serializable
    data class PasswordAccount(
        val serviceName: String,
        val username: String = "",
        val email: String = "",
        val password: String = "",
        val websiteUrl: String = "",
        val notes: String = "",
        val categoryLabel: String = "General"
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
        val categoryLabel: String = "Development"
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
        val additionalInfo: String = ""
    ) : VaultSecretPayload
}

data class VaultItemSummary(
    val id: String,
    val category: VaultCategory,
    val title: String,
    val subtitle: String,
    val isFavorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

data class DecryptedVaultItem(
    val id: String,
    val category: VaultCategory,
    val title: String,
    val subtitle: String,
    val isFavorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val payload: VaultSecretPayload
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

