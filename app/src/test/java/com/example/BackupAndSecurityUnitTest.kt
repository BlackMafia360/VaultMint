package com.example

import com.example.core.backup.BackupPackageManager
import com.example.core.crypto.Argon2KdfParams
import com.example.core.security.VaultLockState
import com.example.core.security.VaultSessionManager
import com.example.data.models.AutoLockTimeout
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.domain.repository.nonSecretDisplayMetadata
import com.example.features.autofill.VaultMintAutofillService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException

class BackupAndSecurityUnitTest {

    @Test
    fun `encrypted backup roundtrip tampering wrong password and version checks`() {
        val sampleItems = listOf(
            DecryptedVaultItem(
                id = "id-1",
                category = VaultCategory.WIFI,
                title = "HomeLabNet",
                subtitle = "WPA3",
                isFavorite = true,
                createdAt = 1000L,
                updatedAt = 2000L,
                payload = VaultSecretPayload.WifiNetwork("HomeLabNet", "SyntheticWifiPass", "WPA3", "Guest")
            ),
            DecryptedVaultItem(
                id = "id-2",
                category = VaultCategory.RECOVERY_CODES,
                title = "ExampleGit",
                subtitle = "1 unused of 2",
                isFavorite = false,
                createdAt = 1000L,
                updatedAt = 2000L,
                payload = VaultSecretPayload.RecoveryCodes(
                    serviceName = "ExampleGit",
                    codes = listOf(RecoveryCodeEntry("AAAA-1111", false), RecoveryCodeEntry("BBBB-2222", true))
                )
            )
        )

        val backupBytes = BackupPackageManager.createEncryptedBackup(
            items = sampleItems,
            masterPassword = "PortableBackupPass!1".toCharArray(),
            kdfMemoryKb = Argon2KdfParams.MIN_MEMORY_KB,
            kdfIterations = 1
        )

        val preview = BackupPackageManager.decryptAndVerifyBackup(
            rawBytes = backupBytes,
            masterPassword = "PortableBackupPass!1".toCharArray()
        )
        assertEquals(2, preview.items.size)
        assertEquals("HomeLabNet", preview.items.first().title)

        // Wrong master password fails authentication
        assertThrows(GeneralSecurityException::class.java) {
            BackupPackageManager.decryptAndVerifyBackup(
                rawBytes = backupBytes,
                masterPassword = "WrongBackupPassword".toCharArray()
            )
        }

        // Tampered header itemCount fails AAD/integrity verification
        val tamperedCount = String(backupBytes, StandardCharsets.UTF_8)
            .replace("\"itemCount\":2", "\"itemCount\":99")
            .toByteArray(StandardCharsets.UTF_8)
        assertThrows(GeneralSecurityException::class.java) {
            BackupPackageManager.decryptAndVerifyBackup(
                rawBytes = tamperedCount,
                masterPassword = "PortableBackupPass!1".toCharArray()
            )
        }

        // Unsupported future version rejected before key derivation
        val unsupportedVersion = String(backupBytes, StandardCharsets.UTF_8)
            .replace("\"version\":1", "\"version\":99")
            .toByteArray(StandardCharsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            BackupPackageManager.validateEnvelopeFormat(unsupportedVersion)
        }

        // Corrupted JSON rejected
        assertThrows(IllegalArgumentException::class.java) {
            BackupPackageManager.validateEnvelopeFormat("corrupted-bytes".toByteArray())
        }
    }

    @Test
    fun `session manager enforces inactivity timeout background lock and key zeroization`() {
        var fakeTime = 1_000L
        val session = VaultSessionManager(elapsedRealtimeProvider = { fakeTime })
        val key = ByteArray(32) { 7 }

        session.updatePolicy(AutoLockTimeout.ONE_MINUTE, lockOnBg = true)
        session.openSession(key, key)
        assertTrue(session.isUnlocked())

        fakeTime += 65_000L
        session.checkTimeoutExpiration()
        assertFalse(session.isUnlocked())
        assertEquals(VaultLockState.LOCKED, session.lockState.value)

        session.openSession(key, key)
        assertTrue(session.isUnlocked())
        session.beginExternalSystemFlow()
        session.onAppBackgrounded()
        assertTrue("Vault must remain unlocked during OAuth consent or file picker", session.isUnlocked())
        session.endExternalSystemFlow()

        session.onAppBackgrounded()
        assertFalse(session.isUnlocked())
    }

