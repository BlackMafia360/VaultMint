package com.example.features.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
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
import androidx.lifecycle.lifecycleScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.VaultMintApplication
import com.example.core.backup.AutoBackupTrigger
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.data.local.AppSecurityPreferences
import com.example.data.models.VaultSecretPayload
import com.example.ui.theme.VaultMintTheme
import kotlinx.coroutines.launch
import org.json.JSONObject

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class CredentialProviderActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val app = application as VaultMintApplication
        val action = intent.action.orEmpty()
        val itemId = intent.getStringExtra(VaultMintCredentialProviderService.EXTRA_ITEM_ID).orEmpty()

        val createRequest = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
        val getRequest = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
        val beginGetRequest = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)

        val rpIdHint = intent.getStringExtra(VaultMintCredentialProviderService.EXTRA_RP_ID).orEmpty()
        val userHint = intent.getStringExtra(VaultMintCredentialProviderService.EXTRA_USER_NAME).orEmpty()

        setContent {
            val prefs by app.container.preferencesStore.securityPreferences
                .collectAsStateWithLifecycle(initialValue = AppSecurityPreferences())

            VaultMintTheme(themeMode = prefs.themeMode) {
                CredentialProviderPromptScreen(
                    app = app,
                    prefs = prefs,
                    title = when (action) {
                        VaultMintCredentialProviderService.ACTION_CREATE_PASSKEY -> "Create Passkey"
                        VaultMintCredentialProviderService.ACTION_GET_PASSKEY -> "Sign in with Passkey"
                        VaultMintCredentialProviderService.ACTION_GET_PASSWORD -> "Use Saved Password"
                        else -> "Unlock VaultMint Credentials"
                    },
                    subtitle = buildString {
                        if (rpIdHint.isNotBlank()) append("Site: $rpIdHint")
                        if (userHint.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(userHint)
                        }
                        if (isEmpty()) append("Authenticate to proceed safely.")
                    },
                    onLaunchBiometric = { onUnlocked -> launchBiometric(app, onUnlocked) },
                    onAuthorized = {
                        try {
                            when {
                                action == VaultMintCredentialProviderService.ACTION_CREATE_PASSKEY && createRequest != null -> {
                                    handleCreatePasskey(app, createRequest)
                                }
                                action == VaultMintCredentialProviderService.ACTION_UNLOCK_GET_CREDENTIALS && beginGetRequest != null -> {
                                    val all = app.container.vaultRepository.getAllDecryptedItems()
                                    val linkedBindings = app.container.preferencesStore.getLinkedAppBindings()
                                    val response = VaultMintCredentialProviderService.buildBeginGetResponse(
                                        context = this,
                                        request = beginGetRequest,
                                        allItems = all,
                                        linkedAppBindings = linkedBindings
                                    )
                                    val result = Intent()
                                    PendingIntentHandler.setBeginGetCredentialResponse(result, response)
                                    setResult(Activity.RESULT_OK, result)
                                    finish()
                                }
                                action == VaultMintCredentialProviderService.ACTION_GET_PASSKEY && getRequest != null -> {
                                    handleGetPasskey(app, itemId, getRequest)
                                }
                                action == VaultMintCredentialProviderService.ACTION_GET_PASSWORD -> {
                                    handleGetPassword(app, itemId)
                                }
                                else -> finishCanceled(action)
                            }
                        } catch (t: Throwable) {
                            val result = Intent()
                            val msg = t.localizedMessage ?: "Credential operation failed"
                            if (action == VaultMintCredentialProviderService.ACTION_CREATE_PASSKEY) {
                                PendingIntentHandler.setCreateCredentialException(
                                    result,
                                    androidx.credentials.exceptions.CreateCredentialUnknownException(msg)
                                )
                            } else {
                                PendingIntentHandler.setGetCredentialException(
                                    result,
                                    GetCredentialUnknownException(msg)
                                )
                            }
                            setResult(Activity.RESULT_OK, result)
                            finish()
                        }
                    },
                    onCancel = { finishCanceled(action) }
                )
            }
        }
    }

    private suspend fun handleCreatePasskey(
        app: VaultMintApplication,
        request: androidx.credentials.provider.ProviderCreateCredentialRequest
    ) {
        val pkReq = request.callingRequest as? CreatePublicKeyCredentialRequest
        if (pkReq == null) {
            finishCanceled(VaultMintCredentialProviderService.ACTION_CREATE_PASSKEY)
            return
        }
        val reqObj = runCatching { JSONObject(pkReq.requestJson) }.getOrElse { JSONObject() }
        val rpObj = reqObj.optJSONObject("rp")
        val userObj = reqObj.optJSONObject("user")
        val rpId = rpObj?.optString("id").orEmpty().ifBlank { request.callingAppInfo.packageName }
        val rpName = rpObj?.optString("name").orEmpty().ifBlank { rpId }
        val userName = userObj?.optString("name").orEmpty()
        val userDisplayName = userObj?.optString("displayName").orEmpty().ifBlank { userName }
        val userHandle = userObj?.optString("id").orEmpty()
        val callingPkg = request.callingAppInfo.packageName
        val resolvedOrigin = runCatching {
            request.callingAppInfo.getOrigin(PRIVILEGED_BROWSERS_JSON)
        }.getOrNull().orEmpty().ifBlank { "https://$rpId" }

        val material = PasskeyCryptoHelper.generateEcP256KeyPair()
        val regJson = PasskeyCryptoHelper.createRegistrationResponseJson(
            requestJson = pkReq.requestJson,
            origin = resolvedOrigin,
            packageName = callingPkg,
            clientDataHash = pkReq.clientDataHash,
            material = material
        )

        app.container.vaultRepository.saveItem(
            id = null,
            payload = VaultSecretPayload.PasskeyCredential(
                relyingPartyId = rpId,
                relyingPartyName = rpName,
                userName = userName,
                userDisplayName = userDisplayName,
                userHandleBase64 = userHandle,
                credentialIdBase64 = material.credentialIdBase64Url,
                privateKeyPkcs8Base64 = material.privateKeyPkcs8Base64,
                publicKeySpkiBase64 = material.publicKeySpkiBase64,
                signCount = 0L,
                origin = resolvedOrigin,
                packageName = callingPkg
            ),
            isFavorite = false
        )
        AutoBackupTrigger.scheduleIfEnabled(app)

        val result = Intent()
        PendingIntentHandler.setCreateCredentialResponse(result, CreatePublicKeyCredentialResponse(regJson))
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private suspend fun handleGetPasskey(
        app: VaultMintApplication,
        itemId: String,
        request: androidx.credentials.provider.ProviderGetCredentialRequest
    ) {
        val item = app.container.vaultRepository.getDecryptedItem(itemId)
        val passkey = item?.payload as? VaultSecretPayload.PasskeyCredential
        val pkOption = request.credentialOptions
            .filterIsInstance<androidx.credentials.GetPublicKeyCredentialOption>()
            .firstOrNull()
        if (passkey == null || pkOption == null) {
            val result = Intent()
            PendingIntentHandler.setGetCredentialException(
                result,
                GetCredentialUnknownException("Passkey not found in VaultMint")
            )
            setResult(Activity.RESULT_OK, result)
            finish()
            return
        }

        val callingPkg = request.callingAppInfo.packageName
        val resolvedOrigin = runCatching {
            request.callingAppInfo.getOrigin(PRIVILEGED_BROWSERS_JSON)
        }.getOrNull().orEmpty().ifBlank { passkey.origin.ifBlank { "https://${passkey.relyingPartyId}" } }

        val nextSignCount = passkey.signCount + 1L
        val assertionJson = PasskeyCryptoHelper.createAssertionResponseJson(
            requestJson = pkOption.requestJson,
            origin = resolvedOrigin,
            packageName = callingPkg,
            clientDataHash = pkOption.clientDataHash,
            credentialIdBase64Url = passkey.credentialIdBase64,
            privateKeyPkcs8Base64 = passkey.privateKeyPkcs8Base64,
            userHandleBase64Url = passkey.userHandleBase64,
            nextSignCount = nextSignCount
        )

        app.container.vaultRepository.saveItem(
            id = item.id,
            payload = passkey.copy(signCount = nextSignCount),
            isFavorite = item.isFavorite
        )

        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            GetCredentialResponse(PublicKeyCredential(assertionJson))
        )
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private suspend fun handleGetPassword(
        app: VaultMintApplication,
        itemId: String
    ) {
        val item = app.container.vaultRepository.getDecryptedItem(itemId)
        val pw = item?.payload as? VaultSecretPayload.PasswordAccount
        if (pw == null) {
            val result = Intent()
            PendingIntentHandler.setGetCredentialException(
                result,
                GetCredentialUnknownException("Password credential unavailable")
            )
            setResult(Activity.RESULT_OK, result)
            finish()
            return
        }
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            GetCredentialResponse(PasswordCredential(pw.username.ifBlank { pw.email }, pw.password))
        )
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun finishCanceled(action: String) {
        val result = Intent()
        if (action == VaultMintCredentialProviderService.ACTION_CREATE_PASSKEY) {
            PendingIntentHandler.setCreateCredentialException(
                result,
                CreateCredentialCancellationException("User cancelled passkey creation")
            )
        } else {
            PendingIntentHandler.setGetCredentialException(
                result,
                GetCredentialCancellationException("User cancelled credential selection")
            )
        }
        setResult(Activity.RESULT_CANCELED, result)
        finish()
    }

    private fun launchBiometric(
        app: VaultMintApplication,
        onUnlocked: () -> Unit
    ) {
        val scope = lifecycleScope
        scope.launch {
            if (app.container.vaultRepository.requiresPostRebootMasterPassword()) {
                Toast.makeText(
                    this@CredentialProviderActivity,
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
                        activity = this@CredentialProviderActivity,
                        title = "Verify VaultMint",
                        subtitle = "Confirm passkey/credential operation",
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
                        onError = { /* fallback to PIN / MP */ }
                    )
                }
                else -> Unit
            }
        }
    }

    companion object {
        // Verified official browser allowlist for CallingAppInfo.getOrigin(...)
        internal const val PRIVILEGED_BROWSERS_JSON = """{"apps":[
            {"type":"android","info":{"package_name":"com.android.chrome","signatures":[{"build":"release","cert_fingerprint_sha256":"F0:FD:6C:5B:41:0F:25:CB:25:C3:B5:33:46:C8:97:2F:AE:30:F8:EE:74:11:DF:91:04:80:AD:6B:2D:60:DB:83"}]}},
            {"type":"android","info":{"package_name":"org.mozilla.firefox","signatures":[{"build":"release","cert_fingerprint_sha256":"A7:8B:62:A5:16:5B:44:94:B2:FE:AD:9E:76:A2:80:D2:2D:93:7F:EE:62:51:AE:CE:59:94:46:B2:EA:31:9B:04"}]}},
            {"type":"android","info":{"package_name":"com.brave.browser","signatures":[{"build":"release","cert_fingerprint_sha256":"9C:2D:B7:05:13:51:5F:DB:FB:BC:58:5B:3E:DF:3D:71:23:D4:DC:67:C9:4F:FD:30:63:61:C1:D7:9B:BF:18:AC"}]}}
        ]}"""
    }
}

