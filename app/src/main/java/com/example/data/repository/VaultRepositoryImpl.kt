package com.example.data.repository

import android.content.Context
import android.os.SystemClock
import androidx.room.withTransaction
import org.bouncycastle.util.encoders.Base64
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.example.core.biometric.KeystoreBiometricManager
import com.example.core.backup.BackupPackageManager
import com.example.core.crypto.Argon2KdfParams
import com.example.core.crypto.EncryptedBlob
import com.example.core.crypto.VaultCryptoEngine
import com.example.core.database.VaultItemEntity
import com.example.core.database.VaultRoomDatabase
import com.example.core.security.VaultLockState
import com.example.core.security.VaultSessionManager
import com.example.data.local.VaultPreferencesStore
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.MergeImportResult
import com.example.data.models.PasswordHistoryEntry
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.domain.repository.VaultRepository
import com.example.domain.repository.category
import com.example.domain.repository.nonSecretDisplayMetadata
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.crypto.Cipher

class VaultRepositoryImpl(
    private val context: Context,
    private val preferencesStore: VaultPreferencesStore,
    private val sessionManager: VaultSessionManager,
    private val biometricManager: KeystoreBiometricManager,
    private val customOpenHelperFactoryProvider: ((ByteArray) -> SupportSQLiteOpenHelper.Factory)? = null,
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallTimeProvider: () -> Long = { System.currentTimeMillis() }
) : VaultRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val dbMutex = Mutex()
    private val authAttemptMutex = Mutex()
    private val closeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeDatabase: VaultRoomDatabase? = null

    private var activeDbKey: ByteArray? = null
    private val activeDatabaseFlow = MutableStateFlow<VaultRoomDatabase?>(null)

    override suspend fun isVaultInitialized(): Boolean = withContext(Dispatchers.IO) {
        val meta = preferencesStore.getCryptoMetadata()
        meta.initialized && meta.kdfParams != null && meta.wrappedDek != null && meta.wrappedDbKey != null
    }

    override suspend fun requiresPostRebootMasterPassword(): Boolean = withContext(Dispatchers.IO) {
        val meta = preferencesStore.getCryptoMetadata()
        val currentBoot = biometricManager.currentBootCount()
        currentBoot < 0 || meta.lastMasterPasswordBootCount != currentBoot
    }

    override suspend fun initializeVault(masterPassword: CharArray) = withContext(Dispatchers.Default) {
        val dek = VaultCryptoEngine.generateRandomBytes(VaultCryptoEngine.AES_KEY_BYTES)
        val dbKey = VaultCryptoEngine.generateRandomBytes(VaultCryptoEngine.AES_KEY_BYTES)
        val kdfParams = VaultCryptoEngine.createKdfParams()

        try {
            val wrappedDek = VaultCryptoEngine.wrapKeyWithMasterPassword(dek, masterPassword, kdfParams)
            val wrappedDbKey = VaultCryptoEngine.encryptAesGcm(
                plaintext = dbKey,
                key = dek,
                associatedData = DB_KEY_AAD
            )
            val bootCount = biometricManager.currentBootCount()

            withContext(Dispatchers.IO) {
                openDatabase(dbKey, resetExistingFile = true)
                activeDatabase?.vaultItemDao()?.countAll()
                preferencesStore.saveVaultCryptoMetadata(
                    kdfParams = kdfParams,
                    wrappedDek = wrappedDek,
                    wrappedDbKey = wrappedDbKey,
                    bootCount = bootCount
                )
                preferencesStore.resetFailedUnlockState()
            }
            sessionManager.openSession(dek, dbKey)
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) {
                closeDatabaseLocked()
            }
            throw t
        } finally {
            VaultCryptoEngine.zeroize(dek, dbKey)
            VaultCryptoEngine.zeroizeChars(masterPassword)
        }
    }

    override suspend fun initializeVaultWithItems(
        masterPassword: CharArray,
        items: List<DecryptedVaultItem>
    ) = withContext(Dispatchers.Default) {
        val dek = VaultCryptoEngine.generateRandomBytes(VaultCryptoEngine.AES_KEY_BYTES)
        val dbKey = VaultCryptoEngine.generateRandomBytes(VaultCryptoEngine.AES_KEY_BYTES)
        val kdfParams = VaultCryptoEngine.createKdfParams()

        try {
            val wrappedDek = VaultCryptoEngine.wrapKeyWithMasterPassword(dek, masterPassword, kdfParams)
            val wrappedDbKey = VaultCryptoEngine.encryptAesGcm(
                plaintext = dbKey,
                key = dek,
                associatedData = DB_KEY_AAD
            )
            val bootCount = biometricManager.currentBootCount()
            val entities = items.map { item ->
                encryptToEntity(
                    id = item.id,
                    payload = item.payload,
                    isFavorite = item.isFavorite,
                    createdAt = item.createdAt,
                    updatedAt = item.updatedAt,
                    explicitDek = dek,
                    folderName = item.folderName,
                    accountStatus = item.accountStatus,
                    linkedParentId = item.linkedParentId
                )
            }

            withContext(Dispatchers.IO) {
                openDatabase(dbKey, resetExistingFile = true)
                val db = activeDatabase ?: throw IllegalStateException("Failed to open encrypted vault database")
                db.withTransaction {
                    db.vaultItemDao().deleteAll()
                    if (entities.isNotEmpty()) {
                        db.vaultItemDao().upsertAll(entities)
                    }
                }
                preferencesStore.saveVaultCryptoMetadata(
                    kdfParams = kdfParams,
                    wrappedDek = wrappedDek,
                    wrappedDbKey = wrappedDbKey,
                    bootCount = bootCount
                )
                preferencesStore.resetFailedUnlockState()
            }
            sessionManager.openSession(dek, dbKey)
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) {
                closeDatabaseLocked()
            }
            throw t
        } finally {
            VaultCryptoEngine.zeroize(dek, dbKey)
            VaultCryptoEngine.zeroizeChars(masterPassword)
        }
    }

    override suspend fun getRemainingUnlockLockoutMillis(): Long = withContext(Dispatchers.IO) {
        val state = preferencesStore.getFailedUnlockState()
        computeRemainingLockoutMillis(state)
    }

    private fun computeRemainingLockoutMillis(state: VaultPreferencesStore.FailedUnlockState): Long {
        val boundedDuration = state.lockoutDurationMs.coerceIn(0L, MAX_LOCKOUT_MS)
        if (boundedDuration <= 0L) return 0L

        val currentBoot = biometricManager.currentBootCount()
        if (currentBoot >= 0 && state.lockoutBootCount == currentBoot && state.lockoutAnchorElapsedMs > 0L) {
            val elapsed = (elapsedRealtimeProvider() - state.lockoutAnchorElapsedMs).coerceAtLeast(0L)
            return (boundedDuration - elapsed).coerceAtLeast(0L)
        }

        val nowWall = wallTimeProvider()
        if (state.lockoutAnchorWallMs <= 0L || nowWall < state.lockoutAnchorWallMs) {
            return boundedDuration
        }
        val wallElapsed = nowWall - state.lockoutAnchorWallMs
        return (boundedDuration - wallElapsed).coerceAtLeast(0L)
    }

    private suspend fun recordFailedUnlockAttempt(): Long = authAttemptMutex.withLock {
        val current = preferencesStore.getFailedUnlockState()
        val nextAttempts = (current.failedAttempts + 1).coerceAtLeast(1)
        val durationMs = lockoutDurationForAttempts(nextAttempts)
        val boot = biometricManager.currentBootCount()
        preferencesStore.saveFailedUnlockState(
            VaultPreferencesStore.FailedUnlockState(
                failedAttempts = nextAttempts,
                lockoutDurationMs = durationMs,
                lockoutBootCount = boot,
                lockoutAnchorElapsedMs = elapsedRealtimeProvider(),
                lockoutAnchorWallMs = wallTimeProvider()
            )
        )
        durationMs
    }

    override suspend fun unlockWithMasterPassword(masterPassword: CharArray): Boolean =
        withContext(Dispatchers.Default) {
            val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
            val kdfParams = meta.kdfParams
            val wrappedDek = meta.wrappedDek
            val wrappedDbKey = meta.wrappedDbKey

            var dek: ByteArray? = null
            var dbKey: ByteArray? = null
            return@withContext try {
                if (kdfParams == null || wrappedDek == null || wrappedDbKey == null) {
                    return@withContext false
                }
                if (getRemainingUnlockLockoutMillis() > 0L) {
                    return@withContext false
                }
                dek = VaultCryptoEngine.unwrapKeyWithMasterPassword(wrappedDek, masterPassword, kdfParams)
                dbKey = VaultCryptoEngine.decryptAesGcm(wrappedDbKey, dek, DB_KEY_AAD)
                withContext(Dispatchers.IO) {
                    openDatabase(dbKey)
                    activeDatabase?.let { db ->
                        db.vaultItemDao().countAll()
                        purgeExpiredTrashInternal(db)
                    }
                    preferencesStore.updateBootCount(biometricManager.currentBootCount())
                    preferencesStore.resetFailedUnlockState()
                }
                sessionManager.openSession(dek, dbKey)
                withContext(Dispatchers.IO) {
                    activeDatabase?.let { syncLegacyAuthenticatorFoldersInternal(it) }
                }
                true
            } catch (_: Exception) {
                withContext(Dispatchers.IO) {
                    closeDatabaseLocked()
                    recordFailedUnlockAttempt()
                }
                false
            } finally {
                VaultCryptoEngine.zeroize(dek, dbKey)
                VaultCryptoEngine.zeroizeChars(masterPassword)
            }
        }

    override suspend fun verifyMasterPassword(masterPassword: CharArray): Boolean =
        withContext(Dispatchers.Default) {
            val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
            val kdfParams = meta.kdfParams
            val wrappedDek = meta.wrappedDek
            var dek: ByteArray? = null
            return@withContext try {
                if (kdfParams == null || wrappedDek == null) {
                    return@withContext false
                }
                if (getRemainingUnlockLockoutMillis() > 0L) {
                    return@withContext false
                }
                dek = VaultCryptoEngine.unwrapKeyWithMasterPassword(wrappedDek, masterPassword, kdfParams)
                withContext(Dispatchers.IO) {
                    preferencesStore.resetFailedUnlockState()
                }
                true
            } catch (_: Exception) {
                withContext(Dispatchers.IO) {
                    recordFailedUnlockAttempt()
                }
                false
            } finally {
                VaultCryptoEngine.zeroize(dek)
                VaultCryptoEngine.zeroizeChars(masterPassword)
            }
        }

    override suspend fun changeMasterPassword(
        currentPassword: CharArray,
        newPassword: CharArray
    ): Boolean = withContext(Dispatchers.Default) {
        val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
        val currentParams = meta.kdfParams
        val currentWrappedDek = meta.wrappedDek

        var dek: ByteArray? = null
        return@withContext try {
            if (currentParams == null || currentWrappedDek == null) {
                return@withContext false
            }
            if (getRemainingUnlockLockoutMillis() > 0L) {
                return@withContext false
            }
            dek = VaultCryptoEngine.unwrapKeyWithMasterPassword(
                currentWrappedDek,
                currentPassword,
                currentParams
            )
            val newParams = VaultCryptoEngine.createKdfParams()
            val newWrappedDek = VaultCryptoEngine.wrapKeyWithMasterPassword(dek, newPassword, newParams)
            val bootCount = biometricManager.currentBootCount()
            var newBackupParams: Argon2KdfParams? = null
            var newWrappedBackupKey: EncryptedBlob? = null
            if (meta.wrappedBackupKey != null) {
                val backupParams = VaultCryptoEngine.createKdfParams()
                val backupKey = VaultCryptoEngine.deriveKeyArgon2id(newPassword, backupParams)
                try {
                    newBackupParams = backupParams
                    newWrappedBackupKey = VaultCryptoEngine.encryptAesGcm(backupKey, dek, BACKUP_KEY_AAD)
                } finally {
                    VaultCryptoEngine.zeroize(backupKey)
                }
            }
            withContext(Dispatchers.IO) {
                preferencesStore.updateMasterPasswordWrapping(newParams, newWrappedDek, bootCount)
                if (newBackupParams != null && newWrappedBackupKey != null) {
                    preferencesStore.saveWrappedBackupKey(newBackupParams, newWrappedBackupKey)
                }
                preferencesStore.resetFailedUnlockState()
            }
            true
        } catch (_: Exception) {
            withContext(Dispatchers.IO) {
                recordFailedUnlockAttempt()
            }
            false
        } finally {
            VaultCryptoEngine.zeroize(dek)
            VaultCryptoEngine.zeroizeChars(currentPassword)
            VaultCryptoEngine.zeroizeChars(newPassword)
        }
    }

    override suspend fun enableBiometric(cipher: Cipher) = withContext(Dispatchers.IO) {
        val wrappedBlob = sessionManager.withDek { dek ->
            biometricManager.encryptDekWithAuthenticatedCipher(dek, cipher)
        }
        preferencesStore.saveBiometricEnrollment(wrappedBlob)
    }

    override suspend fun unlockWithBiometric(cipher: Cipher): Boolean = withContext(Dispatchers.IO) {
        if (requiresPostRebootMasterPassword()) return@withContext false
        val meta = preferencesStore.getCryptoMetadata()
        val bioWrapped = meta.biometricWrappedDek ?: return@withContext false
        val wrappedDbKey = meta.wrappedDbKey ?: return@withContext false

        var dek: ByteArray? = null
        var dbKey: ByteArray? = null
        return@withContext try {
            dek = biometricManager.decryptDekWithAuthenticatedCipher(bioWrapped, cipher)
            dbKey = VaultCryptoEngine.decryptAesGcm(wrappedDbKey, dek, DB_KEY_AAD)
            openDatabase(dbKey)
            activeDatabase?.let { db ->
                db.vaultItemDao().countAll()
                purgeExpiredTrashInternal(db)
            }
            sessionManager.openSession(dek, dbKey)
            activeDatabase?.let { syncLegacyAuthenticatorFoldersInternal(it) }
            true
        } catch (_: Exception) {
            closeDatabaseLocked()
            false
        } finally {
            VaultCryptoEngine.zeroize(dek, dbKey)
        }
    }

    override suspend fun disableBiometric() = withContext(Dispatchers.IO) {
        biometricManager.deleteKeyIfExists()
        preferencesStore.clearBiometricEnrollment()
    }

    override suspend fun isQuickPinEnabled(): Boolean = withContext(Dispatchers.IO) {
        val meta = preferencesStore.getCryptoMetadata()
        meta.quickPinEnabled && meta.quickPinKdfParams != null && meta.quickPinWrappedDek != null
    }

    override suspend fun enableQuickPin(pin: CharArray) = withContext(Dispatchers.Default) {
        try {
            require(pin.size in 4..8 && pin.all { it.isDigit() }) {
                "Quick PIN must be 4 to 8 digits"
            }
            val pinParams = VaultCryptoEngine.createKdfParams()
            val wrappedDek = sessionManager.withDek { dek ->
                VaultCryptoEngine.wrapKeyWithMasterPassword(dek, pin, pinParams, PIN_DEK_AAD)
            }
            withContext(Dispatchers.IO) {
                preferencesStore.saveQuickPin(pinParams, wrappedDek)
            }
        } finally {
            VaultCryptoEngine.zeroizeChars(pin)
        }
    }

    override suspend fun unlockWithQuickPin(pin: CharArray): Boolean = withContext(Dispatchers.Default) {
        if (requiresPostRebootMasterPassword()) {
            VaultCryptoEngine.zeroizeChars(pin)
            return@withContext false
        }
        val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
        val pinParams = meta.quickPinKdfParams
        val pinWrappedDek = meta.quickPinWrappedDek
        val wrappedDbKey = meta.wrappedDbKey

        var dek: ByteArray? = null
        var dbKey: ByteArray? = null
        return@withContext try {
            if (!meta.quickPinEnabled || pinParams == null || pinWrappedDek == null || wrappedDbKey == null) {
                return@withContext false
            }
            if (getRemainingUnlockLockoutMillis() > 0L) {
                return@withContext false
            }
            dek = VaultCryptoEngine.unwrapKeyWithMasterPassword(pinWrappedDek, pin, pinParams, PIN_DEK_AAD)
            dbKey = VaultCryptoEngine.decryptAesGcm(wrappedDbKey, dek, DB_KEY_AAD)
            withContext(Dispatchers.IO) {
                openDatabase(dbKey)
                activeDatabase?.let { db ->
                    db.vaultItemDao().countAll()
                    purgeExpiredTrashInternal(db)
                }
                preferencesStore.resetFailedUnlockState()
            }
            sessionManager.openSession(dek, dbKey)
            withContext(Dispatchers.IO) {
                activeDatabase?.let { syncLegacyAuthenticatorFoldersInternal(it) }
            }
            true
        } catch (_: Exception) {
            withContext(Dispatchers.IO) {
                closeDatabaseLocked()
                recordFailedUnlockAttempt()
                val attempts = preferencesStore.getFailedUnlockState().failedAttempts
                if (attempts >= MAX_PIN_ATTEMPTS) {
                    preferencesStore.clearQuickPin()
                }
            }
            false
        } finally {
            VaultCryptoEngine.zeroize(dek, dbKey)
            VaultCryptoEngine.zeroizeChars(pin)
        }
    }

    override suspend fun disableQuickPin() = withContext(Dispatchers.IO) {
        preferencesStore.clearQuickPin()
    }

    override suspend fun isAutoBackupKeyConfigured(): Boolean = withContext(Dispatchers.IO) {
        val meta = preferencesStore.getCryptoMetadata()
        meta.backupKdfParams != null && meta.wrappedBackupKey != null
    }

    override suspend fun configureAutoBackupKey(masterPassword: CharArray): Boolean =
        withContext(Dispatchers.Default) {
            val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
            val currentParams = meta.kdfParams
            val wrappedDek = meta.wrappedDek
            var verifiedDek: ByteArray? = null
            var backupKey: ByteArray? = null
            return@withContext try {
                if (currentParams == null || wrappedDek == null || !sessionManager.isUnlocked()) {
                    return@withContext false
                }
                if (getRemainingUnlockLockoutMillis() > 0L) {
                    return@withContext false
                }
                verifiedDek = VaultCryptoEngine.unwrapKeyWithMasterPassword(wrappedDek, masterPassword, currentParams)
                val backupParams = VaultCryptoEngine.createKdfParams()
                backupKey = VaultCryptoEngine.deriveKeyArgon2id(masterPassword, backupParams)
                val wrappedBackupKey = sessionManager.withDek { sessionDek ->
                    VaultCryptoEngine.encryptAesGcm(backupKey, sessionDek, BACKUP_KEY_AAD)
                }
                withContext(Dispatchers.IO) {
                    preferencesStore.saveWrappedBackupKey(backupParams, wrappedBackupKey)
                    preferencesStore.resetFailedUnlockState()
                }
                true
            } catch (_: Exception) {
                withContext(Dispatchers.IO) {
                    recordFailedUnlockAttempt()
                }
                false
            } finally {
                VaultCryptoEngine.zeroize(verifiedDek, backupKey)
                VaultCryptoEngine.zeroizeChars(masterPassword)
            }
        }

    override suspend fun createAutoBackupPackageBytes(
        linkedAppBindings: Map<String, Set<String>>,
        linkedWebBindings: Map<String, Set<String>>,
        customAuthFolders: Set<String>,
        customVaultFolders: Set<String>
    ): ByteArray? = withContext(Dispatchers.Default) {
        if (!sessionManager.isUnlocked()) return@withContext null
        val meta = withContext(Dispatchers.IO) { preferencesStore.getCryptoMetadata() }
        val backupParams = meta.backupKdfParams ?: return@withContext null
        val wrappedBackupKey = meta.wrappedBackupKey ?: return@withContext null
        val items = getAllDecryptedItems()
        var backupKey: ByteArray? = null
        return@withContext try {
            backupKey = sessionManager.withDek { dek ->
                VaultCryptoEngine.decryptAesGcm(wrappedBackupKey, dek, BACKUP_KEY_AAD)
            }
            BackupPackageManager.createEncryptedBackupWithDerivedKey(
                items = items,
                derivedKey = backupKey,
                kdfParams = backupParams,
                linkedAppBindings = linkedAppBindings,
                linkedWebBindings = linkedWebBindings,
                customAuthFolders = customAuthFolders,
                customVaultFolders = customVaultFolders
            )
        } catch (_: Exception) {
            null
        } finally {
            VaultCryptoEngine.zeroize(backupKey)
        }
    }

    override fun lockVault() {
        sessionManager.lock()
        activeDatabaseFlow.value = null
        if (dbMutex.tryLock()) {
            try {
                closeAndWipeDatabaseLocked()
            } finally {
                dbMutex.unlock()
            }
        } else {
            closeScope.launch {
                dbMutex.withLock {
                    if (!sessionManager.isUnlocked()) {
                        closeAndWipeDatabaseLocked()
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSummaries(): Flow<List<VaultItemSummary>> {
        return combine(
            sessionManager.lockState,
            sessionManager.unlockEpoch,
            activeDatabaseFlow
        ) { state, _, db ->
            state to db
        }.flatMapLatest { (state, db) ->
            if (state != VaultLockState.UNLOCKED || db == null) {
                flowOf(emptyList())
            } else {
                db.vaultItemDao().observeAll()
                    .map { entities ->
                        entities.mapNotNull { entity ->
                            val category = runCatching { VaultCategory.valueOf(entity.category) }
                                .getOrNull() ?: return@mapNotNull null
                            VaultItemSummary(
                                id = entity.id,
                                category = category,
                                title = entity.title,
                                subtitle = entity.subtitleIndex,
                                isFavorite = entity.isFavorite,
                                createdAt = entity.createdAt,
                                updatedAt = entity.updatedAt,
                                folderName = entity.folderName,
                                accountStatus = entity.accountStatus,
                                linkedParentId = entity.linkedParentId
                            )
                        }
                    }
                    .catch { throwable ->
                        if (sessionManager.isUnlocked() && db.isOpen) {
                            Log.e("VaultRepository", "Error observing vault summaries", throwable)
                        }
                        emit(emptyList())
                    }
                    .flowOn(Dispatchers.Default)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeTrashSummaries(): Flow<List<VaultItemSummary>> {
        return combine(
            sessionManager.lockState,
            sessionManager.unlockEpoch,
            activeDatabaseFlow
        ) { state, _, db ->
            state to db
        }.flatMapLatest { (state, db) ->
            if (state != VaultLockState.UNLOCKED || db == null) {
                flowOf(emptyList())
            } else {
                db.vaultItemDao().observeDeleted()
                    .map { entities ->
                        entities.mapNotNull { entity ->
                            val category = runCatching { VaultCategory.valueOf(entity.category) }
                                .getOrNull() ?: return@mapNotNull null
                            VaultItemSummary(
                                id = entity.id,
                                category = category,
                                title = entity.title,
                                subtitle = entity.subtitleIndex,
                                isFavorite = entity.isFavorite,
                                createdAt = entity.createdAt,
                                updatedAt = entity.updatedAt,
                                deletedAt = entity.deletedAt,
                                folderName = entity.folderName,
                                accountStatus = entity.accountStatus,
                                linkedParentId = entity.linkedParentId
                            )
                        }
                    }
                    .catch { throwable ->
                        if (sessionManager.isUnlocked() && db.isOpen) {
                            Log.e("VaultRepository", "Error observing trash summaries", throwable)
                        }
                        emit(emptyList())
                    }
                    .flowOn(Dispatchers.Default)
            }
        }
    }

    override suspend fun getDecryptedItem(id: String): DecryptedVaultItem? = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            if (!sessionManager.isUnlocked()) return@withLock null
            val db = activeDatabase ?: return@withLock null
            val entity = db.vaultItemDao().getById(id) ?: return@withLock null
            runCatching { decryptEntity(entity) }.getOrNull()
        }
    }

    override suspend fun getDecryptedItemsByCategory(category: VaultCategory): List<DecryptedVaultItem> =
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                if (!sessionManager.isUnlocked()) return@withLock emptyList()
                val db = activeDatabase ?: return@withLock emptyList()
                val entities = db.vaultItemDao().getByCategoryOnce(category.name)
                entities.mapNotNull { entity ->
                    if (!sessionManager.isUnlocked()) null
                    else runCatching { decryptEntity(entity) }.getOrNull()
                }
            }
        }

    override suspend fun getAllDecryptedItems(): List<DecryptedVaultItem> = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            if (!sessionManager.isUnlocked()) return@withLock emptyList()
            val db = activeDatabase ?: return@withLock emptyList()
            db.vaultItemDao().getAllOnce().mapNotNull { entity ->
                if (!sessionManager.isUnlocked()) null
                else runCatching { decryptEntity(entity) }.getOrNull()
            }
        }
    }

    override suspend fun saveItem(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean
    ): String = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            val itemId = id ?: UUID.randomUUID().toString()
            val existingEntity = if (id != null) db.vaultItemDao().getById(id) else null
            val existingCreatedAt = existingEntity?.createdAt ?: now

            val normalizedPayload: VaultSecretPayload = if (payload is VaultSecretPayload.PasswordAccount) {
                val existingPasswordPayload = existingEntity?.let {
                    runCatching { decryptEntity(it).payload as? VaultSecretPayload.PasswordAccount }.getOrNull()
                }
                if (existingPasswordPayload != null) {
                    val passwordChanged = existingPasswordPayload.password != payload.password
                    if (passwordChanged) {
                        val updatedHistory = if (existingPasswordPayload.password.isNotEmpty()) {
                            val newEntry = PasswordHistoryEntry(
                                password = existingPasswordPayload.password,
                                changedAtMillis = now
                            )
                            val base = payload.passwordHistory.ifEmpty { existingPasswordPayload.passwordHistory }
                            (listOf(newEntry) + base.filterNot { it.password == newEntry.password })
                                .take(MAX_PASSWORD_HISTORY)
                        } else {
                            payload.passwordHistory.ifEmpty { existingPasswordPayload.passwordHistory }
                        }
                        payload.copy(
                            passwordUpdatedAt = now,
                            passwordHistory = updatedHistory
                        )
                    } else {
                        val preservedUpdatedAt = payload.passwordUpdatedAt.takeIf { it > 0L }
                            ?: existingPasswordPayload.passwordUpdatedAt.takeIf { it > 0L }
                            ?: existingCreatedAt
                        val preservedHistory = if (payload.passwordHistory.isNotEmpty()) {
                            payload.passwordHistory
                        } else {
                            existingPasswordPayload.passwordHistory
                        }
                        payload.copy(
                            passwordUpdatedAt = preservedUpdatedAt,
                            passwordHistory = preservedHistory
                        )
                    }
                } else {
                    payload.copy(
                        passwordUpdatedAt = payload.passwordUpdatedAt.takeIf { it > 0L } ?: now
                    )
                }
            } else {
                payload
            }

            val resolvedFolder = when {
                payload is VaultSecretPayload.AuthenticatorAccount -> payload.folderName.trim()
                else -> existingEntity?.folderName.orEmpty()
            }
            val entity = encryptToEntity(
                id = itemId,
                payload = normalizedPayload,
                isFavorite = isFavorite,
                createdAt = existingCreatedAt,
                updatedAt = now,
                folderName = resolvedFolder,
                accountStatus = existingEntity?.accountStatus.orEmpty(),
                linkedParentId = existingEntity?.linkedParentId
            )
            db.vaultItemDao().upsert(entity)
            itemId
        }
    }

    override suspend fun saveItemWithOrganization(
        id: String?,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        folderName: String,
        accountStatus: String,
        linkedParentId: String?
    ): String = withContext(Dispatchers.IO) {
        val cleanFolder = folderName.trim()
        val cleanStatus = accountStatus.trim().uppercase()
        val cleanParent = linkedParentId?.takeIf { it.isNotBlank() && it != id }
        val syncedPayload = if (payload is VaultSecretPayload.AuthenticatorAccount) {
            payload.copy(folderName = cleanFolder)
        } else {
            payload
        }
        val savedId = saveItem(id, syncedPayload, isFavorite)
        dbMutex.withLock {
            val db = activeDatabase ?: return@withLock
            val now = wallTimeProvider()
            db.vaultItemDao().updateFolderByIds(listOf(savedId), cleanFolder, now)
            db.vaultItemDao().updateStatusByIds(listOf(savedId), cleanStatus, now)
            db.vaultItemDao().updateLinkedParentByIds(listOf(savedId), cleanParent, now)
        }
        savedId
    }

    override suspend fun moveItemsToFolder(
        itemIds: Set<String>,
        folderName: String
    ): Int = withContext(Dispatchers.IO) {
        if (itemIds.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val cleanFolder = folderName.trim()
            val now = wallTimeProvider()
            val dao = db.vaultItemDao()
            val idsList = itemIds.toList()
            val updatedAuthEntities = ArrayList<VaultItemEntity>()

            for (id in idsList) {
                val existing = dao.getById(id) ?: continue
                if (existing.deletedAt != null) continue
                if (existing.category == VaultCategory.AUTHENTICATOR.name) {
                    val decrypted = runCatching { decryptEntity(existing) }.getOrNull() ?: continue
                    val authPayload = decrypted.payload as? VaultSecretPayload.AuthenticatorAccount ?: continue
                    updatedAuthEntities.add(
                        encryptToEntity(
                            id = existing.id,
                            payload = authPayload.copy(folderName = cleanFolder),
                            isFavorite = existing.isFavorite,
                            createdAt = existing.createdAt,
                            updatedAt = now,
                            folderName = cleanFolder,
                            accountStatus = existing.accountStatus,
                            linkedParentId = existing.linkedParentId
                        )
                    )
                }
            }

            db.withTransaction {
                idsList.chunked(500).forEach { batch ->
                    dao.updateFolderByIds(batch, cleanFolder, now)
                }
                if (updatedAuthEntities.isNotEmpty()) {
                    dao.upsertAll(updatedAuthEntities)
                }
            }
            idsList.size
        }
    }

    override suspend fun renameVaultFolder(
        oldName: String,
        newName: String
    ): Int = withContext(Dispatchers.IO) {
        val cleanOld = oldName.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            val dao = db.vaultItemDao()
            val authEntities = dao.getByCategoryOnce(VaultCategory.AUTHENTICATOR.name)
            val updatedAuthEntities = ArrayList<VaultItemEntity>()
            for (existing in authEntities) {
                val decrypted = runCatching { decryptEntity(existing) }.getOrNull() ?: continue
                val authPayload = decrypted.payload as? VaultSecretPayload.AuthenticatorAccount ?: continue
                if (authPayload.folderName.trim().equals(cleanOld, ignoreCase = true) ||
                    existing.folderName.trim().equals(cleanOld, ignoreCase = true)
                ) {
                    updatedAuthEntities.add(
                        encryptToEntity(
                            id = existing.id,
                            payload = authPayload.copy(folderName = cleanNew),
                            isFavorite = existing.isFavorite,
                            createdAt = existing.createdAt,
                            updatedAt = now,
                            folderName = cleanNew,
                            accountStatus = existing.accountStatus,
                            linkedParentId = existing.linkedParentId
                        )
                    )
                }
            }
            var count = 0
            db.withTransaction {
                count = dao.renameFolder(cleanOld, cleanNew, now)
                if (updatedAuthEntities.isNotEmpty()) {
                    dao.upsertAll(updatedAuthEntities)
                }
            }
            count
        }
    }

    override suspend fun setItemsStatus(
        itemIds: Set<String>,
        accountStatus: String
    ): Int = withContext(Dispatchers.IO) {
        if (itemIds.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            val cleanStatus = accountStatus.trim().uppercase()
            val idsList = itemIds.toList()
            db.withTransaction {
                idsList.chunked(500).forEach { batch ->
                    db.vaultItemDao().updateStatusByIds(batch, cleanStatus, now)
                }
            }
            idsList.size
        }
    }

    override suspend fun linkItemsToParent(
        childIds: Set<String>,
        parentId: String?,
        syncFolderToParent: Boolean
    ): Int = withContext(Dispatchers.IO) {
        if (childIds.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val dao = db.vaultItemDao()
            val now = wallTimeProvider()
            val targetParent = parentId?.takeIf { it.isNotBlank() }?.let { pid ->
                val parentEntity = dao.getById(pid)
                if (parentEntity == null || parentEntity.deletedAt != null) {
                    throw IllegalArgumentException("Selected parent account no longer exists.")
                }
                parentEntity
            }
            val cleanChildIds = childIds.filter { it != targetParent?.id }
            if (cleanChildIds.isEmpty()) return@withContext 0

            db.withTransaction {
                cleanChildIds.chunked(500).forEach { batch ->
                    dao.updateLinkedParentByIds(batch, targetParent?.id, now)
                }
                if (targetParent != null) {
                    // Prevent circular chaining where parent was previously linked to one of its new children
                    if (targetParent.linkedParentId != null && cleanChildIds.contains(targetParent.linkedParentId)) {
                        dao.updateLinkedParentByIds(listOf(targetParent.id), null, now)
                    }
                    if (syncFolderToParent && targetParent.folderName.isNotBlank()) {
                        cleanChildIds.chunked(500).forEach { batch ->
                            dao.updateFolderByIds(batch, targetParent.folderName, now)
                        }
                    }
                }
            }

            if (syncFolderToParent && targetParent != null && targetParent.folderName.isNotBlank()) {
                val updatedAuth = ArrayList<VaultItemEntity>()
                for (cid in cleanChildIds) {
                    val existing = dao.getById(cid) ?: continue
                    if (existing.category != VaultCategory.AUTHENTICATOR.name) continue
                    val decrypted = runCatching { decryptEntity(existing) }.getOrNull() ?: continue
                    val authPayload = decrypted.payload as? VaultSecretPayload.AuthenticatorAccount ?: continue
                    if (authPayload.folderName != targetParent.folderName) {
                        updatedAuth.add(
                            encryptToEntity(
                                id = existing.id,
                                payload = authPayload.copy(folderName = targetParent.folderName),
                                isFavorite = existing.isFavorite,
                                createdAt = existing.createdAt,
                                updatedAt = now,
                                folderName = targetParent.folderName,
                                accountStatus = existing.accountStatus,
                                linkedParentId = targetParent.id
                            )
                        )
                    }
                }
                if (updatedAuth.isNotEmpty()) {
                    dao.upsertAll(updatedAuth)
                }
            }
            cleanChildIds.size
        }
    }

    override suspend fun moveAuthenticatorAccountsToFolder(
        accountIds: Set<String>,
        folderName: String
    ): Int = withContext(Dispatchers.IO) {
        if (accountIds.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val cleanFolder = folderName.trim()
            val now = wallTimeProvider()
            val dao = db.vaultItemDao()
            val updatedEntities = ArrayList<VaultItemEntity>(accountIds.size)

            for (id in accountIds) {
                val existing = dao.getById(id) ?: continue
                if (existing.deletedAt != null) continue
                val decrypted = decryptEntity(existing)
                val authPayload = decrypted.payload as? VaultSecretPayload.AuthenticatorAccount ?: continue
                val updatedEntity = encryptToEntity(
                    id = existing.id,
                    payload = authPayload.copy(folderName = cleanFolder),
                    isFavorite = existing.isFavorite,
                    createdAt = existing.createdAt,
                    updatedAt = now,
                    folderName = cleanFolder,
                    accountStatus = existing.accountStatus,
                    linkedParentId = existing.linkedParentId
                )
                updatedEntities.add(updatedEntity)
            }

            if (updatedEntities.isNotEmpty()) {
                db.withTransaction {
                    dao.upsertAll(updatedEntities)
                }
            }
            updatedEntities.size
        }
    }

    override suspend fun toggleFavorite(id: String, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: return@withLock
            db.vaultItemDao().updateFavorite(id, isFavorite, wallTimeProvider())
        }
    }

    override suspend fun deleteItem(id: String) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            db.vaultItemDao().softDeleteById(id, wallTimeProvider())
        }
    }

    override suspend fun deleteItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            val cleanIds = ids.toList()
            db.withTransaction {
                cleanIds.chunked(500).forEach { batch ->
                    db.vaultItemDao().softDeleteByIds(batch, now)
                }
            }
            cleanIds.size
        }
    }

    override suspend fun restoreItem(id: String) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            db.vaultItemDao().restoreById(id, wallTimeProvider())
        }
    }

    override suspend fun restoreItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            val cleanIds = ids.toList()
            db.withTransaction {
                cleanIds.chunked(500).forEach { batch ->
                    db.vaultItemDao().restoreByIds(batch, now)
                }
            }
            cleanIds.size
        }
    }

    override suspend fun permanentlyDeleteItem(id: String) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = wallTimeProvider()
            db.withTransaction {
                db.vaultItemDao().clearLinkedParentReferences(listOf(id), now)
                db.vaultItemDao().deleteById(id)
            }
        }
    }

    override suspend fun permanentlyDeleteItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val cleanIds = ids.toList()
            val now = wallTimeProvider()
            db.withTransaction {
                cleanIds.chunked(500).forEach { batch ->
                    db.vaultItemDao().clearLinkedParentReferences(batch, now)
                    db.vaultItemDao().deleteByIds(batch)
                }
            }
            cleanIds.size
        }
    }

    override suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            db.vaultItemDao().emptyTrash()
        }
    }

    override suspend fun purgeExpiredTrash(maxAgeMillis: Long): Int = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: return@withLock 0
            purgeExpiredTrashInternal(db, maxAgeMillis)
        }
    }

    private suspend fun purgeExpiredTrashInternal(
        db: VaultRoomDatabase,
        maxAgeMillis: Long = VaultRepository.DEFAULT_TRASH_RETENTION_MILLIS
    ): Int {
        val cutoff = (wallTimeProvider() - maxAgeMillis).coerceAtLeast(0L)
        return runCatching { db.vaultItemDao().purgeDeletedBefore(cutoff) }.getOrDefault(0)
    }

    override suspend fun replaceAllItems(items: List<DecryptedVaultItem>) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val entities = items.map { item ->
                encryptToEntity(
                    id = item.id,
                    payload = item.payload,
                    isFavorite = item.isFavorite,
                    createdAt = item.createdAt,
                    updatedAt = item.updatedAt,
                    folderName = item.folderName,
                    accountStatus = item.accountStatus,
                    linkedParentId = item.linkedParentId
                )
            }
            db.withTransaction {
                db.vaultItemDao().deleteAll()
                db.vaultItemDao().upsertAll(entities)
            }
        }
    }

    override suspend fun mergeItems(
        items: List<DecryptedVaultItem>,
        updateIfNewerById: Boolean
    ): MergeImportResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext MergeImportResult(0, 0, 0)
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val dao = db.vaultItemDao()
            val existingActive = dao.getAllOnce().mapNotNull { entity ->
                if (!sessionManager.isUnlocked()) null
                else runCatching { decryptEntity(entity) }.getOrNull()
            }
            val existingById = existingActive.associateBy { it.id }
            val knownFingerprints = existingActive.mapTo(HashSet()) { itemFingerprint(it) }

            val entitiesToUpsert = ArrayList<VaultItemEntity>(items.size)
            var addedCount = 0
            var updatedCount = 0
            var skippedCount = 0

            for (incoming in items) {
                val matchedById = existingById[incoming.id]
                if (matchedById != null) {
                    if (updateIfNewerById && incoming.updatedAt > matchedById.updatedAt) {
                        entitiesToUpsert.add(
                            encryptToEntity(
                                id = matchedById.id,
                                payload = incoming.payload,
                                isFavorite = incoming.isFavorite || matchedById.isFavorite,
                                createdAt = minOf(matchedById.createdAt, incoming.createdAt),
                                updatedAt = incoming.updatedAt,
                                folderName = incoming.folderName.ifBlank { matchedById.folderName },
                                accountStatus = incoming.accountStatus.ifBlank { matchedById.accountStatus },
                                linkedParentId = incoming.linkedParentId ?: matchedById.linkedParentId
                            )
                        )
                        knownFingerprints.add(itemFingerprint(incoming))
                        updatedCount++
                    } else {
                        skippedCount++
                    }
                    continue
                }

                val fp = itemFingerprint(incoming)
                if (!knownFingerprints.add(fp)) {
                    skippedCount++
                    continue
                }

                val targetId = if (dao.getById(incoming.id) != null) {
                    UUID.randomUUID().toString()
                } else {
                    incoming.id
                }
                entitiesToUpsert.add(
                    encryptToEntity(
                        id = targetId,
                        payload = incoming.payload,
                        isFavorite = incoming.isFavorite,
                        createdAt = incoming.createdAt,
                        updatedAt = incoming.updatedAt,
                        folderName = incoming.folderName,
                        accountStatus = incoming.accountStatus,
                        linkedParentId = incoming.linkedParentId
                    )
                )
                addedCount++
            }

            if (entitiesToUpsert.isNotEmpty()) {
                db.withTransaction {
                    dao.upsertAll(entitiesToUpsert)
                }
            }

            MergeImportResult(
                addedCount = addedCount,
                updatedCount = updatedCount,
                skippedCount = skippedCount
            )
        }
    }

    private fun itemFingerprint(item: DecryptedVaultItem): String = when (val p = item.payload) {
        is VaultSecretPayload.PasswordAccount -> {
            val host = p.websiteUrl.trim().lowercase()
                .substringAfter("://", p.websiteUrl.trim().lowercase())
                .substringBefore('/').substringBefore('?').substringBefore('#')
                .substringBefore(':').removePrefix("www.")
            "PW|${p.serviceName.trim().lowercase()}|${p.username.trim().lowercase()}|${p.email.trim().lowercase()}|${p.password}|$host"
        }
        is VaultSecretPayload.AuthenticatorAccount -> {
            val cleanSecret = p.secretBase32.trim().replace(" ", "").replace("-", "").uppercase()
            "TOTP|${p.issuer.trim().lowercase()}|${p.accountName.trim().lowercase()}|$cleanSecret"
        }
        is VaultSecretPayload.PasskeyCredential -> {
            "PASSKEY|${p.relyingPartyId.trim().lowercase()}|${p.credentialIdBase64}"
        }
        is VaultSecretPayload.BankCard -> {
            "CARD|${p.cardName.trim().lowercase()}|${p.cardNumber.filter { it.isDigit() }}"
        }
        is VaultSecretPayload.CryptoWallet -> {
            "CRYPTO|${p.walletName.trim().lowercase()}|${p.network.trim().lowercase()}|${p.publicAddress.trim().lowercase()}|${p.seedPhrase.trim()}"
        }
        is VaultSecretPayload.SoftwareLicense -> {
            "LIC|${p.productName.trim().lowercase()}|${p.licenseKey.trim()}"
        }
        is VaultSecretPayload.SecureNote -> {
            "NOTE|${p.title.trim().lowercase()}|${p.content.trim()}"
        }
        is VaultSecretPayload.CookieSession -> {
            "COOKIE|${p.serviceName.trim().lowercase()}|${p.websiteUrl.trim().lowercase()}|${p.accountLabel.trim().lowercase()}|${p.cookiesData.trim()}"
        }
        else -> "${item.category.name}|${item.title.trim().lowercase()}|$p"
    }

    private fun encryptToEntity(
        id: String,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        createdAt: Long,
        updatedAt: Long,
        explicitDek: ByteArray? = null,
        folderName: String = "",
        accountStatus: String = "",
        linkedParentId: String? = null
    ): VaultItemEntity {
        val category = payload.category()
        val (title, subtitle) = payload.nonSecretDisplayMetadata()
        val effectiveFolder = folderName.trim().ifBlank {
            if (payload is VaultSecretPayload.AuthenticatorAccount) payload.folderName.trim() else ""
        }
        val aad = "$id:${category.name}".toByteArray(StandardCharsets.UTF_8)
        val plaintext = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        val blob = try {
            if (explicitDek != null) {
                VaultCryptoEngine.encryptAesGcm(plaintext, explicitDek, aad)
            } else {
                sessionManager.withDek { dek ->
                    VaultCryptoEngine.encryptAesGcm(plaintext, dek, aad)
                }
            }
        } finally {
            VaultCryptoEngine.zeroize(plaintext)
        }

        return VaultItemEntity(
            id = id,
            category = category.name,
            title = title,
            subtitleIndex = subtitle,
            isFavorite = isFavorite,
            encryptedPayload = Base64.decode(blob.ciphertextBase64),
            payloadNonce = Base64.decode(blob.nonceBase64),
            createdAt = createdAt,
            updatedAt = updatedAt,
            folderName = effectiveFolder,
            accountStatus = accountStatus.trim().uppercase(),
            linkedParentId = linkedParentId?.takeIf { it.isNotBlank() && it != id }
        )
    }

    private fun decryptEntity(entity: VaultItemEntity): DecryptedVaultItem {
        val category = VaultCategory.valueOf(entity.category)
        val aad = "${entity.id}:${category.name}".toByteArray(StandardCharsets.UTF_8)
        val blob = EncryptedBlob(
            ciphertextBase64 = Base64.toBase64String(entity.encryptedPayload),
            nonceBase64 = Base64.toBase64String(entity.payloadNonce)
        )
        val plaintext = sessionManager.withDek { dek ->
            VaultCryptoEngine.decryptAesGcm(blob, dek, aad)
        }
        return try {
            val payload = json.decodeFromString<VaultSecretPayload>(
                String(plaintext, StandardCharsets.UTF_8)
            )
            val effectiveFolder = entity.folderName.trim().ifBlank {
                if (payload is VaultSecretPayload.AuthenticatorAccount) payload.folderName.trim() else ""
            }
            DecryptedVaultItem(
                id = entity.id,
                category = category,
                title = entity.title,
                subtitle = entity.subtitleIndex,
                isFavorite = entity.isFavorite,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt,
                payload = payload,
                folderName = effectiveFolder,
                accountStatus = entity.accountStatus,
                linkedParentId = entity.linkedParentId
            )
        } finally {
            VaultCryptoEngine.zeroize(plaintext)
        }
    }

    private suspend fun syncLegacyAuthenticatorFoldersInternal(db: VaultRoomDatabase) {
        if (!sessionManager.isUnlocked()) return
        runCatching {
            val dao = db.vaultItemDao()
            val authRows = dao.getByCategoryOnce(VaultCategory.AUTHENTICATOR.name)
            val now = wallTimeProvider()
            for (row in authRows) {
                if (row.folderName.isNotBlank()) continue
                val decrypted = runCatching { decryptEntity(row) }.getOrNull() ?: continue
                val payloadFolder = (decrypted.payload as? VaultSecretPayload.AuthenticatorAccount)
                    ?.folderName?.trim().orEmpty()
                if (payloadFolder.isNotEmpty()) {
                    dao.updateFolderByIds(listOf(row.id), payloadFolder, row.updatedAt.coerceAtLeast(now - 1000L))
                }
            }
        }
    }

    private suspend fun openDatabase(
        dbKey: ByteArray,
        resetExistingFile: Boolean = false
    ) {
        dbMutex.withLock {
            closeAndWipeDatabaseLocked()
            if (resetExistingFile) {
                runCatching { context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME) }
            }
            val ownedKey = dbKey.copyOf()
            try {
                val factory = customOpenHelperFactoryProvider?.invoke(ownedKey)
                val opened = VaultRoomDatabase.openEncrypted(
                    context = context,
                    passphraseBytes = ownedKey,
                    customFactory = factory
                )
                activeDbKey = ownedKey
                activeDatabase = opened
                activeDatabaseFlow.value = opened
            } catch (t: Throwable) {
                VaultCryptoEngine.zeroize(ownedKey)
                throw t
            }
        }
    }

    private suspend fun closeDatabaseLocked() {
        dbMutex.withLock {
            closeAndWipeDatabaseLocked()
        }
    }

    private fun closeAndWipeDatabaseLocked() {
        val dbToClose = activeDatabase
        val keyToWipe = activeDbKey
        activeDatabaseFlow.value = null
        activeDatabase = null
        activeDbKey = null
        dbToClose?.let { runCatching { it.close() } }
        VaultCryptoEngine.zeroize(keyToWipe)
    }

    companion object {
        private val DB_KEY_AAD = "vaultmint-dbkey-v1".toByteArray(StandardCharsets.UTF_8)
        private val PIN_DEK_AAD = "vaultmint-quickpin-v1".toByteArray(StandardCharsets.UTF_8)
        private val BACKUP_KEY_AAD = "vaultmint-autobackup-key-v1".toByteArray(StandardCharsets.UTF_8)
        private const val MAX_LOCKOUT_MS = 300_000L
        private const val MAX_PIN_ATTEMPTS = 10
        private const val MAX_PASSWORD_HISTORY = 10

        internal fun lockoutDurationForAttempts(failedAttempts: Int): Long = when {
            failedAttempts <= 3 -> 0L
            failedAttempts == 4 -> 5_000L
            failedAttempts == 5 -> 15_000L
            failedAttempts == 6 -> 30_000L
            failedAttempts == 7 -> 60_000L
            else -> MAX_LOCKOUT_MS
        }
    }
}
