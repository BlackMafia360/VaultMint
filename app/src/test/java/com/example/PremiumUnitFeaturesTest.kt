package com.example

import com.example.core.backup.BackupPackageManager
import com.example.core.backup.CsvImportFormat
import com.example.core.backup.CsvVaultImporter
import com.example.core.backup.VaultMintBackupEnvelope
import com.example.core.backup.VaultPortableExporter
import com.example.core.crypto.Argon2KdfParams
import com.example.core.security.BreachCheckClient
import com.example.core.security.SecurityAuditEngine
import com.example.data.models.CustomFieldEntry
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.PasswordHistoryEntry
import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.domain.repository.nonSecretDisplayMetadata
import com.example.features.autofill.AutofillSaveDecision
import com.example.features.autofill.AutofillSavePlanner
import com.example.features.autofill.BrowserTrustAllowlist
import com.example.features.autofill.ExtractedSaveSubmission
import com.example.ui.components.QrCodePayloadFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException

class PremiumUnitFeaturesTest {

    @Test
    fun `breach check client hashes sha1 uppercase and parses padded k-anonymity responses`() {
        val hash = BreachCheckClient.sha1HexUpper("password")
        assertEquals("5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8", hash)
        val prefix = hash.substring(0, 5)
        val suffix = hash.substring(5)

        val rangeBody = """
            000111222333444555666777888999AAAAABBBBB:0
            $suffix:3861493
            FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF:0
        """.trimIndent()

        assertEquals(3861493, BreachCheckClient.parseRangeResponse(prefix, rangeBody, hash))
        assertEquals(
            0,
            BreachCheckClient.parseRangeResponse(
                prefix,
                "000111222333444555666777888999AAAAABBBBB:0",
                hash
            )
        )
    }

