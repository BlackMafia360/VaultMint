package com.example.domain.repository

import com.example.data.models.DecryptedVaultItem
import com.example.data.models.MergeImportResult
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import kotlinx.coroutines.flow.Flow
import javax.crypto.Cipher

interface VaultRepository {
    suspend fun isVaultInitialized(): Boolean
    suspend fun requiresPostRebootMasterPassword(): Boolean

    suspend fun initializeVault(masterPassword: CharArray)
    suspend fun initializeVaultWithItems(masterPassword: CharArray, items: List<DecryptedVaultItem>)
    suspend fun getRemainingUnlockLockoutMillis(): Long
    suspend fun unlockWithMasterPassword(masterPassword: CharArray): Boolean
    suspend fun verifyMasterPassword(masterPassword: CharArray): Boolean
    suspend fun changeMasterPassword(currentPassword: CharArray, newPassword: CharArray): Boolean

    suspend fun enableBiometric(cipher: Cipher)
    suspend fun unlockWithBiometric(cipher: Cipher): Boolean
    suspend fun disableBiometric()

    fun lockVault()

    fun observeSummaries(): Flow<List<VaultItemSummary>>
    fun observeTrashSummaries(): Flow<List<VaultItemSummary>>
    suspend fun getDecryptedItem(id: String): DecryptedVaultItem?
    suspend fun getDecryptedItemsByCategory(category: VaultCategory): List<DecryptedVaultItem>
    suspend fun getAllDecryptedItems(): List<DecryptedVaultItem>
    suspend fun saveItem(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean
    ): String

    suspend fun moveAuthenticatorAccountsToFolder(
        accountIds: Set<String>,
        folderName: String
    ): Int

    suspend fun toggleFavorite(id: String, isFavorite: Boolean)
    suspend fun deleteItem(id: String)
    suspend fun deleteItems(ids: Set<String>): Int
    suspend fun restoreItem(id: String)
    suspend fun restoreItems(ids: Set<String>): Int
    suspend fun permanentlyDeleteItem(id: String)
    suspend fun permanentlyDeleteItems(ids: Set<String>): Int
    suspend fun emptyTrash()
    suspend fun replaceAllItems(items: List<DecryptedVaultItem>)
    suspend fun mergeItems(
        items: List<DecryptedVaultItem>,
        updateIfNewerById: Boolean = false
    ): MergeImportResult
}

fun VaultSecretPayload.category(): VaultCategory = when (this) {
    is VaultSecretPayload.PasswordAccount -> VaultCategory.PASSWORD
    is VaultSecretPayload.AuthenticatorAccount -> VaultCategory.AUTHENTICATOR
    is VaultSecretPayload.RecoveryCodes -> VaultCategory.RECOVERY_CODES
    is VaultSecretPayload.ApiKeyToken -> VaultCategory.API_KEY
    is VaultSecretPayload.SecureNote -> VaultCategory.SECURE_NOTE
    is VaultSecretPayload.WifiNetwork -> VaultCategory.WIFI
    is VaultSecretPayload.PersonalInfo -> VaultCategory.PERSONAL_INFO
}

fun VaultSecretPayload.nonSecretDisplayMetadata(): Pair<String, String> = when (this) {
    is VaultSecretPayload.PasswordAccount ->
        serviceName.ifBlank { "Untitled Account" } to username.ifBlank { email }

    is VaultSecretPayload.AuthenticatorAccount ->
        issuer.ifBlank { accountName }.ifBlank { "Authenticator" } to accountName

    is VaultSecretPayload.RecoveryCodes ->
        serviceName.ifBlank { "Recovery Codes" } to "${codes.count { !it.used }} unused of ${codes.size}"

    is VaultSecretPayload.ApiKeyToken ->
        // Never expose secret values in list/subtitle index
        serviceName.ifBlank { "API Credential" } to categoryLabel.ifBlank { "API Token" }

    is VaultSecretPayload.SecureNote ->
        title.ifBlank { "Secure Note" } to categoryLabel

    is VaultSecretPayload.WifiNetwork ->
        networkName.ifBlank { "Wi-Fi Network" } to securityType

    is VaultSecretPayload.PersonalInfo ->
        title.ifBlank { "Personal Info" } to fullName.ifBlank { email }
}
