package com.example

import android.content.Context
import android.provider.Settings
import android.util.Base64
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.biometric.KeystoreBiometricManager
import com.example.core.database.VaultRoomDatabase
import com.example.core.security.SecurityAuditEngine
import com.example.core.security.VaultSessionManager
import com.example.data.local.VaultPreferencesStore
import com.example.data.models.CustomFieldEntry
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.data.repository.VaultRepositoryImpl
import com.example.domain.repository.VaultRepository
import com.example.features.audit.SecurityAuditScreen
import com.example.features.autofill.AutofillAuthActivity
import com.example.features.autofill.PasskeyCryptoHelper
import com.example.ui.theme.VaultMintTheme
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PremiumRobolectricFeaturesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `password history appends on password change caps at 10 and preserves on non-password edits`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        var fakeWall = 1_700_000_000_000L
        val repo = VaultRepositoryImpl(
            context = context,
            preferencesStore = VaultPreferencesStore(context),
            sessionManager = VaultSessionManager(),
            biometricManager = KeystoreBiometricManager(context),
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() },
            wallTimeProvider = { fakeWall }
        )

        try {
            repo.initializeVault("StrongMaster!2026".toCharArray())
            val id = repo.saveItem(
                id = null,
                payload = VaultSecretPayload.PasswordAccount(
                    serviceName = "Cutly",
                    email = "me@example.test",
                    password = "PassVersion0",
                    websiteUrl = "https://cutly.example"
                ),
                isFavorite = false
            )

            for (i in 1..12) {
                fakeWall += 60_000L
                val existing = repo.getDecryptedItem(id)!!.payload as VaultSecretPayload.PasswordAccount
                repo.saveItem(
                    id = id,
                    payload = existing.copy(password = "PassVersion$i"),
                    isFavorite = false
                )
            }

            val afterRotations = repo.getDecryptedItem(id)!!.payload as VaultSecretPayload.PasswordAccount
            assertEquals("PassVersion12", afterRotations.password)
            assertEquals(10, afterRotations.passwordHistory.size)
            assertEquals("PassVersion11", afterRotations.passwordHistory.first().password)
            assertEquals("PassVersion2", afterRotations.passwordHistory.last().password)

            // Updating notes without changing password keeps history intact & does not duplicate current password
            fakeWall += 60_000L
            repo.saveItem(
                id = id,
                payload = afterRotations.copy(notes = "Updated notes only"),
                isFavorite = true
            )
            val afterNotesEdit = repo.getDecryptedItem(id)!!.payload as VaultSecretPayload.PasswordAccount
            assertEquals(10, afterNotesEdit.passwordHistory.size)
            assertEquals("PassVersion11", afterNotesEdit.passwordHistory.first().password)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `quick pin unlocks vault respects post reboot lock and auto clears after 10 failures`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val prefs = VaultPreferencesStore(context)
        var fakeElapsed = 10_000L
        var fakeWall = 1_700_000_000_000L
        val repo = VaultRepositoryImpl(
            context = context,
            preferencesStore = prefs,
            sessionManager = VaultSessionManager(),
            biometricManager = KeystoreBiometricManager(context),
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() },
            elapsedRealtimeProvider = { fakeElapsed },
            wallTimeProvider = { fakeWall }
        )

        try {
            Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 42)
            repo.initializeVault("StrongMaster!2026".toCharArray())
            repo.enableQuickPin("258963".toCharArray())
            assertTrue(repo.isQuickPinEnabled())

            repo.lockVault()
            assertFalse(repo.unlockWithQuickPin("000000".toCharArray()))
            assertTrue(repo.unlockWithQuickPin("258963".toCharArray()))

            // Reboot (boot count increments) blocks Quick PIN until Master Password is entered
            repo.lockVault()
            Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 43)
            assertTrue(repo.requiresPostRebootMasterPassword())
            assertFalse(repo.unlockWithQuickPin("258963".toCharArray()))
            assertTrue(repo.unlockWithMasterPassword("StrongMaster!2026".toCharArray()))

            repo.disableQuickPin()
            assertFalse(repo.isQuickPinEnabled())

            // Re-enable PIN and test 10 failed attempts -> wipes Quick PIN & triggers lockout
            repo.enableQuickPin("741852".toCharArray())
            repo.lockVault()
            for (attempt in 1..10) {
                assertFalse(repo.unlockWithQuickPin("999999".toCharArray()))
                val rem = repo.getRemainingUnlockLockoutMillis()
                if (rem > 0L) {
                    fakeElapsed += rem + 100L
                    fakeWall += rem + 100L
                }
            }
            assertFalse("Quick PIN must auto-wipe after 10 failed attempts", repo.isQuickPinEnabled())
            assertTrue(repo.unlockWithMasterPassword("StrongMaster!2026".toCharArray()))
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `trash auto purge deletes items older than 30 days and keeps fresh or active items`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        var fakeWall = 1_700_000_000_000L
        val repo = VaultRepositoryImpl(
            context = context,
            preferencesStore = VaultPreferencesStore(context),
            sessionManager = VaultSessionManager(),
            biometricManager = KeystoreBiometricManager(context),
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() },
            wallTimeProvider = { fakeWall }
        )

        try {
            repo.initializeVault("StrongMaster!2026".toCharArray())
            val oldTrashId = repo.saveItem(
                null,
                VaultSecretPayload.SecureNote("Old Trash Note", "Should purge"),
                false
            )
            val freshTrashId = repo.saveItem(
                null,
                VaultSecretPayload.SecureNote("Fresh Trash Note", "Should stay in trash"),
                false
            )
            val activeId = repo.saveItem(
                null,
                VaultSecretPayload.SecureNote("Active Note", "Never purged"),
                false
            )

            repo.deleteItem(oldTrashId)
            // Advance 20 days -> trash fresh item
            fakeWall += 20L * 24L * 60L * 60L * 1000L
            repo.deleteItem(freshTrashId)

            // Advance 11 more days -> oldTrash is 31 days old, freshTrash is 11 days old
            fakeWall += 11L * 24L * 60L * 60L * 1000L
            val purged = repo.purgeExpiredTrash(VaultRepository.DEFAULT_TRASH_RETENTION_MILLIS)
            assertEquals(1, purged)
            assertEquals(listOf(activeId), repo.getAllDecryptedItems().map { it.id })
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `repository encrypts and decrypts bank card crypto wallet software license passkey and custom fields`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        val repo = VaultRepositoryImpl(
            context = context,
            preferencesStore = VaultPreferencesStore(context),
            sessionManager = VaultSessionManager(),
            biometricManager = KeystoreBiometricManager(context),
            customOpenHelperFactoryProvider = { FrameworkSQLiteOpenHelperFactory() }
        )

        try {
            repo.initializeVault("StrongMaster!2026".toCharArray())
            val cardId = repo.saveItem(
                null,
                VaultSecretPayload.BankCard(
                    cardName = "Corporate Amex",
                    cardholderName = "Alice",
                    cardNumber = "378282246310005",
                    expiryMonth = "11",
                    expiryYear = "2028",
                    cvv = "4321",
                    customFields = listOf(CustomFieldEntry("Reward Tier", "Platinum", false))
                ),
                true
            )
            val walletId = repo.saveItem(
                null,
                VaultSecretPayload.CryptoWallet(
                    walletName = "Hardware Backup",
                    network = "Bitcoin",
                    publicAddress = "bc1qexample",
                    seedPhrase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
                ),
                false
            )
            val licenseId = repo.saveItem(
                null,
                VaultSecretPayload.SoftwareLicense(
                    productName = "WinRAR",
                    licenseKey = "WR-1234-ABCD",
                    registeredEmail = "alice@example.test"
                ),
                false
            )
            val passkeyId = repo.saveItem(
                null,
                VaultSecretPayload.PasskeyCredential(
                    relyingPartyId = "github.com",
                    relyingPartyName = "GitHub",
                    userName = "octocat",
                    userHandleBase64 = "dXNlcg",
                    credentialIdBase64 = "Y3JlZA",
                    privateKeyPkcs8Base64 = "cHJpdg",
                    publicKeySpkiBase64 = "cHVi",
                    signCount = 5L
                ),
                true
            )

            val card = repo.getDecryptedItem(cardId)!!.payload as VaultSecretPayload.BankCard
            assertEquals("4321", card.cvv)
            assertEquals("Platinum", card.customFields.single().value)

            val wallet = repo.getDecryptedItem(walletId)!!.payload as VaultSecretPayload.CryptoWallet
            assertEquals("Bitcoin", wallet.network)

            val license = repo.getDecryptedItem(licenseId)!!.payload as VaultSecretPayload.SoftwareLicense
            assertEquals("WR-1234-ABCD", license.licenseKey)

            val passkey = repo.getDecryptedItem(passkeyId)!!.payload as VaultSecretPayload.PasskeyCredential
            assertEquals(5L, passkey.signCount)
            assertEquals("github.com", passkey.relyingPartyId)
        } finally {
            repo.lockVault()
            context.deleteDatabase(VaultRoomDatabase.DATABASE_NAME)
        }
    }

    @Test
    fun `passkey crypto helper generates valid p256 keypair and verifiable ecdsa assertion signature`() {
        val material = PasskeyCryptoHelper.generateEcP256KeyPair()
        val challenge = PasskeyCryptoHelper.b64UrlEncode("test-challenge-12345".toByteArray(StandardCharsets.UTF_8))

        val regRequest = """
            {
              "rp": { "id": "example.com", "name": "Example" },
              "user": { "id": "dXNlcg", "name": "alice", "displayName": "Alice" },
              "challenge": "$challenge"
            }
        """.trimIndent()
        val regJson = JSONObject(
            PasskeyCryptoHelper.createRegistrationResponseJson(
                requestJson = regRequest,
                origin = "https://example.com",
                packageName = "com.android.chrome",
                clientDataHash = null,
                material = material
            )
        )
        assertEquals(material.credentialIdBase64Url, regJson.getString("id"))
        assertEquals(-7, regJson.getJSONObject("response").getInt("publicKeyAlgorithm"))

        val getRequest = """
            {
              "rpId": "example.com",
              "challenge": "$challenge"
            }
        """.trimIndent()
        val assertJson = JSONObject(
            PasskeyCryptoHelper.createAssertionResponseJson(
                requestJson = getRequest,
                origin = "https://example.com",
                packageName = "com.android.chrome",
                clientDataHash = null,
                credentialIdBase64Url = material.credentialIdBase64Url,
                privateKeyPkcs8Base64 = material.privateKeyPkcs8Base64,
                userHandleBase64Url = "dXNlcg",
                nextSignCount = 2L
            )
        )
        val response = assertJson.getJSONObject("response")
        val clientDataBytes = Base64.decode(response.getString("clientDataJSON"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val authDataBytes = Base64.decode(response.getString("authenticatorData"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val sigBytes = Base64.decode(response.getString("signature"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val clientDataHash = MessageDigest.getInstance("SHA-256").digest(clientDataBytes)
        val signedPayload = authDataBytes + clientDataHash

        val pubKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(PasskeyCryptoHelper.b64UrlDecode(material.publicKeySpkiBase64)))
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(pubKey)
            update(signedPayload)
        }
        assertTrue("Passkey assertion ECDSA signature must verify", verifier.verify(sigBytes))
    }

    @Test
    fun `autofill auto-copy 2fa lookup picks matching account totp for password login`() {
        val pwItem = DecryptedVaultItem(
            id = "pw-gh",
            category = VaultCategory.PASSWORD,
            title = "GitHub",
            subtitle = "octo@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "GitHub",
                email = "octo@example.test",
                password = "Secret!1",
                websiteUrl = "https://github.com/login"
            )
        )
        val totpOther = DecryptedVaultItem(
            id = "totp-other",
            category = VaultCategory.AUTHENTICATOR,
            title = "GitHub",
            subtitle = "work@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "GitHub",
                accountName = "work@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXQ"
            )
        )
        val totpExact = DecryptedVaultItem(
            id = "totp-exact",
            category = VaultCategory.AUTHENTICATOR,
            title = "GitHub",
            subtitle = "octo@example.test",
            isFavorite = false,
            createdAt = 1L,
            updatedAt = 1L,
            payload = VaultSecretPayload.AuthenticatorAccount(
                issuer = "GitHub",
                accountName = "octo@example.test",
                secretBase32 = "JBSWY3DPEHPK3PXP"
            )
        )

        val matched = AutofillAuthActivity.findMatchingTotpForPasswordItem(
            passwordItem = pwItem,
            allItems = listOf(pwItem, totpOther, totpExact),
            trustedWebDomain = "github.com",
            packageName = "com.android.chrome",
            certSha256 = null,
            linkedAppBindings = emptyMap(),
            linkedWebBindings = emptyMap()
        )
        assertNotNull(matched)
        assertEquals("totp-exact", matched!!.id)
    }

    @Test
    fun `security audit screen displays score breach button and triggers scan callback`() {
        val now = System.currentTimeMillis()
        val pw = DecryptedVaultItem(
            id = "pw-1",
            category = VaultCategory.PASSWORD,
            title = "WeakAccount",
            subtitle = "alice",
            isFavorite = false,
            createdAt = now,
            updatedAt = now,
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = "WeakAccount",
                username = "alice",
                password = "123",
                websiteUrl = "https://example.org",
                passwordUpdatedAt = now
            )
        )
        val report = SecurityAuditEngine.analyze(items = listOf(pw), nowMillis = now)
        var scanClicked = false

        composeTestRule.setContent {
            VaultMintTheme {
                SecurityAuditScreen(
                    report = report,
                    isCheckingBreaches = false,
                    lastBreachCheckMillis = null,
                    breachCheckError = null,
                    onRunBreachCheck = { scanClicked = true },
                    onItemClick = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Security Audit Center").assertExists()
        composeTestRule.onNodeWithTag("run_breach_check_button").performScrollTo().performClick()
        assertTrue(scanClicked)
        composeTestRule.onNode(hasScrollAction()).performScrollToNode(hasText("WeakAccount"))
        composeTestRule.onNodeWithText("WeakAccount").assertExists()
        composeTestRule.onNodeWithText("WEAK").assertExists()
    }
}
