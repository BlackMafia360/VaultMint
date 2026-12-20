package com.example.features.vault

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.example.VaultMintContainer
import com.example.core.biometric.BiometricCapability
import com.example.data.models.AccountStatus
import com.example.data.models.CustomFieldEntry
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.PasswordHistoryEntry
import com.example.data.models.RecoveryCodeEntry
import com.example.data.models.TotpAlgorithm
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.Base32Codec
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordOptions
import com.example.features.generator.PasswordStrengthLabel
import com.example.ui.components.MasterPasswordPromptDialog
import com.example.ui.components.icon
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultItemEditorScreen(
    existingItemId: String?,
    initialCategory: VaultCategory,
    preAuthenticated: Boolean = false,
    requireReauthOnReveal: Boolean = true,
    biometricEnabled: Boolean = false,
    biometricCapability: BiometricCapability = BiometricCapability.UNSUPPORTED,
    container: VaultMintContainer? = null,
    verifyMasterPassword: suspend (String) -> Boolean = { false },
    getRemainingLockoutMillis: suspend () -> Long = { 0L },
    availableAuthFolders: List<String> = emptyList(),
    findReusedPasswordServices: (String, String?) -> List<String> = { _, _ -> emptyList() },
    onUserActivity: () -> Unit = {},
    loadItem: suspend (String) -> DecryptedVaultItem?,
    onSave: (String?, VaultSecretPayload, Boolean, (String) -> Unit) -> Unit,
    onCancel: () -> Unit,
    duplicateFromItemId: String? = null,
    initialFolderName: String = "",
    availableFolders: List<String> = emptyList(),
    allParentCandidates: List<VaultItemSummary> = emptyList(),
    onSaveWithOrg: ((String?, VaultSecretPayload, Boolean, String, AccountStatus, String?, (String) -> Unit) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val isDuplicateMode = existingItemId == null && !duplicateFromItemId.isNullOrBlank()
    val sourceLoadId = existingItemId ?: duplicateFromItemId
    var category by remember { mutableStateOf(initialCategory) }
    var isFavorite by remember { mutableStateOf(false) }
    var folderName by remember(initialFolderName) { mutableStateOf(VaultFolderPath.normalize(initialFolderName)) }
    var accountStatus by remember { mutableStateOf(AccountStatus.NONE) }
    var linkedParentId by remember { mutableStateOf<String?>(null) }
    var showPickParentDialog by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isLoaded by remember(existingItemId, duplicateFromItemId) { mutableStateOf(sourceLoadId == null) }
    var isAuthorizedToView by remember(existingItemId, duplicateFromItemId, preAuthenticated) {
        mutableStateOf(sourceLoadId == null || preAuthenticated || !requireReauthOnReveal)
    }
    var showEditAuthPrompt by remember { mutableStateOf(false) }
    var editAuthError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    // Shared form fields
    var f1 by remember { mutableStateOf("") } // title / service / network / issuer / cardName / walletName / productName
    var f2 by remember { mutableStateOf("") } // username / account / security / cardholder / network / edition
    var f3 by remember { mutableStateOf("") } // email / secretBase32 / apiKey / cardNumber / publicAddr / licenseKey
    var f4 by remember { mutableStateOf("") } // password / accessToken / phone / expiryMonth / seedPhrase / registeredEmail
    var f5 by remember { mutableStateOf("") } // url / secret / content / address / expiryYear / privateKey / expiryDate
    var f6 by remember { mutableStateOf("") } // notes / endpoint / additionalInfo / cvv
    var f7 by remember { mutableStateOf("General") } // category label / authenticator folder / pin
    var f8 by remember { mutableStateOf("") } // billingZip
    var cardNotes by remember { mutableStateOf("") }
    var totpAlgorithm by remember { mutableStateOf(TotpAlgorithm.SHA1) }
    var totpDigits by remember { mutableStateOf(6) }
    var totpPeriod by remember { mutableStateOf(30) }
    var existingRecoveryEntries by remember { mutableStateOf<List<RecoveryCodeEntry>>(emptyList()) }
    var existingPasswordUpdatedAt by remember { mutableStateOf(0L) }
    var existingPasswordHistory by remember { mutableStateOf<List<PasswordHistoryEntry>>(emptyList()) }
    var existingPasskeyPayload by remember { mutableStateOf<VaultSecretPayload.PasskeyCredential?>(null) }
    var customFields by remember { mutableStateOf<List<CustomFieldEntry>>(emptyList()) }

    // Separate reveal flags for masked secret inputs (all default to masked = false)
    var showPasswordSecret by remember { mutableStateOf(false) }
    var showTotpSecret by remember { mutableStateOf(false) }
    var showApiKeySecret by remember { mutableStateOf(false) }
    var showAccessTokenSecret by remember { mutableStateOf(false) }
    var showApiSecret by remember { mutableStateOf(false) }
    var showWifiSecret by remember { mutableStateOf(false) }
    var showCardSecret by remember { mutableStateOf(false) }
    var showCvvSecret by remember { mutableStateOf(false) }
    var showPinSecret by remember { mutableStateOf(false) }
    var showSeedSecret by remember { mutableStateOf(false) }
    var showPrivateKeySecret by remember { mutableStateOf(false) }
    var showLicenseKeySecret by remember { mutableStateOf(false) }
    var showCookiesSecret by remember { mutableStateOf(false) }

    val secretKeyboardOptions = remember {
        KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false
        )
    }

    fun triggerEditReauth() {
        val activity = context as? FragmentActivity
        if (container != null &&
            biometricEnabled &&
            biometricCapability == BiometricCapability.AVAILABLE &&
            activity != null
        ) {
            container.biometricManager.showBiometricPrompt(
                activity = activity,
                title = "Verify Identity",
                subtitle = "Authenticate to view and edit this entry",
                negativeButtonText = "Use Master Password",
                onSuccess = { isAuthorizedToView = true },
                onError = {
                    editAuthError = null
                    showEditAuthPrompt = true
                }
            )
        } else {
            editAuthError = null
            showEditAuthPrompt = true
        }
    }

    LaunchedEffect(existingItemId, duplicateFromItemId) {
        val targetId = existingItemId ?: duplicateFromItemId
        if (targetId != null) {
            val duplicating = existingItemId == null && !duplicateFromItemId.isNullOrBlank()
            val loaded = loadItem(targetId)
            if (loaded != null) {
                category = loaded.category
                isFavorite = if (duplicating) false else loaded.isFavorite
                folderName = loaded.folderName
                accountStatus = AccountStatus.fromKey(loaded.accountStatus)
                linkedParentId = loaded.linkedParentId
                val sensitiveDocType = loaded.category == VaultCategory.RECOVERY_CODES ||
                    loaded.category == VaultCategory.SECURE_NOTE
                if (!preAuthenticated && (requireReauthOnReveal || sensitiveDocType)) {
                    isAuthorizedToView = false
                    triggerEditReauth()
                } else {
                    isAuthorizedToView = true
                }
                when (val p = loaded.payload) {
                    is VaultSecretPayload.PasswordAccount -> {
                        f1 = p.serviceName
                        f2 = if (duplicating) "" else p.username
                        f3 = if (duplicating) "" else p.email
                        f4 = if (duplicating) "" else p.password
                        f5 = p.websiteUrl
                        f6 = if (duplicating) "" else p.notes
                        f7 = p.categoryLabel
                        existingPasswordUpdatedAt = if (duplicating) 0L else p.passwordUpdatedAt
                        existingPasswordHistory = if (duplicating) emptyList() else p.passwordHistory
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.AuthenticatorAccount -> {
                        f1 = p.issuer
                        f2 = if (duplicating) "" else p.accountName
                        f3 = if (duplicating) "" else p.secretBase32
                        val resolvedFolder = p.folderName.ifBlank { loaded.folderName }
                        f7 = resolvedFolder
                        folderName = resolvedFolder
                        totpAlgorithm = p.algorithm; totpDigits = p.digits; totpPeriod = p.periodSeconds
                    }
                    is VaultSecretPayload.PasskeyCredential -> {
                        existingPasskeyPayload = if (duplicating) null else p
                        f1 = p.relyingPartyName.ifBlank { p.relyingPartyId }
                        f6 = p.notes
                    }
                    is VaultSecretPayload.BankCard -> {
                        f1 = if (duplicating) "${p.cardName} (Copy)" else p.cardName
                        f2 = p.cardholderName
                        f3 = if (duplicating) "" else p.cardNumber
                        f4 = if (duplicating) "" else p.expiryMonth
                        f5 = if (duplicating) "" else p.expiryYear
                        f6 = if (duplicating) "" else p.cvv
                        f7 = if (duplicating) "" else p.pin
                        f8 = p.billingZip
                        cardNotes = if (duplicating) "" else p.notes
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.CryptoWallet -> {
                        f1 = if (duplicating) "${p.walletName} (Copy)" else p.walletName
                        f2 = p.network
                        f3 = if (duplicating) "" else p.publicAddress
                        f4 = if (duplicating) "" else p.seedPhrase
                        f5 = if (duplicating) "" else p.privateKey
                        f6 = if (duplicating) "" else p.notes
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.SoftwareLicense -> {
                        f1 = p.productName; f2 = p.edition
                        f3 = if (duplicating) "" else p.licenseKey
                        f4 = if (duplicating) "" else p.registeredEmail
                        f5 = p.expiryDate
                        f6 = if (duplicating) "" else p.notes
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.RecoveryCodes -> {
                        f1 = p.serviceName
                        existingRecoveryEntries = if (duplicating) emptyList() else p.codes
                        f2 = if (duplicating) "" else p.codes.joinToString("\n") { it.code }
                        f6 = if (duplicating) "" else p.notes
                    }
                    is VaultSecretPayload.ApiKeyToken -> {
                        f1 = p.serviceName
                        f3 = if (duplicating) "" else p.apiKey
                        f4 = if (duplicating) "" else p.accessToken
                        f5 = if (duplicating) "" else p.secret
                        f6 = p.endpointUrl
                        f2 = if (duplicating) "" else p.notes
                        f7 = p.categoryLabel
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.SecureNote -> {
                        f1 = if (duplicating) "${p.title} (Copy)" else p.title
                        f5 = if (duplicating) "" else p.content
                        f7 = p.categoryLabel
                    }
                    is VaultSecretPayload.WifiNetwork -> {
                        f1 = if (duplicating) "${p.networkName} (Copy)" else p.networkName
                        f4 = if (duplicating) "" else p.password
                        f2 = p.securityType.ifBlank { "WPA2/WPA3" }
                        f6 = if (duplicating) "" else p.notes
                    }
                    is VaultSecretPayload.PersonalInfo -> {
                        f1 = if (duplicating) "${p.title} (Copy)" else p.title
                        f2 = p.fullName
                        f3 = if (duplicating) "" else p.email
                        f4 = p.phone; f5 = p.address; f6 = p.additionalInfo
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                    is VaultSecretPayload.CookieSession -> {
                        f1 = p.serviceName
                        f2 = if (duplicating) "" else p.accountLabel
                        f3 = p.websiteUrl
                        f4 = if (duplicating) "" else p.cookiesData
                        f5 = p.formatLabel.ifBlank { "JSON / Netscape" }
                        f6 = if (duplicating) "" else p.notes
                        f8 = if (duplicating) "" else p.expiresAt
                        customFields = if (duplicating) p.customFields.map { it.copy(value = "") } else p.customFields
                    }
                }
            } else {
                errorMessage = "Could not load item. Try unlocking the vault again."
            }
            isLoaded = true
        } else if (initialCategory == VaultCategory.WIFI) {
            f2 = "WPA2/WPA3"
        } else if (initialCategory == VaultCategory.API_KEY) {
            f7 = "Development"
        } else if (initialCategory == VaultCategory.AUTHENTICATOR) {
            f7 = VaultFolderPath.normalize(initialFolderName)
        } else if (initialCategory == VaultCategory.COOKIE) {
            f5 = "JSON / Netscape"
        }
    }

    if (showEditAuthPrompt && !isAuthorizedToView) {
        MasterPasswordPromptDialog(
            title = "Verify Identity",
            subtitle = "Authenticate before viewing or editing protected secrets.",
            confirmLabel = "Unlock Editor",
            errorMessage = editAuthError,
            onDismiss = {
                showEditAuthPrompt = false
                onCancel()
            },
            onConfirm = { entered ->
                scope.launch {
                    val lockoutMs = getRemainingLockoutMillis()
                    if (lockoutMs > 0L) {
                        val secs = ((lockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                        editAuthError = "Too many failed attempts. Wait ${secs}s before retrying."
                        return@launch
                    }
                    if (verifyMasterPassword(entered)) {
                        showEditAuthPrompt = false
                        editAuthError = null
                        isAuthorizedToView = true
                    } else {
                        val nextLockoutMs = getRemainingLockoutMillis()
                        editAuthError = if (nextLockoutMs > 0L) {
                            val secs = ((nextLockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                            "Incorrect Master Password. Wait ${secs}s before retrying."
                        } else {
                            "Incorrect Master Password."
                        }
                    }
                }
            }
        )
    }

    val reusedServices = remember(category, f4, existingItemId) {
        if (category == VaultCategory.PASSWORD && f4.isNotEmpty()) {
            findReusedPasswordServices(f4, existingItemId)
        } else {
            emptyList()
        }
    }

    val passwordWeakWarning = remember(category, f4) {
        if (category == VaultCategory.PASSWORD && f4.isNotEmpty()) {
            val strength = PasswordGenerator.estimateStrength(f4)
            strength.label == PasswordStrengthLabel.WEAK || f4.length < 10
        } else {
            false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            existingItemId != null -> "Edit Vault Item"
                            isDuplicateMode -> "Duplicate Account"
                            else -> "Add Vault Item"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (!isAuthorizedToView) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Text("Authentication required to edit this entry.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { triggerEditReauth() }) {
                    Text("Verify Identity")
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isDuplicateMode) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Duplicating template — folder, status, and service info copied. Enter the new account's login or secret details below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            if (existingItemId == null && !isDuplicateMode) {
                val creatableCategories = remember {
                    VaultCategory.entries.filter { it != VaultCategory.PASSKEY }
                }
                Text("Category", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(creatableCategories) { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = {
                                onUserActivity()
                                category = cat
                                errorMessage = null
                                f1 = ""; f2 = if (cat == VaultCategory.WIFI) "WPA2/WPA3" else ""
                                f3 = ""; f4 = ""
                                f5 = if (cat == VaultCategory.COOKIE) "JSON / Netscape" else ""
                                f6 = ""; f8 = ""; cardNotes = ""
                                customFields = emptyList()
                                existingRecoveryEntries = emptyList()
                                existingPasswordUpdatedAt = 0L
                                existingPasswordHistory = emptyList()
                                existingPasskeyPayload = null
                                showPasswordSecret = false
                                showTotpSecret = false
                                showApiKeySecret = false
                                showAccessTokenSecret = false
                                showApiSecret = false
                                showWifiSecret = false
                                showCardSecret = false
                                showCvvSecret = false
                                showPinSecret = false
                                showSeedSecret = false
                                showPrivateKeySecret = false
                                showLicenseKeySecret = false
                                showCookiesSecret = false
                                f7 = when (cat) {
                                    VaultCategory.API_KEY -> "Development"
                                    VaultCategory.SECURE_NOTE -> "Private"
                                    VaultCategory.AUTHENTICATOR, VaultCategory.BANK_CARD -> ""
                                    else -> "General"
                                }
                            },
                            label = { Text(cat.shortLabel) },
                            leadingIcon = {
                                Icon(cat.icon(), contentDescription = null)
                            }
                        )
                    }
                }
            }

            when (category) {
                VaultCategory.PASSWORD -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Service or Website Name *") }, modifier = Modifier.fillMaxWidth().testTag("editor_service_name"))
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Username") }, modifier = Modifier.fillMaxWidth().testTag("editor_username"))
                    OutlinedTextField(f3, { onUserActivity(); f3 = it }, label = { Text("Email Address") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f4,
                        onValueChange = { onUserActivity(); f4 = it },
                        label = { Text("Password") },
                        visualTransformation = if (showPasswordSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            Row {
                                IconButton(onClick = { showPasswordSecret = !showPasswordSecret }) {
                                    Icon(
                                        imageVector = if (showPasswordSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (showPasswordSecret) "Hide password" else "Show password"
                                    )
                                }
                                IconButton(onClick = {
                                    onUserActivity()
                                    f4 = PasswordGenerator.generate(PasswordOptions(length = 20))
                                }) {
                                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = "Generate strong password")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("editor_password")
                    )
                    if (reusedServices.isNotEmpty() || passwordWeakWarning) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = if (reusedServices.isNotEmpty()) {
                                        "Reused password: also used by ${reusedServices.take(3).joinToString(", ")}. Tap the wand icon to generate a unique password."
                                    } else {
                                        "Weak password: consider using at least 10 mixed characters."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = f5,
                        onValueChange = { onUserActivity(); f5 = it },
                        label = { Text("Website URL") },
                        placeholder = { Text("https://example.com") },
                        supportingText = {
                            Text("Include the site domain (e.g., https://cutt.ly) for automatic website Autofill.")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(f7, { onUserActivity(); f7 = it }, label = { Text("Category Label") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.AUTHENTICATOR -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Issuer (e.g., ChatGPT, GitHub)") }, modifier = Modifier.fillMaxWidth().testTag("editor_issuer"))
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Account Name *") }, modifier = Modifier.fillMaxWidth().testTag("editor_account"))
                    OutlinedTextField(
                        value = f3,
                        onValueChange = { onUserActivity(); f3 = it },
                        label = { Text("Base32 Secret Key *") },
                        visualTransformation = if (showTotpSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showTotpSecret = !showTotpSecret }) {
                                Icon(
                                    imageVector = if (showTotpSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showTotpSecret) "Hide Base32 secret" else "Reveal Base32 secret"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("editor_totp_secret")
                    )
                    OutlinedTextField(
                        value = f7,
                        onValueChange = {
                            onUserActivity()
                            f7 = it
                            folderName = it
                        },
                        label = { Text("Folder (optional, e.g., Proton Mail)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("editor_auth_folder")
                    )
                    val mergedAuthFolders = remember(availableAuthFolders, availableFolders) {
                        (availableFolders + availableAuthFolders).distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
                    }
                    if (mergedAuthFolders.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(mergedAuthFolders) { folder ->
                                FilterChip(
                                    selected = f7.trim().equals(folder, ignoreCase = true),
                                    onClick = {
                                        onUserActivity()
                                        val next = if (f7.trim().equals(folder, ignoreCase = true)) "" else folder
                                        f7 = next
                                        folderName = next
                                    },
                                    label = { Text(folder) }
                                )
                            }
                        }
                    }
                }

                VaultCategory.PASSKEY -> {
                    val pk = existingPasskeyPayload
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = pk?.relyingPartyName?.ifBlank { pk.relyingPartyId } ?: "FIDO2 Passkey",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Username: ${pk?.userName.orEmpty()} • Domain: ${pk?.relyingPartyId.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Cryptographic EC P-256 keys are hardware-bound to Android Credential Manager and stay preserved when updating notes.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Display Label *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }

                VaultCategory.BANK_CARD -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Card Label (e.g., Personal Visa) *") }, modifier = Modifier.fillMaxWidth().testTag("editor_card_name"))
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Cardholder Name") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f3,
                        onValueChange = { onUserActivity(); f3 = it },
                        label = { Text("Card Number") },
                        visualTransformation = if (showCardSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
                        trailingIcon = {
                            IconButton(onClick = { showCardSecret = !showCardSecret }) {
                                Icon(
                                    imageVector = if (showCardSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showCardSecret) "Hide Card Number" else "Reveal Card Number"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("editor_card_number")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = f4,
                            onValueChange = { onUserActivity(); f4 = it },
                            label = { Text("Expiry MM") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = f5,
                            onValueChange = { onUserActivity(); f5 = it },
                            label = { Text("Expiry YYYY") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = f6,
                            onValueChange = { onUserActivity(); f6 = it },
                            label = { Text("CVV") },
                            visualTransformation = if (showCvvSecret) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
                            trailingIcon = {
                                IconButton(onClick = { showCvvSecret = !showCvvSecret }) {
                                    Icon(
                                        imageVector = if (showCvvSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = "Toggle CVV visibility"
                                    )
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = f7,
                            onValueChange = { onUserActivity(); f7 = it },
                            label = { Text("PIN") },
                            visualTransformation = if (showPinSecret) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
                            trailingIcon = {
                                IconButton(onClick = { showPinSecret = !showPinSecret }) {
                                    Icon(
                                        imageVector = if (showPinSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = "Toggle PIN visibility"
                                    )
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(f8, { onUserActivity(); f8 = it }, label = { Text("Billing ZIP / Postal Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = cardNotes,
                        onValueChange = { nextNotes ->
                            onUserActivity()
                            cardNotes = nextNotes
                        },
                        label = { Text("Notes") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.CRYPTO_WALLET -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Wallet Name *") }, modifier = Modifier.fillMaxWidth().testTag("editor_wallet_name"))
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Network / Chain (e.g., Ethereum, Bitcoin)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f3, { onUserActivity(); f3 = it }, label = { Text("Public Address") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f4,
                        onValueChange = { onUserActivity(); f4 = it },
                        label = { Text("Recovery Seed Phrase (12/24 words)") },
                        visualTransformation = if (showSeedSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showSeedSecret = !showSeedSecret }) {
                                Icon(
                                    imageVector = if (showSeedSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle Seed Phrase visibility"
                                )
                            }
                        },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("editor_crypto_seed")
                    )
                    OutlinedTextField(
                        value = f5,
                        onValueChange = { onUserActivity(); f5 = it },
                        label = { Text("Private Key") },
                        visualTransformation = if (showPrivateKeySecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showPrivateKeySecret = !showPrivateKeySecret }) {
                                Icon(
                                    imageVector = if (showPrivateKeySecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle Private Key visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.SOFTWARE_LICENSE -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Product / Software Name *") }, modifier = Modifier.fillMaxWidth().testTag("editor_license_product"))
                    OutlinedTextField(
                        value = f3,
                        onValueChange = { onUserActivity(); f3 = it },
                        label = { Text("License / Serial Key") },
                        visualTransformation = if (showLicenseKeySecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showLicenseKeySecret = !showLicenseKeySecret }) {
                                Icon(
                                    imageVector = if (showLicenseKeySecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle License Key visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("editor_license_key")
                    )
                    OutlinedTextField(f4, { onUserActivity(); f4 = it }, label = { Text("Registered Email") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Edition / Plan") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f5, { onUserActivity(); f5 = it }, label = { Text("Expiration / Renewal Date") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.RECOVERY_CODES -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Service Name *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f2,
                        onValueChange = { onUserActivity(); f2 = it },
                        label = { Text("Recovery Codes (one per line)") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }

                VaultCategory.API_KEY -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Service Name *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f3,
                        onValueChange = { onUserActivity(); f3 = it },
                        label = { Text("API Key") },
                        visualTransformation = if (showApiKeySecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showApiKeySecret = !showApiKeySecret }) {
                                Icon(
                                    imageVector = if (showApiKeySecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showApiKeySecret) "Hide API Key" else "Reveal API Key"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = f4,
                        onValueChange = { onUserActivity(); f4 = it },
                        label = { Text("Access Token") },
                        visualTransformation = if (showAccessTokenSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showAccessTokenSecret = !showAccessTokenSecret }) {
                                Icon(
                                    imageVector = if (showAccessTokenSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showAccessTokenSecret) "Hide Access Token" else "Reveal Access Token"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = f5,
                        onValueChange = { onUserActivity(); f5 = it },
                        label = { Text("Secret") },
                        visualTransformation = if (showApiSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showApiSecret = !showApiSecret }) {
                                Icon(
                                    imageVector = if (showApiSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showApiSecret) "Hide Secret" else "Reveal Secret"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Endpoint or URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f7, { onUserActivity(); f7 = it }, label = { Text("Category") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.SECURE_NOTE -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Title *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f7, { onUserActivity(); f7 = it }, label = { Text("Category") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f5,
                        onValueChange = { onUserActivity(); f5 = it },
                        label = { Text("Secure Note Content") },
                        supportingText = {
                            val lineCount = if (f5.isEmpty()) 0 else f5.lines().size
                            Text("${f5.length} chars • $lineCount ${if (lineCount == 1) "line" else "lines"}")
                        },
                        minLines = 8,
                        modifier = Modifier.fillMaxWidth().testTag("editor_secure_note_content")
                    )
                }

                VaultCategory.WIFI -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Network Name (SSID) *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = f4,
                        onValueChange = { onUserActivity(); f4 = it },
                        label = { Text("Wi-Fi Password") },
                        visualTransformation = if (showWifiSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            Row {
                                IconButton(onClick = { showWifiSecret = !showWifiSecret }) {
                                    Icon(
                                        imageVector = if (showWifiSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (showWifiSecret) "Hide Wi-Fi Password" else "Reveal Wi-Fi Password"
                                    )
                                }
                                IconButton(onClick = { onUserActivity(); f4 = PasswordGenerator.generate(PasswordOptions(length = 18)) }) {
                                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = "Generate password")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Security Type (e.g., WPA3)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }

                VaultCategory.PERSONAL_INFO -> {
                    OutlinedTextField(f1, { onUserActivity(); f1 = it }, label = { Text("Title *") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f2, { onUserActivity(); f2 = it }, label = { Text("Full Name") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f3, { onUserActivity(); f3 = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f4, { onUserActivity(); f4 = it }, label = { Text("Phone") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f5, { onUserActivity(); f5 = it }, label = { Text("Address") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(f6, { onUserActivity(); f6 = it }, label = { Text("Additional Information") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }

                VaultCategory.COOKIE -> {
                    val cookiePreview = remember(f4) { CookieParserHelper.parse(f4) }
                    OutlinedTextField(
                        value = f1,
                        onValueChange = { onUserActivity(); f1 = it },
                        label = { Text("Service / Website Name *") },
                        placeholder = { Text("e.g., Reddit Alt #2") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("editor_cookie_service")
                    )
                    OutlinedTextField(
                        value = f3,
                        onValueChange = { onUserActivity(); f3 = it },
                        label = { Text("Website URL / Domain") },
                        placeholder = { Text("https://example.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("editor_cookie_url")
                    )
                    OutlinedTextField(
                        value = f2,
                        onValueChange = { onUserActivity(); f2 = it },
                        label = { Text("Account Label / Tag") },
                        placeholder = { Text("e.g., Secondary #1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = f4,
                        onValueChange = { onUserActivity(); f4 = it },
                        label = { Text("Cookies Payload (JSON / cookies.txt / Header) *") },
                        placeholder = { Text("Paste exported cookies JSON, Netscape cookies.txt, or key=value; header...") },
                        visualTransformation = if (showCookiesSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = secretKeyboardOptions,
                        trailingIcon = {
                            IconButton(onClick = { showCookiesSecret = !showCookiesSecret }) {
                                Icon(
                                    imageVector = if (showCookiesSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showCookiesSecret) "Hide cookies" else "Reveal cookies"
                                )
                            }
                        },
                        supportingText = {
                            Text(
                                if (cookiePreview.cookieCount > 0) {
                                    "Detected: ${cookiePreview.formatLabel} • ${cookiePreview.cookieCount} cookie(s)"
                                } else {
                                    "Encrypted offline inside VaultMint. Best used for secondary accounts exported from Firefox."
                                }
                            )
                        },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth().testTag("editor_cookie_payload")
                    )
                    FilledTonalButton(
                        onClick = {
                            onUserActivity()
                            val parsed = CookieParserHelper.parse(f4)
                            if (parsed.cookieCount > 0) {
                                f5 = parsed.formatLabel
                                if (f3.isBlank() && parsed.primaryDomain.isNotBlank()) {
                                    f3 = "https://${parsed.primaryDomain}"
                                }
                                if (f1.isBlank() && parsed.primaryDomain.isNotBlank()) {
                                    f1 = CookieParserHelper.inferServiceName(parsed.primaryDomain)
                                }
                                if (f8.isBlank() && parsed.earliestExpiryIso.isNotBlank()) {
                                    f8 = parsed.earliestExpiryIso
                                }
                            } else {
                                errorMessage = "Paste JSON, Netscape cookies.txt, or name=value cookies first."
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("editor_cookie_parse_button")
                    ) {
                        Icon(Icons.Outlined.Cookie, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Auto-Fill Domain & Format from Cookies")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = f5,
                            onValueChange = { onUserActivity(); f5 = it },
                            label = { Text("Format") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = f8,
                            onValueChange = { onUserActivity(); f8 = it },
                            label = { Text("Expires (YYYY-MM-DD)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = f6,
                        onValueChange = { onUserActivity(); f6 = it },
                        label = { Text("Notes") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    CustomFieldsEditorSection(
                        fields = customFields,
                        onFieldsChange = { customFields = it },
                        onUserActivity = onUserActivity
                    )
                }
            }

            // Unified Organization Section (Folder, Status, Linked Parent Account)
            val parentPickerCandidates = remember(allParentCandidates, existingItemId) {
                allParentCandidates.filter { it.id != existingItemId }
            }
            if (showPickParentDialog) {
                val editorMatchHints = remember(category, f1, f2, f3, f4, folderName, existingPasskeyPayload) {
                    buildList {
                        add(f1)
                        when (category) {
                            VaultCategory.AUTHENTICATOR, VaultCategory.COOKIE -> add(f2)
                            VaultCategory.SOFTWARE_LICENSE -> add(f4)
                            VaultCategory.PERSONAL_INFO -> add(f3)
                            VaultCategory.PASSKEY -> add(existingPasskeyPayload?.userName.orEmpty())
                            else -> Unit
                        }
                        if (folderName.isNotBlank()) add(folderName)
                    }.filter { it.isNotBlank() }
                }
                PickParentAccountDialog(
                    title = "Link to Parent Account",
                    parentCandidates = parentPickerCandidates,
                    currentParentId = linkedParentId,
                    matchHints = editorMatchHints,
                    onDismiss = { showPickParentDialog = false },
                    onSelectParent = { pickedId, syncFolder ->
                        showPickParentDialog = false
                        linkedParentId = pickedId
                        if (syncFolder && !pickedId.isNullOrBlank()) {
                            val parentFolder = parentPickerCandidates.firstOrNull { it.id == pickedId }?.folderName.orEmpty()
                            if (parentFolder.isNotBlank()) {
                                folderName = parentFolder
                                if (category == VaultCategory.AUTHENTICATOR) f7 = parentFolder
                            }
                        }
                    }
                )
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Organization", style = MaterialTheme.typography.titleSmall)
                    if (category != VaultCategory.AUTHENTICATOR) {
                        OutlinedTextField(
                            value = folderName,
                            onValueChange = { onUserActivity(); folderName = it },
                            label = { Text("Folder (optional, e.g., Proton Mail, Micro-Jobs)") },
                            leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("editor_folder_input")
                        )
                        if (availableFolders.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(availableFolders) { folder ->
                                    FilterChip(
                                        selected = VaultFolderPath.isEqual(folderName, folder),
                                        onClick = {
                                            onUserActivity()
                                            folderName = if (VaultFolderPath.isEqual(folderName, folder)) "" else folder
                                        },
                                        label = { Text(VaultFolderPath.displayBreadcrumb(folder)) }
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Account Status", style = MaterialTheme.typography.labelLarge)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(AccountStatus.entries) { status ->
                            FilterChip(
                                selected = accountStatus == status,
                                onClick = {
                                    onUserActivity()
                                    accountStatus = status
                                },
                                label = { Text(if (status == AccountStatus.NONE) "None" else status.label) }
                            )
                        }
                    }
                    if (category != VaultCategory.PASSWORD && parentPickerCandidates.isNotEmpty()) {
                        val linkedParent = parentPickerCandidates.firstOrNull { it.id == linkedParentId }
                        FilledTonalButton(
                            onClick = { showPickParentDialog = true },
                            modifier = Modifier.fillMaxWidth().testTag("editor_link_parent_button")
                        ) {
                            Icon(Icons.Outlined.Link, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (linkedParent != null) "Linked to: ${linkedParent.title}"
                                else "Link to an Account (Optional)"
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Mark as Favorite", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = isFavorite, onCheckedChange = { onUserActivity(); isFavorite = it })
            }

            errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        focusManager.clearFocus()
                        onCancel()
                    },
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f).height(50.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    enabled = isLoaded && !isSaving,
                    onClick = {
                        val cleanCustomFields = customFields
                            .map { it.copy(label = it.label.trim(), value = it.value.trim()) }
                            .filter { it.label.isNotEmpty() || it.value.isNotEmpty() }
                        val payload: VaultSecretPayload? = when (category) {
                            VaultCategory.PASSWORD -> {
                                if (f1.isBlank()) { errorMessage = "Enter a service or website name."; null }
                                else VaultSecretPayload.PasswordAccount(
                                    serviceName = f1.trim(),
                                    username = f2.trim(),
                                    email = f3.trim(),
                                    password = f4,
                                    websiteUrl = f5.trim(),
                                    notes = f6.trim(),
                                    categoryLabel = f7.trim().ifBlank { "General" },
                                    passwordUpdatedAt = existingPasswordUpdatedAt,
                                    passwordHistory = existingPasswordHistory,
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.AUTHENTICATOR -> {
                                if (f2.isBlank() && f1.isBlank()) {
                                    errorMessage = "Enter an account name or issuer."; null
                                } else if (!Base32Codec.isValid(f3)) {
                                    errorMessage = "Enter a valid Base32 secret key."; null
                                } else {
                                    val resolvedFolder = f7.trim().ifBlank { folderName.trim() }
                                    folderName = resolvedFolder
                                    VaultSecretPayload.AuthenticatorAccount(
                                        accountName = f2.trim().ifBlank { f1.trim() },
                                        issuer = f1.trim(),
                                        secretBase32 = f3.trim().replace(" ", "").replace("-", "").uppercase(),
                                        algorithm = totpAlgorithm,
                                        digits = totpDigits,
                                        periodSeconds = totpPeriod,
                                        folderName = resolvedFolder
                                    )
                                }
                            }
                            VaultCategory.PASSKEY -> {
                                val base = existingPasskeyPayload
                                if (base == null) {
                                    errorMessage = "Passkeys are created automatically by websites/apps via Android Passkeys."
                                    null
                                } else {
                                    base.copy(
                                        relyingPartyName = f1.trim().ifBlank { base.relyingPartyId },
                                        notes = f6.trim()
                                    )
                                }
                            }
                            VaultCategory.BANK_CARD -> {
                                if (f1.isBlank()) { errorMessage = "Enter a card label."; null }
                                else VaultSecretPayload.BankCard(
                                    cardName = f1.trim(),
                                    cardholderName = f2.trim(),
                                    cardNumber = f3.trim(),
                                    expiryMonth = f4.trim(),
                                    expiryYear = f5.trim(),
                                    cvv = f6.trim(),
                                    pin = f7.trim(),
                                    billingZip = f8.trim(),
                                    notes = cardNotes.trim(),
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.CRYPTO_WALLET -> {
                                if (f1.isBlank()) { errorMessage = "Enter a wallet name."; null }
                                else VaultSecretPayload.CryptoWallet(
                                    walletName = f1.trim(),
                                    network = f2.trim(),
                                    publicAddress = f3.trim(),
                                    seedPhrase = f4.trim(),
                                    privateKey = f5.trim(),
                                    notes = f6.trim(),
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.SOFTWARE_LICENSE -> {
                                if (f1.isBlank()) { errorMessage = "Enter a product name."; null }
                                else VaultSecretPayload.SoftwareLicense(
                                    productName = f1.trim(),
                                    edition = f2.trim(),
                                    licenseKey = f3.trim(),
                                    registeredEmail = f4.trim(),
                                    expiryDate = f5.trim(),
                                    notes = f6.trim(),
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.RECOVERY_CODES -> {
                                if (f1.isBlank()) { errorMessage = "Enter a service name."; null }
                                else {
                                    val usedMap = existingRecoveryEntries.associate { it.code to it.used }
                                    val entries = f2.lines()
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .map { code -> RecoveryCodeEntry(code, usedMap[code] ?: false) }
                                    VaultSecretPayload.RecoveryCodes(f1.trim(), entries, f6.trim())
                                }
                            }
                            VaultCategory.API_KEY -> {
                                if (f1.isBlank()) { errorMessage = "Enter a service name."; null }
                                else VaultSecretPayload.ApiKeyToken(
                                    serviceName = f1.trim(),
                                    apiKey = f3.trim(),
                                    accessToken = f4.trim(),
                                    secret = f5.trim(),
                                    endpointUrl = f6.trim(),
                                    notes = f2.trim(),
                                    categoryLabel = f7.trim().ifBlank { "Development" },
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.SECURE_NOTE -> {
                                if (f1.isBlank()) { errorMessage = "Enter a note title."; null }
                                else VaultSecretPayload.SecureNote(f1.trim(), f5, f7.trim().ifBlank { "Private" })
                            }
                            VaultCategory.WIFI -> {
                                if (f1.isBlank()) { errorMessage = "Enter a network name (SSID)."; null }
                                else VaultSecretPayload.WifiNetwork(f1.trim(), f4, f2.trim().ifBlank { "WPA2/WPA3" }, f6.trim())
                            }
                            VaultCategory.PERSONAL_INFO -> {
                                if (f1.isBlank()) { errorMessage = "Enter a title."; null }
                                else VaultSecretPayload.PersonalInfo(
                                    title = f1.trim(),
                                    fullName = f2.trim(),
                                    email = f3.trim(),
                                    phone = f4.trim(),
                                    address = f5.trim(),
                                    additionalInfo = f6.trim(),
                                    customFields = cleanCustomFields
                                )
                            }
                            VaultCategory.COOKIE -> {
                                val parsed = CookieParserHelper.parse(f4)
                                val resolvedService = f1.trim()
                                    .ifBlank { CookieParserHelper.inferServiceName(f3.ifBlank { parsed.primaryDomain }) }
                                if (resolvedService.isBlank()) {
                                    errorMessage = "Enter a service or website name."
                                    null
                                } else if (f4.isBlank()) {
                                    errorMessage = "Paste your exported cookies payload."
                                    null
                                } else {
                                    val resolvedFormat = f5.trim().ifBlank { parsed.formatLabel }
                                    val resolvedUrl = f3.trim().ifBlank {
                                        parsed.primaryDomain.takeIf { it.isNotBlank() }?.let { "https://$it" }.orEmpty()
                                    }
                                    val resolvedExpiry = f8.trim().ifBlank { parsed.earliestExpiryIso }
                                    VaultSecretPayload.CookieSession(
                                        serviceName = resolvedService,
                                        websiteUrl = resolvedUrl,
                                        accountLabel = f2.trim(),
                                        cookiesData = f4.trim(),
                                        formatLabel = resolvedFormat,
                                        expiresAt = resolvedExpiry,
                                        notes = f6.trim(),
                                        customFields = cleanCustomFields
                                    )
                                }
                            }
                        }
                        if (payload != null) {
                            focusManager.clearFocus()
                            isSaving = true
                            errorMessage = null
                            val resolvedFolder = if (payload is VaultSecretPayload.AuthenticatorAccount) {
                                payload.folderName.trim()
                            } else {
                                folderName.trim()
                            }
                            val onErr: (String) -> Unit = { err ->
                                isSaving = false
                                errorMessage = err
                            }
                            if (onSaveWithOrg != null) {
                                onSaveWithOrg(existingItemId, payload, isFavorite, resolvedFolder, accountStatus, linkedParentId, onErr)
                            } else {
                                onSave(existingItemId, payload, isFavorite, onErr)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).height(50.dp).testTag("editor_save_button")
                ) {
                    Text(if (isSaving) "Saving..." else "Save")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
