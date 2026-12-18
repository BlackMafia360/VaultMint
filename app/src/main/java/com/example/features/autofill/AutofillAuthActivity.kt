package com.example.features.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.VaultMintApplication
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.data.local.AppSecurityPreferences
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.VaultMintTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AutofillAuthActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val app = application as VaultMintApplication
        val action = intent.action.orEmpty()
        val directItemId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        val domain = intent.getStringExtra(EXTRA_DOMAIN).orEmpty()
        val domainTrustedInitially = intent.getBooleanExtra(EXTRA_DOMAIN_TRUSTED, false)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val returnFillResponse = intent.getBooleanExtra(EXTRA_RETURN_FILL_RESPONSE, false)
        val certSha256 = intent.getStringExtra(EXTRA_CERT_SHA256).orEmpty().ifBlank {
            BrowserTrustAllowlist.getPackageSigningCertSha256(this, pkg).orEmpty()
        }
        val usernameId: AutofillId? = getAutofillIdExtra(EXTRA_USERNAME_ID)
        val passwordId: AutofillId? = getAutofillIdExtra(EXTRA_PASSWORD_ID)
        val otpId: AutofillId? = getAutofillIdExtra(EXTRA_OTP_ID)

        fun renderPickerUi() {
            setContent {
                val prefs by app.container.preferencesStore.securityPreferences
                    .collectAsStateWithLifecycle(initialValue = com.example.data.local.AppSecurityPreferences())
                LaunchedEffect(prefs.screenshotProtectionEnabled) {
                    if (prefs.screenshotProtectionEnabled) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
                VaultMintTheme(themeMode = prefs.themeMode) {
                    AutofillAuthScreen(
                        app = app,
                        prefs = prefs,
                        domain = domain,
                        domainTrustedInitially = domainTrustedInitially,
                        pkg = pkg,
                        certSha256 = certSha256,
                        isOtpRequest = otpId != null && passwordId == null,
                        hasOtpField = otpId != null,
                        hasPasswordOrUserField = usernameId != null || passwordId != null,
                        onRequestBiometricUnlock = { onUnlocked ->
                            launchBiometricPrompt(app, onUnlocked)
                        },
                        onCredentialPicked = { item, rememberNativeAppLink, rememberWebSiteHost, isCurrentDomainTrusted ->
                            if (rememberNativeAppLink && pkg.isNotBlank() && certSha256.isNotBlank()) {
                                app.container.preferencesStore.addLinkedAppBinding(
                                    itemId = item.id,
                                    packageName = pkg,
                                    certSha256 = certSha256
                                )
                            }
                            if (!rememberWebSiteHost.isNullOrBlank()) {
                                app.container.preferencesStore.addLinkedWebBinding(
                                    itemId = item.id,
                                    websiteHost = rememberWebSiteHost
                                )
                            }
                            if (item.payload is VaultSecretPayload.PasswordAccount &&
                                app.container.preferencesStore.getAutoCopy2faOnAutofill()
                            ) {
                                autoCopyMatchingTotpIfPresent(
                                    app = app,
                                    passwordItem = item,
                                    domain = if (isCurrentDomainTrusted) domain else null,
                                    pkg = pkg,
                                    certSha256 = certSha256
                                )
                            }
                            deliverAutofillResult(item, usernameId, passwordId, otpId, returnFillResponse)
                        },
                        onCancel = {
                            setResult(Activity.RESULT_CANCELED)
                            finish()
                        }
                    )
                }
            }
        }

        if (action == ACTION_AUTOFILL_DIRECT_WITH_2FA &&
            directItemId.isNotBlank() &&
            app.container.sessionManager.isUnlocked()
        ) {
            lifecycleScope.launch {
                val item = runCatching {
                    app.container.vaultRepository.getDecryptedItem(directItemId)
                }.getOrNull()
                if (item != null && app.container.sessionManager.isUnlocked()) {
                    if (item.payload is VaultSecretPayload.PasswordAccount &&
                        app.container.preferencesStore.getAutoCopy2faOnAutofill()
                    ) {
                        autoCopyMatchingTotpIfPresent(
                            app = app,
                            passwordItem = item,
                            domain = if (domainTrustedInitially) domain else null,
                            pkg = pkg,
                            certSha256 = certSha256
                        )
                    }
                    deliverAutofillResult(item, usernameId, passwordId, otpId, returnFillResponse = false)
                } else {
                    renderPickerUi()
                }
            }
        } else {
            renderPickerUi()
        }
    }

    private fun launchBiometricPrompt(
        app: VaultMintApplication,
        onUnlocked: () -> Unit
    ) {
        val scope = lifecycleScope
        scope.launch {
            if (app.container.vaultRepository.requiresPostRebootMasterPassword()) {
                Toast.makeText(
                    this@AutofillAuthActivity,
                    "Master Password is required once after reboot",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            val meta = app.container.preferencesStore.getCryptoMetadata()
            val bioWrapped = meta.biometricWrappedDek ?: return@launch
            when (val crypto = app.container.biometricManager.createDecryptCryptoObject(bioWrapped.nonceBase64)) {
                is BiometricCryptoResult.Ready -> {
                    app.container.biometricManager.showBiometricPrompt(
                        activity = this@AutofillAuthActivity,
                        title = "Unlock VaultMint Autofill",
                        subtitle = "Authenticate to unlock and match credentials",
                        negativeButtonText = "Use Password",
                        cryptoObject = crypto.cryptoObject,
                        onSuccess = { authResult ->
                            val cipher = authResult.cryptoObject?.cipher ?: return@showBiometricPrompt
                            scope.launch {
                                if (app.container.vaultRepository.unlockWithBiometric(cipher)) {
                                    onUnlocked()
                                }
                            }
                        },
                        onError = { /* allow fallback to PIN/MP */ }
                    )
                }
                else -> Unit
            }
        }
    }

    private suspend fun autoCopyMatchingTotpIfPresent(
        app: VaultMintApplication,
        passwordItem: DecryptedVaultItem,
        domain: String?,
        pkg: String?,
        certSha256: String?
    ) {
        val allItems = app.container.vaultRepository.getAllDecryptedItems()
        val linkedApps = app.container.preferencesStore.getLinkedAppBindings()
        val linkedWeb = app.container.preferencesStore.getLinkedWebBindings()
        val matchingAuth = findMatchingTotpForPasswordItem(
            passwordItem = passwordItem,
            allItems = allItems,
            trustedWebDomain = domain,
            packageName = pkg,
            certSha256 = certSha256,
            linkedAppBindings = linkedApps,
            linkedWebBindings = linkedWeb
        ) ?: return

        val authPayload = matchingAuth.payload as? VaultSecretPayload.AuthenticatorAccount ?: return
        val code = runCatching {
            TotpEngine.generateCode(
                secretBase32 = authPayload.secretBase32,
                periodSeconds = authPayload.periodSeconds,
                digits = authPayload.digits,
                algorithm = authPayload.algorithm
            ).code
        }.getOrNull() ?: return

        val prefs = app.container.preferencesStore.securityPreferences.first()
        app.container.clipboardManager.copySensitive(
            label = "VaultMint 2FA (${matchingAuth.title})",
            secretValue = code,
            clearAfterSeconds = prefs.clipboardTimeout.seconds
        )
        Toast.makeText(
            this,
            "2FA code copied (${matchingAuth.title})",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun getAutofillIdExtra(key: String): AutofillId? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }
    }

    private fun deliverAutofillResult(
        item: DecryptedVaultItem,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        otpId: AutofillId?,
        returnFillResponse: Boolean
    ) {
        val dataset = buildDataset(item, usernameId, passwordId, otpId)
        if (dataset == null) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val replyIntent = buildAuthenticationResultIntent(
            dataset = dataset,
            returnFillResponse = returnFillResponse
        )
        setResult(Activity.RESULT_OK, replyIntent)
        finish()
    }

    private fun buildDataset(
        item: DecryptedVaultItem,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        otpId: AutofillId?
    ): Dataset? {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, item.title)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }

        var filledAny = false
        when (val payload = item.payload) {
            is VaultSecretPayload.PasswordAccount -> {
                usernameId?.let { id ->
                    val value = payload.username.ifBlank { payload.email }
                    if (value.isNotBlank()) {
                        setDatasetText(builder, id, value, presentation)
                        filledAny = true
                    }
                }
                passwordId?.let { id ->
                    if (payload.password.isNotBlank()) {
                        setDatasetText(builder, id, payload.password, presentation)
                        filledAny = true
                    }
                }
            }
            is VaultSecretPayload.AuthenticatorAccount -> {
                otpId?.let { id ->
                    val code = runCatching {
                        TotpEngine.generateCode(
                            secretBase32 = payload.secretBase32,
                            periodSeconds = payload.periodSeconds,
                            digits = payload.digits,
                            algorithm = payload.algorithm
                        ).code
                    }.getOrNull()
                    if (!code.isNullOrBlank()) {
                        setDatasetText(builder, id, code, presentation)
                        filledAny = true
                    }
                }
            }
            else -> Unit
        }

        return if (filledAny) builder.build() else null
    }

    private fun setDatasetText(
        builder: Dataset.Builder,
        id: AutofillId,
        text: String,
        presentation: RemoteViews
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setValue(id, AutofillValue.forText(text), presentation)
        } else {
            @Suppress("DEPRECATION")
            builder.setValue(id, AutofillValue.forText(text))
        }
    }

    companion object {
        const val ACTION_AUTOFILL_DIRECT_WITH_2FA = "com.example.autofill.action.DIRECT_WITH_2FA"
        const val EXTRA_ITEM_ID = "extra_item_id"
        const val EXTRA_DOMAIN = "extra_domain"
        const val EXTRA_DOMAIN_TRUSTED = "extra_domain_trusted"
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_CERT_SHA256 = "extra_cert_sha256"
        const val EXTRA_RETURN_FILL_RESPONSE = "extra_return_fill_response"
        const val EXTRA_USERNAME_ID = "extra_username_id"
        const val EXTRA_PASSWORD_ID = "extra_password_id"
        const val EXTRA_OTP_ID = "extra_otp_id"

        private val GENERIC_SUBDOMAIN_LABELS = setOf(
            "www", "app", "auth", "login", "signin", "accounts", "account",
            "sso", "mail", "portal", "id", "my", "m", "web", "secure", "com", "org", "net", "io"
        )

        private fun normalizeAlphaNum(value: String): String =
            value.lowercase().replace(Regex("[^a-z0-9]"), "")

        internal fun buildAuthenticationResultIntent(
            dataset: Dataset,
            returnFillResponse: Boolean
        ): Intent {
            return Intent().apply {
                if (returnFillResponse) {
                    val response = FillResponse.Builder()
                        .addDataset(dataset)
                        .build()
                    putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
                } else {
                    putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
                }
            }
        }

        internal fun findMatchingTotpForPasswordItem(
            passwordItem: DecryptedVaultItem,
            allItems: List<DecryptedVaultItem>,
            trustedWebDomain: String?,
            packageName: String?,
            certSha256: String?,
            linkedAppBindings: Map<String, Set<String>>,
            linkedWebBindings: Map<String, Set<String>>
        ): DecryptedVaultItem? {
            val pwPayload = passwordItem.payload as? VaultSecretPayload.PasswordAccount ?: return null
            val savedHost = VaultMintAutofillService.extractHost(pwPayload.websiteUrl).takeIf { it.contains('.') }
            val candidateDomain = trustedWebDomain?.takeIf { it.isNotBlank() } ?: savedHost
            val targetEmail = pwPayload.email.ifBlank { pwPayload.username }.trim().lowercase()

            val strictMatches = VaultMintAutofillService.filterMatchingAuthenticators(
                items = allItems,
                trustedWebDomain = candidateDomain,
                packageName = packageName,
                certSha256 = certSha256,
                linkedAppBindings = linkedAppBindings,
                linkedWebBindings = linkedWebBindings
            )
            if (strictMatches.isNotEmpty()) {
                return strictMatches.firstOrNull { auth ->
                    val ap = auth.payload as? VaultSecretPayload.AuthenticatorAccount
                    targetEmail.isNotBlank() && ap?.accountName?.trim()?.lowercase() == targetEmail
                } ?: strictMatches.first()
            }

            // Account-scoped fallback for services not in OFFICIAL_DOMAIN_ISSUERS (e.g. Cutly / custom domains):
            // safe because [passwordItem] was already matched or explicitly chosen by the user.
            val hostTokens = listOfNotNull(candidateDomain, savedHost)
                .flatMap { host ->
                    val clean = VaultMintAutofillService.extractHost(host)
                    val labels = clean.split('.').dropLast(1)
                        .map { normalizeAlphaNum(it) }
                        .filter { it.length >= 3 && it !in GENERIC_SUBDOMAIN_LABELS }
                    listOf(normalizeAlphaNum(clean)) + labels
                }
                .filter { it.length >= 3 }
                .toSet()

            val serviceTokens = listOf(pwPayload.serviceName, passwordItem.title)
                .map { normalizeAlphaNum(it) }
                .filter { it.length >= 3 }
                .toSet()

            val candidateTokens = hostTokens + serviceTokens
            val accountMatches = allItems.filter { item ->
                val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@filter false
                val issuerRaw = auth.issuer.trim().ifBlank { item.title.trim() }
                val issuerNorm = normalizeAlphaNum(issuerRaw)
                val issuerHost = VaultMintAutofillService.extractHost(issuerRaw)
                val hostMatch = !savedHost.isNullOrBlank() &&
                    issuerHost.contains('.') &&
                    VaultMintAutofillService.isExactOrSubdomainMatch(savedHost, issuerHost)
                val tokenMatch = issuerNorm.length >= 3 && issuerNorm in candidateTokens
                hostMatch || tokenMatch
            }
            if (accountMatches.isEmpty()) return null

            return accountMatches.firstOrNull { auth ->
                val ap = auth.payload as? VaultSecretPayload.AuthenticatorAccount
                targetEmail.isNotBlank() && ap?.accountName?.trim()?.lowercase() == targetEmail
            } ?: accountMatches.first()
        }
    }
}