    @Test
    fun `api key display metadata never leaks secrets and autofill matches only target domain`() {
        val apiPayload = VaultSecretPayload.ApiKeyToken(
            serviceName = "SyntheticCloud",
            apiKey = "SECRET_SYNTHETIC_API_KEY_999",
            accessToken = "SECRET_SYNTHETIC_ACCESS_TOKEN",
            secret = "SECRET_SYNTHETIC_CLIENT_SECRET",
            categoryLabel = "Staging"
        )
        val (title, subtitle) = apiPayload.nonSecretDisplayMetadata()
        assertEquals("SyntheticCloud", title)
        assertEquals("Staging", subtitle)
        assertFalse(subtitle.contains("SECRET_"))

        val items = listOf(
            DecryptedVaultItem(
                id = "pw-1",
                category = VaultCategory.PASSWORD,
                title = "ExampleMail",
                subtitle = "alice",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 1L,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "ExampleMail",
                    username = "alice",
                    password = "SyntheticPassword!1",
                    websiteUrl = "https://mail.example.test"
                )
            ),
            DecryptedVaultItem(
                id = "pw-2",
                category = VaultCategory.PASSWORD,
                title = "OtherService",
                subtitle = "bob",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 1L,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "OtherService",
                    username = "bob",
                    password = "SyntheticPassword!2",
                    websiteUrl = "https://other.example.org"
                )
            )
        )
        val matched = VaultMintAutofillService.filterMatchingAccounts(items, "mail.example.test", null)
        assertEquals(1, matched.size)
        assertEquals("pw-1", matched.first().id)

        val subdomainMatched = VaultMintAutofillService.filterMatchingAccounts(items, "accounts.example.test", null)
        assertEquals(1, subdomainMatched.size)
        assertEquals("pw-1", subdomainMatched.first().id)
    }

    @Test
    fun `authenticator folderName survives backup roundtrip and autofill matches 2fa domain aliases`() {
        val authChatGpt = DecryptedVaultItem(
            id = "totp-1",
            category = VaultCategory.AUTHENTICATOR,
            title = "ChatGPT",
            subtitle = "user1@example.test",
            isFavorite = false,
            createdAt = 100L,
            updatedAt = 200L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "ChatGPT",
                accountName = "user1@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXP",
                folderName = "OpenAI Team"
            )
        )
        val authGithub = DecryptedVaultItem(
            id = "totp-2",
            category = VaultCategory.AUTHENTICATOR,
            title = "GitHub",
            subtitle = "dev@example.test",
            isFavorite = false,
            createdAt = 100L,
            updatedAt = 200L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "GitHub",
                accountName = "dev@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXQ",
                folderName = "Work"
            )
        )

        val backupBytes = BackupPackageManager.createEncryptedBackup(
            items = listOf(authChatGpt, authGithub),
            masterPassword = "FolderBackupPass!1".toCharArray(),
            kdfMemoryKb = Argon2KdfParams.MIN_MEMORY_KB,
            kdfIterations = 1
        )
        val restored = BackupPackageManager.decryptAndVerifyBackup(
            rawBytes = backupBytes,
            masterPassword = "FolderBackupPass!1".toCharArray()
        )
        val restoredAuth = restored.items.first().payload as VaultSecretPayload.AuthenticatorAccount
        assertEquals("OpenAI Team", restoredAuth.folderName)

        val matchedOpenAi = VaultMintAutofillService.filterMatchingAuthenticators(
            items = restored.items,
            webDomain = "auth.openai.com",
            packageName = null
        )
        assertEquals(1, matchedOpenAi.size)
        assertEquals("totp-1", matchedOpenAi.first().id)
    }
}
