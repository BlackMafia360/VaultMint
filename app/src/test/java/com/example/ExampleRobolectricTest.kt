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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.features.authenticator.AuthenticatorScreen
import com.example.features.vault.TrashScreen
import com.example.features.vault.VaultListScreen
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
            .addMigrations(VaultRoomDatabase.MIGRATION_1_2, VaultRoomDatabase.MIGRATION_2_3)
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

    @Test
    fun `repository single and batch delete move items to trash and batch restore or purge works`() = runTest {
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
            val id1 = repo.saveItem(
                null,
                com.example.data.models.VaultSecretPayload.PasswordAccount("GitHub", "u1", password = "P1"),
                isFavorite = false
            )
            val id2 = repo.saveItem(
                null,
                com.example.data.models.VaultSecretPayload.PasswordAccount("Gmail", "u2", password = "P2"),
                isFavorite = false
            )
            val id3 = repo.saveItem(
                null,
                com.example.data.models.VaultSecretPayload.AuthenticatorAccount("u3", "OpenAI", "JBSWY3DPEHPK3PXP"),
                isFavorite = false
            )

            assertEquals(3, repo.observeSummaries().first().size)
            assertEquals(0, repo.observeTrashSummaries().first().size)

            repo.deleteItem(id1)
            assertEquals(setOf(id2, id3), repo.observeSummaries().first().map { it.id }.toSet())
            assertEquals(setOf(id1), repo.observeTrashSummaries().first().map { it.id }.toSet())

            val deletedBatchCount = repo.deleteItems(setOf(id2, id3))
            assertEquals(2, deletedBatchCount)
            assertEquals(0, repo.observeSummaries().first().size)
            assertEquals(setOf(id1, id2, id3), repo.observeTrashSummaries().first().map { it.id }.toSet())

            val restoredCount = repo.restoreItems(setOf(id1, id2))
            assertEquals(2, restoredCount)
            assertEquals(setOf(id1, id2), repo.observeSummaries().first().map { it.id }.toSet())
            assertEquals(setOf(id3), repo.observeTrashSummaries().first().map { it.id }.toSet())

            val purgedCount = repo.permanentlyDeleteItems(setOf(id3))
            assertEquals(1, purgedCount)
            assertEquals(0, repo.observeTrashSummaries().first().size)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `vault list select all and move to trash invokes batch delete callback`() {
        val sampleItems = (1..5).map { idx ->
            VaultItemSummary(
                id = "vault-$idx",
                category = VaultCategory.PASSWORD,
                title = "Service $idx",
                subtitle = "user$idx@example.com",
                isFavorite = false,
                createdAt = 100L,
                updatedAt = 200L
            )
        }
        var deletedIds: Set<String>? = null

        composeTestRule.setContent {
            VaultMintTheme {
                VaultListScreen(
                    items = sampleItems,
                    searchQuery = "",
                    selectedCategory = null,
                    favoritesOnly = false,
                    trashCount = 0,
                    onSearchChange = {},
                    onSelectCategory = {},
                    onToggleFavoritesOnly = {},
                    onToggleItemFavorite = { _, _ -> },
                    onDeleteItems = { deletedIds = it },
                    onOpenItem = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("vault_select_mode_button").performClick()
        composeTestRule.onNodeWithTag("vault_select_all_button").performClick()
        composeTestRule.onNodeWithTag("vault_delete_selected_button").performClick()
        composeTestRule.onNodeWithTag("confirm_vault_batch_delete").performClick()

        assertEquals(sampleItems.map { it.id }.toSet(), deletedIds)
    }

    @Test
    fun `authenticator select all and delete moves selected keys to trash`() {
        val sampleAccounts = (1..4).map { idx ->
            CachedAuthenticatorAccount(
                id = "auth-$idx",
                title = "Service $idx",
                accountName = "user$idx@example.com",
                issuer = "Service $idx",
                isFavorite = false,
                secretBase32 = "JBSWY3DPEHPK3PXP",
                algorithm = TotpAlgorithm.SHA1,
                digits = 6,
                periodSeconds = 30
            )
        }
        var deletedIds: Set<String>? = null

        composeTestRule.setContent {
            VaultMintTheme {
                AuthenticatorScreen(
                    accounts = sampleAccounts,
                    folders = emptyList(),
                    trashCount = 1,
                    onScanQr = {},
                    onAddManualAccount = {},
                    onAddFromUri = { _, _ -> },
                    onDeleteAccounts = { deletedIds = it },
                    onCopyCode = { _, _ -> },
                    onOpenAccount = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("auth_select_mode_button").performClick()
        composeTestRule.onNodeWithText("All").performClick()
        composeTestRule.onNodeWithTag("auth_delete_selected_button").performClick()
        composeTestRule.onNodeWithTag("confirm_auth_batch_delete").performClick()

        assertEquals(sampleAccounts.map { it.id }.toSet(), deletedIds)
    }

    @Test
    fun `trash screen supports select all batch restore and restore all`() {
        val trashed = (1..3).map { idx ->
            VaultItemSummary(
                id = "trash-$idx",
                category = VaultCategory.PASSWORD,
                title = "Deleted $idx",
                subtitle = "user$idx@test",
                isFavorite = false,
                createdAt = 100L,
                updatedAt = 200L,
                deletedAt = 300L
            )
        }
        var restoredIds: Set<String>? = null

        composeTestRule.setContent {
            VaultMintTheme {
                TrashScreen(
                    trashItems = trashed,
                    onRestore = {},
                    onRestoreItems = { restoredIds = it },
                    onPermanentlyDelete = {},
                    onPermanentlyDeleteItems = {},
                    onEmptyTrash = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("trash_select_mode_button").performClick()
        composeTestRule.onNodeWithTag("trash_select_all_button").performClick()
        composeTestRule.onNodeWithTag("trash_restore_selected_button").performClick()

        assertEquals(trashed.map { it.id }.toSet(), restoredIds)

        restoredIds = null
        composeTestRule.onNodeWithTag("restore_all_trash_button").performClick()
        composeTestRule.onNodeWithTag("confirm_restore_all_trash").performClick()
        assertEquals(trashed.map { it.id }.toSet(), restoredIds)
    }

    @Test
    fun `csv import error dialog renders reason and supports choose another or dismiss`() {
        var retried = false
        var dismissed = false

        composeTestRule.setContent {
            VaultMintTheme {
                com.example.ui.components.CsvImportErrorDialog(
                    sourceLabel = "contacts.csv",
                    errorMessage = "Unrecognized CSV columns.",
                    onDismiss = { dismissed = true },
                    onTryAgain = { retried = true }
                )
            }
        }

        composeTestRule.onNodeWithText("File: contacts.csv").assertExists()
        composeTestRule.onNodeWithText("Unrecognized CSV columns.").assertExists()
        composeTestRule.onNodeWithTag("retry_csv_import_button").performClick()
        assertTrue(retried)

        composeTestRule.onNodeWithTag("dismiss_csv_error_button").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `repository unlock throttling backs off persists resists clock rollback and resets on success`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val session = com.example.core.security.VaultSessionManager()
        val bio = com.example.core.biometric.KeystoreBiometricManager(context)
        var fakeElapsed = 10_000L
        var fakeWall = 1_700_000_000_000L

        val repo = com.example.data.repository.VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() },
            elapsedRealtimeProvider = { fakeElapsed },
            wallTimeProvider = { fakeWall }
        )

        try {
            repo.initializeVault("Correct-Master-Pass-12".toCharArray())
            repo.lockVault()

            // First 3 wrong attempts: no lockout yet
            repeat(3) {
                assertFalse(repo.unlockWithMasterPassword("WrongPassword!".toCharArray()))
                assertEquals(0L, repo.getRemainingUnlockLockoutMillis())
            }

            // 4th wrong attempt triggers 5s lockout
            assertFalse(repo.unlockWithMasterPassword("WrongPassword!".toCharArray()))
            assertEquals(5_000L, repo.getRemainingUnlockLockoutMillis())

            // Even the RIGHT password must fail while locked out
            assertFalse(repo.unlockWithMasterPassword("Correct-Master-Pass-12".toCharArray()))

            // Backward wall-clock jump does NOT bypass lockout
            fakeWall -= 3_600_000L
            assertTrue(repo.getRemainingUnlockLockoutMillis() > 0L)
            assertFalse(repo.unlockWithMasterPassword("Correct-Master-Pass-12".toCharArray()))

            // Advance monotonic + wall clock past lockout window
            fakeElapsed += 6_000L
            fakeWall += 3_610_000L
            assertEquals(0L, repo.getRemainingUnlockLockoutMillis())

            // Right password now succeeds and resets failed-attempt counter
            assertTrue(repo.unlockWithMasterPassword("Correct-Master-Pass-12".toCharArray()))
            assertEquals(0L, repo.getRemainingUnlockLockoutMillis())

            // Subsequent single failure starts fresh from 1 (no immediate lockout)
            assertFalse(repo.verifyMasterPassword("WrongPassword!".toCharArray()))
            assertEquals(0L, repo.getRemainingUnlockLockoutMillis())
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `clipboard security manager copies sensitive data and clears when generation matches`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = com.example.core.security.ClipboardSecurityManager(context)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        manager.copySensitive("Secret", "MySecretValue123", clearAfterSeconds = 0)
        assertEquals("MySecretValue123", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Stale generation does not clear current secret
        manager.clearIfUnchanged(expectedSecret = "MySecretValue123", expectedGeneration = 999999L)
        assertEquals("MySecretValue123", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Clearing with null generation & matching/background state clears clipboard cleanly
        manager.clearIfUnchanged(expectedSecret = "MySecretValue123", expectedGeneration = null)
        val remainingText = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        assertEquals("", remainingText)
    }

    @Test
    fun `manifest declares browser queries and main launcher intent without query all packages`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requestedPerms = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        ).requestedPermissions?.toSet().orEmpty()
        assertFalse(
            "QUERY_ALL_PACKAGES must never be declared",
            requestedPerms.contains("android.permission.QUERY_ALL_PACKAGES")
        )

        val manifestFile = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() }
        assertTrue("Expected AndroidManifest.xml to exist", manifestFile != null)

        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val queriesNodes = doc.getElementsByTagName("queries")
        assertTrue("Manifest must contain a <queries> element", queriesNodes.length > 0)

        val queriedPackages = mutableSetOf<String>()
        var hasMainLauncherIntent = false
        for (qIdx in 0 until queriesNodes.length) {
            val children = queriesNodes.item(qIdx).childNodes
            for (cIdx in 0 until children.length) {
                val child = children.item(cIdx)
                if (child.nodeName == "package") {
                    val pkgName = (child as org.w3c.dom.Element).getAttributeNS(androidNs, "name")
                        .ifBlank { child.getAttribute("android:name") }
                    if (pkgName.isNotBlank()) queriedPackages += pkgName
                } else if (child.nodeName == "intent") {
                    val intentEl = child as org.w3c.dom.Element
                    val actions = intentEl.getElementsByTagName("action")
                    val categories = intentEl.getElementsByTagName("category")
                    val hasMain = (0 until actions.length).any { idx ->
                        val el = actions.item(idx) as org.w3c.dom.Element
                        (el.getAttributeNS(androidNs, "name").ifBlank { el.getAttribute("android:name") }) ==
                            android.content.Intent.ACTION_MAIN
                    }
                    val hasLauncher = (0 until categories.length).any { idx ->
                        val el = categories.item(idx) as org.w3c.dom.Element
                        (el.getAttributeNS(androidNs, "name").ifBlank { el.getAttribute("android:name") }) ==
                            android.content.Intent.CATEGORY_LAUNCHER
                    }
                    if (hasMain && hasLauncher) {
                        hasMainLauncherIntent = true
                    }
                }
            }
        }

        val missingBrowsers = com.example.features.autofill.BrowserTrustAllowlist.KNOWN_BROWSER_PACKAGES - queriedPackages
        assertTrue("Manifest <queries> missing browser packages: $missingBrowsers", missingBrowsers.isEmpty())
        assertTrue("Manifest <queries> must include MAIN/LAUNCHER intent for native app certificates", hasMainLauncherIntent)
    }

    @Test
    fun `autofill auth result wraps dataset in FillResponse for locked vault and returns Dataset for picker`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val autofillId = android.widget.EditText(context).autofillId!!
        val presentation = android.widget.RemoteViews(context.packageName, android.R.layout.simple_list_item_1)
        val dataset = android.service.autofill.Dataset.Builder()
            .setValue(autofillId, android.view.autofill.AutofillValue.forText("alice"), presentation)
            .build()

        val lockedIntent = com.example.features.autofill.AutofillAuthActivity.buildAuthenticationResultIntent(
            dataset = dataset,
            returnFillResponse = true
        )
        val lockedResult = lockedIntent.getParcelableExtra(
            android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT,
            android.os.Parcelable::class.java
        )
        assertTrue(
            "Locked-vault auth must return FillResponse in EXTRA_AUTHENTICATION_RESULT",
            lockedResult is android.service.autofill.FillResponse
        )

        val pickerIntent = com.example.features.autofill.AutofillAuthActivity.buildAuthenticationResultIntent(
            dataset = dataset,
            returnFillResponse = false
        )
        val pickerResult = pickerIntent.getParcelableExtra(
            android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT,
            android.os.Parcelable::class.java
        )
        assertTrue(
            "Dataset-level picker must return Dataset in EXTRA_AUTHENTICATION_RESULT",
            pickerResult is android.service.autofill.Dataset
        )
    }

    @Test
    fun `official eff large wordlist asset loads all 7776 words`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val count = com.example.features.generator.PasswordGenerator.loadEffWordListFromAssets(context)
        assertEquals(7776, count)
        assertEquals(7776, com.example.features.generator.PasswordGenerator.activeWordList().size)

        val strength = com.example.features.generator.PasswordGenerator.estimatePassphraseStrength(
            com.example.features.generator.PassphraseOptions(wordCount = 6)
        )
        assertTrue("6 words from 7776-word EFF list must exceed 77 bits", strength.entropyBits >= 77.0)
    }

    @Test
    fun `autofill keeps search picker when matches exist and uses distinct request codes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val usernameId = android.widget.EditText(context).autofillId!!
        val passwordId = android.widget.EditText(context).autofillId!!
        val otpId = android.widget.EditText(context).autofillId!!

        val requestCodes = setOf(
            com.example.features.autofill.VaultMintAutofillService.REQUEST_CODE_LOCKED_AUTH,
            com.example.features.autofill.VaultMintAutofillService.REQUEST_CODE_PICKER_PASSWORD,
            com.example.features.autofill.VaultMintAutofillService.REQUEST_CODE_PICKER_OTP
        )
        assertEquals(3, requestCodes.size)

        val matchedItem = com.example.data.models.DecryptedVaultItem(
            id = "pw-match",
            category = VaultCategory.PASSWORD,
            title = "PayPal",
            subtitle = "alice@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                serviceName = "PayPal",
                username = "alice@example.test",
                password = "SecretPassword!1",
                websiteUrl = "https://paypal.com"
            )
        )
        val otpItem = com.example.data.models.DecryptedVaultItem(
            id = "otp-match",
            category = VaultCategory.AUTHENTICATOR,
            title = "PayPal",
            subtitle = "alice@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = com.example.data.models.VaultSecretPayload.AuthenticatorAccount(
                accountName = "alice@example.test",
                issuer = "PayPal",
                secretBase32 = "JBSWY3DPEHPK3PXP"
            )
        )

        val plan = com.example.features.autofill.VaultMintAutofillService.computeUnlockedFillPlan(
            allItems = listOf(matchedItem, otpItem),
            fields = com.example.features.autofill.ParsedAutofillFields(
                usernameId = usernameId,
                passwordId = passwordId,
                otpId = otpId,
                webDomain = "paypal.com",
                packageName = "com.android.chrome"
            ),
            trustedWebDomain = "paypal.com",
            callingCertSha256 = null
        )

        assertEquals(listOf("pw-match"), plan.matchedAccounts.map { it.id })
        assertEquals(passwordId, plan.passwordPickerTargetId)
        assertEquals(listOf("otp-match"), plan.matchedAuthenticators.map { it.id })
        assertTrue(plan.includeOtpPicker)
        assertFalse(plan.passwordPickerRequestCode == plan.otpPickerRequestCode)
    }

    @Test
    fun `preferences store persists and removes native app and confirmed website bindings`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val cert = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        prefs.addLinkedAppBinding("item-app-1", "com.paypal.app", cert)
        val afterAddApp = prefs.getLinkedAppBindings()
        assertEquals(setOf("com.paypal.app|$cert"), afterAddApp["item-app-1"])

        prefs.removeLinkedAppBinding("item-app-1", "com.paypal.app|$cert")
        assertFalse(prefs.getLinkedAppBindings().containsKey("item-app-1"))

        prefs.addLinkedWebBinding("item-totp-1", "https://portal.vendor.xyz".removePrefix("https://"))
        assertEquals(setOf("portal.vendor.xyz"), prefs.getLinkedWebBindings()["item-totp-1"])

        prefs.removeLinkedWebBinding("item-totp-1", "portal.vendor.xyz")
        assertFalse(prefs.getLinkedWebBindings().containsKey("item-totp-1"))
    }

    @Test
    fun `linked autofill screen displays native app and confirmed web links and removes them on click`() {
        val cert = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val bindingKey = "com.paypal.android.p2pmobile|$cert"
        val items = listOf(
            VaultItemSummary(
                id = "item-1",
                category = VaultCategory.PASSWORD,
                title = "PayPal Personal",
                subtitle = "alice@example.test",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 2L
            ),
            VaultItemSummary(
                id = "item-2",
                category = VaultCategory.AUTHENTICATOR,
                title = "Vendor Portal",
                subtitle = "ops@example.test",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 2L
            )
        )
        var removedApp: Pair<String, String>? = null
        var removedWeb: Pair<String, String>? = null

        composeTestRule.setContent {
            VaultMintTheme {
                com.example.features.autofill.LinkedAutofillScreen(
                    vaultItems = items,
                    linkedAppBindings = mapOf("item-1" to setOf(bindingKey)),
                    linkedWebBindings = mapOf("item-2" to setOf("portal.vendor.xyz")),
                    onRemoveAppBinding = { itemId, key -> removedApp = itemId to key },
                    onRemoveWebBinding = { itemId, host -> removedWeb = itemId to host },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithText("com.paypal.android.p2pmobile").assertExists()
        composeTestRule.onNodeWithText("portal.vendor.xyz").assertExists()

        composeTestRule.onNodeWithTag("remove_native_link_item-1_com.paypal.android.p2pmobile").performClick()
        assertEquals("item-1" to bindingKey, removedApp)

        composeTestRule.onNodeWithTag("remove_web_link_item-2_portal.vendor.xyz").performClick()
        assertEquals("item-2" to "portal.vendor.xyz", removedWeb)
    }

    @Test
    fun `repository initializeVaultWithItems sets backup master password and restores items atomically`() = runTest {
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

        val backedUpItems = listOf(
            com.example.data.models.DecryptedVaultItem(
                id = "restored-pw-1",
                category = VaultCategory.PASSWORD,
                title = "PayPal",
                subtitle = "alice@example.test",
                isFavorite = true,
                createdAt = 1000L,
                updatedAt = 2000L,
                payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                    serviceName = "PayPal",
                    username = "alice@example.test",
                    password = "RestoredPassword!1",
                    websiteUrl = "https://paypal.com"
                )
            ),
            com.example.data.models.DecryptedVaultItem(
                id = "restored-totp-1",
                category = VaultCategory.AUTHENTICATOR,
                title = "GitHub",
                subtitle = "dev@example.test",
                isFavorite = false,
                createdAt = 1500L,
                updatedAt = 2500L,
                payload = com.example.data.models.VaultSecretPayload.AuthenticatorAccount(
                    accountName = "dev@example.test",
                    issuer = "GitHub",
                    secretBase32 = "JBSWY3DPEHPK3PXP",
                    folderName = "Work"
                )
            )
        )

        try {
            repo.initializeVaultWithItems("OldBackupPass!2026".toCharArray(), backedUpItems)
            assertTrue(repo.isVaultInitialized())
            assertEquals(2, repo.getAllDecryptedItems().size)

            repo.lockVault()
            assertFalse(repo.unlockWithMasterPassword("WrongPass!123".toCharArray()))
            assertTrue(repo.unlockWithMasterPassword("OldBackupPass!2026".toCharArray()))
            assertEquals(setOf("restored-pw-1", "restored-totp-1"), repo.getAllDecryptedItems().map { it.id }.toSet())

            assertTrue(repo.changeMasterPassword("OldBackupPass!2026".toCharArray(), "NewUnifiedPass!2026".toCharArray()))
            repo.lockVault()
            assertFalse(repo.unlockWithMasterPassword("OldBackupPass!2026".toCharArray()))
            assertTrue(repo.unlockWithMasterPassword("NewUnifiedPass!2026".toCharArray()))
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `onboarding setup screen offers drive and file restore and confirms verified backup`() {
        var driveRestoreClicked = false
        var confirmRestoreClicked = false
        val preview = com.example.core.backup.ParsedBackupPreview(
            backupId = "backup-1",
            createdAtMillis = 1_700_000_000_000L,
            items = listOf(
                com.example.data.models.DecryptedVaultItem(
                    id = "item-1",
                    category = VaultCategory.PASSWORD,
                    title = "Example",
                    subtitle = "alice",
                    isFavorite = false,
                    createdAt = 1L,
                    updatedAt = 2L,
                    payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                        serviceName = "Example",
                        username = "alice",
                        password = "Pass!123"
                    )
                )
            )
        )
        val pendingState = androidx.compose.runtime.mutableStateOf<PendingRestoreState?>(null)

        composeTestRule.setContent {
            VaultMintTheme {
                com.example.features.lock.OnboardingSetupScreen(
                    isBusy = false,
                    errorMessage = null,
                    pendingRestore = pendingState.value,
                    onCreateVault = { _, _ -> },
                    onRestoreLatestDriveBackup = { _, _ -> driveRestoreClicked = true },
                    onConfirmOnboardingRestore = { confirmRestoreClicked = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("onboarding_restore_drive_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("onboarding_restore_file_button").performScrollTo().assertExists()
        assertTrue(driveRestoreClicked)

        pendingState.value = PendingRestoreState(
            sourceLabel = "Google Drive Backup",
            rawBytes = byteArrayOf(1, 2, 3),
            preview = preview
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_onboarding_restore_button").performClick()
        assertTrue(confirmRestoreClicked)
    }

    @Test
    fun `csv import merges parsed categories into repository and updates observeSummaries live`() = runTest {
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
            repo.initializeVault("CsvTest-Master-Pass!12".toCharArray())
            val csv = """
                name,url,username,password,totp,note,folder
                GitHub,https://github.com,octocat,GitSecret!99,JBSWY3DPEHPK3PXP,Work repo,Work
                Bank,https://bank.example,alice@bank.test,BankPass!88,,Checking,Finance
            """.trimIndent()

            val preview = com.example.core.backup.CsvVaultImporter.parseCsv(csv, nowMillis = 20_000L)
            val result = repo.mergeItems(preview.items, updateIfNewerById = false)
            assertEquals(3, result.addedCount)

            val summaries = repo.observeSummaries().first { it.size == 3 }
            assertEquals(2, summaries.count { it.category == VaultCategory.PASSWORD })
            assertEquals(1, summaries.count { it.category == VaultCategory.AUTHENTICATOR })
            assertTrue(summaries.any { it.title == "GitHub" && it.category == VaultCategory.PASSWORD })
            assertTrue(summaries.any { it.title == "GitHub" && it.category == VaultCategory.AUTHENTICATOR })
            assertTrue(summaries.any { it.title == "Bank" && it.category == VaultCategory.PASSWORD })
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `csv import confirmation dialog displays target locations for every imported category`() {
        val preview = com.example.core.backup.CsvVaultImporter.parseCsv(
            """
            type,name,url,username,password,totp,notes,ssid
            login,GitHub,https://github.com,octo,Pass!123,JBSWY3DPEHPK3PXP,,
            note,Recovery Note,,,,,Backup note,
            wifi,Home,,,,,,"MySSID"
            """.trimIndent()
        )
        var confirmed = false

        composeTestRule.setContent {
            VaultMintTheme {
                com.example.ui.components.CsvImportConfirmationDialog(
                    sourceLabel = "export.csv",
                    preview = preview,
                    onDismiss = {},
                    onConfirmImport = { confirmed = true }
                )
            }
        }

        composeTestRule.onNodeWithText("• 1 Password account(s) → Vault → Passwords").assertExists()
        composeTestRule.onNodeWithText("• 1 2FA Authenticator key(s) → Authenticator tab").assertExists()
        composeTestRule.onNodeWithText("• 1 Secure note(s) → Vault → Notes").assertExists()
        composeTestRule.onNodeWithText("• 1 Wi-Fi network(s) → Vault → Wi-Fi").assertExists()
        composeTestRule.onNodeWithTag("confirm_csv_import_button").performClick()
        assertTrue(confirmed)
    }

    @Test
    fun `settings screen shows active badge and opens autofill setup dialog instead of no-op when already enabled`() {
        val app = ApplicationProvider.getApplicationContext<VaultMintApplication>()

        composeTestRule.setContent {
            VaultMintTheme {
                com.example.features.settings.SettingsScreen(
                    container = app.container,
                    prefs = com.example.data.local.AppSecurityPreferences(),
                    biometricCapability = com.example.core.biometric.BiometricCapability.HARDWARE_UNAVAILABLE,
                    backupStatus = com.example.data.models.VaultBackupStatus(),
                    driveHistory = emptyList(),
                    pendingRestore = null,
                    onSetThemeMode = {},
                    onSetAutoLock = {},
                    onSetLockOnBackground = {},
                    onSetRequireReauth = {},
                    onSetClipboardTimeout = {},
                    onEnableBiometricCipher = {},
                    onDisableBiometric = {},
                    onChangeMasterPassword = { _, _, _, _ -> },
                    onExportBackupToUri = { _, _ -> },
                    onPrepareRestoreFromUri = {},
                    onDecryptPendingRestore = {},
                    onConfirmPendingRestore = {},
                    onCancelPendingRestore = {},
                    onBeginExternalFlow = {},
                    onEndExternalFlow = {},
                    onRequestDriveAuth = { com.example.core.backup.DriveAuthOutcome.Failed("unused") },
                    onDriveConsentResult = {},
                    onDriveConnectedDirect = {},
                    onDisconnectDrive = {},
                    onUploadDriveBackup = { _, _, _ -> },
                    onRestoreLatestDriveBackup = { _, _ -> },
                    onRefreshDriveHistory = {},
                    onDownloadDriveBackup = { _, _, _, _ -> },
                    autofillEnabledOverride = true,
                    onShowMessage = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_lazy_list").performScrollToKey("autofill")
        composeTestRule.onNodeWithTag("configure_autofill_button").performScrollTo()
        composeTestRule.onNodeWithTag("autofill_active_badge").assertExists()
        composeTestRule.onNodeWithText("Autofill Status & Setup Guide").assertExists()

        composeTestRule.onNodeWithTag("configure_autofill_button").performClick()
        composeTestRule.onNodeWithTag("autofill_active_dialog").assertExists()
        composeTestRule.onNodeWithText("VaultMint Autofill is Active").assertExists()

        composeTestRule.onNodeWithTag("autofill_dialog_trust_browsers_button").performClick()
        composeTestRule.onNodeWithText("Trusted Browsers for Autofill").assertExists()
    }

    @Test
    fun `repository keeps sqlcipher dbKey non-zeroed across restore csv merge and unlock until lockVault`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val session = com.example.core.security.VaultSessionManager()
        val bio = com.example.core.biometric.KeystoreBiometricManager(context)
        val capturedDbKeys = mutableListOf<ByteArray>()

        val repo = com.example.data.repository.VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { dbKey ->
                capturedDbKeys.add(dbKey)
                FrameworkSQLiteOpenHelperFactory()
            }
        )

        val restoredItem = com.example.data.models.DecryptedVaultItem(
            id = "restored-1",
            category = VaultCategory.PASSWORD,
            title = "Cutly",
            subtitle = "owner@cutly.test",
            isFavorite = true,
            createdAt = 1_000L,
            updatedAt = 2_000L,
            payload = com.example.data.models.VaultSecretPayload.PasswordAccount(
                serviceName = "Cutly",
                email = "owner@cutly.test",
                password = "CutlyPassword!99",
                websiteUrl = "https://cutly.test"
            )
        )

        try {
            repo.initializeVaultWithItems("MasterPass!Offline1".toCharArray(), listOf(restoredItem))
            assertEquals(1, capturedDbKeys.size)
            val initKeyRef = capturedDbKeys.last()
            assertTrue(
                "Active SQLCipher dbKey must stay non-zeroed while vault is unlocked after restore",
                initKeyRef.any { it != 0.toByte() }
            )

            // Import Chrome CSV into restored vault -> restored items + CSV items must both stay visible
            val chromeCsv = "name,url,username,password,note\n" +
                "GitHub,https://github.com,dev@example.test,GitPass!2026,Imported account\n"
            val csvPreview = com.example.core.backup.CsvVaultImporter.parseCsv(chromeCsv, nowMillis = 10_000L)
            val mergeResult = repo.mergeItems(csvPreview.items, updateIfNewerById = false)
            assertEquals(1, mergeResult.addedCount)

            assertTrue(
                "Active SQLCipher dbKey must stay non-zeroed across CSV merge",
                initKeyRef.any { it != 0.toByte() }
            )

            val combinedSummaries = repo.observeSummaries().first { it.size == 2 }
            assertEquals(setOf("Cutly", "GitHub"), combinedSummaries.map { it.title }.toSet())

            // Lock vault -> dbKey used during open session MUST now be zeroized
            repo.lockVault()
            assertTrue(
                "SQLCipher dbKey must be zeroized on lockVault()",
                initKeyRef.all { it == 0.toByte() }
            )
            assertEquals(0, repo.observeSummaries().first().size)

            // Completely offline re-unlock -> new dbKey stays non-zeroed and ALL items (restored + CSV) return
            assertTrue(repo.unlockWithMasterPassword("MasterPass!Offline1".toCharArray()))
            assertEquals(2, capturedDbKeys.size)
            val unlockedKeyRef = capturedDbKeys.last()
            assertTrue(
                "Re-unlocked SQLCipher dbKey must remain non-zeroed while session is active",
                unlockedKeyRef.any { it != 0.toByte() }
            )

            val afterOfflineUnlock = repo.observeSummaries().first { it.size == 2 }
            assertEquals(setOf("Cutly", "GitHub"), afterOfflineUnlock.map { it.title }.toSet())
            val decryptedAfterUnlock = repo.getAllDecryptedItems()
            assertEquals(2, decryptedAfterUnlock.size)

            repo.lockVault()
            assertTrue(unlockedKeyRef.all { it == 0.toByte() })
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `preferences store batch trusts valid browser certs and ignores invalid bindings`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.local.VaultPreferencesStore(context)
        val chromeCert = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val firefoxCert = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"

        prefs.setTrustedBrowserCertsBatch(
            bindings = listOf(
                "com.android.chrome" to chromeCert,
                "org.mozilla.firefox" to firefoxCert,
                "com.invalid.short" to "1234",
                "" to chromeCert
            ),
            trusted = true
        )

        val stored = prefs.getTrustedBrowserCerts()
        assertTrue(stored.contains("com.android.chrome|${chromeCert.lowercase()}"))
        assertTrue(stored.contains("org.mozilla.firefox|${firefoxCert.lowercase()}"))
        assertFalse(stored.any { it.startsWith("com.invalid.short") })

        prefs.setTrustedBrowserCertsBatch(
            bindings = listOf("com.android.chrome" to chromeCert),
            trusted = false
        )
        val afterRemove = prefs.getTrustedBrowserCerts()
        assertFalse(afterRemove.contains("com.android.chrome|${chromeCert.lowercase()}"))
        assertTrue(afterRemove.contains("org.mozilla.firefox|${firefoxCert.lowercase()}"))
    }
}

