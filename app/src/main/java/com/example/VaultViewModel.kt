package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.backup.BackupPackageManager
import com.example.core.backup.DriveAuthOutcome
import com.example.core.backup.DriveBackupWorker
import com.example.core.backup.ParsedBackupPreview
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.core.security.VaultLockState
import com.example.data.local.AppSecurityPreferences
import com.example.data.models.AutoLockTimeout
import com.example.data.models.BackupHistoryEntry
import com.example.data.models.BackupSyncState
import com.example.data.models.ClipboardTimeout
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.ThemeMode
import com.example.data.models.VaultBackupStatus
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.OtpAuthUriParser
import com.example.features.authenticator.TotpCodeResult
import com.example.features.authenticator.TotpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.Cipher

data class AuthenticatorLiveItem(
    val id: String,
    val title: String,
    val accountName: String,
    val issuer: String,
    val isFavorite: Boolean,
    val codeResult: TotpCodeResult
)

data class VaultDashboardMetrics(
    val totalItems: Int = 0,
    val passwordCount: Int = 0,
    val authenticatorCount: Int = 0,
    val categoryCounts: Map<VaultCategory, Int> = emptyMap()
)

data class PendingRestoreState(
    val sourceLabel: String,
    val rawBytes: ByteArray,
    val preview: ParsedBackupPreview? = null,
    val error: String? = null
)

