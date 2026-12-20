package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.crypto.Argon2KdfParams
import com.example.core.crypto.EncryptedBlob
import com.example.data.models.AutoLockTimeout
import com.example.data.models.BackupSyncState
import com.example.data.models.ClipboardTimeout
import com.example.data.models.ThemeMode
import com.example.data.models.VaultBackupStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "vaultmint_metadata")

data class StoredVaultCryptoMetadata(
    val initialized: Boolean,
    val kdfParams: Argon2KdfParams?,
    val wrappedDek: EncryptedBlob?,
    val wrappedDbKey: EncryptedBlob?,
    val biometricEnabled: Boolean,
    val biometricWrappedDek: EncryptedBlob?,
    val lastMasterPasswordBootCount: Int,
    val quickPinEnabled: Boolean = false,
    val quickPinKdfParams: Argon2KdfParams? = null,
    val quickPinWrappedDek: EncryptedBlob? = null,
    val backupKdfParams: Argon2KdfParams? = null,
    val wrappedBackupKey: EncryptedBlob? = null
)

data class AppSecurityPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.ONE_MINUTE,
    val lockOnBackground: Boolean = true,
    val requireReauthOnReveal: Boolean = true,
    val clipboardTimeout: ClipboardTimeout = ClipboardTimeout.THIRTY_SECONDS,
    val biometricEnabled: Boolean = false,
    val screenshotProtectionEnabled: Boolean = true,
    val quickPinEnabled: Boolean = false,
    val autoCopy2faOnAutofill: Boolean = true,
    val autoBackupEnabled: Boolean = false
)

class VaultPreferencesStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val VAULT_INITIALIZED = booleanPreferencesKey("vault_initialized")
        val KDF_PARAMS_JSON = stringPreferencesKey("kdf_params_json")
        val WRAPPED_DEK_JSON = stringPreferencesKey("wrapped_dek_json")
        val WRAPPED_DB_KEY_JSON = stringPreferencesKey("wrapped_db_key_json")

        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val BIOMETRIC_WRAPPED_DEK_JSON = stringPreferencesKey("biometric_wrapped_dek_json")
        val LAST_MP_BOOT_COUNT = intPreferencesKey("last_mp_boot_count")

        val PIN_ENABLED = booleanPreferencesKey("pin_enabled")
        val PIN_KDF_PARAMS_JSON = stringPreferencesKey("pin_kdf_params_json")
        val PIN_WRAPPED_DEK_JSON = stringPreferencesKey("pin_wrapped_dek_json")

        val BACKUP_KDF_PARAMS_JSON = stringPreferencesKey("backup_kdf_params_json")
        val WRAPPED_BACKUP_KEY_JSON = stringPreferencesKey("wrapped_backup_key_json")
        val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        val AUTO_COPY_2FA_ON_AUTOFILL = booleanPreferencesKey("auto_copy_2fa_on_autofill")

        val LAST_BREACH_CHECK_TS = longPreferencesKey("last_breach_check_ts")
        val BREACHED_ITEM_IDS = stringSetPreferencesKey("breached_item_ids")

        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_LOCK_SECONDS = longPreferencesKey("auto_lock_seconds")
        val LOCK_ON_BACKGROUND = booleanPreferencesKey("lock_on_background")
        val REQUIRE_REAUTH_ON_REVEAL = booleanPreferencesKey("require_reauth_on_reveal")
        val CLIPBOARD_CLEAR_SECONDS = intPreferencesKey("clipboard_clear_seconds")
        val SCREENSHOT_PROTECTION_ENABLED = booleanPreferencesKey("screenshot_protection_enabled")

        val DRIVE_CONNECTED = booleanPreferencesKey("drive_connected")
        val DRIVE_ACCOUNT_EMAIL = stringPreferencesKey("drive_account_email")
        val BACKUP_SYNC_STATE = stringPreferencesKey("backup_sync_state")
        val LAST_BACKUP_TS = longPreferencesKey("last_backup_ts")
        val LAST_BACKUP_VERSION_ID = stringPreferencesKey("last_backup_version_id")
        val LAST_BACKUP_ERROR = stringPreferencesKey("last_backup_error")
        val LAST_RESTORE_TS = longPreferencesKey("last_restore_ts")
        val LAST_RESTORE_ITEM_COUNT = intPreferencesKey("last_restore_item_count")
        val CUSTOM_AUTH_FOLDERS = stringSetPreferencesKey("custom_auth_folders")
        val CUSTOM_VAULT_FOLDERS = stringSetPreferencesKey("custom_vault_folders")

        val TRUSTED_BROWSER_CERTS = stringSetPreferencesKey("trusted_browser_certs")
        val LINKED_APP_BINDINGS_JSON = stringPreferencesKey("linked_app_bindings_json")
        val LINKED_WEB_BINDINGS_JSON = stringPreferencesKey("linked_web_bindings_json")

        val FAILED_UNLOCK_COUNT = intPreferencesKey("failed_unlock_count")
        val LOCKOUT_DURATION_MS = longPreferencesKey("lockout_duration_ms")
        val LOCKOUT_BOOT_COUNT = intPreferencesKey("lockout_boot_count")
        val LOCKOUT_ANCHOR_ELAPSED_MS = longPreferencesKey("lockout_anchor_elapsed_ms")
        val LOCKOUT_ANCHOR_WALL_MS = longPreferencesKey("lockout_anchor_wall_ms")
    }

    data class FailedUnlockState(
        val failedAttempts: Int = 0,
        val lockoutDurationMs: Long = 0L,
        val lockoutBootCount: Int = -1,
        val lockoutAnchorElapsedMs: Long = 0L,
        val lockoutAnchorWallMs: Long = 0L
    )

    val securityPreferences: Flow<AppSecurityPreferences> = context.vaultDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        val lockSeconds = prefs[Keys.AUTO_LOCK_SECONDS] ?: AutoLockTimeout.ONE_MINUTE.seconds
        val autoLock = AutoLockTimeout.entries.firstOrNull { it.seconds == lockSeconds }
            ?: AutoLockTimeout.ONE_MINUTE
        val clipSeconds = prefs[Keys.CLIPBOARD_CLEAR_SECONDS] ?: ClipboardTimeout.THIRTY_SECONDS.seconds
        val clipboardTimeout = ClipboardTimeout.entries.firstOrNull { it.seconds == clipSeconds }
            ?: ClipboardTimeout.THIRTY_SECONDS

        AppSecurityPreferences(
            themeMode = theme,
            autoLockTimeout = autoLock,
            lockOnBackground = prefs[Keys.LOCK_ON_BACKGROUND] ?: true,
            requireReauthOnReveal = prefs[Keys.REQUIRE_REAUTH_ON_REVEAL] ?: true,
            clipboardTimeout = clipboardTimeout,
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            screenshotProtectionEnabled = prefs[Keys.SCREENSHOT_PROTECTION_ENABLED] ?: true,
            quickPinEnabled = prefs[Keys.PIN_ENABLED] ?: false,
            autoCopy2faOnAutofill = prefs[Keys.AUTO_COPY_2FA_ON_AUTOFILL] ?: true,
            autoBackupEnabled = prefs[Keys.AUTO_BACKUP_ENABLED] ?: false
        )
    }

    val breachedItemIds: Flow<Set<String>> = context.vaultDataStore.data.map { prefs ->
        prefs[Keys.BREACHED_ITEM_IDS].orEmpty()
    }

    val lastBreachCheckTimestamp: Flow<Long?> = context.vaultDataStore.data.map { prefs ->
        prefs[Keys.LAST_BREACH_CHECK_TS]
    }

    val backupStatus: Flow<VaultBackupStatus> = context.vaultDataStore.data.map { prefs ->
        val state = prefs[Keys.BACKUP_SYNC_STATE]?.let {
            runCatching { BackupSyncState.valueOf(it) }.getOrNull()
        } ?: BackupSyncState.NOT_CONNECTED

        VaultBackupStatus(
            driveConnected = prefs[Keys.DRIVE_CONNECTED] ?: false,
            accountEmail = prefs[Keys.DRIVE_ACCOUNT_EMAIL],
            syncState = state,
            lastSuccessTimestamp = prefs[Keys.LAST_BACKUP_TS],
            lastVersionId = prefs[Keys.LAST_BACKUP_VERSION_ID],
            lastErrorMessage = prefs[Keys.LAST_BACKUP_ERROR],
            lastRestoreTimestamp = prefs[Keys.LAST_RESTORE_TS],
            lastRestoreItemCount = prefs[Keys.LAST_RESTORE_ITEM_COUNT]
        )
    }

    val customAuthFolders: Flow<Set<String>> = context.vaultDataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()
    }

    val customVaultFolders: Flow<Set<String>> = context.vaultDataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()
    }

    val trustedBrowserCerts: Flow<Set<String>> = context.vaultDataStore.data.map { prefs ->
        prefs[Keys.TRUSTED_BROWSER_CERTS].orEmpty()
    }

    suspend fun getTrustedBrowserCerts(): Set<String> =
        context.vaultDataStore.data.first()[Keys.TRUSTED_BROWSER_CERTS].orEmpty()

    suspend fun setTrustedBrowserCert(packageName: String, certSha256: String, trusted: Boolean) {
        val normHex = certSha256.replace(":", "").trim().lowercase(java.util.Locale.US)
        if (packageName.isBlank() || normHex.length != 64) return
        val binding = "${packageName.trim()}|$normHex"
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.TRUSTED_BROWSER_CERTS].orEmpty()
            prefs[Keys.TRUSTED_BROWSER_CERTS] = if (trusted) current + binding else current - binding
        }
    }

    suspend fun setTrustedBrowserCertsBatch(bindings: Collection<Pair<String, String>>, trusted: Boolean) {
        val validBindings = bindings.mapNotNull { (pkg, certSha256) ->
            val normHex = certSha256.replace(":", "").trim().lowercase(java.util.Locale.US)
            if (pkg.isBlank() || normHex.length != 64) null else "${pkg.trim()}|$normHex"
        }.toSet()
        if (validBindings.isEmpty()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.TRUSTED_BROWSER_CERTS].orEmpty()
            prefs[Keys.TRUSTED_BROWSER_CERTS] = if (trusted) current + validBindings else current - validBindings
        }
    }

    val linkedAppBindings: Flow<Map<String, Set<String>>> = context.vaultDataStore.data.map { prefs ->
        decodeBindingMap(prefs[Keys.LINKED_APP_BINDINGS_JSON])
    }

    val linkedWebBindings: Flow<Map<String, Set<String>>> = context.vaultDataStore.data.map { prefs ->
        decodeBindingMap(prefs[Keys.LINKED_WEB_BINDINGS_JSON])
    }

    private fun decodeBindingMap(raw: String?): Map<String, Set<String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, List<String>>>(raw)
                .mapValues { (_, list) -> list.toSet() }
                .filterValues { it.isNotEmpty() }
        }.getOrDefault(emptyMap())
    }

    suspend fun getLinkedAppBindings(): Map<String, Set<String>> {
        return decodeBindingMap(context.vaultDataStore.data.first()[Keys.LINKED_APP_BINDINGS_JSON])
    }

    suspend fun addLinkedAppBinding(itemId: String, packageName: String, certSha256: String) {
        val normHex = certSha256.replace(":", "").trim().lowercase(java.util.Locale.US)
        if (itemId.isBlank() || packageName.isBlank() || normHex.length != 64) return
        val binding = "${packageName.trim()}|$normHex"
        context.vaultDataStore.edit { prefs ->
            val existing = prefs[Keys.LINKED_APP_BINDINGS_JSON]?.let {
                runCatching { json.decodeFromString<Map<String, List<String>>>(it) }.getOrNull()
            }.orEmpty().toMutableMap()
            val updatedList = (existing[itemId].orEmpty() + binding).distinct()
            existing[itemId] = updatedList
            prefs[Keys.LINKED_APP_BINDINGS_JSON] = json.encodeToString(existing)
        }
    }

    suspend fun removeLinkedAppBinding(itemId: String, bindingKey: String) {
        if (itemId.isBlank() || bindingKey.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val existing = prefs[Keys.LINKED_APP_BINDINGS_JSON]?.let {
                runCatching { json.decodeFromString<Map<String, List<String>>>(it) }.getOrNull()
            }.orEmpty().toMutableMap()
            val updatedList = existing[itemId].orEmpty().filterNot { it == bindingKey }
            if (updatedList.isEmpty()) {
                existing.remove(itemId)
            } else {
                existing[itemId] = updatedList
            }
            prefs[Keys.LINKED_APP_BINDINGS_JSON] = json.encodeToString(existing)
        }
    }

    suspend fun getLinkedWebBindings(): Map<String, Set<String>> {
        return decodeBindingMap(context.vaultDataStore.data.first()[Keys.LINKED_WEB_BINDINGS_JSON])
    }

    suspend fun addLinkedWebBinding(itemId: String, websiteHost: String) {
        val normHost = websiteHost.trim().lowercase(java.util.Locale.US).trimEnd('.').removePrefix("www.")
        if (itemId.isBlank() || normHost.isBlank() || !normHost.contains('.')) return
        context.vaultDataStore.edit { prefs ->
            val existing = prefs[Keys.LINKED_WEB_BINDINGS_JSON]?.let {
                runCatching { json.decodeFromString<Map<String, List<String>>>(it) }.getOrNull()
            }.orEmpty().toMutableMap()
            val updatedList = (existing[itemId].orEmpty() + normHost).distinct()
            existing[itemId] = updatedList
            prefs[Keys.LINKED_WEB_BINDINGS_JSON] = json.encodeToString(existing)
        }
    }

    suspend fun removeLinkedWebBinding(itemId: String, websiteHost: String) {
        val normHost = websiteHost.trim().lowercase(java.util.Locale.US).trimEnd('.').removePrefix("www.")
        if (itemId.isBlank() || normHost.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val existing = prefs[Keys.LINKED_WEB_BINDINGS_JSON]?.let {
                runCatching { json.decodeFromString<Map<String, List<String>>>(it) }.getOrNull()
            }.orEmpty().toMutableMap()
            val updatedList = existing[itemId].orEmpty().filterNot { it == normHost }
            if (updatedList.isEmpty()) {
                existing.remove(itemId)
            } else {
                existing[itemId] = updatedList
            }
            prefs[Keys.LINKED_WEB_BINDINGS_JSON] = json.encodeToString(existing)
        }
    }

    suspend fun getFailedUnlockState(): FailedUnlockState {
        val prefs = context.vaultDataStore.data.first()
        return FailedUnlockState(
            failedAttempts = prefs[Keys.FAILED_UNLOCK_COUNT] ?: 0,
            lockoutDurationMs = prefs[Keys.LOCKOUT_DURATION_MS] ?: 0L,
            lockoutBootCount = prefs[Keys.LOCKOUT_BOOT_COUNT] ?: -1,
            lockoutAnchorElapsedMs = prefs[Keys.LOCKOUT_ANCHOR_ELAPSED_MS] ?: 0L,
            lockoutAnchorWallMs = prefs[Keys.LOCKOUT_ANCHOR_WALL_MS] ?: 0L
        )
    }

    suspend fun saveFailedUnlockState(state: FailedUnlockState) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.FAILED_UNLOCK_COUNT] = state.failedAttempts
            prefs[Keys.LOCKOUT_DURATION_MS] = state.lockoutDurationMs
            prefs[Keys.LOCKOUT_BOOT_COUNT] = state.lockoutBootCount
            prefs[Keys.LOCKOUT_ANCHOR_ELAPSED_MS] = state.lockoutAnchorElapsedMs
            prefs[Keys.LOCKOUT_ANCHOR_WALL_MS] = state.lockoutAnchorWallMs
        }
    }

    suspend fun resetFailedUnlockState() {
        context.vaultDataStore.edit { prefs ->
            prefs.remove(Keys.FAILED_UNLOCK_COUNT)
            prefs.remove(Keys.LOCKOUT_DURATION_MS)
            prefs.remove(Keys.LOCKOUT_BOOT_COUNT)
            prefs.remove(Keys.LOCKOUT_ANCHOR_ELAPSED_MS)
            prefs.remove(Keys.LOCKOUT_ANCHOR_WALL_MS)
        }
    }

    suspend fun getCryptoMetadata(): StoredVaultCryptoMetadata {
        val prefs = context.vaultDataStore.data.first()
        return StoredVaultCryptoMetadata(
            initialized = prefs[Keys.VAULT_INITIALIZED] ?: false,
            kdfParams = prefs[Keys.KDF_PARAMS_JSON]?.let {
                runCatching { json.decodeFromString<Argon2KdfParams>(it) }.getOrNull()
            },
            wrappedDek = prefs[Keys.WRAPPED_DEK_JSON]?.let {
                runCatching { json.decodeFromString<EncryptedBlob>(it) }.getOrNull()
            },
            wrappedDbKey = prefs[Keys.WRAPPED_DB_KEY_JSON]?.let {
                runCatching { json.decodeFromString<EncryptedBlob>(it) }.getOrNull()
            },
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            biometricWrappedDek = prefs[Keys.BIOMETRIC_WRAPPED_DEK_JSON]?.let {
                runCatching { json.decodeFromString<EncryptedBlob>(it) }.getOrNull()
            },
            lastMasterPasswordBootCount = prefs[Keys.LAST_MP_BOOT_COUNT] ?: -2,
            quickPinEnabled = prefs[Keys.PIN_ENABLED] ?: false,
            quickPinKdfParams = prefs[Keys.PIN_KDF_PARAMS_JSON]?.let {
                runCatching { json.decodeFromString<Argon2KdfParams>(it) }.getOrNull()
            },
            quickPinWrappedDek = prefs[Keys.PIN_WRAPPED_DEK_JSON]?.let {
                runCatching { json.decodeFromString<EncryptedBlob>(it) }.getOrNull()
            },
            backupKdfParams = prefs[Keys.BACKUP_KDF_PARAMS_JSON]?.let {
                runCatching { json.decodeFromString<Argon2KdfParams>(it) }.getOrNull()
            },
            wrappedBackupKey = prefs[Keys.WRAPPED_BACKUP_KEY_JSON]?.let {
                runCatching { json.decodeFromString<EncryptedBlob>(it) }.getOrNull()
            }
        )
    }

    suspend fun saveVaultCryptoMetadata(
        kdfParams: Argon2KdfParams,
        wrappedDek: EncryptedBlob,
        wrappedDbKey: EncryptedBlob,
        bootCount: Int
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.VAULT_INITIALIZED] = true
            prefs[Keys.KDF_PARAMS_JSON] = json.encodeToString(kdfParams)
            prefs[Keys.WRAPPED_DEK_JSON] = json.encodeToString(wrappedDek)
            prefs[Keys.WRAPPED_DB_KEY_JSON] = json.encodeToString(wrappedDbKey)
            prefs[Keys.LAST_MP_BOOT_COUNT] = bootCount
        }
    }

    suspend fun updateMasterPasswordWrapping(
        kdfParams: Argon2KdfParams,
        wrappedDek: EncryptedBlob,
        bootCount: Int
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.KDF_PARAMS_JSON] = json.encodeToString(kdfParams)
            prefs[Keys.WRAPPED_DEK_JSON] = json.encodeToString(wrappedDek)
            prefs[Keys.LAST_MP_BOOT_COUNT] = bootCount
        }
    }

    suspend fun updateBootCount(bootCount: Int) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.LAST_MP_BOOT_COUNT] = bootCount
        }
    }

    suspend fun saveBiometricEnrollment(wrappedDek: EncryptedBlob) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_ENABLED] = true
            prefs[Keys.BIOMETRIC_WRAPPED_DEK_JSON] = json.encodeToString(wrappedDek)
        }
    }

    suspend fun clearBiometricEnrollment() {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_ENABLED] = false
            prefs.remove(Keys.BIOMETRIC_WRAPPED_DEK_JSON)
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.vaultDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        context.vaultDataStore.edit { it[Keys.AUTO_LOCK_SECONDS] = timeout.seconds }
    }

    suspend fun setLockOnBackground(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.LOCK_ON_BACKGROUND] = enabled }
    }

    suspend fun setRequireReauthOnReveal(required: Boolean) {
        context.vaultDataStore.edit { it[Keys.REQUIRE_REAUTH_ON_REVEAL] = required }
    }

    suspend fun setClipboardTimeout(timeout: ClipboardTimeout) {
        context.vaultDataStore.edit { it[Keys.CLIPBOARD_CLEAR_SECONDS] = timeout.seconds }
    }

    suspend fun setScreenshotProtectionEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.SCREENSHOT_PROTECTION_ENABLED] = enabled }
    }

    suspend fun setDriveConnection(connected: Boolean, email: String?) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.DRIVE_CONNECTED] = connected
            if (email != null) {
                prefs[Keys.DRIVE_ACCOUNT_EMAIL] = email
            } else {
                prefs.remove(Keys.DRIVE_ACCOUNT_EMAIL)
            }
            prefs[Keys.BACKUP_SYNC_STATE] = if (connected) {
                BackupSyncState.CONNECTED_IDLE.name
            } else {
                BackupSyncState.NOT_CONNECTED.name
            }
            prefs.remove(Keys.LAST_BACKUP_ERROR)
        }
    }

    suspend fun updateBackupSyncStatus(
        syncState: BackupSyncState,
        timestamp: Long? = null,
        versionId: String? = null,
        errorMessage: String? = null
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BACKUP_SYNC_STATE] = syncState.name
            if (timestamp != null) prefs[Keys.LAST_BACKUP_TS] = timestamp
            if (versionId != null) prefs[Keys.LAST_BACKUP_VERSION_ID] = versionId
            if (errorMessage != null) {
                prefs[Keys.LAST_BACKUP_ERROR] = errorMessage
            } else {
                prefs.remove(Keys.LAST_BACKUP_ERROR)
            }
        }
    }

    suspend fun updateLastRestoreInfo(
        timestamp: Long,
        itemCount: Int
    ) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.LAST_RESTORE_TS] = timestamp
            prefs[Keys.LAST_RESTORE_ITEM_COUNT] = itemCount
        }
    }

    suspend fun addCustomAuthFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()
            prefs[Keys.CUSTOM_AUTH_FOLDERS] = current + clean
        }
    }

    suspend fun removeCustomAuthFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()
            prefs[Keys.CUSTOM_AUTH_FOLDERS] = current - clean
        }
    }

    suspend fun addCustomVaultFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()
            if (current.none { it.equals(clean, ignoreCase = true) }) {
                prefs[Keys.CUSTOM_VAULT_FOLDERS] = current + clean
            }
        }
    }

    suspend fun removeCustomVaultFolder(folderName: String) {
        val clean = folderName.trim()
        if (clean.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()
            prefs[Keys.CUSTOM_VAULT_FOLDERS] = current.filterNot { it.equals(clean, ignoreCase = true) }.toSet()
        }
    }

    suspend fun renameCustomVaultFolder(oldName: String, newName: String) {
        val cleanOld = oldName.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isBlank() || cleanNew.isBlank()) return
        context.vaultDataStore.edit { prefs ->
            val currentVault = prefs[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()
            val updatedVault = currentVault
                .filterNot { it.equals(cleanOld, ignoreCase = true) || it.equals(cleanNew, ignoreCase = true) }
                .toSet() + cleanNew
            prefs[Keys.CUSTOM_VAULT_FOLDERS] = updatedVault

            val currentAuth = prefs[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()
            if (currentAuth.any { it.equals(cleanOld, ignoreCase = true) }) {
                prefs[Keys.CUSTOM_AUTH_FOLDERS] = currentAuth
                    .filterNot { it.equals(cleanOld, ignoreCase = true) || it.equals(cleanNew, ignoreCase = true) }
                    .toSet() + cleanNew
            }
        }
    }

    suspend fun saveQuickPin(kdfParams: Argon2KdfParams, wrappedDek: EncryptedBlob) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.PIN_ENABLED] = true
            prefs[Keys.PIN_KDF_PARAMS_JSON] = json.encodeToString(kdfParams)
            prefs[Keys.PIN_WRAPPED_DEK_JSON] = json.encodeToString(wrappedDek)
        }
    }

    suspend fun clearQuickPin() {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.PIN_ENABLED] = false
            prefs.remove(Keys.PIN_KDF_PARAMS_JSON)
            prefs.remove(Keys.PIN_WRAPPED_DEK_JSON)
        }
    }

    suspend fun saveWrappedBackupKey(kdfParams: Argon2KdfParams, wrappedBackupKey: EncryptedBlob) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BACKUP_KDF_PARAMS_JSON] = json.encodeToString(kdfParams)
            prefs[Keys.WRAPPED_BACKUP_KEY_JSON] = json.encodeToString(wrappedBackupKey)
        }
    }

    suspend fun clearWrappedBackupKey() {
        context.vaultDataStore.edit { prefs ->
            prefs.remove(Keys.BACKUP_KDF_PARAMS_JSON)
            prefs.remove(Keys.WRAPPED_BACKUP_KEY_JSON)
        }
    }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.AUTO_BACKUP_ENABLED] = enabled
        }
    }

    suspend fun getAutoBackupEnabled(): Boolean =
        context.vaultDataStore.data.first()[Keys.AUTO_BACKUP_ENABLED] ?: false

    suspend fun setAutoCopy2faOnAutofill(enabled: Boolean) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.AUTO_COPY_2FA_ON_AUTOFILL] = enabled
        }
    }

    suspend fun getAutoCopy2faOnAutofill(): Boolean =
        context.vaultDataStore.data.first()[Keys.AUTO_COPY_2FA_ON_AUTOFILL] ?: true

    suspend fun saveBreachCheckResults(breachedIds: Set<String>, checkedAtMillis: Long) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BREACHED_ITEM_IDS] = breachedIds
            prefs[Keys.LAST_BREACH_CHECK_TS] = checkedAtMillis
        }
    }

    suspend fun getCustomAuthFoldersOnce(): Set<String> =
        context.vaultDataStore.data.first()[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()

    suspend fun getCustomVaultFoldersOnce(): Set<String> =
        context.vaultDataStore.data.first()[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()

    suspend fun restoreBackupMetadata(
        appBindings: Map<String, Set<String>>,
        webBindings: Map<String, Set<String>>,
        folders: Set<String>,
        vaultFolders: Set<String> = emptySet(),
        replaceExisting: Boolean
    ) {
        context.vaultDataStore.edit { prefs ->
            if (appBindings.isNotEmpty() || replaceExisting) {
                val existingApp = if (replaceExisting) emptyMap() else decodeBindingMap(prefs[Keys.LINKED_APP_BINDINGS_JSON])
                val mergedApp = existingApp.toMutableMap()
                appBindings.forEach { (id, bindings) ->
                    val combined = (mergedApp[id].orEmpty() + bindings).filter { it.contains('|') }.toList()
                    if (combined.isNotEmpty()) mergedApp[id] = combined.toSet()
                }
                val encodedApp = mergedApp.mapValues { it.value.toList() }
                prefs[Keys.LINKED_APP_BINDINGS_JSON] = json.encodeToString(encodedApp)
            }
            if (webBindings.isNotEmpty() || replaceExisting) {
                val existingWeb = if (replaceExisting) emptyMap() else decodeBindingMap(prefs[Keys.LINKED_WEB_BINDINGS_JSON])
                val mergedWeb = existingWeb.toMutableMap()
                webBindings.forEach { (id, hosts) ->
                    val combined = (mergedWeb[id].orEmpty() + hosts).filter { it.isNotBlank() }.toList()
                    if (combined.isNotEmpty()) mergedWeb[id] = combined.toSet()
                }
                val encodedWeb = mergedWeb.mapValues { it.value.toList() }
                prefs[Keys.LINKED_WEB_BINDINGS_JSON] = json.encodeToString(encodedWeb)
            }
            if (folders.isNotEmpty() || replaceExisting) {
                val existingFolders = if (replaceExisting) emptySet() else prefs[Keys.CUSTOM_AUTH_FOLDERS].orEmpty()
                prefs[Keys.CUSTOM_AUTH_FOLDERS] = (existingFolders + folders).filter { it.isNotBlank() }.toSet()
            }
            if (vaultFolders.isNotEmpty() || replaceExisting) {
                val existingVaultFolders = if (replaceExisting) emptySet() else prefs[Keys.CUSTOM_VAULT_FOLDERS].orEmpty()
                prefs[Keys.CUSTOM_VAULT_FOLDERS] = (existingVaultFolders + vaultFolders).filter { it.isNotBlank() }.toSet()
            }
        }
    }
}
