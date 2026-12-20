package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.backup.AutoBackupTrigger
import com.example.core.backup.BackupPackageManager
import com.example.core.backup.CsvImportPreview
import com.example.core.backup.CsvVaultImporter
import com.example.core.backup.DriveAuthOutcome
import com.example.core.backup.DriveBackupWorker
import com.example.core.backup.ParsedBackupPreview
import com.example.core.backup.VaultPortableExporter
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.security.BreachCheckClient
import com.example.core.security.MasterPasswordPolicy
import com.example.core.security.SecurityAuditEngine
import com.example.core.security.SecurityAuditReport
import com.example.core.security.VaultLockState
import com.example.data.local.AppSecurityPreferences
import com.example.data.models.AccountStatus
import com.example.data.models.AutoLockTimeout
import com.example.data.models.BackupHistoryEntry
import com.example.data.models.BackupSyncState
import com.example.data.models.ClipboardTimeout
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.ThemeMode
import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultBackupStatus
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.OtpAuthUriParser
import com.example.features.autofill.InstalledBrowserCertInfo
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordStrengthLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.Cipher

data class CachedAuthenticatorAccount(
    val id: String,
    val title: String,
    val accountName: String,
    val issuer: String,
    val isFavorite: Boolean,
    val secretBase32: String,
    val algorithm: TotpAlgorithm,
    val digits: Int,
    val periodSeconds: Int,
    val folderName: String = ""
)

data class PasswordHealthIssueItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val reason: String
)

data class VaultPasswordHealth(
    val totalPasswords: Int = 0,
    val reusedItems: List<PasswordHealthIssueItem> = emptyList(),
    val weakItems: List<PasswordHealthIssueItem> = emptyList()
)

const val UNFILED_FOLDER_KEY = "__vaultmint_unfiled__"

private data class VaultFilterCriteria(
    val query: String,
    val category: VaultCategory?,
    val folder: String?,
    val status: AccountStatus?,
    val favoritesOnly: Boolean,
    val linkedOnly: Boolean
)

private data class CachedPasswordSnapshot(
    val id: String,
    val title: String,
    val subtitle: String,
    val password: String
)

data class VaultDashboardMetrics(
    val totalItems: Int = 0,
    val passwordCount: Int = 0,
    val authenticatorCount: Int = 0,
    val categoryCounts: Map<VaultCategory, Int> = emptyMap()
)

enum class SecurityRecommendationTarget {
    SETTINGS,
    VAULT_HEALTH
}

data class SecurityRecommendation(
    val title: String,
    val target: SecurityRecommendationTarget
)

data class VaultSecurityScore(
    val score: Int = 0,
    val statusLabel: String = "Checking...",
    val recommendations: List<SecurityRecommendation> = emptyList()
)

data class PendingRestoreState(
    val sourceLabel: String,
    val rawBytes: ByteArray,
    val preview: ParsedBackupPreview? = null,
    val error: String? = null
)

data class PendingCsvImportState(
    val sourceLabel: String,
    val preview: CsvImportPreview? = null,
    val error: String? = null
)

enum class CsvImportDestination {
    VAULT,
    AUTHENTICATOR
}