    @Test
    fun `security audit engine detects breached weak reused old and missing 2fa items`() {
        val now = 2_000_000_000_000L
        val oldTs = now - (200L * 24L * 60L * 60L * 1000L)

        val breachedWeakReusedGithub = DecryptedVaultItem(
            id = "pw-github",
            category = VaultCategory.PASSWORD,
            title = "GitHub",
            subtitle = "dev@example.test",
            isFavorite = false,
            createdAt = oldTs,
            updatedAt = oldTs,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "GitHub",
                email = "dev@example.test",
                password = "123456",
                websiteUrl = "https://github.com",
                passwordUpdatedAt = oldTs
            )
        )
        val reusedStrongPayPal = DecryptedVaultItem(
            id = "pw-paypal",
            category = VaultCategory.PASSWORD,
            title = "PayPal",
            subtitle = "pay@example.test",
            isFavorite = false,
            createdAt = now,
            updatedAt = now,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "PayPal",
                email = "pay@example.test",
                password = "123456",
                websiteUrl = "https://www.paypal.com",
                passwordUpdatedAt = now
            )
        )
        val healthyDiscord = DecryptedVaultItem(
            id = "pw-discord",
            category = VaultCategory.PASSWORD,
            title = "Discord",
            subtitle = "chat@example.test",
            isFavorite = false,
            createdAt = now,
            updatedAt = now,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "Discord",
                email = "chat@example.test",
                password = "C0rr3ct-H0rse-B@ttery-Staple-99!",
                websiteUrl = "https://discord.com",
                passwordUpdatedAt = now
            )
        )
        val paypal2fa = DecryptedVaultItem(
            id = "totp-paypal",
            category = VaultCategory.AUTHENTICATOR,
            title = "PayPal",
            subtitle = "pay@example.test",
            isFavorite = false,
            createdAt = now,
            updatedAt = now,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "PayPal",
                accountName = "pay@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXP"
            )
        )

        val report = SecurityAuditEngine.analyze(
            items = listOf(breachedWeakReusedGithub, reusedStrongPayPal, healthyDiscord, paypal2fa),
            breachedItemIds = setOf("pw-github"),
            nowMillis = now
        )

        assertEquals(3, report.totalPasswordItems)
        assertEquals(listOf("pw-github"), report.breachedItems.map { it.id })
        assertEquals(listOf("pw-github", "pw-paypal"), report.weakItems.map { it.id })
        assertEquals(listOf("pw-github", "pw-paypal"), report.reusedItems.map { it.id })
        assertEquals(listOf("pw-github"), report.oldPasswordItems.map { it.id })
        // GitHub and Discord have official 2FA domains without matching 2FA; PayPal has paypal2fa
        assertEquals(listOf("pw-github", "pw-discord"), report.missing2faItems.map { it.id })
        assertTrue(report.score < 60)
    }

    @Test
    fun `backup v2 preserves bindings folders custom fields history and new categories`() {
        val items = listOf(
            DecryptedVaultItem(
                id = "pw-1",
                category = VaultCategory.PASSWORD,
                title = "Portal",
                subtitle = "alice",
                isFavorite = true,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "Portal",
                    username = "alice",
                    password = "NewStrongPassword!99",
                    websiteUrl = "https://portal.example.test",
                    customFields = listOf(CustomFieldEntry("PIN", "4821", isHidden = true)),
                    passwordUpdatedAt = 200L,
                    passwordHistory = listOf(PasswordHistoryEntry("OldStrongPassword!11", 100L))
                )
            ),
            DecryptedVaultItem(
                id = "card-1",
                category = VaultCategory.BANK_CARD,
                title = "Travel Visa",
                subtitle = "•••• 4242",
                isFavorite = false,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.BankCard(
                    cardName = "Travel Visa",
                    cardholderName = "Alice Doe",
                    cardNumber = "4111111111114242",
                    expiryMonth = "09",
                    expiryYear = "2029",
                    cvv = "812",
                    pin = "2468"
                )
            ),
            DecryptedVaultItem(
                id = "wallet-1",
                category = VaultCategory.CRYPTO_WALLET,
                title = "Cold Vault",
                subtitle = "Ethereum",
                isFavorite = true,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.CryptoWallet(
                    walletName = "Cold Vault",
                    network = "Ethereum",
                    publicAddress = "0x1234abcd",
                    seedPhrase = "alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima"
                )
            ),
            DecryptedVaultItem(
                id = "lic-1",
                category = VaultCategory.SOFTWARE_LICENSE,
                title = "JetBrains Pro",
                subtitle = "dev@example.test",
                isFavorite = false,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.SoftwareLicense(
                    productName = "JetBrains Pro",
                    licenseKey = "JB-9999-XXXX-YYYY",
                    registeredEmail = "dev@example.test",
                    edition = "All Products"
                )
            ),
            DecryptedVaultItem(
                id = "pk-1",
                category = VaultCategory.PASSKEY,
                title = "Passkey Site",
                subtitle = "alice@example.test",
                isFavorite = false,
                createdAt = 100L,
                updatedAt = 200L,
                payload = VaultSecretPayload.PasskeyCredential(
                    relyingPartyId = "example.test",
                    relyingPartyName = "Passkey Site",
                    userName = "alice@example.test",
                    userDisplayName = "Alice",
                    userHandleBase64 = "dXNlcg",
                    credentialIdBase64 = "Y3JlZC0x",
                    privateKeyPkcs8Base64 = "cHJpdi0x",
                    publicKeySpkiBase64 = "cHViLTE",
                    signCount = 3L
                )
            )
        )

        val appBindings = mapOf("pw-1" to setOf("com.example.app|0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
        val webBindings = mapOf("pw-1" to setOf("sso.example.test"))
        val folders = setOf("Engineering", "Finance")

        val bytes = BackupPackageManager.createEncryptedBackup(
            items = items,
            masterPassword = "MasterBackup!2026".toCharArray(),
            linkedAppBindings = appBindings,
            linkedWebBindings = webBindings,
            customAuthFolders = folders,
            kdfMemoryKb = Argon2KdfParams.MIN_MEMORY_KB,
            kdfIterations = 1
        )

        val envelope = BackupPackageManager.validateEnvelopeFormat(bytes)
        assertEquals(VaultMintBackupEnvelope.CURRENT_BACKUP_VERSION, envelope.version)

        val preview = BackupPackageManager.decryptAndVerifyBackup(
            rawBytes = bytes,
            masterPassword = "MasterBackup!2026".toCharArray()
        )
        assertEquals(5, preview.items.size)
        assertEquals(appBindings, preview.linkedAppBindings)
        assertEquals(webBindings, preview.linkedWebBindings)
        assertEquals(folders, preview.customAuthFolders)

        val restoredPw = preview.items.first { it.id == "pw-1" }.payload as VaultSecretPayload.PasswordAccount
        assertEquals(1, restoredPw.customFields.size)
        assertEquals("OldStrongPassword!11", restoredPw.passwordHistory.single().password)

        val restoredCard = preview.items.first { it.id == "card-1" }.payload as VaultSecretPayload.BankCard
        assertEquals("812", restoredCard.cvv)

        val restoredWallet = preview.items.first { it.id == "wallet-1" }.payload as VaultSecretPayload.CryptoWallet
        assertTrue(restoredWallet.seedPhrase.startsWith("alpha bravo"))

        val restoredLicense = preview.items.first { it.id == "lic-1" }.payload as VaultSecretPayload.SoftwareLicense
        assertEquals("JB-9999-XXXX-YYYY", restoredLicense.licenseKey)

        val restoredPasskey = preview.items.first { it.id == "pk-1" }.payload as VaultSecretPayload.PasskeyCredential
        assertEquals(3L, restoredPasskey.signCount)

        // Unsupported version fails
        val badVer = String(bytes, StandardCharsets.UTF_8).replace("\"version\":2", "\"version\":99").toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            BackupPackageManager.validateEnvelopeFormat(badVer)
        }
        // Wrong password still fails authentication
        assertThrows(GeneralSecurityException::class.java) {
            BackupPackageManager.decryptAndVerifyBackup(bytes, "WrongMasterPass!1".toCharArray())
        }
    }

    @Test
    fun `portable csv and json exporter roundtrips with csv importer`() {
        val sampleItems = listOf(
            DecryptedVaultItem(
                id = "p-1",
                category = VaultCategory.PASSWORD,
                title = "Portal",
                subtitle = "alice@example.test",
                isFavorite = true,
                createdAt = 1L,
                updatedAt = 2L,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "Portal",
                    email = "alice@example.test",
                    password = "ExportPass!1",
                    websiteUrl = "https://portal.example.test",
                    notes = "Line 1\nLine 2"
                )
            ),
            DecryptedVaultItem(
                id = "t-1",
                category = VaultCategory.AUTHENTICATOR,
                title = "GitHub",
                subtitle = "octo",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 2L,
                payload = VaultSecretPayload.AuthenticatorAccount(
                    issuer = "GitHub",
                    accountName = "octo",
                    secretBase32 = "JBSWY3DPEHPK3PXP",
                    folderName = "Dev"
                )
            ),
            DecryptedVaultItem(
                id = "c-1",
                category = VaultCategory.BANK_CARD,
                title = "Mastercard",
                subtitle = "•••• 5555",
                isFavorite = false,
                createdAt = 1L,
                updatedAt = 2L,
                payload = VaultSecretPayload.BankCard(
                    cardName = "Mastercard",
                    cardholderName = "Alice",
                    cardNumber = "5500111122225555",
                    expiryMonth = "12",
                    expiryYear = "2030",
                    cvv = "901"
                )
            )
        )

        val csvText = String(VaultPortableExporter.exportCsvBytes(sampleItems), StandardCharsets.UTF_8)
        val parsedCsv = CsvVaultImporter.parseCsv(csvText, nowMillis = 10_000L)
        assertEquals(CsvImportFormat.GENERIC, parsedCsv.format)
        assertEquals(1, parsedCsv.passwordCount)
        assertEquals(1, parsedCsv.authenticatorCount)
        assertEquals(1, parsedCsv.cardCount)

        val jsonText = String(VaultPortableExporter.exportJsonBytes(sampleItems, nowMillis = 555L), StandardCharsets.UTF_8)
        val jsonObj = Json.parseToJsonElement(jsonText).jsonObject
        assertEquals("VaultMint", jsonObj["exportedBy"]?.jsonPrimitive?.content)
        assertEquals(3, jsonObj["items"]?.jsonArray?.size)
    }

    @Test
    fun `qr payload formatter generates escaped wifi strings otpauth uris and zxing matrix`() {
        val wifi = VaultSecretPayload.WifiNetwork(
            networkName = "Home;Net:1",
            password = "P@ss\\word,1",
            securityType = "WPA2/WPA3"
        )
        val wifiPayload = QrCodePayloadFormatter.formatWifiQrPayload(wifi)
        assertEquals("WIFI:T:WPA;S:Home\\;Net\\:1;P:P@ss\\\\word\\,1;;", wifiPayload)

        val totp = VaultSecretPayload.AuthenticatorAccount(
            issuer = "GitHub",
            accountName = "octo@example.test",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            algorithm = TotpAlgorithm.SHA256,
            digits = 8,
            periodSeconds = 30
        )
        val otpUri = QrCodePayloadFormatter.formatOtpAuthUri(totp)
        assertTrue(otpUri.startsWith("otpauth://totp/"))
        assertTrue(otpUri.contains("secret=JBSWY3DPEHPK3PXP"))
        assertTrue(otpUri.contains("algorithm=SHA256"))
        assertTrue(otpUri.contains("digits=8"))

        val matrix = QrCodePayloadFormatter.generateMatrix(wifiPayload, sizePx = 128)
        assertEquals(128 * 128, matrix.size)
        assertTrue(matrix.any { it })
        assertTrue(matrix.any { !it })
    }

    @Test
    fun `autofill save planner creates updates ignores blank and detects up-to-date credentials`() {
        val existing = DecryptedVaultItem(
            id = "pw-exist",
            category = VaultCategory.PASSWORD,
            title = "Example",
            subtitle = "alice@example.test",
            isFavorite = true,
            createdAt = 1L,
            updatedAt = 2L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "Example",
                email = "alice@example.test",
                password = "OldPassword!1",
                websiteUrl = "https://example.com"
            )
        )

        val blankDecision = AutofillSavePlanner.planSaveDecision(
            existingItems = listOf(existing),
            submission = ExtractedSaveSubmission("alice@example.test", "", "example.com", "com.android.chrome"),
            domainTrusted = true,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap()
        )
        assertTrue(blankDecision is AutofillSaveDecision.IgnoreBlankPassword)

        val unchangedDecision = AutofillSavePlanner.planSaveDecision(
            existingItems = listOf(existing),
            submission = ExtractedSaveSubmission("alice@example.test", "OldPassword!1", "example.com", "com.android.chrome"),
            domainTrusted = true,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap()
        )
        assertTrue(unchangedDecision is AutofillSaveDecision.AlreadyUpToDate)

        val updateDecision = AutofillSavePlanner.planSaveDecision(
            existingItems = listOf(existing),
            submission = ExtractedSaveSubmission("alice@example.test", "NewPassword!2", "login.example.com", "com.android.chrome"),
            domainTrusted = true,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap()
        ) as AutofillSaveDecision.UpdateExisting
        assertEquals("pw-exist", updateDecision.existingId)
        assertEquals("NewPassword!2", updateDecision.payload.password)

        val createDecision = AutofillSavePlanner.planSaveDecision(
            existingItems = listOf(existing),
            submission = ExtractedSaveSubmission("bob@newsite.org", "BrandNewPass!3", "app.newsite.org", "com.android.chrome"),
            domainTrusted = true,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap()
        ) as AutofillSaveDecision.CreateNew
        assertEquals("bob@newsite.org", createDecision.payload.email)
        assertEquals("https://app.newsite.org", createDecision.payload.websiteUrl)
        assertFalse(createDecision.linkNativeApp)
    }

    @Test
    fun `browser trust allowlist pins valid verified certs for chrome firefox brave and duckduckgo`() {
        val verifiedPackages = listOf(
            "com.android.chrome",
            "org.mozilla.firefox",
            "com.brave.browser",
            "com.duckduckgo.mobile.android"
        )
        verifiedPackages.forEach { pkg ->
            val certs = BrowserTrustAllowlist.PINNED_BROWSER_CERT_SHA256[pkg].orEmpty()
            assertTrue("Expected non-empty pinned certs for $pkg", certs.isNotEmpty())
            assertTrue(
                "All pinned certs for $pkg must be valid 64-char SHA-256 hex",
                certs.all { BrowserTrustAllowlist.isValidSha256Hex(it) }
            )
        }
        assertFalse(BrowserTrustAllowlist.isValidSha256Hex("REPLACE_WITH_REAL_EDGE_SHA256_CERT_HASH"))
    }

    @Test
    fun `selectSubmittedPassword prefers matching confirm password and latest password on change forms`() {
        // Empty / blank
        assertEquals("", AutofillSavePlanner.selectSubmittedPassword(emptyList()))
        assertEquals("", AutofillSavePlanner.selectSubmittedPassword(listOf("", "")))
        // Single password
        assertEquals("OnlyPass!1", AutofillSavePlanner.selectSubmittedPassword(listOf("OnlyPass!1")))
        // Sign-up form: password + confirm password match -> picks confirmed password
        assertEquals(
            "SignUpPass!2",
            AutofillSavePlanner.selectSubmittedPassword(listOf("SignUpPass!2", "SignUpPass!2"))
        )
        // Change password form: [current, new, confirm] -> picks repeated new/confirm password
        assertEquals(
            "NewRotated!3",
            AutofillSavePlanner.selectSubmittedPassword(listOf("OldPass!0", "NewRotated!3", "NewRotated!3"))
        )
        // 2-field current + new password form without confirm -> picks latest non-blank password
        assertEquals(
            "BrandNew!4",
            AutofillSavePlanner.selectSubmittedPassword(listOf("OldPass!0", "BrandNew!4"))
        )
    }

    @Test
    fun `assist structure parser classifies html login and identifier inputs as username`() {
        val loginInput = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "text", "name" to "login")
        )
        assertTrue(loginInput.isUsername)
        assertFalse(loginInput.isPassword)

        val identifierInput = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "text", "id" to "identifier")
        )
        assertTrue(identifierInput.isUsername)
        assertFalse(identifierInput.isOtp)

        val pwdInput = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "login_pwd",
            hintText = "Enter password",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "password", "name" to "user_pass")
        )
        assertTrue(pwdInput.isPassword)

        val passportInput = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "passport_number",
            hintText = "Passport Number",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "text", "name" to "passport")
        )
        assertFalse(passportInput.isPassword)
    }

    @Test
    fun `autofill save planner ignores masked placeholders and uses override website url for untrusted browser`() {
        assertTrue(AutofillSavePlanner.isMaskedPlaceholder("••••••••"))
        assertTrue(AutofillSavePlanner.isMaskedPlaceholder("******"))
        assertFalse(AutofillSavePlanner.isMaskedPlaceholder("MyP@ss*123"))

        val decision = AutofillSavePlanner.planSaveDecision(
            existingItems = emptyList(),
            submission = ExtractedSaveSubmission(
                username = "user@cutly.io",
                password = "RealPassword!99",
                webDomain = null,
                packageName = "com.microsoft.emmx",
                hasPasswordField = true
            ),
            domainTrusted = false,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap(),
            preferredServiceName = "Cutly",
            overrideWebsiteUrl = "https://cutly.io/login"
        ) as AutofillSaveDecision.CreateNew

        assertEquals("Cutly", decision.payload.serviceName)
        assertEquals("user@cutly.io", decision.payload.email)
        assertEquals("https://cutly.io/login", decision.payload.websiteUrl)
        assertFalse(decision.linkNativeApp)
    }

    @Test
    fun `cookie parser helper parses json netscape and header formats and csv roundtrips safely`() {
        val jsonCookies = """
            [
              {"name":"session_id","value":"tok_123","domain":".reddit.com","expirationDate":1798761600},
              {"name":"csrf_token","value":"xyz_789","domain":".reddit.com","expirationDate":1800000000}
            ]
        """.trimIndent()
        val parsedJson = com.example.features.vault.CookieParserHelper.parse(jsonCookies)
        assertEquals("Cookie-Editor JSON", parsedJson.formatLabel)
        assertEquals(2, parsedJson.cookieCount)
        assertEquals("reddit.com", parsedJson.primaryDomain)
        assertEquals("session_id=tok_123; csrf_token=xyz_789", parsedJson.headerString)
        assertTrue(parsedJson.earliestExpiryIso.startsWith("202"))
        assertEquals("Reddit", com.example.features.vault.CookieParserHelper.inferServiceName(parsedJson.primaryDomain))

        val netscapeCookies = """
            # Netscape HTTP Cookie File
            #HttpOnly_.github.com	TRUE	/	TRUE	1798761600	user_session	secret_gh_val
            .github.com	TRUE	/	TRUE	1799000000	logged_in	yes
        """.trimIndent()
        val parsedNetscape = com.example.features.vault.CookieParserHelper.parse(netscapeCookies)
        assertEquals("Netscape cookies.txt", parsedNetscape.formatLabel)
        assertEquals(2, parsedNetscape.cookieCount)
        assertEquals("github.com", parsedNetscape.primaryDomain)
        assertEquals("user_session=secret_gh_val; logged_in=yes", parsedNetscape.headerString)

        val headerParsed = com.example.features.vault.CookieParserHelper.parse("Cookie: sid=abc; theme=dark")
        assertEquals("HTTP Cookie Header", headerParsed.formatLabel)
        assertEquals(2, headerParsed.cookieCount)
        assertEquals("sid=abc; theme=dark", headerParsed.headerString)

        val cookiePayload = VaultSecretPayload.CookieSession(
            serviceName = "Reddit Alt",
            websiteUrl = "https://reddit.com",
            accountLabel = "Secondary #1",
            cookiesData = jsonCookies,
            formatLabel = "Cookie-Editor JSON",
            expiresAt = "2027-01-01"
        )
        val (title, subtitle) = cookiePayload.nonSecretDisplayMetadata()
        assertEquals("Reddit Alt", title)
        assertEquals("Secondary #1", subtitle)
        assertFalse(subtitle.contains("tok_123"))

        val cookieItem = DecryptedVaultItem(
            id = "cookie-1",
            category = VaultCategory.COOKIE,
            title = title,
            subtitle = subtitle,
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 2L,
            payload = cookiePayload
        )
        val csvText = String(VaultPortableExporter.exportCsvBytes(listOf(cookieItem)), StandardCharsets.UTF_8)
        val reimported = CsvVaultImporter.parseCsv(csvText, nowMillis = 5_000L)
        assertEquals(1, reimported.cookieCount)
        val importedPayload = reimported.items.single().payload as VaultSecretPayload.CookieSession
        assertEquals("Reddit Alt", importedPayload.serviceName)
        assertEquals(jsonCookies, importedPayload.cookiesData)
        assertEquals("2027-01-01", importedPayload.expiresAt)
    }

    @Test
    fun `assist structure parser classifies pw token while ignoring passport`() {
        val pwShort = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "",
            hintText = "",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "text", "name" to "pw")
        )
        assertTrue(pwShort.isPassword)

        val passport = com.example.features.autofill.AssistStructureParser.classifyNode(
            hints = emptyList(),
            inputType = 0,
            idEntry = "passport_id",
            hintText = "Passport",
            htmlTag = "input",
            htmlAttributes = listOf("type" to "text", "name" to "passport")
        )
        assertFalse(passport.isPassword)
    }

    @Test
    fun `autofill save planner does not match named account when submission username is blank`() {
        val existingNamed = DecryptedVaultItem(
            id = "pw-named",
            category = VaultCategory.PASSWORD,
            title = "Cutly",
            subtitle = "first@cutly.io",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 2L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "Cutly",
                email = "first@cutly.io",
                password = "SamePassword!1",
                websiteUrl = "https://cutly.io"
            )
        )

        val createInstead = AutofillSavePlanner.planSaveDecision(
            existingItems = listOf(existingNamed),
            submission = ExtractedSaveSubmission(
                username = "",
                password = "SamePassword!1",
                webDomain = "cutly.io",
                packageName = "com.android.chrome",
                hasPasswordField = true
            ),
            domainTrusted = true,
            callingCertSha256 = null,
            linkedAppBindings = emptyMap()
        )
        assertTrue(
            "Blank username submission must not silently return AlreadyUpToDate against a named account",
            createInstead is AutofillSaveDecision.CreateNew
        )
    }

    @Test
    fun `autofill auto-copy 2fa lookup matches non-hardcoded site by service name and domain label`() {
        val cutlyPw = DecryptedVaultItem(
            id = "pw-cutly",
            category = VaultCategory.PASSWORD,
            title = "Cutly",
            subtitle = "me@cutly.io",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "Cutly",
                email = "me@cutly.io",
                password = "Secret!1",
                websiteUrl = "https://app.cutly.io/login"
            )
        )
        val unrelatedTotp = DecryptedVaultItem(
            id = "totp-other-site",
            category = VaultCategory.AUTHENTICATOR,
            title = "OtherSite",
            subtitle = "me@cutly.io",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "OtherSite",
                accountName = "me@cutly.io",
                secretBase32 = "JBSWY3DPEHPK3PXQ"
            )
        )
        val cutlySecondary = DecryptedVaultItem(
            id = "totp-cutly-alt",
            category = VaultCategory.AUTHENTICATOR,
            title = "Cutly",
            subtitle = "alt@cutly.io",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "Cutly",
                accountName = "alt@cutly.io",
                secretBase32 = "JBSWY3DPEHPK3PXR"
            )
        )
        val cutlyExact = DecryptedVaultItem(
            id = "totp-cutly-exact",
            category = VaultCategory.AUTHENTICATOR,
            title = "Cutly",
            subtitle = "me@cutly.io",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "Cutly",
                accountName = "me@cutly.io",
                secretBase32 = "JBSWY3DPEHPK3PXP"
            )
        )

        val matched = com.example.features.autofill.AutofillAuthActivity.findMatchingTotpForPasswordItem(
            passwordItem = cutlyPw,
            allItems = listOf(cutlyPw, unrelatedTotp, cutlySecondary, cutlyExact),
            trustedWebDomain = "app.cutly.io",
            packageName = "com.android.chrome",
            certSha256 = null,
            linkedAppBindings = emptyMap(),
            linkedWebBindings = emptyMap()
        )
        assertEquals("totp-cutly-exact", matched?.id)

        val noMatch = com.example.features.autofill.AutofillAuthActivity.findMatchingTotpForPasswordItem(
            passwordItem = cutlyPw,
            allItems = listOf(cutlyPw, unrelatedTotp),
            trustedWebDomain = "app.cutly.io",
            packageName = "com.android.chrome",
            certSha256 = null,
            linkedAppBindings = emptyMap(),
            linkedWebBindings = emptyMap()
        )
        assertEquals(null, noMatch)
    }
}