@Composable
private fun CredentialProviderPromptScreen(
    app: VaultMintApplication,
    prefs: AppSecurityPreferences,
    title: String,
    subtitle: String,
    onLaunchBiometric: (onUnlocked: () -> Unit) -> Unit,
    onAuthorized: suspend () -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(app.container.sessionManager.isUnlocked()) }
    var useQuickPin by remember { mutableStateOf(prefs.quickPinEnabled) }
    var secretInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var canBiometric by remember { mutableStateOf(false) }

    LaunchedEffect(prefs.biometricEnabled, unlocked) {
        if (!unlocked && prefs.biometricEnabled) {
            val capable = app.container.biometricManager.checkCapability() == BiometricCapability.AVAILABLE
            val rebootNeeded = app.container.vaultRepository.requiresPostRebootMasterPassword()
            canBiometric = capable && !rebootNeeded
            if (canBiometric) {
                onLaunchBiometric { unlocked = true }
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
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.headlineSmall)
            }
            Text(
                text = subtitle,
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
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (prefs.quickPinEnabled) {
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
                        Text("Authenticate with Biometrics")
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
                                    error = "Too many failed attempts. Wait ${secs}s."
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
                                    val nextLockoutMs = app.container.vaultRepository.getRemainingUnlockLockoutMillis()
                                    error = if (nextLockoutMs > 0L) {
                                        val secs = ((nextLockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                                        "Incorrect credentials. Wait ${secs}s."
                                    } else if (useQuickPin) {
                                        "Incorrect Quick PIN (or Master Password required after reboot)."
                                    } else {
                                        "Incorrect Master Password."
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Unlock")
                    }
                }
            } else {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("VaultMint Ready", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Confirm to complete this FIDO2 Passkey or Credential action locally inside your encrypted vault.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { scope.launch { onAuthorized() } },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Continue")
                    }
                }
            }
        }
    }
}
