package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.backup.BackupPackageManager
import com.example.core.backup.VaultBackupPayload
import com.example.core.biometric.KeystoreBiometricManager
import com.example.core.database.VaultRoomDatabase
import com.example.core.security.VaultSessionManager
import com.example.data.local.VaultPreferencesStore
import com.example.data.models.AccountStatus
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.data.repository.VaultRepositoryImpl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultOrganizationTest {

    @Test
    fun `MIGRATION_2_3 preserves existing rows with default org metadata`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "vault_migration_2_3_test.db"
        context.deleteDatabase(dbName)

        val v2Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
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
                                `deleted_at` INTEGER,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO `vault_items` (
                                `id`, `category`, `title`, `subtitle_index`, `is_favorite`,
                                `encrypted_payload`, `payload_nonce`, `created_at`, `updated_at`, `deleted_at`
                            ) VALUES (
                                'gh-1', 'PASSWORD', 'GitHub', 'dev@proton.me', 1,
                                X'0102', X'0304', 1000, 2000, NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v2Helper.writableDatabase.close()
        v2Helper.close()

        val roomDb = Room.databaseBuilder(context, VaultRoomDatabase::class.java, dbName)
            .addMigrations(VaultRoomDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val row = roomDb.vaultItemDao().getById("gh-1")!!
            assertEquals("GitHub", row.title)
            assertEquals("dev@proton.me", row.subtitleIndex)
            assertEquals("", row.folderName)
            assertEquals("", row.accountStatus)
            assertNull(row.linkedParentId)
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `repository folders status linking circular guard and delete cleanup work cleanly`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = VaultPreferencesStore(context)
        val session = VaultSessionManager()
        val bio = KeystoreBiometricManager(context)
        val repo = VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = session,
            biometricManager = bio,
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() }
        )

        try {
            repo.initializeVault("StrongOrgPass!123".toCharArray())

            val ghId = repo.saveItemWithOrganization(
                id = null,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "GitHub",
                    username = "blackmafia",
                    email = "me@proton.me",
                    password = "VeryStrongPassword!99",
                    websiteUrl = "https://github.com"
                ),
                isFavorite = true,
                folderName = "Proton Mail",
                accountStatus = AccountStatus.MAIN.key,
                linkedParentId = null
            )

            val totpId = repo.saveItem(
                id = null,
                payload = VaultSecretPayload.AuthenticatorAccount(
                    accountName = "me@proton.me",
                    issuer = "GitHub",
                    secretBase32 = "JBSWY3DPEHPK3PXP",
                    folderName = "OldFolder"
                ),
                isFavorite = false
            )

            val recId = repo.saveItem(
                id = null,
                payload = VaultSecretPayload.RecoveryCodes(
                    serviceName = "GitHub Recovery",
                    codes = listOf(RecoveryCodeEntry("AAAA-BBBB", false))
                ),
                isFavorite = false
            )

            // Link 2FA + Recovery into GitHub and sync folder
            val linkedCount = repo.linkItemsToParent(
                childIds = setOf(totpId, recId),
                parentId = ghId,
                syncFolderToParent = true
            )
            assertEquals(2, linkedCount)

            val totpAfterLink = repo.getDecryptedItem(totpId)!!
            assertEquals(ghId, totpAfterLink.linkedParentId)
            assertEquals("Proton Mail", totpAfterLink.folderName)
            assertEquals("Proton Mail", (totpAfterLink.payload as VaultSecretPayload.AuthenticatorAccount).folderName)

            // Self-link is ignored
            assertEquals(0, repo.linkItemsToParent(setOf(ghId), ghId, true))

            // Linking parent under its own child breaks the cycle instead of creating a loop
            assertEquals(1, repo.linkItemsToParent(setOf(ghId), totpId, true))
            assertNull(repo.getDecryptedItem(totpId)!!.linkedParentId)
            assertEquals(totpId, repo.getDecryptedItem(ghId)!!.linkedParentId)

            // Re-link 2FA back under GitHub for rename/delete assertions
            assertEquals(1, repo.linkItemsToParent(setOf(totpId), ghId, true))
            assertNull(repo.getDecryptedItem(ghId)!!.linkedParentId)
            assertEquals(ghId, repo.getDecryptedItem(totpId)!!.linkedParentId)

            // Rename folder updates both column and AuthenticatorAccount payload folderName
            val renamed = repo.renameVaultFolder("Proton Mail", "Main Mail")
            assertEquals(3, renamed)
            val totpAfterRename = repo.getDecryptedItem(totpId)!!
            assertEquals("Main Mail", totpAfterRename.folderName)
            assertEquals("Main Mail", (totpAfterRename.payload as VaultSecretPayload.AuthenticatorAccount).folderName)

            // Update status
            repo.setItemsStatus(setOf(ghId), AccountStatus.LIMITED.key)
            assertEquals("LIMITED", repo.getDecryptedItem(ghId)!!.accountStatus)

            // Permanently deleting parent clears linkedParentId on children (no dangling refs)
            repo.permanentlyDeleteItem(ghId)
            assertNull(repo.getDecryptedItem(totpId)!!.linkedParentId)
            assertNull(repo.getDecryptedItem(recId)!!.linkedParentId)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `backup package preserves org metadata and decodes legacy payloads without new fields`() {
        val items = listOf(
            DecryptedVaultItem(
                id = "p-1",
                category = VaultCategory.PASSWORD,
                title = "Proton Mail",
                subtitle = "user@proton.me",
                isFavorite = true,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "Proton Mail",
                    email = "user@proton.me",
                    password = "SecretPassword!123",
                    websiteUrl = "https://mail.proton.me"
                ),
                folderName = "Proton Mail",
                accountStatus = AccountStatus.MAIN.key,
                linkedParentId = null
            ),
            DecryptedVaultItem(
                id = "r-1",
                category = VaultCategory.RECOVERY_CODES,
                title = "Proton Recovery",
                subtitle = "1 unused",
                isFavorite = false,
                createdAt = 101L,
                updatedAt = 201L,
                payload = VaultSecretPayload.RecoveryCodes(
                    serviceName = "Proton Recovery",
                    codes = listOf(RecoveryCodeEntry("1111-2222", false))
                ),
                folderName = "Proton Mail",
                accountStatus = AccountStatus.ACTIVE.key,
                linkedParentId = "p-1"
            )
        )

        val backupBytes = BackupPackageManager.createEncryptedBackup(
            items = items,
            masterPassword = "BackupMaster!123".toCharArray(),
            kdfMemoryKb = 8192,
            kdfIterations = 1,
            customVaultFolders = setOf("Proton Mail", "Micro-Jobs")
        )

        val preview = BackupPackageManager.decryptAndVerifyBackup(
            rawBytes = backupBytes,
            masterPassword = "BackupMaster!123".toCharArray()
        )
        assertEquals(setOf("Proton Mail", "Micro-Jobs"), preview.customVaultFolders)
        val restoredRec = preview.items.first { it.id == "r-1" }
        assertEquals("Proton Mail", restoredRec.folderName)
        assertEquals(AccountStatus.ACTIVE.key, restoredRec.accountStatus)
        assertEquals("p-1", restoredRec.linkedParentId)

        // Verify legacy backup JSON without folderName/accountStatus/linkedParentId/customVaultFolders still parses
        val legacyJson = """
            {
              "items": [
                {
                  "id": "old-1",
                  "category": "SECURE_NOTE",
                  "isFavorite": false,
                  "createdAt": 1,
                  "updatedAt": 2,
                  "payload": {
                    "type": "com.example.data.models.VaultSecretPayload.SecureNote",
                    "title": "Long Note",
                    "content": "Line 1\nLine 2\nLine 3",
                    "categoryLabel": "Private"
                  }
                }
              ]
            }
        """.trimIndent()
        val decodedLegacy = Json { ignoreUnknownKeys = true }.decodeFromString<VaultBackupPayload>(legacyJson)
        assertEquals(1, decodedLegacy.items.size)
        assertEquals("", decodedLegacy.items.first().folderName)
        assertEquals("", decodedLegacy.items.first().accountStatus)
        assertNull(decodedLegacy.items.first().linkedParentId)
        assertTrue(decodedLegacy.customVaultFolders.isEmpty())
    }

    @Test
    fun `VaultFolderPath handles nested service and account folders cleanly`() {
        val path = com.example.features.vault.VaultFolderPath.normalize("  GitHub / test1@gmail.com  ")
        assertEquals("GitHub/test1@gmail.com", path)
        assertEquals("GitHub", com.example.features.vault.VaultFolderPath.parentOf(path))
        assertEquals("test1@gmail.com", com.example.features.vault.VaultFolderPath.displayName(path))
        assertEquals("GitHub › test1@gmail.com", com.example.features.vault.VaultFolderPath.displayBreadcrumb(path))
        assertEquals("GitHub/test2@gmail.com", com.example.features.vault.VaultFolderPath.join("GitHub", "test2@gmail.com"))
        assertNull(com.example.features.vault.VaultFolderPath.parentOf("GitHub"))

        val expanded = com.example.features.vault.VaultFolderPath.expandWithAncestors(
            listOf("GitHub/test1@gmail.com", "GitHub/test2@gmail.com", "yahoo")
        )
        assertEquals(
            listOf("GitHub", "GitHub/test1@gmail.com", "GitHub/test2@gmail.com", "yahoo"),
            expanded
        )

        val rootChildren = com.example.features.vault.VaultFolderPath.immediateChildrenOf(null, expanded, emptyList())
        assertEquals(listOf("GitHub", "yahoo"), rootChildren)

        val githubChildren = com.example.features.vault.VaultFolderPath.immediateChildrenOf("GitHub", expanded, emptyList())
        assertEquals(listOf("GitHub/test1@gmail.com", "GitHub/test2@gmail.com"), githubChildren)

        assertTrue(com.example.features.vault.VaultFolderPath.isInsideOrEqual("GitHub/test1@gmail.com", "github"))
        assertTrue(!com.example.features.vault.VaultFolderPath.isDirectMatch("GitHub/test1@gmail.com", "GitHub"))
        assertTrue(com.example.features.vault.VaultFolderPath.isDirectMatch("GitHub/test1@gmail.com", "github/test1@gmail.com"))

        assertEquals(
            "DevHub/test1@gmail.com",
            com.example.features.vault.VaultFolderPath.replacePrefix("GitHub/test1@gmail.com", "github", "DevHub")
        )

        val suggested = com.example.features.vault.VaultFolderPath.suggestSubfolderName(
            listOf(
                com.example.data.models.VaultItemSummary("1", VaultCategory.PASSWORD, "GitHub", "alice@proton.me", false, 1L, 1L),
                com.example.data.models.VaultItemSummary("2", VaultCategory.AUTHENTICATOR, "GitHub", "alice@proton.me", false, 1L, 1L),
                com.example.data.models.VaultItemSummary("3", VaultCategory.RECOVERY_CODES, "GitHub Recovery", "8 codes", false, 1L, 1L)
            )
        )
        assertEquals("alice@proton.me", suggested)
    }

    @Test
    fun `scoreItemMatchForFolder ranks matching GitHub and email items above unrelated accounts`() {
        val target = "Github/ariyankhan2837@yahoo.com"
        val ghPasswordUnfiled = com.example.data.models.VaultItemSummary(
            id = "pw-gh", category = VaultCategory.PASSWORD, title = "Github",
            subtitle = "ariyankhan2837@yahoo.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = ""
        )
        val ghTotpInParent = com.example.data.models.VaultItemSummary(
            id = "2fa-gh", category = VaultCategory.AUTHENTICATOR, title = "Github",
            subtitle = "ariyankhan2837@yahoo.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = "Github"
        )
        val ghRecoveryInParent = com.example.data.models.VaultItemSummary(
            id = "rec-gh", category = VaultCategory.RECOVERY_CODES, title = "Github",
            subtitle = "16 unused of 16", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = "Github"
        )
        val unrelatedYahoo = com.example.data.models.VaultItemSummary(
            id = "pw-yahoo", category = VaultCategory.PASSWORD, title = "yahoo",
            subtitle = "justworkingpurpose01@yahoo.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = ""
        )
        val unrelatedAtomic = com.example.data.models.VaultItemSummary(
            id = "pw-atomic", category = VaultCategory.PASSWORD, title = "atomic mail",
            subtitle = "ariyankhan577@atomicmail.io", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = ""
        )
        val unrelatedChatGpt = com.example.data.models.VaultItemSummary(
            id = "2fa-gpt", category = VaultCategory.AUTHENTICATOR, title = "Chatgpt",
            subtitle = "other@gmail.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = "Chatgpt"
        )

        val candidates = listOf(unrelatedAtomic, unrelatedChatGpt, unrelatedYahoo, ghRecoveryInParent, ghTotpInParent, ghPasswordUnfiled)
        val ranked = candidates
            .map { it to com.example.features.vault.VaultFolderPath.scoreItemMatchForFolder(it, target) }
            .sortedByDescending { it.second }

        assertEquals(listOf("2fa-gh", "pw-gh", "rec-gh"), ranked.take(3).map { it.first.id })
        assertTrue(ranked.take(3).all { it.second > 0 })
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreItemMatchForFolder(unrelatedYahoo, target))
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreItemMatchForFolder(unrelatedAtomic, target))
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreItemMatchForFolder(unrelatedChatGpt, target))
    }

    @Test
    fun `scoreParentMatch ranks matching parent account above unrelated mail providers`() {
        val hints = listOf("Github", "ariyankhan2837@yahoo.com", "Github")
        val atomic = com.example.data.models.VaultItemSummary(
            id = "atomic", category = VaultCategory.PASSWORD, title = "atomic mail",
            subtitle = "ariyankhan577@atomicmail.io", isFavorite = false, createdAt = 1L, updatedAt = 1L
        )
        val tuta = com.example.data.models.VaultItemSummary(
            id = "tuta", category = VaultCategory.PASSWORD, title = "tuta mail",
            subtitle = "user@tuta.com", isFavorite = false, createdAt = 1L, updatedAt = 1L
        )
        val proton = com.example.data.models.VaultItemSummary(
            id = "proton", category = VaultCategory.PASSWORD, title = "proton mail",
            subtitle = "user@proton.me", isFavorite = false, createdAt = 1L, updatedAt = 1L
        )
        val yahoo = com.example.data.models.VaultItemSummary(
            id = "yahoo", category = VaultCategory.PASSWORD, title = "yahoo",
            subtitle = "other@yahoo.com", isFavorite = false, createdAt = 1L, updatedAt = 1L
        )
        val ghOther = com.example.data.models.VaultItemSummary(
            id = "gh-other", category = VaultCategory.PASSWORD, title = "Github",
            subtitle = "second@gmail.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = "Github"
        )
        val ghExact = com.example.data.models.VaultItemSummary(
            id = "gh-exact", category = VaultCategory.PASSWORD, title = "Github",
            subtitle = "ariyankhan2837@yahoo.com", isFavorite = false, createdAt = 1L, updatedAt = 1L,
            folderName = "Github/ariyankhan2837@yahoo.com"
        )

        val ranked = listOf(atomic, tuta, proton, yahoo, ghOther, ghExact)
            .map { it to com.example.features.vault.VaultFolderPath.scoreParentMatch(it, hints) }
            .sortedByDescending { it.second }

        assertEquals("gh-exact", ranked[0].first.id)
        assertEquals("gh-other", ranked[1].first.id)
        assertTrue(ranked[0].second > ranked[1].second)
        assertTrue(ranked[1].second > 0)
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreParentMatch(atomic, hints))
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreParentMatch(tuta, hints))
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreParentMatch(proton, hints))
        assertEquals(0, com.example.features.vault.VaultFolderPath.scoreParentMatch(yahoo, hints))
    }

    @Test
    fun `flattenTree keeps email subfolders grouped directly under their parent folder`() {
        val flattened = com.example.features.vault.VaultFolderPath.flattenTree(
            allFolders = listOf(
                "Github-Backup",
                "Github/z@yahoo.com",
                "Github/ariyankhan2837@yahoo.com",
                "Chatgpt/a@gmail.com"
            )
        )
        assertEquals(
            listOf(
                "Chatgpt",
                "Chatgpt/a@gmail.com",
                "Github",
                "Github/ariyankhan2837@yahoo.com",
                "Github/z@yahoo.com",
                "Github-Backup"
            ),
            flattened
        )
    }
}


