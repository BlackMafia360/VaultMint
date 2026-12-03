package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.VaultItemEntity
import com.example.core.database.VaultRoomDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.data.models.TotpAlgorithm
import com.example.features.authenticator.AuthenticatorScreen
import com.example.ui.theme.VaultMintTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `authenticator multi select move to folder does not crash`() {
        val sampleAccounts = (1..20).map { idx ->
            CachedAuthenticatorAccount(
                id = "id-$idx",
                title = "ChatGPT $idx",
                accountName = "user$idx@example.com",
                issuer = "ChatGPT",
                isFavorite = false,
                secretBase32 = "JBSWY3DPEHPK3PXP",
                algorithm = TotpAlgorithm.SHA1,
                digits = 6,
                periodSeconds = 30,
                folderName = ""
            )
        }
        var movedArgs: Pair<Set<String>, String>? = null

        composeTestRule.setContent {
            VaultMintTheme {
                AuthenticatorScreen(
                    accounts = sampleAccounts,
                    folders = listOf("ChatGPT", "GitHub", "Work"),
                    onScanQr = {},
                    onAddManualAccount = {},
                    onAddFromUri = { _, _ -> },
                    onCreateFolder = {},
                    onMoveAccountsToFolder = { ids, target -> movedArgs = ids to target },
                    onCopyCode = { _, _ -> },
                    onOpenAccount = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("totp_card_id-1").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("All").performClick()
        composeTestRule.onNodeWithTag("auth_move_to_folder_button").performClick()
        composeTestRule.onNodeWithTag("move_folder_option_chatgpt").performClick()

        val result = movedArgs
        assertTrue(result != null)
        assertEquals(20, result!!.first.size)
        assertEquals("ChatGPT", result.second)
    }

    @Test
    fun `repository batch moveAuthenticatorAccountsToFolder moves 25 items atomically`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val session = com.example.core.security.VaultSessionManager()
        val bio = com.example.core.biometric.KeystoreBiometricManager(context)
        val repo = com.example.data.repository.VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() }
        )

        try {
            repo.initializeVault("StrongMaster!123".toCharArray())
            val ids = (1..25).map { idx ->
                repo.saveItem(
                    id = null,
                    payload = com.example.data.models.VaultSecretPayload.AuthenticatorAccount(
                        accountName = "user$idx@openai.test",
                        issuer = "ChatGPT",
                        secretBase32 = "JBSWY3DPEHPK3PXP",
                        folderName = ""
                    ),
                    isFavorite = false
                )
            }.toSet()

            val movedCount = repo.moveAuthenticatorAccountsToFolder(ids, "ChatGPT Team")
            assertEquals(25, movedCount)

            val allAfterMove = repo.getAllDecryptedItems()
            assertEquals(25, allAfterMove.size)
            assertTrue(
                allAfterMove.all {
                    (it.payload as com.example.data.models.VaultSecretPayload.AuthenticatorAccount).folderName == "ChatGPT Team"
                }
            )
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `repository batch getDecryptedItemsByCategory handles 50+ items and safe lock`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val session = com.example.core.security.VaultSessionManager()
        val bio = com.example.core.biometric.KeystoreBiometricManager(context)
        val repo = com.example.data.repository.VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() }
        )

        try {
            repo.initializeVault("StrongMaster!123".toCharArray())
            repeat(50) { idx ->
                repo.saveItem(
                    id = null,
                    payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                        serviceName = "Service $idx",
                        username = "user$idx@example.test",
                        password = "StrongPass!#$idx"
                    ),
                    isFavorite = idx % 2 == 0
                )
            }
            repeat(15) { idx ->
                repo.saveItem(
                    id = null,
                    payload = com.example.data.models.VaultSecretPayload.AuthenticatorAccount(
                        accountName = "auth$idx@example.test",
                        issuer = "Service $idx",
                        secretBase32 = "JBSWY3DPEHPK3PXP"
                    ),
                    isFavorite = false
                )
            }

            val passwords = repo.getDecryptedItemsByCategory(com.example.data.models.VaultCategory.PASSWORD)
            val authenticators = repo.getDecryptedItemsByCategory(com.example.data.models.VaultCategory.AUTHENTICATOR)
            assertEquals(50, passwords.size)
            assertEquals(15, authenticators.size)

            repo.lockVault()
            assertEquals(0, repo.getDecryptedItemsByCategory(com.example.data.models.VaultCategory.PASSWORD).size)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `screenshot protection defaults to true and toggles cleanly`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        assertTrue(prefs.securityPreferences.first().screenshotProtectionEnabled)

        prefs.setScreenshotProtectionEnabled(false)
        assertFalse(prefs.securityPreferences.first().screenshotProtectionEnabled)

        prefs.setScreenshotProtectionEnabled(true)
        assertTrue(prefs.securityPreferences.first().screenshotProtectionEnabled)
    }

    @Test
    fun `app name and allowBackup security flag are configured`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("VaultMint", appName)

        val allowBackup = (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse("Android auto-backup must be disabled for VaultMint", allowBackup)
    }

    @Test
    fun `room migration 1 to 2 preserves existing items and supports soft delete restore and empty trash`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_vault_migration.db"
        context.deleteDatabase(dbName)

        // Create version 1 schema without deleted_at column and insert an existing item
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `vault_items` (
                                `id` TEXT NOT NULL,
                                `category` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `subtitle_index` TEXT NOT NULL,
                                `is_favorite` INTEGER NOT NULL,
                                `encrypted_payload` BLOB NOT NULL,
                                `payload_nonce` BLOB NOT NULL,
                                `created_at` INTEGER NOT NULL,
                                `updated_at` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO `vault_items` (`id`, `category`, `title`, `subtitle_index`, `is_favorite`, `encrypted_payload`, `payload_nonce`, `created_at`, `updated_at`)
                            VALUES ('legacy-1', 'PASSWORD', 'LegacyAccount', 'alice', 1, X'0102', X'0304', 1000, 2000)
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v1Helper.writableDatabase.close()
        v1Helper.close()

        val roomDb = Room.databaseBuilder(context, VaultRoomDatabase::class.java, dbName)
            .addMigrations(VaultRoomDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = roomDb.vaultItemDao()
            val activeAfterMigration = dao.getAllOnce()
            assertEquals(1, activeAfterMigration.size)
            assertEquals("legacy-1", activeAfterMigration.first().id)
            assertNull(activeAfterMigration.first().deletedAt)

            // Insert a second item, soft delete legacy-1, verify active vs trash lists
            dao.upsert(
                VaultItemEntity(
                    id = "active-2",
                    category = "AUTHENTICATOR",
                    title = "ChatGPT",
                    subtitleIndex = "user@test",
                    isFavorite = false,
                    encryptedPayload = byteArrayOf(5, 6),
                    payloadNonce = byteArrayOf(7, 8),
                    createdAt = 3000L,
                    updatedAt = 3000L
                )
            )
            dao.softDeleteById("legacy-1", deletedAt = 5000L)

            assertEquals(listOf("active-2"), dao.getAllOnce().map { it.id })
            assertEquals(listOf("legacy-1"), dao.observeDeleted().first().map { it.id })

            // Restore legacy-1
            dao.restoreById("legacy-1", updatedAt = 6000L)
            assertEquals(2, dao.getAllOnce().size)
            assertEquals(0, dao.observeDeleted().first().size)

            // Soft-delete again and empty trash -> only trashed item is removed
            dao.softDeleteById("legacy-1", deletedAt = 7000L)
            dao.emptyTrash()
            assertEquals(listOf("active-2"), dao.getAllOnce().map { it.id })
            assertEquals(0, dao.observeDeleted().first().size)
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `repository mergeItems keeps existing items updates newer matching ids and skips duplicates`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val session = com.example.core.security.VaultSessionManager()
        val bio = com.example.core.biometric.KeystoreBiometricManager(context)
        val repo = com.example.data.repository.VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() }
        )

        try {
            repo.initializeVault("StrongMaster!123".toCharArray())
            val existingId = repo.saveItem(
                id = null,
                payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                    serviceName = "ExistingApp",
                    username = "local_user",
                    password = "OldPassword!1",
                    websiteUrl = "https://existing.example.com"
                ),
                isFavorite = false
            )
            val existingBefore = repo.getDecryptedItem(existingId)!!

            val incoming = listOf(
                // Duplicate of ExistingApp (different UUID, same content) -> should skip
                com.example.data.models.DecryptedVaultItem(
                    id = "dup-id",
                    category = com.example.data.models.VaultCategory.PASSWORD,
                    title = "ExistingApp",
                    subtitle = "local_user",
                    isFavorite = false,
                    createdAt = 100L,
                    updatedAt = 200L,
                    payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                        serviceName = "ExistingApp",
                        username = "local_user",
                        password = "OldPassword!1",
                        websiteUrl = "https://www.existing.example.com/login"
                    )
                ),
                // Matching ID with newer updatedAt -> should update when updateIfNewerById = true
                com.example.data.models.DecryptedVaultItem(
                    id = existingId,
                    category = com.example.data.models.VaultCategory.PASSWORD,
                    title = "ExistingApp",
                    subtitle = "local_user",
                    isFavorite = true,
                    createdAt = existingBefore.createdAt,
                    updatedAt = existingBefore.updatedAt + 5_000L,
                    payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                        serviceName = "ExistingApp",
                        username = "local_user",
                        password = "NewRotatedPassword!2",
                        websiteUrl = "https://existing.example.com"
                    )
                ),
                // Brand new CSV/Backup entry -> should add
                com.example.data.models.DecryptedVaultItem(
                    id = "new-2fa-id",
                    category = com.example.data.models.VaultCategory.AUTHENTICATOR,
                    title = "GitHub",
                    subtitle = "dev@example.test",
                    isFavorite = false,
                    createdAt = 1000L,
                    updatedAt = 2000L,
                    payload = com.example.data.models.VaultSecretPayload.AuthenticatorAccount(
                        accountName = "dev@example.test",
                        issuer = "GitHub",
                        secretBase32 = "JBSWY3DPEHPK3PXP",
                        folderName = "Work"
                    )
                )
            )

            val result = repo.mergeItems(incoming, updateIfNewerById = true)
            assertEquals(1, result.addedCount)
            assertEquals(1, result.updatedCount)
            assertEquals(1, result.skippedCount)

            val allAfter = repo.getAllDecryptedItems()
            assertEquals(2, allAfter.size)
            val updatedExisting = allAfter.first { it.id == existingId }
            assertEquals(
                "NewRotatedPassword!2",
                (updatedExisting.payload as com.example.data.models.VaultSecretPayload.PasswordAccount).password
            )
            assertTrue(updatedExisting.isFavorite)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }
}