class VaultViewModel(
    private val appContext: Context,
    private val container: VaultMintContainer
) : ViewModel() {

    val lockState: StateFlow<VaultLockState> = container.sessionManager.lockState

    val securityPrefs: StateFlow<AppSecurityPreferences> =
        container.preferencesStore.securityPreferences
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSecurityPreferences())

    val backupStatus: StateFlow<VaultBackupStatus> =
        container.preferencesStore.backupStatus
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultBackupStatus())

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _requiresPostRebootMasterPassword = MutableStateFlow(false)
    val requiresPostRebootMasterPassword: StateFlow<Boolean> = _requiresPostRebootMasterPassword.asStateFlow()

    private val _biometricCapability = MutableStateFlow(container.biometricManager.checkCapability())
    val biometricCapability: StateFlow<BiometricCapability> = _biometricCapability.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow<VaultCategory?>(null)
    val selectedCategory: StateFlow<VaultCategory?> = _selectedCategory.asStateFlow()

    private val _favoritesOnly = MutableStateFlow(false)
    val favoritesOnly: StateFlow<Boolean> = _favoritesOnly.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _driveHistory = MutableStateFlow<List<BackupHistoryEntry>>(emptyList())
    val driveHistory: StateFlow<List<BackupHistoryEntry>> = _driveHistory.asStateFlow()

    private val _pendingRestore = MutableStateFlow<PendingRestoreState?>(null)
    val pendingRestore: StateFlow<PendingRestoreState?> = _pendingRestore.asStateFlow()

    private var lastDriveAccessToken: String? = null

    private val allSummaries: StateFlow<List<VaultItemSummary>> =
        container.vaultRepository.observeSummaries()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredSummaries: StateFlow<List<VaultItemSummary>> = combine(
        allSummaries,
        _searchQuery,
        _selectedCategory,
        _favoritesOnly
    ) { items, query, category, favOnly ->
        val q = query.trim().lowercase()
        items.filter { item ->
            val matchesCat = category == null || item.category == category
            val matchesFav = !favOnly || item.isFavorite
            val matchesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.category.displayName.lowercase().contains(q)
            matchesCat && matchesFav && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dashboardMetrics: StateFlow<VaultDashboardMetrics> = allSummaries.combine(lockState) { items, _ ->
        val counts = VaultCategory.entries.associateWith { cat -> items.count { it.category == cat } }
        VaultDashboardMetrics(
            totalItems = items.size,
            passwordCount = counts[VaultCategory.PASSWORD] ?: 0,
            authenticatorCount = counts[VaultCategory.AUTHENTICATOR] ?: 0,
            categoryCounts = counts
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultDashboardMetrics())

    val favoriteSummaries: StateFlow<List<VaultItemSummary>> = allSummaries.combine(lockState) { items, _ ->
        items.filter { it.isFavorite }.take(8)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentSummaries: StateFlow<List<VaultItemSummary>> = allSummaries.combine(lockState) { items, _ ->
        items.sortedByDescending { it.updatedAt }.take(6)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val tickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }

    val authenticatorLiveItems: StateFlow<List<AuthenticatorLiveItem>> = combine(
        allSummaries,
        tickerFlow,
        lockState
    ) { summaries, nowMillis, state ->
        if (state != VaultLockState.UNLOCKED) return@combine emptyList()
        val authSummaries = summaries.filter { it.category == VaultCategory.AUTHENTICATOR }
        authSummaries.mapNotNull { summary ->
            val decrypted = runCatching { container.vaultRepository.getDecryptedItem(summary.id) }.getOrNull()
            val payload = decrypted?.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@mapNotNull null
            val codeResult = runCatching {
                TotpEngine.generateCode(
                    secretBase32 = payload.secretBase32,
                    timeMillis = nowMillis,
                    periodSeconds = payload.periodSeconds,
                    digits = payload.digits,
                    algorithm = payload.algorithm
                )
            }.getOrNull() ?: return@mapNotNull null

            AuthenticatorLiveItem(
                id = summary.id,
                title = summary.title,
                accountName = payload.accountName,
                issuer = payload.issuer,
                isFavorite = summary.isFavorite,
                codeResult = codeResult
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        refreshBiometricState()
    }

    fun refreshBiometricState() {
        _biometricCapability.value = container.biometricManager.checkCapability()
        viewModelScope.launch {
            _requiresPostRebootMasterPassword.value =
                container.vaultRepository.requiresPostRebootMasterPassword()
        }
    }

    fun clearAuthError() {
        _authError.value = null
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showMessage(message: String) {
        _statusMessage.value = message
    }

    fun recordActivity() {
        container.sessionManager.recordUserActivity()
    }

    fun beginExternalSystemFlow() {
        container.sessionManager.beginExternalSystemFlow()
    }

    fun endExternalSystemFlow() {
        container.sessionManager.endExternalSystemFlow()
    }

    fun setSearchQuery(query: String) {
        recordActivity()
        _searchQuery.value = query
    }

    fun setSelectedCategory(category: VaultCategory?) {
        recordActivity()
        _selectedCategory.value = category
    }

    fun setFavoritesOnly(only: Boolean) {
        recordActivity()
        _favoritesOnly.value = only
    }

    fun createVault(password: String, confirmPassword: String) {
        if (password.length < 10) {
            _authError.value = "Master Password must be at least 10 characters."
            return
        }
        if (password != confirmPassword) {
            _authError.value = "Passwords do not match."
            return
        }
        _authError.value = null
        _isBusy.value = true
        viewModelScope.launch {
            try {
                container.vaultRepository.initializeVault(password.toCharArray())
                _requiresPostRebootMasterPassword.value = false
            } catch (e: Exception) {
                _authError.value = e.localizedMessage ?: "Failed to initialize encrypted vault."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun unlockWithMasterPassword(password: String) {
        if (password.isBlank()) {
            _authError.value = "Enter your Master Password."
            return
        }
        _authError.value = null
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val ok = container.vaultRepository.unlockWithMasterPassword(password.toCharArray())
                if (ok) {
                    _requiresPostRebootMasterPassword.value = false
                } else {
                    _authError.value = "Incorrect Master Password. Please try again."
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    suspend fun getBiometricUnlockCryptoObject(): BiometricCryptoResult {
        val meta = container.preferencesStore.getCryptoMetadata()
        val bioBlob = meta.biometricWrappedDek ?: return BiometricCryptoResult.Unavailable
        val result = container.biometricManager.createDecryptCryptoObject(bioBlob.nonceBase64)
        if (result == BiometricCryptoResult.KeyInvalidated) {
            container.vaultRepository.disableBiometric()
            _statusMessage.value = "Biometrics changed on device. Please unlock with Master Password and re-enable."
        }
        return result
    }

    fun unlockWithBiometricCipher(cipher: Cipher) {
        _isBusy.value = true
        _authError.value = null
        viewModelScope.launch {
            try {
                val ok = container.vaultRepository.unlockWithBiometric(cipher)
                if (!ok) {
                    _authError.value = "Biometric unlock failed. Use your Master Password."
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun enableBiometricWithCipher(cipher: Cipher) {
        viewModelScope.launch {
            runCatching { container.vaultRepository.enableBiometric(cipher) }
                .onSuccess { _statusMessage.value = "Biometric unlock enabled." }
                .onFailure { _statusMessage.value = "Could not enable biometric unlock." }
        }
    }

    fun disableBiometric() {
        viewModelScope.launch {
            container.vaultRepository.disableBiometric()
            _statusMessage.value = "Biometric unlock disabled."
        }
    }

    fun lockVault() {
        lastDriveAccessToken = null
        container.vaultRepository.lockVault()
    }

    suspend fun verifyMasterPassword(password: String): Boolean {
        return container.vaultRepository.verifyMasterPassword(password.toCharArray())
    }

    fun changeMasterPassword(
        currentPassword: String,
        newPassword: String,
        confirmPassword: String,
        onResult: (Boolean, String) -> Unit
    ) {
        if (newPassword.length < 10) {
            onResult(false, "New Master Password must be at least 10 characters.")
            return
        }
        if (newPassword != confirmPassword) {
            onResult(false, "New passwords do not match.")
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val ok = container.vaultRepository.changeMasterPassword(
                    currentPassword.toCharArray(),
                    newPassword.toCharArray()
                )
                if (ok) {
                    onResult(true, "Master Password updated and encryption key re-wrapped.")
                } else {
                    onResult(false, "Current Master Password is incorrect.")
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    suspend fun loadDecryptedItem(id: String): DecryptedVaultItem? {
        recordActivity()
        return container.vaultRepository.getDecryptedItem(id)
    }

    fun saveItem(id: String?, payload: VaultSecretPayload, isFavorite: Boolean, onDone: (String) -> Unit = {}) {
        recordActivity()
        viewModelScope.launch {
            val savedId = container.vaultRepository.saveItem(id, payload, isFavorite)
            _statusMessage.value = "Saved to encrypted vault."
            onDone(savedId)
        }
    }

    fun addAuthenticatorFromUri(rawUri: String, onResult: (Boolean, String) -> Unit) {
        recordActivity()
        viewModelScope.launch {
            try {
                val account = OtpAuthUriParser.parse(rawUri)
                container.vaultRepository.saveItem(null, account, isFavorite = false)
                _statusMessage.value = "Authenticator added for ${account.issuer.ifBlank { account.accountName }}."
                onResult(true, "Added")
            } catch (e: Exception) {
                onResult(false, e.localizedMessage ?: "Invalid otpauth:// QR code")
            }
        }
    }

    fun toggleFavorite(id: String, isFavorite: Boolean) {
        recordActivity()
        viewModelScope.launch {
            container.vaultRepository.toggleFavorite(id, isFavorite)
        }
    }

    fun toggleRecoveryCodeUsed(itemId: String, codeIndex: Int) {
        recordActivity()
        viewModelScope.launch {
            val item = container.vaultRepository.getDecryptedItem(itemId) ?: return@launch
            val payload = item.payload as? VaultSecretPayload.RecoveryCodes ?: return@launch
            val updatedCodes = payload.codes.mapIndexed { idx, entry ->
                if (idx == codeIndex) RecoveryCodeEntry(entry.code, !entry.used) else entry
            }
            container.vaultRepository.saveItem(
                id = item.id,
                payload = payload.copy(codes = updatedCodes),
                isFavorite = item.isFavorite
            )
        }
    }

    fun deleteItem(id: String, onDone: () -> Unit = {}) {
        recordActivity()
        viewModelScope.launch {
            container.vaultRepository.deleteItem(id)
            _statusMessage.value = "Item removed from vault."
            onDone()
        }
    }

    fun copySecret(label: String, value: String) {
        recordActivity()
        val timeout = securityPrefs.value.clipboardTimeout.seconds
        container.clipboardManager.copySensitive(label, value, timeout)
        _statusMessage.value = if (timeout > 0) {
            "Copied $label. Clipboard clears in ${timeout}s."
        } else {
            "Copied $label to clipboard."
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.preferencesStore.setThemeMode(mode) }
    }

    fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        viewModelScope.launch { container.preferencesStore.setAutoLockTimeout(timeout) }
    }

    fun setLockOnBackground(enabled: Boolean) {
        viewModelScope.launch { container.preferencesStore.setLockOnBackground(enabled) }
    }

    fun setRequireReauthOnReveal(required: Boolean) {
        viewModelScope.launch { container.preferencesStore.setRequireReauthOnReveal(required) }
    }

    fun setClipboardTimeout(timeout: ClipboardTimeout) {
        viewModelScope.launch { container.preferencesStore.setClipboardTimeout(timeout) }
    }

    // --- Local SAF Encrypted Export / Import ---
    fun exportEncryptedBackupToUri(uri: Uri, masterPassword: String) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val verified = container.vaultRepository.verifyMasterPassword(masterPassword.toCharArray())
                if (!verified) {
                    _statusMessage.value = "Incorrect Master Password."
                    return@launch
                }
                val items = container.vaultRepository.getAllDecryptedItems()
                val encryptedBytes = withContext(Dispatchers.Default) {
                    BackupPackageManager.createEncryptedBackup(items, masterPassword.toCharArray())
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(encryptedBytes)
                    } ?: throw IllegalStateException("Cannot open selected destination")
                }
                _statusMessage.value = "Encrypted backup exported (${items.size} items)."
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Export failed."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun prepareRestoreFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Unable to read selected file")
                }
                BackupPackageManager.validateEnvelopeFormat(bytes)
                _pendingRestore.value = PendingRestoreState(
                    sourceLabel = "Local Backup File",
                    rawBytes = bytes
                )
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Invalid or corrupted backup file."
            }
        }
    }

    fun decryptPendingRestore(masterPassword: String) {
        val current = _pendingRestore.value ?: return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val preview = withContext(Dispatchers.Default) {
                    BackupPackageManager.decryptAndVerifyBackup(current.rawBytes, masterPassword.toCharArray())
                }
                _pendingRestore.value = current.copy(preview = preview, error = null)
            } catch (_: Exception) {
                _pendingRestore.value = current.copy(
                    error = "Decryption failed. Check your Master Password or file integrity."
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun confirmPendingRestore() {
        val preview = _pendingRestore.value?.preview ?: return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                container.vaultRepository.replaceAllItems(preview.items)
                _pendingRestore.value = null
                _statusMessage.value = "Restored ${preview.items.size} items safely."
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Restore failed."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelPendingRestore() {
        _pendingRestore.value = null
    }

    // --- Google Drive Backup ---
    suspend fun requestDriveAuthorization(activity: Activity? = null): DriveAuthOutcome {
        val outcome = container.driveBackupClient.requestDriveAuthorization(activity)
        if (outcome is DriveAuthOutcome.Failed) {
            container.preferencesStore.updateBackupSyncStatus(
                syncState = BackupSyncState.NOT_CONNECTED,
                errorMessage = outcome.message
            )
        }
        return outcome
    }

    fun handleDriveConsentIntentResult(data: Intent?) {
        val outcome = container.driveBackupClient.parseAuthorizationResult(data)
        viewModelScope.launch {
            when (outcome) {
                is DriveAuthOutcome.Authorized -> {
                    lastDriveAccessToken = outcome.accessToken
                    val email = container.driveBackupClient.fetchUserEmail(outcome.accessToken)
                    container.preferencesStore.setDriveConnection(true, email ?: "Google Account")
                    _statusMessage.value = "Google Drive connected (${email ?: "Google Account"})."
                    refreshDriveBackupHistory(outcome.accessToken)
                }
                is DriveAuthOutcome.Failed -> {
                    container.preferencesStore.updateBackupSyncStatus(
                        syncState = BackupSyncState.NOT_CONNECTED,
                        errorMessage = outcome.message
                    )
                    _statusMessage.value = outcome.message
                }
                is DriveAuthOutcome.NeedsUserConsent -> Unit
            }
        }
    }

    fun completeDriveConnection(accessToken: String) {
        viewModelScope.launch {
            lastDriveAccessToken = accessToken
            val email = container.driveBackupClient.fetchUserEmail(accessToken)
            container.preferencesStore.setDriveConnection(true, email ?: "Google Account")
            _statusMessage.value = "Google Drive connected (${email ?: "Google Account"})."
            refreshDriveBackupHistory(accessToken)
        }
    }

    fun disconnectDrive() {
        lastDriveAccessToken = null
        viewModelScope.launch {
            container.driveBackupClient.clearPendingEncryptedBackup()
            container.preferencesStore.setDriveConnection(false, null)
            _driveHistory.value = emptyList()
            _statusMessage.value = "Google Drive disconnected."
        }
    }

    fun uploadEncryptedDriveBackup(masterPassword: String, activity: Activity? = null) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val verified = container.vaultRepository.verifyMasterPassword(masterPassword.toCharArray())
                if (!verified) {
                    _statusMessage.value = "Incorrect Master Password."
                    return@launch
                }
                val items = container.vaultRepository.getAllDecryptedItems()
                val encryptedBytes = withContext(Dispatchers.Default) {
                    BackupPackageManager.createEncryptedBackup(items, masterPassword.toCharArray())
                }
                val envelope = BackupPackageManager.validateEnvelopeFormat(encryptedBytes)
                container.driveBackupClient.stagePendingEncryptedBackup(encryptedBytes)
                container.preferencesStore.updateBackupSyncStatus(BackupSyncState.SYNCING)

                val token = lastDriveAccessToken ?: when (
                    val auth = container.driveBackupClient.requestDriveAuthorization(activity)
                ) {
                    is DriveAuthOutcome.Authorized -> {
                        lastDriveAccessToken = auth.accessToken
                        auth.accessToken
                    }
                    else -> null
                }

                if (token != null) {
                    val uploadResult = container.driveBackupClient.uploadEncryptedSnapshot(
                        accessToken = token,
                        encryptedBytes = encryptedBytes,
                        versionTag = envelope.backupId
                    )
                    if (uploadResult.isSuccess) {
                        val uploaded = uploadResult.getOrThrow()
                        container.driveBackupClient.clearPendingEncryptedBackup()
                        container.preferencesStore.updateBackupSyncStatus(
                            syncState = BackupSyncState.SYNCED,
                            timestamp = System.currentTimeMillis(),
                            versionId = uploaded.id
                        )
                        _statusMessage.value = "Encrypted backup uploaded to Google Drive."
                        refreshDriveBackupHistory(token)
                        return@launch
                    } else {
                        lastDriveAccessToken = null
                    }
                }

                container.preferencesStore.updateBackupSyncStatus(BackupSyncState.QUEUED_OFFLINE)
                DriveBackupWorker.enqueueUpload(appContext)
                _statusMessage.value = "Encrypted snapshot queued for Google Drive upload."
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to stage Drive backup."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun refreshDriveBackupHistory(existingToken: String? = null) {
        viewModelScope.launch {
            val token = existingToken ?: lastDriveAccessToken ?: when (
                val auth = container.driveBackupClient.requestDriveAuthorization()
            ) {
                is DriveAuthOutcome.Authorized -> {
                    lastDriveAccessToken = auth.accessToken
                    auth.accessToken
                }
                else -> return@launch
            }
            container.driveBackupClient.listBackups(token)
                .onSuccess { _driveHistory.value = it }
                .onFailure { err ->
                    lastDriveAccessToken = null
                    _statusMessage.value = err.localizedMessage
                }
        }
    }

    fun downloadDriveBackupForRestore(fileId: String, fileName: String, activity: Activity? = null) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val token = lastDriveAccessToken ?: when (
                    val auth = container.driveBackupClient.requestDriveAuthorization(activity)
                ) {
                    is DriveAuthOutcome.Authorized -> {
                        lastDriveAccessToken = auth.accessToken
                        auth.accessToken
                    }
                    else -> {
                        _statusMessage.value = "Authorize Google Drive to download backup."
                        return@launch
                    }
                }
                container.driveBackupClient.downloadBackup(token, fileId)
                    .onSuccess { bytes ->
                        BackupPackageManager.validateEnvelopeFormat(bytes)
                        _pendingRestore.value = PendingRestoreState(
                            sourceLabel = "Google Drive ($fileName)",
                            rawBytes = bytes
                        )
                    }
                    .onFailure {
                        lastDriveAccessToken = null
                        _statusMessage.value = it.localizedMessage ?: "Drive download failed."
                    }
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Backup verification failed."
            } finally {
                _isBusy.value = false
            }
        }
    }

    class Factory(
        private val context: Context,
        private val container: VaultMintContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(context.applicationContext, container) as T
        }
    }
}