class VaultViewModel(
    private val appContext: Context,
    private val container: VaultMintContainer
) : ViewModel() {

    val lockState: StateFlow<VaultLockState> = container.sessionManager.lockState

    val unlockEpoch: StateFlow<Long> = container.sessionManager.unlockEpoch

    val securityPrefs: StateFlow<AppSecurityPreferences> =
        container.preferencesStore.securityPreferences
            .stateIn(viewModelScope, SharingStarted.Eagerly, AppSecurityPreferences())

    val backupStatus: StateFlow<VaultBackupStatus> =
        container.preferencesStore.backupStatus
            .stateIn(viewModelScope, SharingStarted.Eagerly, VaultBackupStatus())

    val trustedBrowserCerts: StateFlow<Set<String>> =
        container.preferencesStore.trustedBrowserCerts
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val linkedAppBindings: StateFlow<Map<String, Set<String>>> =
        container.preferencesStore.linkedAppBindings
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val linkedWebBindings: StateFlow<Map<String, Set<String>>> =
        container.preferencesStore.linkedWebBindings
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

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

    private val _selectedFolder = MutableStateFlow<String?>(null)
    val selectedFolder: StateFlow<String?> = _selectedFolder.asStateFlow()

    private val _selectedStatus = MutableStateFlow<AccountStatus?>(null)
    val selectedStatus: StateFlow<AccountStatus?> = _selectedStatus.asStateFlow()

    private val _linkedOnly = MutableStateFlow(false)
    val linkedOnly: StateFlow<Boolean> = _linkedOnly.asStateFlow()

    private val _favoritesOnly = MutableStateFlow(false)
    val favoritesOnly: StateFlow<Boolean> = _favoritesOnly.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _driveHistory = MutableStateFlow<List<BackupHistoryEntry>>(emptyList())
    val driveHistory: StateFlow<List<BackupHistoryEntry>> = _driveHistory.asStateFlow()

    private val _pendingRestore = MutableStateFlow<PendingRestoreState?>(null)
    val pendingRestore: StateFlow<PendingRestoreState?> = _pendingRestore.asStateFlow()

    private val _pendingCsvImport = MutableStateFlow<PendingCsvImportState?>(null)
    val pendingCsvImport: StateFlow<PendingCsvImportState?> = _pendingCsvImport.asStateFlow()

    private val _csvImportDestinationHint = MutableStateFlow<CsvImportDestination?>(null)
    val csvImportDestinationHint: StateFlow<CsvImportDestination?> = _csvImportDestinationHint.asStateFlow()

    val breachedItemIds: StateFlow<Set<String>> =
        container.preferencesStore.breachedItemIds
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val lastBreachCheckMillis: StateFlow<Long?> =
        container.preferencesStore.lastBreachCheckTimestamp
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _isCheckingBreaches = MutableStateFlow(false)
    val isCheckingBreaches: StateFlow<Boolean> = _isCheckingBreaches.asStateFlow()

    private val _breachCheckError = MutableStateFlow<String?>(null)
    val breachCheckError: StateFlow<String?> = _breachCheckError.asStateFlow()

    private var lastDriveAccessToken: String? = null
    private var pendingOnboardingMasterPassword: CharArray? = null

    private fun triggerAutoBackup() {
        val app = appContext.applicationContext as? VaultMintApplication ?: return
        viewModelScope.launch {
            runCatching { AutoBackupTrigger.scheduleIfEnabled(app) }
        }
    }

    private fun clearPendingOnboardingPassword() {
        pendingOnboardingMasterPassword?.let { VaultCryptoEngine.zeroizeChars(it) }
        pendingOnboardingMasterPassword = null
    }

    override fun onCleared() {
        super.onCleared()
        clearPendingOnboardingPassword()
    }

    val allSummaries: StateFlow<List<VaultItemSummary>> =
        container.vaultRepository.observeSummaries()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val vaultFolders: StateFlow<List<String>> = combine(
        container.preferencesStore.customVaultFolders,
        container.preferencesStore.customAuthFolders,
        allSummaries
    ) { customVault, customAuth, items ->
        com.example.features.vault.VaultFolderPath.expandWithAncestors(
            customVault + customAuth + items.map { it.folderName }
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val folderCounts: StateFlow<Map<String, Int>> = allSummaries
        .map { items ->
            val counts = HashMap<String, Int>()
            for (item in items) {
                val parts = com.example.features.vault.VaultFolderPath.segments(item.folderName)
                var running = ""
                for (part in parts) {
                    running = if (running.isEmpty()) part.lowercase() else "$running/${part.lowercase()}"
                    counts[running] = (counts[running] ?: 0) + 1
                }
            }
            counts
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val linkedCategoriesByParentId: StateFlow<Map<String, List<VaultCategory>>> = allSummaries
        .map { items ->
            items.asSequence()
                .filter { !it.linkedParentId.isNullOrBlank() }
                .groupBy { it.linkedParentId!! }
                .mapValues { (_, children) ->
                    children.map { it.category }.distinct().sortedBy { it.ordinal }
                }
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val filterCriteriaFlow = combine(
        _searchQuery,
        _selectedCategory,
        _selectedFolder,
        _selectedStatus,
        combine(_favoritesOnly, _linkedOnly) { fav, linked -> fav to linked }
    ) { query, category, folder, status, (favOnly, linkedOnly) ->
        VaultFilterCriteria(
            query = query.trim().lowercase(),
            category = category,
            folder = folder,
            status = status,
            favoritesOnly = favOnly,
            linkedOnly = linkedOnly
        )
    }

    val filteredSummaries: StateFlow<List<VaultItemSummary>> = combine(
        allSummaries,
        filterCriteriaFlow,
        linkedCategoriesByParentId
    ) { items, criteria, linkedMap ->
        val q = criteria.query
        items.filter { item ->
            val matchesCat = criteria.category == null || item.category == criteria.category
            val matchesFav = !criteria.favoritesOnly || item.isFavorite
            val matchesFolder = when (val f = criteria.folder) {
                null -> true
                UNFILED_FOLDER_KEY -> item.folderName.isBlank()
                else -> com.example.features.vault.VaultFolderPath.isInsideOrEqual(item.folderName, f)
            }
            val itemStatus = AccountStatus.fromKey(item.accountStatus)
            val matchesStatus = criteria.status == null || itemStatus == criteria.status
            val hasLinks = linkedMap.containsKey(item.id) || !item.linkedParentId.isNullOrBlank()
            val matchesLinked = !criteria.linkedOnly || hasLinks
            val matchesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.category.displayName.lowercase().contains(q) ||
                item.folderName.lowercase().contains(q) ||
                (itemStatus != AccountStatus.NONE && itemStatus.label.lowercase().contains(q))
            matchesCat && matchesFav && matchesFolder && matchesStatus && matchesLinked && matchesQuery
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val dashboardMetrics: StateFlow<VaultDashboardMetrics> = allSummaries.combine(lockState) { items, state ->
        if (state != VaultLockState.UNLOCKED) return@combine VaultDashboardMetrics()
        val counts = VaultCategory.entries.associateWith { cat -> items.count { it.category == cat } }
        VaultDashboardMetrics(
            totalItems = items.size,
            passwordCount = counts[VaultCategory.PASSWORD] ?: 0,
            authenticatorCount = counts[VaultCategory.AUTHENTICATOR] ?: 0,
            categoryCounts = counts
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, VaultDashboardMetrics())

    val favoriteSummaries: StateFlow<List<VaultItemSummary>> = allSummaries.combine(lockState) { items, state ->
        if (state != VaultLockState.UNLOCKED) emptyList() else items.filter { it.isFavorite }.take(8)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recentSummaries: StateFlow<List<VaultItemSummary>> = allSummaries.combine(lockState) { items, state ->
        if (state != VaultLockState.UNLOCKED) emptyList() else items.sortedByDescending { it.updatedAt }.take(3)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val trashSummaries: StateFlow<List<VaultItemSummary>> =
        container.vaultRepository.observeTrashSummaries()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Single batch SQL query + decryption when authenticator summaries or unlock state change.
    private val authenticatorSummaries = allSummaries
        .map { summaries -> summaries.filter { it.category == VaultCategory.AUTHENTICATOR } }
        .distinctUntilChanged()

    val authenticatorAccounts: StateFlow<List<CachedAuthenticatorAccount>> = combine(
        authenticatorSummaries,
        lockState,
        unlockEpoch
    ) { _, state, _ ->
        if (state != VaultLockState.UNLOCKED) return@combine emptyList()
        runCatching {
            container.vaultRepository.getDecryptedItemsByCategory(VaultCategory.AUTHENTICATOR)
                .mapNotNull { decrypted ->
                    val payload = decrypted.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@mapNotNull null
                    CachedAuthenticatorAccount(
                        id = decrypted.id,
                        title = decrypted.title,
                        accountName = payload.accountName,
                        issuer = payload.issuer,
                        isFavorite = decrypted.isFavorite,
                        secretBase32 = payload.secretBase32,
                        algorithm = payload.algorithm,
                        digits = payload.digits,
                        periodSeconds = payload.periodSeconds,
                        folderName = payload.folderName.trim()
                    )
                }
        }.getOrElse { err ->
            android.util.Log.e("VaultViewModel", "Failed loading authenticator accounts", err)
            emptyList()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val authFolders: StateFlow<List<String>> = combine(
        container.preferencesStore.customAuthFolders,
        container.preferencesStore.customVaultFolders,
        authenticatorAccounts
    ) { custom, vaultCustom, accounts ->
        (custom + vaultCustom + accounts.map { it.folderName })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val passwordSummaries = allSummaries
        .map { summaries -> summaries.filter { it.category == VaultCategory.PASSWORD } }
        .distinctUntilChanged()

    private val cachedPasswordSnapshots: StateFlow<List<CachedPasswordSnapshot>> = combine(
        passwordSummaries,
        lockState,
        unlockEpoch
    ) { _, state, _ ->
        if (state != VaultLockState.UNLOCKED) return@combine emptyList()
        runCatching {
            container.vaultRepository.getDecryptedItemsByCategory(VaultCategory.PASSWORD)
                .mapNotNull { decrypted ->
                    val payload = decrypted.payload as? VaultSecretPayload.PasswordAccount ?: return@mapNotNull null
                    CachedPasswordSnapshot(
                        id = decrypted.id,
                        title = decrypted.title,
                        subtitle = decrypted.subtitle,
                        password = payload.password
                    )
                }
        }.getOrElse { err ->
            android.util.Log.e("VaultViewModel", "Failed loading password snapshots", err)
            emptyList()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val passwordHealth: StateFlow<VaultPasswordHealth> = cachedPasswordSnapshots
        .map { snapshots ->
            val withPasswords = snapshots.filter { it.password.isNotEmpty() }
            val byPassword = withPasswords.groupBy { it.password }
            val reused = byPassword.values
                .filter { it.size > 1 }
                .flatten()
                .map { snap ->
                    val othersCount = (byPassword[snap.password]?.size ?: 1) - 1
                    PasswordHealthIssueItem(
                        id = snap.id,
                        title = snap.title,
                        subtitle = snap.subtitle,
                        reason = "Shared with $othersCount other ${if (othersCount == 1) "account" else "accounts"}"
                    )
                }
            val weak = withPasswords
                .filter { snap ->
                    val est = PasswordGenerator.estimateStrength(snap.password)
                    est.label == PasswordStrengthLabel.WEAK || snap.password.length < 10
                }
                .map { snap ->
                    PasswordHealthIssueItem(
                        id = snap.id,
                        title = snap.title,
                        subtitle = snap.subtitle,
                        reason = if (snap.password.length < 10) "Too short (${snap.password.length} chars)" else "Weak password"
                    )
                }
            VaultPasswordHealth(
                totalPasswords = snapshots.size,
                reusedItems = reused,
                weakItems = weak
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, VaultPasswordHealth())

    private val allDecryptedForAudit: StateFlow<List<DecryptedVaultItem>> = combine(
        allSummaries,
        lockState,
        unlockEpoch
    ) { _, state, _ ->
        if (state != VaultLockState.UNLOCKED) {
            emptyList()
        } else {
            runCatching { container.vaultRepository.getAllDecryptedItems() }.getOrElse { emptyList() }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val securityAuditReport: StateFlow<SecurityAuditReport> = combine(
        allDecryptedForAudit,
        breachedItemIds,
        linkedAppBindings,
        linkedWebBindings
    ) { items, breachedIds, appBindings, webBindings ->
        SecurityAuditEngine.analyze(
            items = items,
            breachedItemIds = breachedIds,
            linkedAppBindings = appBindings,
            linkedWebBindings = webBindings
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            SecurityAuditReport(0, 100, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )

    val securityScore: StateFlow<VaultSecurityScore> = combine(
        securityPrefs,
        passwordHealth,
        backupStatus,
        dashboardMetrics
    ) { prefs, pwHealth, backup, metrics ->
        var score = 25 // Baseline: Argon2id + SQLCipher + AES-256-GCM encryption
        val recommendations = mutableListOf<SecurityRecommendation>()

        if (prefs.biometricEnabled) {
            score += 20
        } else {
            recommendations += SecurityRecommendation("Enable Biometric Unlock", SecurityRecommendationTarget.SETTINGS)
        }

        if (prefs.autoLockTimeout != AutoLockTimeout.NEVER) {
            score += 15
        } else {
            recommendations += SecurityRecommendation("Enable Auto-Lock Timer", SecurityRecommendationTarget.SETTINGS)
        }

        if (prefs.requireReauthOnReveal) {
            score += 10
        } else {
            recommendations += SecurityRecommendation("Require Re-auth on Reveal", SecurityRecommendationTarget.SETTINGS)
        }

        val issueCount = pwHealth.reusedItems.size + pwHealth.weakItems.size
        if (metrics.passwordCount == 0 || issueCount == 0) {
            score += 15
        } else {
            val penaltyReduction = (issueCount * 5).coerceAtMost(15)
            score += (15 - penaltyReduction)
            recommendations += SecurityRecommendation(
                "Fix $issueCount ${if (issueCount == 1) "password issue" else "password issues"}",
                SecurityRecommendationTarget.VAULT_HEALTH
            )
        }

        if (backup.driveConnected || backup.lastSuccessTimestamp != null) {
            score += 15
        } else {
            recommendations += SecurityRecommendation("Set Up Encrypted Backup", SecurityRecommendationTarget.SETTINGS)
        }

        val label = when {
            score >= 90 -> "Fortress Protected"
            score >= 70 -> "Strong Security"
            score >= 50 -> "Needs Attention"
            else -> "Action Recommended"
        }

        VaultSecurityScore(
            score = score.coerceIn(0, 100),
            statusLabel = label,
            recommendations = recommendations
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, VaultSecurityScore())

    init {
        refreshBiometricState()
    }

    fun defaultAddCategory(): VaultCategory = _selectedCategory.value ?: VaultCategory.PASSWORD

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
        _csvImportDestinationHint.value = null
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

    fun setSelectedFolder(folder: String?) {
        recordActivity()
        _selectedFolder.value = folder
    }

    fun setSelectedStatus(status: AccountStatus?) {
        recordActivity()
        _selectedStatus.value = status
    }

    fun setLinkedOnly(only: Boolean) {
        recordActivity()
        _linkedOnly.value = only
    }

    fun setFavoritesOnly(only: Boolean) {
        recordActivity()
        _favoritesOnly.value = only
    }

    fun clearVaultFilters() {
        recordActivity()
        _searchQuery.value = ""
        _selectedCategory.value = null
        _selectedFolder.value = null
        _selectedStatus.value = null
        _favoritesOnly.value = false
        _linkedOnly.value = false
    }

    fun createVault(password: String, confirmPassword: String) {
        val policy = MasterPasswordPolicy.validateNewPassword(password)
        if (!policy.isValid) {
            _authError.value = policy.errorMessage
                ?: "Master Password must be at least ${MasterPasswordPolicy.MIN_LENGTH} characters."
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

    suspend fun getRemainingUnlockLockoutMillis(): Long {
        return container.vaultRepository.getRemainingUnlockLockoutMillis()
    }

    fun setTrustedBrowserCert(packageName: String, certSha256: String, trusted: Boolean) {
        recordActivity()
        viewModelScope.launch {
            container.preferencesStore.setTrustedBrowserCert(packageName, certSha256, trusted)
            _statusMessage.value = if (trusted) {
                "Approved browser $packageName for Autofill domain matching."
            } else {
                "Removed Autofill trust for $packageName."
            }
        }
    }

    fun trustAllInstalledBrowsers(browsers: List<InstalledBrowserCertInfo>) {
        recordActivity()
        val toApprove = browsers.filter { !it.isPinnedInBuild && !it.isUserTrusted }
        if (toApprove.isEmpty()) {
            _statusMessage.value = "All installed known browsers are already approved for Autofill."
            return
        }
        viewModelScope.launch {
            container.preferencesStore.setTrustedBrowserCertsBatch(
                bindings = toApprove.map { it.packageName to it.certSha256 },
                trusted = true
            )
            _statusMessage.value = "Approved ${toApprove.size} browser(s) for Autofill: ${
                toApprove.joinToString(", ") { it.appLabel }
            }."
        }
    }

    fun removeLinkedAppBinding(itemId: String, bindingKey: String) {
        recordActivity()
        viewModelScope.launch {
            container.preferencesStore.removeLinkedAppBinding(itemId, bindingKey)
            _statusMessage.value = "Removed native app link."
            triggerAutoBackup()
        }
    }

    fun removeLinkedWebBinding(itemId: String, websiteHost: String) {
        recordActivity()
        viewModelScope.launch {
            container.preferencesStore.removeLinkedWebBinding(itemId, websiteHost)
            _statusMessage.value = "Removed website 2FA link."
            triggerAutoBackup()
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
                val preRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                if (preRemaining > 0L) {
                    val secs = ((preRemaining + 999L) / 1000L).coerceAtLeast(1L)
                    _authError.value = "Too many failed attempts. Please wait ${secs}s before trying again."
                    return@launch
                }
                val ok = container.vaultRepository.unlockWithMasterPassword(password.toCharArray())
                if (ok) {
                    _requiresPostRebootMasterPassword.value = false
                } else {
                    val postRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                    _authError.value = if (postRemaining > 0L) {
                        val secs = ((postRemaining + 999L) / 1000L).coerceAtLeast(1L)
                        "Incorrect Master Password. Wait ${secs}s before trying again."
                    } else {
                        "Incorrect Master Password. Please try again."
                    }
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

    fun unlockWithQuickPin(pin: String) {
        if (pin.length !in 4..8 || !pin.all { it.isDigit() }) {
            _authError.value = "Enter your 4–8 digit Quick PIN."
            return
        }
        _authError.value = null
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val preRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                if (preRemaining > 0L) {
                    val secs = ((preRemaining + 999L) / 1000L).coerceAtLeast(1L)
                    _authError.value = "Too many failed attempts. Please wait ${secs}s before trying again."
                    return@launch
                }
                val ok = container.vaultRepository.unlockWithQuickPin(pin.toCharArray())
                if (ok) {
                    _requiresPostRebootMasterPassword.value = false
                } else {
                    val stillEnabled = container.vaultRepository.isQuickPinEnabled()
                    val postRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                    _authError.value = when {
                        !stillEnabled -> "Too many incorrect PIN attempts. Quick PIN disabled — unlock with Master Password."
                        postRemaining > 0L -> {
                            val secs = ((postRemaining + 999L) / 1000L).coerceAtLeast(1L)
                            "Incorrect PIN. Wait ${secs}s before trying again."
                        }
                        else -> "Incorrect PIN. Please try again."
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun enableQuickPin(pin: String) {
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.enableQuickPin(pin.toCharArray()) }
                .onSuccess { _statusMessage.value = "Quick PIN enabled." }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not enable Quick PIN." }
        }
    }

    fun disableQuickPin() {
        recordActivity()
        viewModelScope.launch {
            container.vaultRepository.disableQuickPin()
            _statusMessage.value = "Quick PIN disabled."
        }
    }

    fun setAutoCopy2faOnAutofill(enabled: Boolean) {
        recordActivity()
        viewModelScope.launch {
            container.preferencesStore.setAutoCopy2faOnAutofill(enabled)
            _statusMessage.value = if (enabled) {
                "2FA codes will auto-copy when autofilling passwords."
            } else {
                "Auto-copy of 2FA codes disabled."
            }
        }
    }

    suspend fun isAutoBackupKeyConfigured(): Boolean =
        container.vaultRepository.isAutoBackupKeyConfigured()

    fun toggleAutoBackup(enabled: Boolean, masterPassword: String?) {
        recordActivity()
        viewModelScope.launch {
            if (!enabled) {
                container.preferencesStore.setAutoBackupEnabled(false)
                _statusMessage.value = "Auto-Backup to Google Drive paused."
                return@launch
            }
            if (!masterPassword.isNullOrEmpty()) {
                val configured = container.vaultRepository.configureAutoBackupKey(masterPassword.toCharArray())
                if (!configured) {
                    _statusMessage.value = "Incorrect Master Password. Could not enable Auto-Backup."
                    return@launch
                }
            }
            if (!container.vaultRepository.isAutoBackupKeyConfigured()) {
                _statusMessage.value = "Confirm Master Password to enable Auto-Backup."
                return@launch
            }
            container.preferencesStore.setAutoBackupEnabled(true)
            _statusMessage.value = "Auto-Backup enabled. Changes will sync encrypted to Google Drive."
            triggerAutoBackup()
        }
    }

    fun runBreachCheck() {
        if (_isCheckingBreaches.value) return
        recordActivity()
        _isCheckingBreaches.value = true
        _breachCheckError.value = null
        viewModelScope.launch {
            try {
                val passwordPairs = container.vaultRepository.getDecryptedItemsByCategory(VaultCategory.PASSWORD)
                    .mapNotNull { item ->
                        val p = item.payload as? VaultSecretPayload.PasswordAccount ?: return@mapNotNull null
                        if (p.password.isEmpty()) null else item.id to p.password
                    }
                val result = BreachCheckClient.checkItems(passwordPairs)
                result.onSuccess { summary ->
                    container.preferencesStore.saveBreachCheckResults(
                        breachedIds = summary.breachedItemIds,
                        checkedAtMillis = summary.checkedAtMillis
                    )
                    _statusMessage.value = if (summary.breachedItemIds.isEmpty()) {
                        "Breach check complete • 0 breached passwords across ${summary.checkedCount} account(s)."
                    } else {
                        "Alert: ${summary.breachedItemIds.size} password(s) appeared in known public breaches."
                    }
                }.onFailure { err ->
                    _breachCheckError.value = err.localizedMessage
                        ?: "Could not reach breach database. Check your internet connection."
                }
            } finally {
                _isCheckingBreaches.value = false
            }
        }
    }

    fun restoreHistoricalPassword(
        itemId: String,
        historicalPassword: String,
        onComplete: () -> Unit = {}
    ) {
        recordActivity()
        viewModelScope.launch {
            runCatching {
                val item = container.vaultRepository.getDecryptedItem(itemId) ?: return@runCatching
                val p = item.payload as? VaultSecretPayload.PasswordAccount ?: return@runCatching
                container.vaultRepository.saveItem(
                    id = item.id,
                    payload = p.copy(password = historicalPassword),
                    isFavorite = item.isFavorite
                )
            }.onSuccess {
                _statusMessage.value = "Restored previous password and archived current password in history."
                triggerAutoBackup()
                onComplete()
            }.onFailure {
                _statusMessage.value = it.localizedMessage ?: "Could not restore previous password."
            }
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
        val policy = MasterPasswordPolicy.validateNewPassword(newPassword)
        if (!policy.isValid) {
            onResult(
                false,
                policy.errorMessage
                    ?: "New Master Password must be at least ${MasterPasswordPolicy.MIN_LENGTH} characters."
            )
            return
        }
        if (newPassword != confirmPassword) {
            onResult(false, "New passwords do not match.")
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val preRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                if (preRemaining > 0L) {
                    val secs = ((preRemaining + 999L) / 1000L).coerceAtLeast(1L)
                    onResult(false, "Too many failed attempts. Wait ${secs}s.")
                    return@launch
                }
                val ok = container.vaultRepository.changeMasterPassword(
                    currentPassword.toCharArray(),
                    newPassword.toCharArray()
                )
                if (ok) {
                    onResult(true, "Master Password updated and encryption key re-wrapped.")
                } else {
                    val postRemaining = container.vaultRepository.getRemainingUnlockLockoutMillis()
                    if (postRemaining > 0L) {
                        val secs = ((postRemaining + 999L) / 1000L).coerceAtLeast(1L)
                        onResult(false, "Current Master Password is incorrect. Wait ${secs}s.")
                    } else {
                        onResult(false, "Current Master Password is incorrect.")
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun findReusedPasswordServices(password: String, excludeItemId: String?): List<String> {
        if (password.isEmpty()) return emptyList()
        return cachedPasswordSnapshots.value
            .filter { it.id != excludeItemId && it.password == password }
            .map { it.title }
    }

    suspend fun loadDecryptedItem(id: String): DecryptedVaultItem? {
        recordActivity()
        return runCatching { container.vaultRepository.getDecryptedItem(id) }.getOrNull()
    }

    fun saveItem(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        onError: (String) -> Unit = {},
        onDone: (String) -> Unit = {}
    ) {
        recordActivity()
        viewModelScope.launch {
            try {
                val savedId = container.vaultRepository.saveItem(id, payload, isFavorite)
                if (payload is VaultSecretPayload.AuthenticatorAccount && payload.folderName.isNotBlank()) {
                    container.preferencesStore.addCustomAuthFolder(payload.folderName)
                }
                _statusMessage.value = "Saved to encrypted vault."
                triggerAutoBackup()
                onDone(savedId)
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Failed to save item. Unlock vault and retry."
                _statusMessage.value = msg
                onError(msg)
            }
        }
    }

    fun saveItemWithOrganization(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        folderName: String,
        accountStatus: AccountStatus,
        linkedParentId: String?,
        onError: (String) -> Unit = {},
        onDone: (String) -> Unit = {}
    ) {
        recordActivity()
        val cleanFolder = folderName.trim()
        viewModelScope.launch {
            try {
                val savedId = container.vaultRepository.saveItemWithOrganization(
                    id = id,
                    payload = payload,
                    isFavorite = isFavorite,
                    folderName = cleanFolder,
                    accountStatus = accountStatus.key,
                    linkedParentId = linkedParentId
                )
                if (cleanFolder.isNotEmpty()) {
                    container.preferencesStore.addCustomVaultFolder(cleanFolder)
                    if (payload is VaultSecretPayload.AuthenticatorAccount) {
                        container.preferencesStore.addCustomAuthFolder(cleanFolder)
                    }
                }
                _statusMessage.value = "Saved to encrypted vault."
                triggerAutoBackup()
                onDone(savedId)
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Failed to save item. Unlock vault and retry."
                _statusMessage.value = msg
                onError(msg)
            }
        }
    }

    fun createVaultFolder(folderName: String) {
        val clean = com.example.features.vault.VaultFolderPath.normalize(folderName)
        if (clean.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            runCatching { container.preferencesStore.addCustomVaultFolder(clean) }
                .onSuccess {
                    _statusMessage.value = "Folder \"${com.example.features.vault.VaultFolderPath.displayBreadcrumb(clean)}\" ready."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not create folder." }
        }
    }

    fun renameVaultFolder(oldName: String, newName: String) {
        val cleanOld = com.example.features.vault.VaultFolderPath.normalize(oldName)
        val cleanNew = com.example.features.vault.VaultFolderPath.normalize(newName)
        if (cleanOld.isEmpty() || cleanNew.isEmpty() || cleanOld == cleanNew) return
        recordActivity()
        viewModelScope.launch {
            try {
                // Rename exact folder and any nested subfolders (e.g. GitHub/* -> DevHub/*)
                val affectedExactPaths = allSummaries.value
                    .map { com.example.features.vault.VaultFolderPath.normalize(it.folderName) }
                    .filter { com.example.features.vault.VaultFolderPath.isInsideOrEqual(it, cleanOld) }
                    .distinct()
                    .sortedByDescending { it.length }
                for (exactOld in affectedExactPaths) {
                    val replaced = com.example.features.vault.VaultFolderPath.replacePrefix(exactOld, cleanOld, cleanNew)
                    if (replaced != exactOld) {
                        container.vaultRepository.renameVaultFolder(exactOld, replaced)
                    }
                }
                // Keep custom folder prefs updated for old folder & nested subfolders
                val customVault = container.preferencesStore.getCustomVaultFoldersOnce()
                for (prefFolder in customVault) {
                    if (com.example.features.vault.VaultFolderPath.isInsideOrEqual(prefFolder, cleanOld)) {
                        val replaced = com.example.features.vault.VaultFolderPath.replacePrefix(prefFolder, cleanOld, cleanNew)
                        container.preferencesStore.renameCustomVaultFolder(prefFolder, replaced)
                    }
                }
                val currentSel = _selectedFolder.value
                if (currentSel != null && com.example.features.vault.VaultFolderPath.isInsideOrEqual(currentSel, cleanOld)) {
                    _selectedFolder.value = com.example.features.vault.VaultFolderPath.replacePrefix(currentSel, cleanOld, cleanNew)
                }
                _statusMessage.value = "Renamed folder to \"${com.example.features.vault.VaultFolderPath.displayBreadcrumb(cleanNew)}\"."
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Could not rename folder."
            }
        }
    }

    fun deleteVaultFolder(folderName: String) {
        val clean = com.example.features.vault.VaultFolderPath.normalize(folderName)
        if (clean.isEmpty()) return
        val parentFolder = com.example.features.vault.VaultFolderPath.parentOf(clean).orEmpty()
        recordActivity()
        viewModelScope.launch {
            try {
                val members = allSummaries.value
                    .filter { com.example.features.vault.VaultFolderPath.isInsideOrEqual(it.folderName, clean) }
                    .map { it.id }
                    .toSet()
                if (members.isNotEmpty()) {
                    // Move items safely to parent folder (or Unfiled at root) — never delete user data!
                    container.vaultRepository.moveItemsToFolder(members, parentFolder)
                }
                val customVault = container.preferencesStore.getCustomVaultFoldersOnce()
                for (prefFolder in customVault) {
                    if (com.example.features.vault.VaultFolderPath.isInsideOrEqual(prefFolder, clean)) {
                        container.preferencesStore.removeCustomVaultFolder(prefFolder)
                    }
                }
                container.preferencesStore.removeCustomAuthFolder(clean)
                val currentSel = _selectedFolder.value
                if (currentSel != null && com.example.features.vault.VaultFolderPath.isInsideOrEqual(currentSel, clean)) {
                    _selectedFolder.value = parentFolder.ifBlank { null }
                }
                _statusMessage.value = when {
                    members.isEmpty() -> "Deleted folder \"${com.example.features.vault.VaultFolderPath.displayName(clean)}\"."
                    parentFolder.isNotEmpty() -> "Deleted subfolder (items moved up to \"$parentFolder\")."
                    else -> "Deleted folder (items kept safe in Unfiled)."
                }
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Could not delete folder."
            }
        }
    }

    fun moveItemsToFolder(itemIds: Set<String>, folderName: String) {
        val idsSnapshot = itemIds.toSet()
        if (idsSnapshot.isEmpty()) return
        val cleanFolder = com.example.features.vault.VaultFolderPath.normalize(folderName)
        recordActivity()
        viewModelScope.launch {
            try {
                if (cleanFolder.isNotEmpty()) {
                    container.preferencesStore.addCustomVaultFolder(cleanFolder)
                }
                val count = container.vaultRepository.moveItemsToFolder(idsSnapshot, cleanFolder)
                _statusMessage.value = if (cleanFolder.isEmpty()) {
                    "Removed $count ${if (count == 1) "item" else "items"} from folder."
                } else {
                    "Moved $count ${if (count == 1) "item" else "items"} to \"${com.example.features.vault.VaultFolderPath.displayBreadcrumb(cleanFolder)}\"."
                }
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to move items."
            }
        }
    }

    fun setItemsStatus(itemIds: Set<String>, status: AccountStatus) {
        val idsSnapshot = itemIds.toSet()
        if (idsSnapshot.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            try {
                val count = container.vaultRepository.setItemsStatus(idsSnapshot, status.key)
                _statusMessage.value = if (status == AccountStatus.NONE) {
                    "Cleared status on $count ${if (count == 1) "item" else "items"}."
                } else {
                    "Marked $count ${if (count == 1) "item" else "items"} as ${status.label}."
                }
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to update account status."
            }
        }
    }

    fun linkItemsToParent(
        childIds: Set<String>,
        parentId: String?,
        syncFolderToParent: Boolean = true,
        onComplete: () -> Unit = {}
    ) {
        val idsSnapshot = childIds.toSet()
        if (idsSnapshot.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            try {
                val count = container.vaultRepository.linkItemsToParent(idsSnapshot, parentId, syncFolderToParent)
                _statusMessage.value = if (parentId.isNullOrBlank()) {
                    "Unlinked $count ${if (count == 1) "item" else "items"}."
                } else {
                    "Linked $count ${if (count == 1) "item" else "items"} into account bundle."
                }
                triggerAutoBackup()
                onComplete()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to link items."
            }
        }
    }

    suspend fun loadDecryptedChildrenForParent(parentId: String): List<DecryptedVaultItem> {
        val childIds = allSummaries.value.filter { it.linkedParentId == parentId }.map { it.id }
        return childIds.mapNotNull { id ->
            runCatching { container.vaultRepository.getDecryptedItem(id) }.getOrNull()
        }
    }

    fun findSuggestedBundleItems(parent: DecryptedVaultItem): List<VaultItemSummary> {
        val tokens = buildSet {
            val baseTitle = parent.title.trim().lowercase()
            if (baseTitle.length >= 3) add(baseTitle)
            if (parent.payload is VaultSecretPayload.PasswordAccount) {
                val p = parent.payload
                p.email.trim().lowercase().takeIf { it.length >= 5 }?.let { add(it) }
                p.username.trim().lowercase().takeIf { it.length >= 4 }?.let { add(it) }
                val host = p.websiteUrl.trim().lowercase()
                    .substringAfter("://", p.websiteUrl.trim().lowercase())
                    .substringBefore('/').substringBefore('?').substringBefore(':')
                    .removePrefix("www.")
                host.substringBefore('.').takeIf { it.length >= 3 }?.let { add(it) }
            }
        }
        if (tokens.isEmpty()) return emptyList()
        return allSummaries.value.filter { candidate ->
            if (candidate.id == parent.id) return@filter false
            if (!candidate.linkedParentId.isNullOrBlank()) return@filter false
            if (candidate.category == VaultCategory.PASSWORD) return@filter false
            val hay = "${candidate.title} ${candidate.subtitle}".lowercase()
            tokens.any { tok -> hay.contains(tok) }
        }
    }

    suspend fun findRelatedEmailAccounts(email: String, excludeItemId: String): List<VaultItemSummary> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.length < 4 || !cleanEmail.contains('@')) return emptyList()
        return container.vaultRepository.getDecryptedItemsByCategory(VaultCategory.PASSWORD)
            .filter { item ->
                if (item.id == excludeItemId) return@filter false
                val p = item.payload as? VaultSecretPayload.PasswordAccount ?: return@filter false
                p.email.trim().lowercase() == cleanEmail || p.username.trim().lowercase() == cleanEmail
            }
            .map { item ->
                VaultItemSummary(
                    id = item.id,
                    category = item.category,
                    title = item.title,
                    subtitle = item.subtitle,
                    isFavorite = item.isFavorite,
                    createdAt = item.createdAt,
                    updatedAt = item.updatedAt,
                    folderName = item.folderName,
                    accountStatus = item.accountStatus,
                    linkedParentId = item.linkedParentId
                )
            }
    }

    fun getLiveTotpForItem(itemId: String): CachedAuthenticatorAccount? {
        val accounts = authenticatorAccounts.value
        val direct = accounts.firstOrNull { it.id == itemId }
        if (direct != null) return direct
        val linkedAuthIds = allSummaries.value
            .filter { it.linkedParentId == itemId && it.category == VaultCategory.AUTHENTICATOR }
            .map { it.id }
            .toSet()
        return accounts.firstOrNull { linkedAuthIds.contains(it.id) }
    }

    fun createAuthFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            runCatching {
                container.preferencesStore.addCustomAuthFolder(clean)
                container.preferencesStore.addCustomVaultFolder(clean)
            }.onSuccess {
                _statusMessage.value = "Folder \"$clean\" ready."
                triggerAutoBackup()
            }.onFailure { _statusMessage.value = it.localizedMessage ?: "Could not create folder." }
        }
    }

    fun deleteCustomAuthFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            runCatching { container.preferencesStore.removeCustomAuthFolder(clean) }
                .onSuccess {
                    _statusMessage.value = "Deleted empty folder \"$clean\"."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not remove folder." }
        }
    }

    fun moveAuthenticatorAccountsToFolder(accountIds: Set<String>, folderName: String) {
        val idsSnapshot = accountIds.toSet()
        if (idsSnapshot.isEmpty()) return
        val cleanFolder = folderName.trim()
        recordActivity()
        viewModelScope.launch {
            try {
                if (cleanFolder.isNotEmpty()) {
                    container.preferencesStore.addCustomAuthFolder(cleanFolder)
                    container.preferencesStore.addCustomVaultFolder(cleanFolder)
                }
                val movedCount = container.vaultRepository.moveAuthenticatorAccountsToFolder(idsSnapshot, cleanFolder)
                _statusMessage.value = if (cleanFolder.isEmpty()) {
                    "Removed $movedCount ${if (movedCount == 1) "key" else "keys"} from folder."
                } else {
                    "Moved $movedCount ${if (movedCount == 1) "key" else "keys"} to \"$cleanFolder\"."
                }
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to move 2FA keys."
            }
        }
    }

    fun addAuthenticatorFromUri(rawUri: String, onResult: (Boolean, String) -> Unit) {
        recordActivity()
        viewModelScope.launch {
            try {
                val account = OtpAuthUriParser.parse(rawUri)
                container.vaultRepository.saveItem(null, account, isFavorite = false)
                if (account.folderName.isNotBlank()) {
                    container.preferencesStore.addCustomAuthFolder(account.folderName.trim())
                }
                triggerAutoBackup()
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
            runCatching { container.vaultRepository.toggleFavorite(id, isFavorite) }
                .onSuccess { triggerAutoBackup() }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not update favorite." }
        }
    }

    fun toggleRecoveryCodeUsed(itemId: String, codeIndex: Int) {
        recordActivity()
        viewModelScope.launch {
            runCatching {
                val item = container.vaultRepository.getDecryptedItem(itemId) ?: return@runCatching
                val payload = item.payload as? VaultSecretPayload.RecoveryCodes ?: return@runCatching
                val updatedCodes = payload.codes.mapIndexed { idx, entry ->
                    if (idx == codeIndex) RecoveryCodeEntry(entry.code, !entry.used) else entry
                }
                container.vaultRepository.saveItem(
                    id = item.id,
                    payload = payload.copy(codes = updatedCodes),
                    isFavorite = item.isFavorite
                )
            }.onSuccess {
                triggerAutoBackup()
            }.onFailure {
                _statusMessage.value = it.localizedMessage ?: "Could not update recovery code."
            }
        }
    }

    fun deleteItem(id: String, onDone: () -> Unit = {}) {
        recordActivity()
        viewModelScope.launch {
            try {
                container.vaultRepository.deleteItem(id)
                _statusMessage.value = "Moved to Trash."
                triggerAutoBackup()
                onDone()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to move item to Trash."
            }
        }
    }

    fun deleteItems(ids: Set<String>) {
        val idsSnapshot = ids.toSet()
        if (idsSnapshot.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            try {
                val count = container.vaultRepository.deleteItems(idsSnapshot)
                _statusMessage.value = "Moved $count ${if (count == 1) "item" else "items"} to Trash."
                triggerAutoBackup()
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to move items to Trash."
            }
        }
    }

    fun restoreItem(id: String) {
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.restoreItem(id) }
                .onSuccess {
                    _statusMessage.value = "Item restored to vault."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to restore item." }
        }
    }

    fun restoreItems(ids: Set<String>) {
        val idsSnapshot = ids.toSet()
        if (idsSnapshot.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.restoreItems(idsSnapshot) }
                .onSuccess { count ->
                    _statusMessage.value = "Restored $count ${if (count == 1) "item" else "items"} to vault."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to restore items." }
        }
    }

    fun permanentlyDeleteItem(id: String) {
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.permanentlyDeleteItem(id) }
                .onSuccess {
                    _statusMessage.value = "Item permanently deleted."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to delete item." }
        }
    }

    fun permanentlyDeleteItems(ids: Set<String>) {
        val idsSnapshot = ids.toSet()
        if (idsSnapshot.isEmpty()) return
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.permanentlyDeleteItems(idsSnapshot) }
                .onSuccess { count ->
                    _statusMessage.value = "Permanently deleted $count ${if (count == 1) "item" else "items"}."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to delete items." }
        }
    }

    fun emptyTrash() {
        recordActivity()
        viewModelScope.launch {
            runCatching { container.vaultRepository.emptyTrash() }
                .onSuccess {
                    _statusMessage.value = "Trash emptied."
                    triggerAutoBackup()
                }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to empty Trash." }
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

    fun setScreenshotProtectionEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferencesStore.setScreenshotProtectionEnabled(enabled) }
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
                val appBindings = container.preferencesStore.getLinkedAppBindings()
                val webBindings = container.preferencesStore.getLinkedWebBindings()
                val folders = container.preferencesStore.getCustomAuthFoldersOnce()
                val vaultFolders = container.preferencesStore.getCustomVaultFoldersOnce()
                val encryptedBytes = withContext(Dispatchers.Default) {
                    BackupPackageManager.createEncryptedBackup(
                        items = items,
                        masterPassword = masterPassword.toCharArray(),
                        linkedAppBindings = appBindings,
                        linkedWebBindings = webBindings,
                        customAuthFolders = folders,
                        customVaultFolders = vaultFolders
                    )
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(encryptedBytes)
                    } ?: throw IllegalStateException("Cannot open selected destination")
                }
                _statusMessage.value = "Backup complete • Exported ${items.size} items locally."
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Export failed."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportPortableCsvToUri(
        uri: Uri,
        masterPassword: String,
        onResult: (Boolean, String) -> Unit
    ) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val verified = container.vaultRepository.verifyMasterPassword(masterPassword.toCharArray())
                if (!verified) {
                    onResult(false, "Incorrect Master Password.")
                    return@launch
                }
                val items = container.vaultRepository.getAllDecryptedItems()
                val csvBytes = withContext(Dispatchers.Default) {
                    VaultPortableExporter.exportCsvBytes(items)
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csvBytes)
                    } ?: throw IllegalStateException("Cannot open selected destination")
                }
                onResult(true, "Exported ${items.size} items to CSV. Delete the plain-text file when done.")
            } catch (e: Exception) {
                onResult(false, e.localizedMessage ?: "CSV export failed.")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportPortableJsonToUri(
        uri: Uri,
        masterPassword: String,
        onResult: (Boolean, String) -> Unit
    ) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val verified = container.vaultRepository.verifyMasterPassword(masterPassword.toCharArray())
                if (!verified) {
                    onResult(false, "Incorrect Master Password.")
                    return@launch
                }
                val items = container.vaultRepository.getAllDecryptedItems()
                val jsonBytes = withContext(Dispatchers.Default) {
                    VaultPortableExporter.exportJsonBytes(items)
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonBytes)
                    } ?: throw IllegalStateException("Cannot open selected destination")
                }
                onResult(true, "Exported ${items.size} items to JSON. Delete the plain-text file when done.")
            } catch (e: Exception) {
                onResult(false, e.localizedMessage ?: "JSON export failed.")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun prepareRestoreFromUri(uri: Uri) {
        clearPendingOnboardingPassword()
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val maxBytes = 50 * 1024 * 1024
                    appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IllegalArgumentException("Selected backup exceeds the 50 MB size limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: throw IllegalStateException("Unable to read selected file")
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
            val pwChars = masterPassword.toCharArray()
            try {
                val preview = withContext(Dispatchers.Default) {
                    BackupPackageManager.decryptAndVerifyBackup(current.rawBytes, pwChars)
                }
                _pendingRestore.value = current.copy(preview = preview, error = null)
            } catch (_: Exception) {
                _pendingRestore.value = current.copy(
                    error = "Decryption failed. Check your Master Password or file integrity."
                )
            } finally {
                VaultCryptoEngine.zeroizeChars(pwChars)
                _isBusy.value = false
            }
        }
    }

    fun decryptPendingRestoreForOnboarding(masterPassword: String) {
        val current = _pendingRestore.value ?: return
        clearPendingOnboardingPassword()
        _isBusy.value = true
        viewModelScope.launch {
            val pwChars = masterPassword.toCharArray()
            try {
                val preview = withContext(Dispatchers.Default) {
                    BackupPackageManager.decryptAndVerifyBackup(current.rawBytes, pwChars)
                }
                pendingOnboardingMasterPassword = masterPassword.toCharArray()
                _pendingRestore.value = current.copy(preview = preview, error = null)
            } catch (_: Exception) {
                clearPendingOnboardingPassword()
                _pendingRestore.value = current.copy(
                    error = "Decryption failed. Check your backup Master Password or file integrity."
                )
            } finally {
                VaultCryptoEngine.zeroizeChars(pwChars)
                _isBusy.value = false
            }
        }
    }

    fun confirmOnboardingRestore() {
        val preview = _pendingRestore.value?.preview ?: return
        val pwChars = pendingOnboardingMasterPassword ?: return
        pendingOnboardingMasterPassword = null
        _isBusy.value = true
        viewModelScope.launch {
            try {
                container.vaultRepository.initializeVaultWithItems(
                    masterPassword = pwChars,
                    items = preview.items
                )
                container.preferencesStore.restoreBackupMetadata(
                    appBindings = preview.linkedAppBindings,
                    webBindings = preview.linkedWebBindings,
                    folders = preview.customAuthFolders,
                    vaultFolders = preview.customVaultFolders,
                    replaceExisting = true
                )
                registerImportedAuthFolders(preview.items)
                container.preferencesStore.updateLastRestoreInfo(
                    timestamp = System.currentTimeMillis(),
                    itemCount = preview.items.size
                )
                _requiresPostRebootMasterPassword.value = false
                _authError.value = null
                _pendingRestore.value = null
                _statusMessage.value =
                    "Vault created & restored • ${preview.items.size} items unlocked with your backup Master Password."
            } catch (e: Exception) {
                _pendingRestore.value = null
                _statusMessage.value = e.localizedMessage ?: "Failed to restore vault from backup."
            } finally {
                VaultCryptoEngine.zeroizeChars(pwChars)
                _isBusy.value = false
            }
        }
    }

    fun confirmPendingRestore(merge: Boolean = true) {
        val preview = _pendingRestore.value?.preview ?: return
        recordActivity()
        _isBusy.value = true
        viewModelScope.launch {
            try {
                if (merge) {
                    val result = container.vaultRepository.mergeItems(
                        items = preview.items,
                        updateIfNewerById = true
                    )
                    recordActivity()
                    container.preferencesStore.restoreBackupMetadata(
                        appBindings = preview.linkedAppBindings,
                        webBindings = preview.linkedWebBindings,
                        folders = preview.customAuthFolders,
                        vaultFolders = preview.customVaultFolders,
                        replaceExisting = false
                    )
                    registerImportedAuthFolders(preview.items)
                    container.preferencesStore.updateLastRestoreInfo(
                        timestamp = System.currentTimeMillis(),
                        itemCount = result.importedCount
                    )
                    _pendingRestore.value = null
                    _statusMessage.value = buildString {
                        append("Merge restore complete • Added ${result.addedCount}")
                        if (result.updatedCount > 0) append(", updated ${result.updatedCount}")
                        if (result.skippedCount > 0) append(", skipped ${result.skippedCount} duplicate(s)")
                        append(".")
                    }
                    triggerAutoBackup()
                } else {
                    container.vaultRepository.replaceAllItems(preview.items)
                    container.preferencesStore.restoreBackupMetadata(
                        appBindings = preview.linkedAppBindings,
                        webBindings = preview.linkedWebBindings,
                        folders = preview.customAuthFolders,
                        vaultFolders = preview.customVaultFolders,
                        replaceExisting = true
                    )
                    registerImportedAuthFolders(preview.items)
                    container.preferencesStore.updateLastRestoreInfo(
                        timestamp = System.currentTimeMillis(),
                        itemCount = preview.items.size
                    )
                    _pendingRestore.value = null
                    _statusMessage.value = "Restore complete • ${preview.items.size} items restored to your vault."
                    triggerAutoBackup()
                }
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Restore failed."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelPendingRestore() {
        clearPendingOnboardingPassword()
        _pendingRestore.value = null
    }

    fun prepareCsvImportFromUri(uri: Uri) {
        recordActivity()
        _isBusy.value = true
        viewModelScope.launch {
            var resolvedName = "Selected file"
            try {
                val (fileName, rawCsv) = withContext(Dispatchers.IO) {
                    val name = resolveDisplayName(uri) ?: "Selected file"
                    resolvedName = name
                    val maxBytes = 10 * 1024 * 1024
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IllegalArgumentException("Selected file exceeds the 10 MB CSV import limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: throw IllegalStateException("Unable to read selected file.")

                    val rawText = CsvVaultImporter.decodeCsvBytes(bytes)
                    name to rawText
                }
                val preview = withContext(Dispatchers.Default) {
                    CsvVaultImporter.parseCsv(rawCsv)
                }
                _pendingCsvImport.value = PendingCsvImportState(
                    sourceLabel = fileName,
                    preview = preview,
                    error = null
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val message = t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not read this CSV file. Please choose a valid Google Chrome or Bitwarden .csv export."
                _pendingCsvImport.value = PendingCsvImportState(
                    sourceLabel = resolvedName,
                    preview = null,
                    error = message
                )
                _statusMessage.value = message
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun confirmPendingCsvImport() {
        if (_isBusy.value) return
        val pending = _pendingCsvImport.value ?: return
        val preview = pending.preview ?: return
        recordActivity()
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val result = container.vaultRepository.mergeItems(
                    items = preview.items,
                    updateIfNewerById = false
                )
                recordActivity()
                registerImportedAuthFolders(preview.items)
                if (result.addedCount > 0) {
                    // Clear active vault filters so newly imported items are immediately visible
                    _searchQuery.value = ""
                    _selectedCategory.value = null
                    _favoritesOnly.value = false
                    val hasNonAuth = preview.items.any { it.category != VaultCategory.AUTHENTICATOR }
                    _csvImportDestinationHint.value = if (hasNonAuth) {
                        CsvImportDestination.VAULT
                    } else {
                        CsvImportDestination.AUTHENTICATOR
                    }
                } else {
                    _csvImportDestinationHint.value = null
                }
                _pendingCsvImport.value = null
                _statusMessage.value = buildString {
                    if (result.addedCount > 0) {
                        append("CSV import complete • Added ${result.addedCount} item(s)")
                        val summaryParts = buildList {
                            if (preview.passwordCount > 0) add("${preview.passwordCount} password(s)")
                            if (preview.authenticatorCount > 0) add("${preview.authenticatorCount} 2FA key(s)")
                            if (preview.noteCount > 0) add("${preview.noteCount} note(s)")
                            if (preview.wifiCount > 0) add("${preview.wifiCount} Wi-Fi")
                            if (preview.apiKeyCount > 0) add("${preview.apiKeyCount} API key(s)")
                            if (preview.recoveryCount > 0) add("${preview.recoveryCount} recovery")
                            if (preview.personalInfoCount > 0) add("${preview.personalInfoCount} personal")
                            if (preview.cardCount > 0) add("${preview.cardCount} card(s)")
                            if (preview.cryptoCount > 0) add("${preview.cryptoCount} wallet(s)")
                            if (preview.licenseCount > 0) add("${preview.licenseCount} license(s)")
                            if (preview.cookieCount > 0) add("${preview.cookieCount} cookie session(s)")
                        }
                        if (summaryParts.isNotEmpty()) {
                            append(" (")
                            append(summaryParts.joinToString(", "))
                            append(")")
                        }
                        if (result.skippedCount > 0) append(", skipped ${result.skippedCount} duplicate(s)")
                        append(".")
                        triggerAutoBackup()
                    } else {
                        append("No new items added")
                        if (result.skippedCount > 0) {
                            append(" • All ${result.skippedCount} item(s) are already in your vault.")
                        } else {
                            append(".")
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val message = t.localizedMessage?.takeIf { it.isNotBlank() } ?: "CSV import failed."
                _pendingCsvImport.value = pending.copy(error = message, preview = null)
                _statusMessage.value = message
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelPendingCsvImport() {
        _pendingCsvImport.value = null
    }

    private suspend fun registerImportedAuthFolders(items: List<DecryptedVaultItem>) {
        items.asSequence()
            .mapNotNull { (it.payload as? VaultSecretPayload.AuthenticatorAccount)?.folderName?.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .forEach { folder ->
                runCatching { container.preferencesStore.addCustomAuthFolder(folder) }
            }
        items.asSequence()
            .map { it.folderName.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .forEach { folder ->
                runCatching { container.preferencesStore.addCustomVaultFolder(folder) }
            }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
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
                    finishDriveConnection(outcome.accessToken)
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

    fun handleOnboardingDriveConsentResult(
        data: Intent?,
        activity: Activity? = null,
        onNeedsConsent: (IntentSenderRequest) -> Unit = {}
    ) {
        val outcome = container.driveBackupClient.parseAuthorizationResult(data)
        when (outcome) {
            is DriveAuthOutcome.Authorized -> {
                lastDriveAccessToken = outcome.accessToken
                restoreLatestDriveBackup(
                    activity = activity,
                    onNeedsConsent = onNeedsConsent,
                    connectDriveAccount = true
                )
            }
            is DriveAuthOutcome.Failed -> {
                _statusMessage.value = outcome.message
            }
            is DriveAuthOutcome.NeedsUserConsent -> Unit
        }
    }

    fun completeDriveConnection(accessToken: String) {
        viewModelScope.launch {
            finishDriveConnection(accessToken)
        }
    }

    private suspend fun finishDriveConnection(accessToken: String) {
        lastDriveAccessToken = accessToken
        val email = container.driveBackupClient.fetchUserEmail(accessToken) ?: "Google Account"
        container.preferencesStore.setDriveConnection(true, email)
        container.driveBackupClient.listBackups(accessToken)
            .onSuccess { list ->
                _driveHistory.value = list
                _statusMessage.value = if (list.isNotEmpty()) {
                    "Google Drive connected ($email) • ${list.size} cloud backup(s) found. Tap Restore to recover items."
                } else {
                    "Google Drive connected ($email) • No cloud backups found yet."
                }
            }
            .onFailure { err ->
                _driveHistory.value = emptyList()
                _statusMessage.value = "Google Drive connected ($email), but could not check backups: ${err.localizedMessage ?: "Check internet connection"}."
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

    fun uploadEncryptedDriveBackup(
        masterPassword: String,
        activity: Activity? = null,
        onNeedsConsent: (IntentSenderRequest) -> Unit = {}
    ) {
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val verified = container.vaultRepository.verifyMasterPassword(masterPassword.toCharArray())
                if (!verified) {
                    _statusMessage.value = "Incorrect Master Password."
                    return@launch
                }
                val items = container.vaultRepository.getAllDecryptedItems()
                val appBindings = container.preferencesStore.getLinkedAppBindings()
                val webBindings = container.preferencesStore.getLinkedWebBindings()
                val folders = container.preferencesStore.getCustomAuthFoldersOnce()
                val vaultFolders = container.preferencesStore.getCustomVaultFoldersOnce()
                val encryptedBytes = withContext(Dispatchers.Default) {
                    BackupPackageManager.createEncryptedBackup(
                        items = items,
                        masterPassword = masterPassword.toCharArray(),
                        linkedAppBindings = appBindings,
                        linkedWebBindings = webBindings,
                        customAuthFolders = folders,
                        customVaultFolders = vaultFolders
                    )
                }
                val envelope = BackupPackageManager.validateEnvelopeFormat(encryptedBytes)
                container.driveBackupClient.stagePendingEncryptedBackup(encryptedBytes)
                container.preferencesStore.updateBackupSyncStatus(BackupSyncState.SYNCING)

                val hadCachedToken = lastDriveAccessToken != null
                val initialToken = lastDriveAccessToken ?: when (
                    val auth = container.driveBackupClient.requestDriveAuthorization(activity)
                ) {
                    is DriveAuthOutcome.Authorized -> {
                        lastDriveAccessToken = auth.accessToken
                        auth.accessToken
                    }
                    is DriveAuthOutcome.NeedsUserConsent -> {
                        container.preferencesStore.updateBackupSyncStatus(BackupSyncState.CONNECTED_IDLE)
                        onNeedsConsent(auth.intentSenderRequest)
                        return@launch
                    }
                    is DriveAuthOutcome.Failed -> null
                }

                var uploadSuccessToken: String? = null
                var uploadedId: String? = null

                if (initialToken != null) {
                    val uploadResult = container.driveBackupClient.uploadEncryptedSnapshot(
                        accessToken = initialToken,
                        encryptedBytes = encryptedBytes,
                        versionTag = envelope.backupId
                    )
                    if (uploadResult.isSuccess) {
                        uploadSuccessToken = initialToken
                        uploadedId = uploadResult.getOrThrow().id
                    } else if (hadCachedToken) {
                        // Retry once with a fresh token in case cached token expired
                        lastDriveAccessToken = null
                        when (val refreshed = container.driveBackupClient.requestDriveAuthorization(activity)) {
                            is DriveAuthOutcome.Authorized -> {
                                lastDriveAccessToken = refreshed.accessToken
                                val retry = container.driveBackupClient.uploadEncryptedSnapshot(
                                    accessToken = refreshed.accessToken,
                                    encryptedBytes = encryptedBytes,
                                    versionTag = envelope.backupId
                                )
                                if (retry.isSuccess) {
                                    uploadSuccessToken = refreshed.accessToken
                                    uploadedId = retry.getOrThrow().id
                                }
                            }
                            is DriveAuthOutcome.NeedsUserConsent -> {
                                container.preferencesStore.updateBackupSyncStatus(BackupSyncState.CONNECTED_IDLE)
                                onNeedsConsent(refreshed.intentSenderRequest)
                                return@launch
                            }
                            is DriveAuthOutcome.Failed -> Unit
                        }
                    } else {
                        lastDriveAccessToken = null
                    }
                }

                if (uploadSuccessToken != null && uploadedId != null) {
                    container.driveBackupClient.clearPendingEncryptedBackup()
                    container.preferencesStore.updateBackupSyncStatus(
                        syncState = BackupSyncState.SYNCED,
                        timestamp = System.currentTimeMillis(),
                        versionId = uploadedId
                    )
                    _statusMessage.value = "Backup complete • Uploaded encrypted vault to Google Drive."
                    refreshDriveBackupHistory(uploadSuccessToken, quiet = true)
                    return@launch
                }

                container.preferencesStore.updateBackupSyncStatus(BackupSyncState.QUEUED_OFFLINE)
                DriveBackupWorker.enqueueUpload(appContext)
                _statusMessage.value = "Backup queued • Will upload to Google Drive automatically when online."
            } catch (e: Exception) {
                _statusMessage.value = e.localizedMessage ?: "Failed to create Drive backup."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun refreshDriveBackupHistory(existingToken: String? = null, quiet: Boolean = false) {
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
                    if (!quiet) {
                        _statusMessage.value = err.localizedMessage
                    }
                }
        }
    }

    fun restoreLatestDriveBackup(
        activity: Activity? = null,
        onNeedsConsent: (IntentSenderRequest) -> Unit = {},
        connectDriveAccount: Boolean = false
    ) {
        clearPendingOnboardingPassword()
        _isBusy.value = true
        viewModelScope.launch {
            try {
                var token = lastDriveAccessToken
                if (token == null) {
                    when (val auth = container.driveBackupClient.requestDriveAuthorization(activity)) {
                        is DriveAuthOutcome.Authorized -> {
                            lastDriveAccessToken = auth.accessToken
                            token = auth.accessToken
                        }
                        is DriveAuthOutcome.NeedsUserConsent -> {
                            onNeedsConsent(auth.intentSenderRequest)
                            return@launch
                        }
                        is DriveAuthOutcome.Failed -> {
                            _statusMessage.value = auth.message
                            return@launch
                        }
                    }
                }

                val listResult = container.driveBackupClient.listBackups(token!!)
                val resolvedHistory = if (listResult.isSuccess) {
                    listResult.getOrThrow().also { _driveHistory.value = it }
                } else {
                    lastDriveAccessToken = null
                    when (val refreshed = container.driveBackupClient.requestDriveAuthorization(activity)) {
                        is DriveAuthOutcome.Authorized -> {
                            lastDriveAccessToken = refreshed.accessToken
                            token = refreshed.accessToken
                            container.driveBackupClient.listBackups(refreshed.accessToken)
                                .getOrElse { err ->
                                    _statusMessage.value = err.localizedMessage ?: "Could not check Drive backups."
                                    return@launch
                                }
                                .also { _driveHistory.value = it }
                        }
                        is DriveAuthOutcome.NeedsUserConsent -> {
                            onNeedsConsent(refreshed.intentSenderRequest)
                            return@launch
                        }
                        is DriveAuthOutcome.Failed -> {
                            _statusMessage.value = refreshed.message
                            return@launch
                        }
                    }
                }

                if (connectDriveAccount) {
                    val email = container.driveBackupClient.fetchUserEmail(token!!) ?: "Google Account"
                    container.preferencesStore.setDriveConnection(true, email)
                }

                val latest = resolvedHistory.firstOrNull()
                if (latest == null) {
                    _statusMessage.value = "No cloud backup found in Google Drive yet."
                    return@launch
                }

                container.driveBackupClient.downloadBackup(token!!, latest.fileId)
                    .onSuccess { bytes ->
                        BackupPackageManager.validateEnvelopeFormat(bytes)
                        _pendingRestore.value = PendingRestoreState(
                            sourceLabel = "Google Drive Backup",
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

    fun downloadDriveBackupForRestore(
        fileId: String,
        fileName: String,
        activity: Activity? = null,
        onNeedsConsent: (IntentSenderRequest) -> Unit = {}
    ) {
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
                    is DriveAuthOutcome.NeedsUserConsent -> {
                        onNeedsConsent(auth.intentSenderRequest)
                        return@launch
                    }
                    is DriveAuthOutcome.Failed -> {
                        _statusMessage.value = auth.message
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
