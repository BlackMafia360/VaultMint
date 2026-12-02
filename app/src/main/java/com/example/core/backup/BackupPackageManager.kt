package com.example.core.backup

import com.example.core.crypto.Argon2KdfParams
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.VaultCryptoEngine
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.util.UUID

@Serializable
data class BackupItemRecord(
    val id: String,
    val category: VaultCategory,
    val isFavorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val payload: VaultSecretPayload
)

@Serializable
data class VaultBackupPayload(
    val items: List<BackupItemRecord>
)

@Serializable
data class VaultMintBackupEnvelope(
    val format: String = FORMAT_MAGIC,
    val version: Int = CURRENT_BACKUP_VERSION,
    val backupId: String,
    val createdAtMillis: Long,
    val itemCount: Int,
    val kdfParams: Argon2KdfParams,
    val encryptedData: EncryptedBlob
) {
    companion object {
        const val FORMAT_MAGIC = "VAULTMINT_BACKUP"
        const val CURRENT_BACKUP_VERSION = 1
    }
}

data class ParsedBackupPreview(
    val backupId: String,
    val createdAtMillis: Long,
    val items: List<DecryptedVaultItem>
)

object BackupPackageManager {

    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    fun createEncryptedBackup(
        items: List<DecryptedVaultItem>,
        masterPassword: CharArray,
        kdfMemoryKb: Int = Argon2KdfParams.DEFAULT_MEMORY_KB,
        kdfIterations: Int = Argon2KdfParams.DEFAULT_ITERATIONS
    ): ByteArray {
        val backupId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        val kdfParams = VaultCryptoEngine.createKdfParams(
            memoryKb = kdfMemoryKb,
            iterations = kdfIterations
        )

        val records = items.map { item ->
            BackupItemRecord(
                id = item.id,
                category = item.category,
                isFavorite = item.isFavorite,
                createdAt = item.createdAt,
                updatedAt = item.updatedAt,
                payload = item.payload
            )
        }
        val payloadBytes = json.encodeToString(VaultBackupPayload(records))
            .toByteArray(StandardCharsets.UTF_8)

        val key = VaultCryptoEngine.deriveKeyArgon2id(masterPassword, kdfParams)
        return try {
            createEncryptedBackupWithDerivedKey(
                items = items,
                derivedKey = key,
                kdfParams = kdfParams
            )
        } finally {
            VaultCryptoEngine.zeroize(key)
        }
    }

    fun createEncryptedBackupWithDerivedKey(
        items: List<DecryptedVaultItem>,
        derivedKey: ByteArray,
        kdfParams: Argon2KdfParams
    ): ByteArray {
        kdfParams.validate()
        val backupId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        val records = items.map { item ->
            BackupItemRecord(
                id = item.id,
                category = item.category,
                isFavorite = item.isFavorite,
                createdAt = item.createdAt,
                updatedAt = item.updatedAt,
                payload = item.payload
            )
        }
        val payloadBytes = json.encodeToString(VaultBackupPayload(records))
            .toByteArray(StandardCharsets.UTF_8)

        return try {
            val aad = buildAad(
                version = VaultMintBackupEnvelope.CURRENT_BACKUP_VERSION,
                backupId = backupId,
                createdAtMillis = createdAt,
                itemCount = records.size
            )
            val encryptedBlob = VaultCryptoEngine.encryptAesGcm(payloadBytes, derivedKey, aad)
            val envelope = VaultMintBackupEnvelope(
                format = VaultMintBackupEnvelope.FORMAT_MAGIC,
                version = VaultMintBackupEnvelope.CURRENT_BACKUP_VERSION,
                backupId = backupId,
                createdAtMillis = createdAt,
                itemCount = records.size,
                kdfParams = kdfParams,
                encryptedData = encryptedBlob
            )
            json.encodeToString(envelope).toByteArray(StandardCharsets.UTF_8)
        } finally {
            VaultCryptoEngine.zeroize(payloadBytes)
        }
    }

    fun validateEnvelopeFormat(rawBytes: ByteArray): VaultMintBackupEnvelope {
        require(rawBytes.isNotEmpty() && rawBytes.size <= MAX_BACKUP_BYTES) {
            "Backup file is empty or exceeds maximum supported size"
        }
        val text = String(rawBytes, StandardCharsets.UTF_8)
        val envelope = try {
            json.decodeFromString<VaultMintBackupEnvelope>(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("File is not a valid VaultMint encrypted backup", e)
        }
        require(envelope.format == VaultMintBackupEnvelope.FORMAT_MAGIC) {
            "Unrecognized backup format header"
        }
        require(envelope.version in 1..VaultMintBackupEnvelope.CURRENT_BACKUP_VERSION) {
            "Incompatible backup version (${envelope.version}). Please update VaultMint."
        }
        require(envelope.itemCount >= 0) { "Corrupted backup item count" }
        envelope.kdfParams.validate()
        return envelope
    }

    fun decryptAndVerifyBackup(
        rawBytes: ByteArray,
        masterPassword: CharArray
    ): ParsedBackupPreview {
        val envelope = validateEnvelopeFormat(rawBytes)
        val key = VaultCryptoEngine.deriveKeyArgon2id(masterPassword, envelope.kdfParams)
        var plaintext: ByteArray? = null
        return try {
            val aad = buildAad(
                version = envelope.version,
                backupId = envelope.backupId,
                createdAtMillis = envelope.createdAtMillis,
                itemCount = envelope.itemCount
            )
            plaintext = VaultCryptoEngine.decryptAesGcm(envelope.encryptedData, key, aad)
            val payload = json.decodeFromString<VaultBackupPayload>(
                String(plaintext, StandardCharsets.UTF_8)
            )
            require(payload.items.size == envelope.itemCount) {
                "Backup integrity check failed: item count mismatch"
            }
            val decryptedItems = payload.items.map { rec ->
                val (title, subtitle) = when (val p = rec.payload) {
                    is VaultSecretPayload.PasswordAccount -> p.serviceName to p.username.ifBlank { p.email }
                    is VaultSecretPayload.AuthenticatorAccount -> p.issuer.ifBlank { p.accountName } to p.accountName
                    is VaultSecretPayload.RecoveryCodes -> p.serviceName to "${p.codes.count { !it.used }} unused of ${p.codes.size}"
                    is VaultSecretPayload.ApiKeyToken -> p.serviceName to p.categoryLabel
                    is VaultSecretPayload.SecureNote -> p.title to p.categoryLabel
                    is VaultSecretPayload.WifiNetwork -> p.networkName to p.securityType
                    is VaultSecretPayload.PersonalInfo -> p.title to p.fullName.ifBlank { p.email }
                }
                DecryptedVaultItem(
                    id = rec.id,
                    category = rec.category,
                    title = title,
                    subtitle = subtitle,
                    isFavorite = rec.isFavorite,
                    createdAt = rec.createdAt,
                    updatedAt = rec.updatedAt,
                    payload = rec.payload
                )
            }
            ParsedBackupPreview(
                backupId = envelope.backupId,
                createdAtMillis = envelope.createdAtMillis,
                items = decryptedItems
            )
        } finally {
            VaultCryptoEngine.zeroize(plaintext, key)
        }
    }

    private fun buildAad(
        version: Int,
        backupId: String,
        createdAtMillis: Long,
        itemCount: Int
    ): ByteArray = "VAULTMINT_BACKUP_V$version:$backupId:$createdAtMillis:$itemCount"
        .toByteArray(StandardCharsets.UTF_8)

    private const val MAX_BACKUP_BYTES = 50 * 1024 * 1024
}
