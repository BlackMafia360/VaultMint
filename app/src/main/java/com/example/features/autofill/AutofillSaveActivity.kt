package com.example.features.autofill

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.VaultMintApplication
import com.example.core.backup.AutoBackupTrigger
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.data.local.AppSecurityPreferences
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordOptions
import com.example.ui.theme.VaultMintTheme
import kotlinx.coroutines.launch

class AutofillSaveActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val app = application as VaultMintApplication
        val username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
        val domain = intent.getStringExtra(EXTRA_DOMAIN).orEmpty()
        val domainTrusted = intent.getBooleanExtra(EXTRA_DOMAIN_TRUSTED, false)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val certSha256 = intent.getStringExtra(EXTRA_CERT_SHA256).orEmpty().ifBlank {
            BrowserTrustAllowlist.getPackageSigningCertSha256(this, pkg).orEmpty()
        }

        setContent {
            val prefs by app.container.preferencesStore.securityPreferences
                .collectAsStateWithLifecycle(initialValue = AppSecurityPreferences())

            LaunchedEffect(prefs.screenshotProtectionEnabled) {
                if (prefs.screenshotProtectionEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            VaultMintTheme(themeMode = prefs.themeMode) {
                AutofillSaveScreen(
                    app = app,
                    prefs = prefs,
                    username = username,
                    password = password,
                    domain = domain,
                    domainTrusted = domainTrusted,
                    pkg = pkg,
                    certSha256 = certSha256,
                    onLaunchBiometric = { onUnlocked -> launchBiometricUnlock(app, onUnlocked) },
                    onSaved = { label ->
                        Toast.makeText(this, "Saved $label to VaultMint", Toast.LENGTH_SHORT).show()
                        setResult(Activity.RESULT_OK)
                        finish()
                    },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    private fun launchBiometricUnlock(
        app: VaultMintApplication,
        onUnlocked: () -> Unit
    ) {
        val scope = lifecycleScope
        scope.launch {
            if (app.container.vaultRepository.requiresPostRebootMasterPassword()) {
                Toast.makeText(
                    this@AutofillSaveActivity,
                    "Master Password required once after reboot",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            val meta = app.container.preferencesStore.getCryptoMetadata()
            val bioWrapped = meta.biometricWrappedDek ?: return@launch
            when (val res = app.container.biometricManager.createDecryptCryptoObject(bioWrapped.nonceBase64)) {
                is BiometricCryptoResult.Ready -> {
                    app.container.biometricManager.showBiometricPrompt(
                        activity = this@AutofillSaveActivity,
                        title = "Unlock VaultMint",
                        subtitle = "Authenticate to save login credentials",
                        negativeButtonText = "Use Password",
                        cryptoObject = res.cryptoObject,
                        onSuccess = { authResult ->
                            val cipher = authResult.cryptoObject?.cipher ?: return@showBiometricPrompt
                            scope.launch {
                                if (app.container.vaultRepository.unlockWithBiometric(cipher)) {
                                    onUnlocked()
                                }
                            }
                        },
                        onError = { /* user fell back */ }
                    )
                }
                else -> Unit
            }
        }
    }

    companion object {
        const val EXTRA_USERNAME = "extra_save_username"
        const val EXTRA_PASSWORD = "extra_save_password"
        const val EXTRA_DOMAIN = "extra_save_domain"
        const val EXTRA_DOMAIN_TRUSTED = "extra_save_domain_trusted"
        const val EXTRA_PACKAGE = "extra_save_package"
        const val EXTRA_CERT_SHA256 = "extra_save_cert"
    }
}

@Composable
private fun AutofillSaveScreen(
    app: VaultMintApplication,
    prefs: AppSecurityPreferences,
    username: String,
    password: String,
    domain: String,
    domainTrusted: Boolean,
    pkg: String,
    certSha256: String,
    onLaunchBiometric: (onUnlocked: () -> Unit) -> Unit,
    onSaved: (String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(app.container.sessionManager.isUnlocked()) }
    var canQuickPin by remember { mutableStateOf(false) }
    var useQuickPin by remember { mutableStateOf(false) }
    var secretInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val extractedHost = remember(domain) { VaultMintAutofillService.extractHost(domain) }
    var serviceTitle by remember {
        mutableStateOf(
            extractedHost.takeIf { it.isNotBlank() }
                ?.substringBefore('.')?.replaceFirstChar { it.uppercase() }
                ?: pkg.substringAfterLast('.').takeIf { it.isNotBlank() }
                    ?.replaceFirstChar { it.uppercase() }
                ?: "Saved Login"
        )
    }
    var userInput by remember { mutableStateOf(username) }
    var passwordInput by remember { mutableStateOf(password) }
    var showPasswordInput by remember { mutableStateOf(false) }
    var websiteUrlInput by remember {
        mutableStateOf(
            when {
                extractedHost.contains('.') -> "https://$extractedHost"
                pkg.isNotBlank() -> "androidapp://$pkg"
                else -> ""
            }
        )
    }
    val canOfferBrowserTrust = domain.isNotBlank() &&
        !domainTrusted &&
        pkg in BrowserTrustAllowlist.KNOWN_BROWSER_PACKAGES &&
        certSha256.isNotBlank()
    var trustBrowser by remember { mutableStateOf(canOfferBrowserTrust) }
    var canBiometric by remember { mutableStateOf(false) }

    LaunchedEffect(prefs.biometricEnabled, prefs.quickPinEnabled, unlocked) {
        if (!unlocked) {
            val needsRebootMp = app.container.vaultRepository.requiresPostRebootMasterPassword()
            canQuickPin = prefs.quickPinEnabled && !needsRebootMp
            useQuickPin = canQuickPin
            if (prefs.biometricEnabled) {
                val capable = app.container.biometricManager.checkCapability() == BiometricCapability.AVAILABLE
                canBiometric = capable && !needsRebootMp
                if (canBiometric) {
                    onLaunchBiometric { unlocked = true }
                }
            }
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Save, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Save Login to VaultMint", style = MaterialTheme.typography.headlineSmall)
            }
            Text(
                text = when {
                    domain.isNotBlank() -> "Site: $domain"
                    pkg.isNotBlank() -> "App: $pkg"
                    else -> "Autofill submission"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!unlocked) {
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it; error = null },
                    label = { Text(if (useQuickPin) "Quick PIN (4-8 digits)" else "Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (useQuickPin) KeyboardType.NumberPassword else KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("autofill_save_unlock_input")
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (canQuickPin) {
                    TextButton(onClick = { useQuickPin = !useQuickPin; secretInput = ""; error = null }) {
                        Icon(Icons.Outlined.Pin, contentDescription = null)
                        Spacer(Modifier.height(4.dp))
                        Text(if (useQuickPin) "Use Master Password instead" else "Use Quick PIN instead")
                    }
                }
                if (canBiometric) {
                    OutlinedButton(
                        onClick = { onLaunchBiometric { unlocked = true } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                        Spacer(Modifier.height(4.dp))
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
                                    error = "Locked out for ${secs}s."
                                    return@launch
                                }
                                val chars = secretInput.toCharArray()
                                secretInput = ""
                                val ok = if (useQuickPin) {
                                    app.container.vaultRepository.unlockWithQuickPin(chars)
                                } else {
                                    app.container.vaultRepository.unlockWithMasterPassword(chars)
                                }
                                if (ok) {
                                    unlocked = true
                                } else {
                                    error = if (useQuickPin) {
                                        "Incorrect Quick PIN (or Master Password required after reboot)."
                                    } else {
                                        "Incorrect Master Password."
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Unlock & Continue")
                    }
                }
            } else {
                if (password.isBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "This browser hid the password text after form submit. Paste or enter the password below so VaultMint can save it securely.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = serviceTitle,
                            onValueChange = { serviceTitle = it; saveError = null },
                            label = { Text("Service Name") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_save_service_input")
                        )
                        OutlinedTextField(
                            value = userInput,
                            onValueChange = { userInput = it; saveError = null },
                            label = { Text("Username or Email") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_save_username_input")
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it; saveError = null },
                            label = { Text("Password *") },
                            visualTransformation = if (showPasswordInput) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false
                            ),
                            singleLine = true,
                            trailingIcon = {
                                Row {
                                    IconButton(onClick = { showPasswordInput = !showPasswordInput }) {
                                        Icon(
                                            imageVector = if (showPasswordInput) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = if (showPasswordInput) "Hide password" else "Reveal password"
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            passwordInput = PasswordGenerator.generate(PasswordOptions(length = 20))
                                            saveError = null
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoFixHigh,
                                            contentDescription = "Generate strong password"
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_save_password_input")
                        )
                        OutlinedTextField(
                            value = websiteUrlInput,
                            onValueChange = { websiteUrlInput = it; saveError = null },
                            label = { Text("Website URL or App ID") },
                            placeholder = { Text("https://example.com") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_save_url_input")
                        )
                    }
                }

                if (canOfferBrowserTrust) {
                    val browserLabel = remember(pkg) {
                        runCatching {
                            val appInfo = context.packageManager.getApplicationInfo(pkg, 0)
                            context.packageManager.getApplicationLabel(appInfo).toString()
                        }.getOrDefault(pkg)
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = trustBrowser,
                                onCheckedChange = { trustBrowser = it },
                                modifier = Modifier.testTag("autofill_save_trust_browser_checkbox")
                            )
                            Text(
                                text = "Trust $browserLabel for future website autofill ($extractedHost)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                saveError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Discard")
                    }
                    Button(
                        enabled = !isSaving && passwordInput.isNotEmpty(),
                        onClick = {
                            if (passwordInput.isEmpty()) {
                                saveError = "Enter the password before saving."
                                return@Button
                            }
                            isSaving = true
                            saveError = null
                            scope.launch {
                                try {
                                    if (canOfferBrowserTrust && trustBrowser) {
                                        app.container.preferencesStore.setTrustedBrowserCert(pkg, certSha256, true)
                                    }
                                    val effectiveDomainTrusted = domainTrusted || (canOfferBrowserTrust && trustBrowser)
                                    val allItems = app.container.vaultRepository.getAllDecryptedItems()
                                    val bindings = app.container.preferencesStore.getLinkedAppBindings()
                                    val decision = AutofillSavePlanner.planSaveDecision(
                                        existingItems = allItems,
                                        submission = ExtractedSaveSubmission(
                                            username = userInput,
                                            password = passwordInput,
                                            webDomain = domain.ifBlank { null },
                                            packageName = pkg.ifBlank { null },
                                            hasPasswordField = true
                                        ),
                                        domainTrusted = effectiveDomainTrusted,
                                        callingCertSha256 = certSha256.ifBlank { null },
                                        linkedAppBindings = bindings,
                                        preferredServiceName = serviceTitle,
                                        overrideWebsiteUrl = websiteUrlInput.trim().takeIf { it.isNotBlank() }
                                    )
                                    when (decision) {
                                        is AutofillSaveDecision.CreateNew -> {
                                            val savedId = app.container.vaultRepository.saveItem(
                                                id = null,
                                                payload = decision.payload,
                                                isFavorite = false
                                            )
                                            if (decision.linkNativeApp && pkg.isNotBlank() && certSha256.isNotBlank()) {
                                                app.container.preferencesStore.addLinkedAppBinding(savedId, pkg, certSha256)
                                            }
                                            AutoBackupTrigger.scheduleIfEnabled(app)
                                            onSaved(decision.payload.serviceName)
                                        }
                                        is AutofillSaveDecision.UpdateExisting -> {
                                            app.container.vaultRepository.saveItem(
                                                id = decision.existingId,
                                                payload = decision.payload,
                                                isFavorite = decision.isFavorite
                                            )
                                            if (decision.linkNativeApp && pkg.isNotBlank() && certSha256.isNotBlank()) {
                                                app.container.preferencesStore.addLinkedAppBinding(
                                                    decision.existingId, pkg, certSha256
                                                )
                                            }
                                            AutoBackupTrigger.scheduleIfEnabled(app)
                                            onSaved(decision.payload.serviceName)
                                        }
                                        AutofillSaveDecision.AlreadyUpToDate -> {
                                            onSaved(serviceTitle)
                                        }
                                        AutofillSaveDecision.IgnoreBlankPassword -> {
                                            isSaving = false
                                            saveError = "Enter a password before saving."
                                        }
                                    }
                                } catch (t: Throwable) {
                                    isSaving = false
                                    saveError = t.localizedMessage ?: "Failed to save login. Unlock vault and retry."
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("confirm_autofill_save_button")
                    ) {
                        Text(if (isSaving) "Saving..." else "Save Login")
                    }
                }
            }
        }
    }
}
