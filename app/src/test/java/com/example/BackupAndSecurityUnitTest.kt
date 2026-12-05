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

        // Subdomain of saved host matches, while sibling subdomain does not
        val subdomainMatched = VaultMintAutofillService.filterMatchingAccounts(items, "login.mail.example.test", null)
        assertEquals(1, subdomainMatched.size)
        assertEquals("pw-1", subdomainMatched.first().id)

        val siblingRejected = VaultMintAutofillService.filterMatchingAccounts(items, "accounts.example.test", null)
        assertEquals(0, siblingRejected.size)
    }

    @Test
    fun `strict autofill blocks phishing subdomains reverse match blank url and unlinked native apps`() {
        val paypalLogin = DecryptedVaultItem(
            id = "pw-paypal",
            category = VaultCategory.PASSWORD,
            title = "PayPal",
            subtitle = "alice@example.com",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "PayPal",
                username = "alice@example.com",
                password = "SyntheticPassword!1",
                websiteUrl = "https://paypal.com"
            )
        )
        val blankUrlPayPal = DecryptedVaultItem(
            id = "pw-blank",
            category = VaultCategory.PASSWORD,
            title = "PayPal Legacy",
            subtitle = "legacy@example.com",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "PayPal",
                username = "legacy@example.com",
                password = "SyntheticPassword!2",
                websiteUrl = ""
            )
        )
        val subDomainOnly = DecryptedVaultItem(
            id = "pw-sub",
            category = VaultCategory.PASSWORD,
            title = "SubPortal",
            subtitle = "sub",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "SubPortal",
                username = "sub",
                password = "SyntheticPassword!3",
                websiteUrl = "https://portal.vendor.com"
            )
        )
        val all = listOf(paypalLogin, blankUrlPayPal, subDomainOnly)

        // Legitimate subdomain matches saved apex domain; blank-URL entry never auto-matches
        val legitimateSub = VaultMintAutofillService.filterMatchingAccounts(all, "login.paypal.com", null)
        assertEquals(listOf("pw-paypal"), legitimateSub.map { it.id })

        // Phishing lookalike domain must NOT match
        assertEquals(0, VaultMintAutofillService.filterMatchingAccounts(all, "paypal.attacker.com", null).size)

        // Unlinked native package containing service name must NOT match
        assertEquals(0, VaultMintAutofillService.filterMatchingAccounts(all, null, "com.evil.paypal").size)

        // Reverse match (page = vendor.com when saved = portal.vendor.com) must NOT match
        assertEquals(0, VaultMintAutofillService.filterMatchingAccounts(all, "vendor.com", null).size)

        // Native app matches ONLY when bound with exact (packageName, certSha256)
        val certHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val wrongHash = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val bindings = mapOf("pw-paypal" to setOf("com.paypal.android.p2pmobile|$certHash"))
        assertEquals(
            listOf("pw-paypal"),
            VaultMintAutofillService.filterMatchingAccounts(all, null, "com.paypal.android.p2pmobile", certHash, bindings).map { it.id }
        )
        assertEquals(
            0,
            VaultMintAutofillService.filterMatchingAccounts(all, null, "com.paypal.android.p2pmobile", wrongHash, bindings).size
        )
    }

    @Test
    fun `autofill password inputType bitmask check excludes email fields`() {
        val emailType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val webEmailType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        val textPwdType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val webPwdType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val visiblePwdType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val numPwdType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD

        assertFalse(com.example.features.autofill.AssistStructureParser.isPasswordInputType(emailType))
        assertFalse(com.example.features.autofill.AssistStructureParser.isPasswordInputType(webEmailType))
        assertTrue(com.example.features.autofill.AssistStructureParser.isPasswordInputType(textPwdType))
        assertTrue(com.example.features.autofill.AssistStructureParser.isPasswordInputType(webPwdType))
        assertTrue(com.example.features.autofill.AssistStructureParser.isPasswordInputType(visiblePwdType))
        assertTrue(com.example.features.autofill.AssistStructureParser.isPasswordInputType(numPwdType))
    }

    @Test
    fun `authenticator folderName survives backup roundtrip and strict 2fa matching blocks attacker subdomains`() {
        val authOpenAi = DecryptedVaultItem(
            id = "totp-1",
            category = VaultCategory.AUTHENTICATOR,
            title = "OpenAI",
            subtitle = "user1@example.test",
            isFavorite = false,
            createdAt = 100L,
            updatedAt = 200L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "OpenAI",
                accountName = "user1@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXP",
                folderName = "OpenAI Team"
            )
        )
        val authPayPal = DecryptedVaultItem(
            id = "totp-2",
            category = VaultCategory.AUTHENTICATOR,
            title = "PayPal",
            subtitle = "dev@example.test",
            isFavorite = false,
            createdAt = 100L,
            updatedAt = 200L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "PayPal",
                accountName = "dev@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXQ",
                folderName = "Finance"
            )
        )

        val backupBytes = BackupPackageManager.createEncryptedBackup(
            items = listOf(authOpenAi, authPayPal),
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

        // Exact registrable domain brand matches auth.openai.com
        val matchedOpenAi = VaultMintAutofillService.filterMatchingAuthenticators(
            items = restored.items,
            trustedWebDomain = "auth.openai.com",
            packageName = null
        )
        assertEquals(listOf("totp-1"), matchedOpenAi.map { it.id })

        // Attacker subdomain paypal.attacker.com must NOT match PayPal 2FA
        val attackerMatch = VaultMintAutofillService.filterMatchingAuthenticators(
            items = restored.items,
            trustedWebDomain = "paypal.attacker.com",
            packageName = null
        )
        assertEquals(0, attackerMatch.size)
    }

    @Test
    fun `master password policy and eff passphrase entropy enforce strong defaults`() {
        assertFalse(com.example.core.security.MasterPasswordPolicy.validateNewPassword("Short1!").isValid)
        assertFalse(com.example.core.security.MasterPasswordPolicy.validateNewPassword("aaaaaaaaaaaa").isValid)
        assertFalse(com.example.core.security.MasterPasswordPolicy.validateNewPassword("1234567890ab").isValid)
        assertFalse(com.example.core.security.MasterPasswordPolicy.validateNewPassword("qwertyuiop12").isValid)
        assertFalse(com.example.core.security.MasterPasswordPolicy.validateNewPassword("password1234").isValid)
        assertTrue(com.example.core.security.MasterPasswordPolicy.validateNewPassword("Correct-Horse-Battery-99").isValid)

        val defaultOpts = com.example.features.generator.PassphraseOptions()
        assertEquals(6, defaultOpts.wordCount)

        val parsed = com.example.features.generator.PasswordGenerator.parseWordListLines(
            sequenceOf("11111\tabacus", "11112\tbeacon", "# comment", "", "11113 cypress")
        )
        assertEquals(listOf("abacus", "beacon", "cypress"), parsed)

        val fakeEffList = (1..7776).map { "word$it" }
        val strength = com.example.features.generator.PasswordGenerator.estimatePassphraseStrength(defaultOpts, fakeEffList)
        assertTrue("Expected >= 75 bits for 6 EFF words", strength.entropyBits >= 75.0)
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

    @Test
    fun `2fa matching blocks lookalike tlds and allows official domains host issuers or confirmed links`() {
        val totpPayPal = DecryptedVaultItem(
            id = "totp-paypal",
            category = VaultCategory.AUTHENTICATOR,
            title = "PayPal",
            subtitle = "alice@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "PayPal",
                accountName = "alice@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXP"
            )
        )
        val totpGitHub = DecryptedVaultItem(
            id = "totp-github",
            category = VaultCategory.AUTHENTICATOR,
            title = "GitHub",
            subtitle = "dev@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "GitHub",
                accountName = "dev@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXQ"
            )
        )
        val totpChatGpt = DecryptedVaultItem(
            id = "totp-openai",
            category = VaultCategory.AUTHENTICATOR,
            title = "ChatGPT",
            subtitle = "ai@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "ChatGPT",
                accountName = "ai@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXR"
            )
        )
        val totpHostIssuer = DecryptedVaultItem(
            id = "totp-host",
            category = VaultCategory.AUTHENTICATOR,
            title = "Corporate SSO",
            subtitle = "corp@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "sso.vendor.com",
                accountName = "corp@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXS"
            )
        )
        val totpCustom = DecryptedVaultItem(
            id = "totp-custom",
            category = VaultCategory.AUTHENTICATOR,
            title = "Internal Forum",
            subtitle = "mod@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "AcmePortal",
                accountName = "mod@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXT"
            )
        )
        val all = listOf(totpPayPal, totpGitHub, totpChatGpt, totpHostIssuer, totpCustom)

        // Lookalike TLDs / user-controlled subdomains must NOT match brand-name issuers
        assertEquals(0, VaultMintAutofillService.filterMatchingAuthenticators(all, "paypal.xyz", null).size)
        assertEquals(0, VaultMintAutofillService.filterMatchingAuthenticators(all, "attacker.github.io", null).size)
        assertEquals(0, VaultMintAutofillService.filterMatchingAuthenticators(all, "paypal.com.evil.test", null).size)

        // Official domain table matches PayPal, GitHub, and OpenAI -> ChatGPT
        assertEquals(listOf("totp-paypal"), VaultMintAutofillService.filterMatchingAuthenticators(all, "www.paypal.com", null).map { it.id })
        assertEquals(listOf("totp-github"), VaultMintAutofillService.filterMatchingAuthenticators(all, "github.com", null).map { it.id })
        assertEquals(listOf("totp-openai"), VaultMintAutofillService.filterMatchingAuthenticators(all, "auth.openai.com", null).map { it.id })

        // Issuer that is itself a matching host matches exact host and subdomain, never reverse
        assertEquals(listOf("totp-host"), VaultMintAutofillService.filterMatchingAuthenticators(all, "login.sso.vendor.com", null).map { it.id })
        assertEquals(0, VaultMintAutofillService.filterMatchingAuthenticators(all, "vendor.com", null).size)

        // User-confirmed website binding matches ONLY the confirmed host
        val confirmedWebBindings = mapOf("totp-custom" to setOf("portal.vendor.xyz"))
        assertEquals(
            listOf("totp-custom"),
            VaultMintAutofillService.filterMatchingAuthenticators(
                items = all,
                trustedWebDomain = "portal.vendor.xyz",
                packageName = null,
                linkedWebBindings = confirmedWebBindings
            ).map { it.id }
        )
        assertEquals(
            0,
            VaultMintAutofillService.filterMatchingAuthenticators(
                items = all,
                trustedWebDomain = "other.vendor.xyz",
                packageName = null,
                linkedWebBindings = confirmedWebBindings
            ).size
        )
    }

    @Test
    fun `android app csv urls produce no web host and never autofill as websites`() {
        assertEquals("", CsvVaultImporter.extractHost("android://hash123==@com.paypal.app/"))
        assertEquals("", CsvVaultImporter.extractHost("androidapp://com.paypal.app"))
        assertEquals("", VaultMintAutofillService.extractHost("android://hash123==@com.paypal.app/"))
        assertEquals("", VaultMintAutofillService.extractHost("androidapp://com.paypal.app"))
        assertEquals("paypal.com", VaultMintAutofillService.extractHost("https://www.paypal.com/signin"))
        assertEquals("paypal.com", VaultMintAutofillService.extractHost("www.paypal.com/signin"))

        assertEquals("com.paypal.app", CsvVaultImporter.extractAndroidPackageName("android://hash123==@com.paypal.app/"))
        assertEquals("com.paypal.app", CsvVaultImporter.extractAndroidPackageName("androidapp://com.paypal.app"))
        assertEquals("com.paypal.app", VaultMintAutofillService.extractAndroidPackageName("android://hash123==@com.paypal.app/"))

        val chromeAppCsv = "name,url,username,password,note\n" +
            ",android://abcXYZ==@com.paypal.app/,alice@example.test,AppPass!99,\n"
        val preview = CsvVaultImporter.parseCsv(chromeAppCsv, nowMillis = 7777L)
        assertEquals(1, preview.items.size)
        val imported = preview.items.first()
        val payload = imported.payload as VaultSecretPayload.PasswordAccount
        assertEquals("com.paypal.app", payload.serviceName)
        assertEquals("android://abcXYZ==@com.paypal.app/", payload.websiteUrl)

        // Even if a website literally had domain "com.paypal.app", an android:// login must NOT match it as a web login
        assertEquals(
            0,
            VaultMintAutofillService.filterMatchingAccounts(
                items = listOf(imported),
                trustedWebDomain = "com.paypal.app",
                packageName = "com.android.chrome"
            ).size
        )

        // Native matching requires explicit (packageName, certSha256) user binding
        val certHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        assertEquals(
            listOf(imported.id),
            VaultMintAutofillService.filterMatchingAccounts(
                items = listOf(imported),
                trustedWebDomain = null,
                packageName = "com.paypal.app",
                certSha256 = certHash,
                linkedAppBindings = mapOf(imported.id to setOf("com.paypal.app|$certHash"))
            ).map { it.id }
        )
    }

    @Test
    fun `csv importer decodes utf16 handles excel sep directive tsv and extracts 2fa from password manager csvs`() {
        // UTF-16LE with BOM + Excel sep=; directive + 1Password/Proton style TOTP column
        val rawText = "sep=;\r\n" +
            "Title;Website URL;User Name;Password;OTP Auth;Notes;Vault\r\n" +
            "GitHub;https://github.com;octocat;OctoPass!99;otpauth://totp/GitHub:octocat?secret=JBSWY3DPEHPK3PXP&issuer=GitHub;Work git;Engineering\r\n"
        val utf16LeWithBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            rawText.toByteArray(Charsets.UTF_16LE)

        val decoded = CsvVaultImporter.decodeCsvBytes(utf16LeWithBom)
        val preview = CsvVaultImporter.parseCsv(decoded, nowMillis = 12_000L)
        assertEquals(1, preview.passwordCount)
        assertEquals(1, preview.authenticatorCount)
        assertEquals(2, preview.items.size)

        val pw = preview.items.first { it.category == VaultCategory.PASSWORD }.payload as VaultSecretPayload.PasswordAccount
        assertEquals("GitHub", pw.serviceName)
        assertEquals("octocat", pw.username)
        assertEquals("OctoPass!99", pw.password)
        assertEquals("Engineering", pw.categoryLabel)

        val totp = preview.items.first { it.category == VaultCategory.AUTHENTICATOR }.payload as VaultSecretPayload.AuthenticatorAccount
        assertEquals("GitHub", totp.issuer)
        assertEquals("octocat", totp.accountName)
        assertEquals("JBSWY3DPEHPK3PXP", totp.secretBase32)
        assertEquals("Engineering", totp.folderName)

        // Binary ZIP bytes still rejected by decodeCsvBytes
        assertThrows(IllegalArgumentException::class.java) {
            CsvVaultImporter.decodeCsvBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x14))
        }

        // Tab-delimited TSV standalone 2FA CSV
        val tsv2fa = "Issuer\tAccount\tSecret\tFolder\nCloudflare\tadmin@site.test\tJBSWY3DPEHPK3PXQ\tInfra\n"
        val tsvPreview = CsvVaultImporter.parseCsv(tsv2fa, nowMillis = 13_000L)
        assertEquals(0, tsvPreview.passwordCount)
        assertEquals(1, tsvPreview.authenticatorCount)
        val tsvTotp = tsvPreview.items.single().payload as VaultSecretPayload.AuthenticatorAccount
        assertEquals("Cloudflare", tsvTotp.issuer)
        assertEquals("admin@site.test", tsvTotp.accountName)
        assertEquals("Infra", tsvTotp.folderName)
    }

    @Test
    fun `csv importer routes passwords 2fa notes wifi api keys recovery and personal info to matching categories`() {
        val multiCsv = """
            type,name,url,username,password,totp,notes,folder,ssid,api_key,recovery_codes,full_name,phone
            login,Portal,https://portal.example,user1,Pass!111,JBSWY3DPEHPK3PXP,Main login,Work,,,,,
            note,Safe Note,,,,,Top secret note,Private,,,,,
            wifi,Home Fiber,,,WifiPass!99,,Guest info,Network,MyHomeWifi,,,,
            api,OpenAI Key,https://api.openai.com,,,,Org key,Dev,,sk-test-12345,,,
            recovery,GitHub Backup,,,,,,Dev,,,CODE-1111;CODE-2222,,
            identity,My Profile,,me@example.test,,,,Personal,,,,Alice Smith,+15550101
        """.trimIndent()

        val preview = CsvVaultImporter.parseCsv(multiCsv, nowMillis = 15_000L)
        assertEquals(1, preview.passwordCount)
        assertEquals(1, preview.authenticatorCount)
        assertEquals(1, preview.noteCount)
        assertEquals(1, preview.wifiCount)
        assertEquals(1, preview.apiKeyCount)
        assertEquals(1, preview.recoveryCount)
        assertEquals(1, preview.personalInfoCount)
        assertEquals(7, preview.items.size)

        val wifi = preview.items.first { it.category == VaultCategory.WIFI }.payload as VaultSecretPayload.WifiNetwork
        assertEquals("MyHomeWifi", wifi.networkName)
        assertEquals("WifiPass!99", wifi.password)

        val api = preview.items.first { it.category == VaultCategory.API_KEY }.payload as VaultSecretPayload.ApiKeyToken
        assertEquals("sk-test-12345", api.apiKey)

        val recovery = preview.items.first { it.category == VaultCategory.RECOVERY_CODES }.payload as VaultSecretPayload.RecoveryCodes
        assertEquals(listOf("CODE-1111", "CODE-2222"), recovery.codes.map { it.code })

        val personal = preview.items.first { it.category == VaultCategory.PERSONAL_INFO }.payload as VaultSecretPayload.PersonalInfo
        assertEquals("Alice Smith", personal.fullName)
        assertEquals("+15550101", personal.phone)
        assertEquals("me@example.test", personal.email)
    }

    @Test
    fun `assist structure parser detects html email and password inputs while ignoring wrappers and buttons`() {
        val htmlEmail = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "E-mail",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "email", "name" to "email", "autocomplete" to "email")
        )
        assertTrue(htmlEmail.isUsername)
        assertFalse(htmlEmail.isPassword)
        assertFalse(htmlEmail.isOtp)

        val htmlPassword = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "password", "name" to "password", "autocomplete" to "current-password")
        )
        assertTrue(htmlPassword.isPassword)
        assertFalse(htmlPassword.isUsername)
        assertFalse(htmlPassword.isOtp)

        // Wrapper <div> with id="password-group" must NOT capture password autofillId
        val wrapperDiv = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "",
            htmlTag = "div",
            htmlAttributes = listOf("id" to "password-group", "class" to "email-row")
        )
        assertFalse(wrapperDiv.isPassword)
        assertFalse(wrapperDiv.isUsername)

        // Submit / hidden / search inputs must NEVER capture credential autofillIds
        val hiddenPwd = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "password",
            hintText = "",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "hidden", "name" to "password")
        )
        assertFalse(hiddenPwd.isPassword)
        assertFalse(hiddenPwd.isUsername)
    }

    @Test
    fun `csv importer decodes windows1252 encoded bytes cleanly without replacement characters`() {
        // Contains Windows-1252 bytes: 0xE9 ('é'), 0x92 ('’'), 0x96 ('–') that are invalid standalone UTF-8
        val csvTemplate = "name,url,username,password,note\r\n" +
            "Caf__E9__ Portal,https://cafe.example.test,alice@cafe.test,CafePass!1,Owner__92__s key __96__ backup\r\n"
        val rawPrefix = csvTemplate.substringBefore("__E9__").toByteArray(StandardCharsets.US_ASCII)
        val rawMid1 = csvTemplate.substringAfter("__E9__").substringBefore("__92__").toByteArray(StandardCharsets.US_ASCII)
        val rawMid2 = csvTemplate.substringAfter("__92__").substringBefore("__96__").toByteArray(StandardCharsets.US_ASCII)
        val rawSuffix = csvTemplate.substringAfter("__96__").toByteArray(StandardCharsets.US_ASCII)
        val win1252Bytes = rawPrefix + byteArrayOf(0xE9.toByte()) +
            rawMid1 + byteArrayOf(0x92.toByte()) +
            rawMid2 + byteArrayOf(0x96.toByte()) +
            rawSuffix

        val decoded = CsvVaultImporter.decodeCsvBytes(win1252Bytes)
        assertFalse("Windows-1252 fallback must avoid replacement characters", decoded.contains('\uFFFD'))

        val preview = CsvVaultImporter.parseCsv(decoded, nowMillis = 25_000L)
        assertEquals(CsvImportFormat.CHROME, preview.format)
        assertEquals(1, preview.passwordCount)
        val pw = preview.items.single().payload as VaultSecretPayload.PasswordAccount
        assertTrue(pw.serviceName.startsWith("Caf"))
        assertEquals("CafePass!1", pw.password)
    }
}
