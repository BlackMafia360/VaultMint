package com.example.data.repository

import android.content.Context
import android.os.SystemClock
import androidx.room.withTransaction
import org.bouncycastle.util.encoders.Base64
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.example.core.biometric.KeystoreBiometricManager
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

    private val json = Json { ignoreUnknownKeys = true }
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
                    explicitDek = dek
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
                    activeDatabase?.vaultItemDao()?.countAll()
                    preferencesStore.updateBootCount(biometricManager.currentBootCount())
                    preferencesStore.resetFailedUnlockState()
                }
                sessionManager.openSession(dek, dbKey)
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
            withContext(Dispatchers.IO) {
                preferencesStore.updateMasterPasswordWrapping(newParams, newWrappedDek, bootCount)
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
            activeDatabase?.vaultItemDao()?.countAll()
            sessionManager.openSession(dek, dbKey)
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
                                updatedAt = entity.updatedAt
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
                                deletedAt = entity.deletedAt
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
            val now = System.currentTimeMillis()
            val itemId = id ?: UUID.randomUUID().toString()
            val existingCreatedAt = if (id != null) db.vaultItemDao().getById(id)?.createdAt ?: now else now
            val entity = encryptToEntity(
                id = itemId,
                payload = payload,
                isFavorite = isFavorite,
                createdAt = existingCreatedAt,
                updatedAt = now
            )
            db.vaultItemDao().upsert(entity)
            itemId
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
            val now = System.currentTimeMillis()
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
                    updatedAt = now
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
            db.vaultItemDao().updateFavorite(id, isFavorite, System.currentTimeMillis())
        }
    }

    override suspend fun deleteItem(id: String) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            db.vaultItemDao().softDeleteById(id, System.currentTimeMillis())
        }
    }

    override suspend fun deleteItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = System.currentTimeMillis()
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
            db.vaultItemDao().restoreById(id, System.currentTimeMillis())
        }
    }

    override suspend fun restoreItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val now = System.currentTimeMillis()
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
            db.vaultItemDao().deleteById(id)
        }
    }

    override suspend fun permanentlyDeleteItems(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val cleanIds = ids.toList()
            db.withTransaction {
                cleanIds.chunked(500).forEach { batch ->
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

    override suspend fun replaceAllItems(items: List<DecryptedVaultItem>) = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val db = activeDatabase ?: throw IllegalStateException("Vault is locked")
            val entities = items.map { item ->
                encryptToEntity(
                    id = item.id,
                    payload = item.payload,
                    isFavorite = item.isFavorite,
                    createdAt = item.createdAt,
                    updatedAt = item.updatedAt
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
                                updatedAt = incoming.updatedAt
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
                        updatedAt = incoming.updatedAt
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
        is VaultSecretPayload.SecureNote -> {
            "NOTE|${p.title.trim().lowercase()}|${p.content.trim()}"
        }
        else -> "${item.category.name}|${item.title.trim().lowercase()}|$p"
    }

    private fun encryptToEntity(
        id: String,
        payload: VaultSecretPayload,
        isFavorite: Boolean,
        createdAt: Long,
        updatedAt: Long,
        explicitDek: ByteArray? = null
    ): VaultItemEntity {
        val category = payload.category()
        val (title, subtitle) = payload.nonSecretDisplayMetadata()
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
            updatedAt = updatedAt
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
            DecryptedVaultItem(
                id = entity.id,
                category = category,
                title = entity.title,
                subtitle = entity.subtitleIndex,
                isFavorite = entity.isFavorite,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt,
                payload = payload
            )
        } finally {
            VaultCryptoEngine.zeroize(plaintext)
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
        private const val MAX_LOCKOUT_MS = 300_000L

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
