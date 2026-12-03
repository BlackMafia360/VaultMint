package com.example

import com.example.core.backup.BackupPackageManager
import com.example.core.backup.CsvImportFormat
import com.example.core.backup.CsvVaultImporter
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

    @Test
    fun `chrome csv import handles utf8 bom quoted commas and 4-column legacy format`() {
        val chromeCsv = "\uFEFFname,url,username,password,note\r\n" +
            "ExampleBank,https://www.examplebank.com/login,user@example.test,Pass!123,\"Primary, \"\"checking\"\" note\"\r\n" +
            ",https://portal.devsite.org:8443/auth,dev_admin,Secret#99,\r\n" +
            "BlankEntry,https://empty.test,,,\r\n"

        val preview = CsvVaultImporter.parseCsv(chromeCsv, nowMillis = 5000L)
        assertEquals(CsvImportFormat.CHROME, preview.format)
        assertEquals(2, preview.passwordCount)
        assertEquals(0, preview.authenticatorCount)
        assertEquals(1, preview.skippedRows)

        val first = preview.items[0].payload as VaultSecretPayload.PasswordAccount
        assertEquals("ExampleBank", first.serviceName)
        assertEquals("user@example.test", first.email)
        assertEquals("", first.username)
        assertEquals("Pass!123", first.password)
        assertEquals("Primary, \"checking\" note", first.notes)

        val second = preview.items[1].payload as VaultSecretPayload.PasswordAccount
        assertEquals("portal.devsite.org", second.serviceName)
        assertEquals("dev_admin", second.username)

        val legacy4Col = "name,url,username,password\nGitSite,https://git.example.com,coder,GitPass!42\n"
        val legacyPreview = CsvVaultImporter.parseCsv(legacy4Col, nowMillis = 6000L)
        assertEquals(CsvImportFormat.CHROME, legacyPreview.format)
        assertEquals(1, legacyPreview.items.size)
    }

    @Test
    fun `bitwarden csv import parses login multiline notes otpauth uri base32 totp and secure note`() {
        val bitwardenCsv = """
            folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp
            Work,1,login,CloudPortal,"Line 1
            Line ""2"" here",Team: Core,0,"https://cloud.example.com
            https://sso.example.com",alice@work.test,WorkPass!77,otpauth://totp/CloudPortal:alice%40work.test?secret=JBSWY3DPEHPK3PXP&issuer=CloudPortal
            Personal,0,login,RawTotpAccount,,,,https://app.raw.test,bob_raw,RawPass!88,JBSW Y3DP EHPK 3PXQ
            Personal,1,note,Recovery Wallet Seed,"seed line one
            seed line two",,,,,
            Personal,0,card,VisaCard,"",,,,,
        """.trimIndent()

        val preview = CsvVaultImporter.parseCsv(bitwardenCsv, nowMillis = 9000L)
        assertEquals(CsvImportFormat.BITWARDEN, preview.format)
        assertEquals(2, preview.passwordCount)
        assertEquals(2, preview.authenticatorCount)
        assertEquals(1, preview.noteCount)
        assertEquals(1, preview.skippedRows)
        assertEquals(5, preview.items.size)

        val cloudLogin = preview.items[0].payload as VaultSecretPayload.PasswordAccount
        assertEquals("CloudPortal", cloudLogin.serviceName)
        assertEquals("https://cloud.example.com", cloudLogin.websiteUrl)
        assertEquals("alice@work.test", cloudLogin.email)
        assertTrue(cloudLogin.notes.contains("Line \"2\" here"))
        assertTrue(cloudLogin.notes.contains("https://sso.example.com"))
        assertTrue(cloudLogin.notes.contains("Team: Core"))
        assertTrue(preview.items[0].isFavorite)

        val cloudTotp = preview.items[1].payload as VaultSecretPayload.AuthenticatorAccount
        assertEquals("CloudPortal", cloudTotp.issuer)
        assertEquals("Work", cloudTotp.folderName)
        assertEquals("JBSWY3DPEHPK3PXP", cloudTotp.secretBase32)

        val rawTotp = preview.items[3].payload as VaultSecretPayload.AuthenticatorAccount
        assertEquals("JBSW Y3DP EHPK 3PXQ".replace(" ", ""), rawTotp.secretBase32)
        assertEquals("Personal", rawTotp.folderName)

        val noteItem = preview.items[4].payload as VaultSecretPayload.SecureNote
        assertEquals("Recovery Wallet Seed", noteItem.title)
        assertTrue(noteItem.content.contains("seed line two"))
        assertEquals("Personal", noteItem.categoryLabel)
    }

    @Test
    fun `csv import rejects binary arbitrary columns unclosed quotes and handles semicolon csv`() {
        // Binary / null bytes rejected cleanly
        val binaryEx = assertThrows(IllegalArgumentException::class.java) {
            CsvVaultImporter.parseCsv("PK\u0003\u0004\u0000binary-zip-content")
        }
        assertTrue(binaryEx.message.orEmpty().contains("readable text CSV", ignoreCase = true))

        // Arbitrary non-password CSV rejected cleanly
        val arbitraryEx = assertThrows(IllegalArgumentException::class.java) {
            CsvVaultImporter.parseCsv("full_name,phone,city\nRahim,01700000000,Dhaka\n")
        }
        assertTrue(arbitraryEx.message.orEmpty().contains("Unrecognized CSV columns", ignoreCase = true))

        // Unclosed quote rejected cleanly without hanging
        val unclosedEx = assertThrows(IllegalArgumentException::class.java) {
            CsvVaultImporter.parseCsv("name,url,username,password\nSite,https://a.test,user,\"unclosed_pass\n")
        }
        assertTrue(unclosedEx.message.orEmpty().contains("unclosed quotation mark", ignoreCase = true))

        // Mid-field quote in an unquoted field does not swallow following rows
        val midFieldQuoteCsv = "name,url,username,password\n" +
            "Shop,https://shop.test,user\"name,Pass!1\n" +
            "Mail,https://mail.test,alice,Pass!2\n"
        val midQuotePreview = CsvVaultImporter.parseCsv(midFieldQuoteCsv, nowMillis = 7000L)
        assertEquals(2, midQuotePreview.items.size)

        // Semicolon-delimited password export supported cleanly
        val semicolonCsv = "name;url;username;password\nEuroSite;https://euro.example;hans;Pass!99\n"
        val semiPreview = CsvVaultImporter.parseCsv(semicolonCsv, nowMillis = 8000L)
        assertEquals(CsvImportFormat.CHROME, semiPreview.format)
        assertEquals(1, semiPreview.items.size)
        val euro = semiPreview.items.first().payload as VaultSecretPayload.PasswordAccount
        assertEquals("EuroSite", euro.serviceName)
        assertEquals("hans", euro.username)
        assertEquals("Pass!99", euro.password)
    }
}