private data class AutofillCandidatePartitions(
    val verifiedMatches: List<DecryptedVaultItem>,
    val otherSearchableItems: List<DecryptedVaultItem>
)

@Composable
private fun AutofillAuthScreen(
    app: VaultMintApplication,
    prefs: AppSecurityPreferences,
    domain: String,
    domainTrustedInitially: Boolean,
    pkg: String,
    certSha256: String,
    isOtpRequest: Boolean,
    hasOtpField: Boolean,
    hasPasswordOrUserField: Boolean,
    onRequestBiometricUnlock: (onUnlocked: () -> Unit) -> Unit,
    onCredentialPicked: suspend (DecryptedVaultItem, Boolean, String?, Boolean) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var useQuickPin by remember { mutableStateOf(false) }
    var canBiometricUnlock by remember { mutableStateOf(false) }
    var canQuickPinUnlock by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var domainTrusted by remember { mutableStateOf(domainTrustedInitially) }
    var partitions by remember { mutableStateOf<AutofillCandidatePartitions?>(null) }
    var pendingUnverifiedConfirm by remember { mutableStateOf<DecryptedVaultItem?>(null) }
    var rememberNativeLink by remember { mutableStateOf(false) }
    var rememberWebLink by remember { mutableStateOf(false) }

    suspend fun loadCandidatePartitions(isTrusted: Boolean): AutofillCandidatePartitions {
        val all = app.container.vaultRepository.getAllDecryptedItems()
        val linkedBindings = app.container.preferencesStore.getLinkedAppBindings()
        val linkedWebBindings = app.container.preferencesStore.getLinkedWebBindings()
        val trustedDomain = if (isTrusted) domain else null

        val verified = mutableListOf<DecryptedVaultItem>()
        val allEligible = mutableListOf<DecryptedVaultItem>()

        if (hasOtpField) {
            verified += VaultMintAutofillService.filterMatchingAuthenticators(
                items = all,
                trustedWebDomain = trustedDomain,
                packageName = pkg,
                certSha256 = certSha256,
                linkedAppBindings = linkedBindings,
                linkedWebBindings = linkedWebBindings
            )
            allEligible += all.filter { it.payload is VaultSecretPayload.AuthenticatorAccount }
        }
        if (hasPasswordOrUserField) {
            verified += VaultMintAutofillService.filterMatchingAccounts(
                items = all,
                trustedWebDomain = trustedDomain,
                packageName = pkg,
                certSha256 = certSha256,
                linkedAppBindings = linkedBindings
            )
            allEligible += all.filter { it.payload is VaultSecretPayload.PasswordAccount }
        }

        val uniqueVerified = verified.distinctBy { it.id }
        val verifiedIds = uniqueVerified.map { it.id }.toSet()
        val others = allEligible.distinctBy { it.id }.filterNot { it.id in verifiedIds }
        return AutofillCandidatePartitions(
            verifiedMatches = uniqueVerified,
            otherSearchableItems = others
        )
    }

    LaunchedEffect(prefs.biometricEnabled, prefs.quickPinEnabled) {
        if (app.container.sessionManager.isUnlocked()) {
            partitions = loadCandidatePartitions(domainTrusted)
        } else {
            val needsRebootMp = app.container.vaultRepository.requiresPostRebootMasterPassword()
            val bioCapable = app.container.biometricManager.checkCapability() == BiometricCapability.AVAILABLE
            canBiometricUnlock = prefs.biometricEnabled && bioCapable && !needsRebootMp
            canQuickPinUnlock = prefs.quickPinEnabled && !needsRebootMp
            if (canQuickPinUnlock) useQuickPin = true
            if (canBiometricUnlock) {
                onRequestBiometricUnlock {
                    scope.launch { partitions = loadCandidatePartitions(domainTrusted) }
                }
            }
        }
    }

    pendingUnverifiedConfirm?.let { candidate ->
        val normalizedHost = VaultMintAutofillService.extractHost(domain)
        val targetLabel = buildString {
            if (domain.isNotBlank()) {
                append(domain)
                if (!domainTrusted) append(" (unverified browser)")
            } else if (pkg.isNotBlank()) {
                append(pkg)
            } else {
                append("this app")
            }
        }
        val canRememberNativeApp = domain.isBlank() && pkg.isNotBlank() && certSha256.isNotBlank()
        val canRememberWebSite = candidate.payload is VaultSecretPayload.AuthenticatorAccount &&
            domainTrusted && normalizedHost.contains('.')

        AlertDialog(
            onDismissRequest = {
                pendingUnverifiedConfirm = null
                rememberNativeLink = false
                rememberWebLink = false
            },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Confirm Unmatched Autofill") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "\"${candidate.title}\" does not match $targetLabel. Only fill this secret if you are sure you trust this destination.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (canRememberNativeApp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = rememberNativeLink,
                                onCheckedChange = { rememberNativeLink = it },
                                modifier = Modifier.testTag("remember_native_app_link_checkbox")
                            )
                            Text(
                                text = "Remember link for $pkg (verified certificate)",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (canRememberWebSite) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Checkbox(
                                checked = rememberWebLink,
                                onCheckedChange = { rememberWebLink = it },
                                modifier = Modifier.testTag("remember_web_site_link_checkbox")
                            )
                            Text(
                                text = "Remember 2FA link for $normalizedHost",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val shouldLinkApp = rememberNativeLink && canRememberNativeApp
                        val hostToLink = if (rememberWebLink && canRememberWebSite) normalizedHost else null
                        pendingUnverifiedConfirm = null
                        rememberNativeLink = false
                        rememberWebLink = false
                        scope.launch { onCredentialPicked(candidate, shouldLinkApp, hostToLink, domainTrusted) }
                    },
                    modifier = Modifier.testTag("confirm_unverified_autofill_button")
                ) {
                    Text("Fill Anyway")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingUnverifiedConfirm = null
                        rememberNativeLink = false
                        rememberWebLink = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (isOtpRequest) "VaultMint 2FA Autofill" else "VaultMint Autofill",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = when {
                    domain.isNotBlank() && domainTrusted -> "Verified site: $domain ($pkg)"
                    domain.isNotBlank() && !domainTrusted -> "Unverified browser domain: $domain ($pkg)"
                    pkg.isNotBlank() -> "Target app: $pkg"
                    else -> "Target: App Form"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (domain.isNotBlank() && !domainTrusted) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )

            val loadedPartitions = partitions
            if (loadedPartitions == null) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text(if (useQuickPin) "Quick PIN (4-8 digits)" else "Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (useQuickPin) KeyboardType.NumberPassword else KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("autofill_master_password_input")
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (canQuickPinUnlock) {
                    TextButton(onClick = { useQuickPin = !useQuickPin; password = ""; error = null }) {
                        Icon(Icons.Outlined.Pin, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (useQuickPin) "Use Master Password instead" else "Use Quick PIN instead")
                    }
                }
                if (canBiometricUnlock) {
                    OutlinedButton(
                        onClick = {
                            onRequestBiometricUnlock {
                                scope.launch { partitions = loadCandidatePartitions(domainTrusted) }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("autofill_biometric_button")
                    ) {
                        Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Unlock with Biometrics")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                val lockoutMs = app.container.vaultRepository.getRemainingUnlockLockoutMillis()
                                if (lockoutMs > 0L) {
                                    val secs = ((lockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                                    error = "Too many failed attempts. Try again in ${secs}s."
                                    return@launch
                                }
                                val chars = password.toCharArray()
                                password = ""
                                val ok = if (useQuickPin) {
                                    app.container.vaultRepository.unlockWithQuickPin(chars)
                                } else {
                                    app.container.vaultRepository.unlockWithMasterPassword(chars)
                                }
                                if (ok) {
                                    partitions = loadCandidatePartitions(domainTrusted)
                                } else {
                                    val nextLockoutMs = app.container.vaultRepository.getRemainingUnlockLockoutMillis()
                                    error = if (nextLockoutMs > 0L) {
                                        val secs = ((nextLockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                                        "Incorrect credentials. Wait ${secs}s before retrying."
                                    } else if (useQuickPin) {
                                        "Incorrect Quick PIN."
                                    } else {
                                        "Incorrect Master Password."
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Unlock & Match")
                    }
                }
            } else {
                if (domain.isNotBlank() && !domainTrusted && pkg in BrowserTrustAllowlist.KNOWN_BROWSER_PACKAGES && certSha256.isNotBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "This browser certificate is not trusted yet, so \"$domain\" is not auto-matched.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "SHA-256: ${BrowserTrustAllowlist.formatColonFingerprint(certSha256).take(29)}...",
                                style = MonoCodeStyle,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        app.container.preferencesStore.setTrustedBrowserCert(pkg, certSha256, true)
                                        domainTrusted = true
                                        partitions = loadCandidatePartitions(isTrusted = true)
                                    }
                                }
                            ) {
                                Text("Trust This Browser & Match")
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search all vault items (manual override)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("autofill_manual_search_input")
                )

                val q = searchQuery.trim().lowercase()
                val visibleVerified = remember(loadedPartitions.verifiedMatches, q) {
                    if (q.isEmpty()) loadedPartitions.verifiedMatches
                    else loadedPartitions.verifiedMatches.filter { matchesSearchQuery(it, q) }
                }
                val visibleOthers = remember(loadedPartitions.otherSearchableItems, q) {
                    if (q.isEmpty()) emptyList()
                    else loadedPartitions.otherSearchableItems.filter { matchesSearchQuery(it, q) }
                }

                if (visibleVerified.isEmpty() && visibleOthers.isEmpty()) {
                    Text(
                        text = if (q.isEmpty()) {
                            "No verified matches for this target. Use search above if you want to manually select another entry."
                        } else {
                            "No saved entries match \"$searchQuery\"."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = onCancel) { Text("Close") }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (visibleVerified.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Verified Matches",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            items(visibleVerified, key = { "v_${it.id}" }) { item ->
                                AutofillCandidateCard(
                                    item = item,
                                    isVerified = true,
                                    onClick = { scope.launch { onCredentialPicked(item, false, null, domainTrusted) } }
                                )
                            }
                        }

                        if (visibleOthers.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Other Vault Items (Unverified — Confirmation Required)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            items(visibleOthers, key = { "u_${it.id}" }) { item ->
                                AutofillCandidateCard(
                                    item = item,
                                    isVerified = false,
                                    onClick = {
                                        rememberNativeLink = false
                                        rememberWebLink = false
                                        pendingUnverifiedConfirm = item
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun matchesSearchQuery(item: DecryptedVaultItem, queryLower: String): Boolean {
    val folder = (item.payload as? VaultSecretPayload.AuthenticatorAccount)?.folderName.orEmpty()
    val url = (item.payload as? VaultSecretPayload.PasswordAccount)?.websiteUrl.orEmpty()
    return item.title.lowercase().contains(queryLower) ||
        item.subtitle.lowercase().contains(queryLower) ||
        folder.lowercase().contains(queryLower) ||
        url.lowercase().contains(queryLower)
}

@Composable
private fun AutofillCandidateCard(
    item: DecryptedVaultItem,
    isVerified: Boolean,
    onClick: () -> Unit
) {
    val authPayload = item.payload as? VaultSecretPayload.AuthenticatorAccount
    val passwordPayload = item.payload as? VaultSecretPayload.PasswordAccount
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("autofill_candidate_${item.id}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (isVerified) Icons.Outlined.VerifiedUser else Icons.Outlined.WarningAmber,
                    contentDescription = if (isVerified) "Verified Match" else "Unverified Item",
                    tint = if (isVerified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(4.dp))
            val sub = buildString {
                append(item.subtitle.ifBlank { "Account" })
                if (passwordPayload != null && passwordPayload.websiteUrl.isNotBlank()) {
                    append(" • ${passwordPayload.websiteUrl}")
                }
                if (authPayload != null && authPayload.folderName.isNotBlank()) {
                    append(" • ${authPayload.folderName}")
                }
            }
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (authPayload != null) {
                val code = runCatching {
                    TotpEngine.generateCode(
                        secretBase32 = authPayload.secretBase32,
                        periodSeconds = authPayload.periodSeconds,
                        digits = authPayload.digits,
                        algorithm = authPayload.algorithm
                    ).code
                }.getOrNull()
                if (code != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = code,
                        style = MonoCodeStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
