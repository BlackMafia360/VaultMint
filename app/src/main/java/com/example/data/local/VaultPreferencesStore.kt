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
    val lastMasterPasswordBootCount: Int
)

data class AppSecurityPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.ONE_MINUTE,
    val lockOnBackground: Boolean = true,
    val requireReauthOnReveal: Boolean = true,
    val clipboardTimeout: ClipboardTimeout = ClipboardTimeout.THIRTY_SECONDS,
    val biometricEnabled: Boolean = false,
    val screenshotProtectionEnabled: Boolean = true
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
    }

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
            screenshotProtectionEnabled = prefs[Keys.SCREENSHOT_PROTECTION_ENABLED] ?: true
        )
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
            lastMasterPasswordBootCount = prefs[Keys.LAST_MP_BOOT_COUNT] ?: -2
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
}
