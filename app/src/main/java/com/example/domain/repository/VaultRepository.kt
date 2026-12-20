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

    suspend fun isQuickPinEnabled(): Boolean
    suspend fun enableQuickPin(pin: CharArray)
    suspend fun unlockWithQuickPin(pin: CharArray): Boolean
    suspend fun disableQuickPin()

    suspend fun isAutoBackupKeyConfigured(): Boolean
    suspend fun configureAutoBackupKey(masterPassword: CharArray): Boolean
    suspend fun createAutoBackupPackageBytes(
        linkedAppBindings: Map<String, Set<String>> = emptyMap(),
        linkedWebBindings: Map<String, Set<String>> = emptyMap(),
        customAuthFolders: Set<String> = emptySet(),
        customVaultFolders: Set<String> = emptySet()
    ): ByteArray?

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

    suspend fun saveItemWithOrganization(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        folderName: String,
        accountStatus: String,
        linkedParentId: String?
    ): String = saveItem(id, payload, isFavorite)

    suspend fun moveItemsToFolder(
        itemIds: Set<String>,
        folderName: String
    ): Int = 0

    suspend fun renameVaultFolder(
        oldName: String,
        newName: String
    ): Int = 0

    suspend fun setItemsStatus(
        itemIds: Set<String>,
        accountStatus: String
    ): Int = 0

    suspend fun linkItemsToParent(
        childIds: Set<String>,
        parentId: String?,
        syncFolderToParent: Boolean = true
    ): Int = 0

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
    suspend fun purgeExpiredTrash(maxAgeMillis: Long = DEFAULT_TRASH_RETENTION_MILLIS): Int
    suspend fun replaceAllItems(items: List<DecryptedVaultItem>)
    suspend fun mergeItems(
        items: List<DecryptedVaultItem>,
        updateIfNewerById: Boolean = false
    ): MergeImportResult

    companion object {
        const val DEFAULT_TRASH_RETENTION_MILLIS: Long = 30L * 24L * 60L * 60L * 1000L
    }
}

fun VaultSecretPayload.category(): VaultCategory = when (this) {
    is VaultSecretPayload.PasswordAccount -> VaultCategory.PASSWORD
    is VaultSecretPayload.AuthenticatorAccount -> VaultCategory.AUTHENTICATOR
    is VaultSecretPayload.PasskeyCredential -> VaultCategory.PASSKEY
    is VaultSecretPayload.BankCard -> VaultCategory.BANK_CARD
    is VaultSecretPayload.CryptoWallet -> VaultCategory.CRYPTO_WALLET
    is VaultSecretPayload.SoftwareLicense -> VaultCategory.SOFTWARE_LICENSE
    is VaultSecretPayload.RecoveryCodes -> VaultCategory.RECOVERY_CODES
    is VaultSecretPayload.ApiKeyToken -> VaultCategory.API_KEY
    is VaultSecretPayload.SecureNote -> VaultCategory.SECURE_NOTE
    is VaultSecretPayload.WifiNetwork -> VaultCategory.WIFI
    is VaultSecretPayload.PersonalInfo -> VaultCategory.PERSONAL_INFO
    is VaultSecretPayload.CookieSession -> VaultCategory.COOKIE
}

fun VaultSecretPayload.nonSecretDisplayMetadata(): Pair<String, String> = when (this) {
    is VaultSecretPayload.PasswordAccount ->
        serviceName.ifBlank { "Untitled Account" } to username.ifBlank { email }

    is VaultSecretPayload.AuthenticatorAccount ->
        issuer.ifBlank { accountName }.ifBlank { "Authenticator" } to accountName

    is VaultSecretPayload.PasskeyCredential ->
        relyingPartyName.ifBlank { relyingPartyId }.ifBlank { "Passkey" } to userName.ifBlank { relyingPartyId }

    is VaultSecretPayload.BankCard -> {
        val digits = cardNumber.filter { it.isDigit() }
        val masked = if (digits.length >= 4) "•••• ${digits.takeLast(4)}" else cardholderName.ifBlank { "Payment Card" }
        cardName.ifBlank { "Bank Card" } to masked
    }

    is VaultSecretPayload.CryptoWallet ->
        walletName.ifBlank { "Crypto Wallet" } to network.ifBlank { "Self-Custody" }

    is VaultSecretPayload.SoftwareLicense ->
        productName.ifBlank { "Software License" } to registeredEmail.ifBlank { edition }.ifBlank { "License Key" }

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

    is VaultSecretPayload.CookieSession -> {
        // Never expose raw session cookies in list/subtitle index
        val nonSecretSub = accountLabel.ifBlank {
            formatLabel.ifBlank { "Session Cookies" }
        }
        serviceName.ifBlank { "Website Cookies" } to nonSecretSub
    }
}
