package com.example.features.lock

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.example.PendingRestoreState
import com.example.R
import com.example.VaultMintContainer
import com.example.core.biometric.BiometricCapability
import com.example.core.biometric.BiometricCryptoResult
import com.example.data.models.BackupHistoryEntry
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordStrengthLabel
import com.example.ui.components.FlagSecureEffect
import com.example.ui.components.MasterPasswordPromptDialog
import com.example.ui.components.VaultCard
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun OnboardingSetupScreen(
    isBusy: Boolean,
    errorMessage: String?,
    screenshotProtectionEnabled: Boolean = true,
    pendingRestore: PendingRestoreState? = null,
    driveHistory: List<BackupHistoryEntry> = emptyList(),
    statusMessage: String? = null,
    onClearStatusMessage: () -> Unit = {},
    onCreateVault: (String, String) -> Unit,
    onPrepareRestoreFromUri: (Uri) -> Unit = {},
    onRestoreLatestDriveBackup: (Activity?, (IntentSenderRequest) -> Unit) -> Unit = { _, _ -> },
    onDriveConsentResult: (Intent?, Activity?, (IntentSenderRequest) -> Unit) -> Unit = { _, _, _ -> },
    onDownloadDriveSnapshot: (String, String, Activity?, (IntentSenderRequest) -> Unit) -> Unit = { _, _, _, _ -> },
    onDecryptPendingRestore: (String) -> Unit = {},
    onConfirmOnboardingRestore: () -> Unit = {},
    onCancelPendingRestore: () -> Unit = {}
) {
    FlagSecureEffect(screenshotProtectionEnabled)

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showSnapshotPickerDialog by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            onClearStatusMessage()
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onPrepareRestoreFromUri(uri)
        }
    }

    lateinit var launchConsentSheet: (IntentSenderRequest) -> Unit
    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        onDriveConsentResult(result.data, context as? Activity, launchConsentSheet)
    }
    launchConsentSheet = { req ->
        driveConsentLauncher.launch(req)
    }

    if (showSnapshotPickerDialog && driveHistory.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showSnapshotPickerDialog = false },
            title = { Text("Saved Cloud Snapshots") },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(driveHistory, key = { it.fileId }) { entry ->
                        val dateText = if (entry.modifiedTimeMillis > 0L) {
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(entry.modifiedTimeMillis))
                        } else {
                            entry.fileName
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dateText, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "${entry.sizeBytes} bytes encrypted",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = {
                                    showSnapshotPickerDialog = false
                                    onDownloadDriveSnapshot(
                                        entry.fileId,
                                        dateText,
                                        context as? Activity,
                                        launchConsentSheet
                                    )
                                }
                            ) {
                                Text("Select")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSnapshotPickerDialog = false }) { Text("Close") }
            }
        )
    }

    pendingRestore?.let { restoreState ->
        val preview = restoreState.preview
        if (preview == null) {
            MasterPasswordPromptDialog(
                title = "Decrypt Backup",
                subtitle = "Enter the Master Password for ${restoreState.sourceLabel}. This same Master Password will unlock your restored vault.",
                confirmLabel = "Verify Backup",
                errorMessage = restoreState.error,
                onDismiss = onCancelPendingRestore,
                onConfirm = onDecryptPendingRestore
            )
        } else {
            val formattedDate = remember(preview.createdAtMillis) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(preview.createdAtMillis))
            }
            AlertDialog(
                onDismissRequest = onCancelPendingRestore,
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Restore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = { Text("Create Vault & Restore") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Backup verified from ${restoreState.sourceLabel}.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Created: $formattedDate • Items: ${preview.items.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Your vault on this device will be set up using this backup's Master Password and all ${preview.items.size} items will be restored.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (driveHistory.size > 1 && restoreState.sourceLabel.startsWith("Google Drive")) {
                            TextButton(
                                onClick = { showSnapshotPickerDialog = true },
                                modifier = Modifier.testTag("onboarding_pick_other_snapshot_button")
                            ) {
                                Text("Choose another cloud snapshot (${driveHistory.size})")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmOnboardingRestore,
                        enabled = !isBusy,
                        modifier = Modifier.testTag("confirm_onboarding_restore_button")
                    ) {
                        Text("Create Vault & Restore")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = onCancelPendingRestore) {
                        Text("Cancel")
                    }
                }
            )
        }
    }

    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val strength = remember(password) { PasswordGenerator.estimateStrength(password) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.vaultmint_icon_fg),
                    contentDescription = "VaultMint Emblem",
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = stringResource(R.string.app_tagline),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.setup_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                VaultCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.setup_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.master_password_label)) },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(if (showPassword) R.string.action_hide else R.string.action_reveal)
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setup_master_password_input")
                )

                if (password.isNotEmpty()) {
                    val progress = when (strength.label) {
                        PasswordStrengthLabel.WEAK -> 0.25f
                        PasswordStrengthLabel.FAIR -> 0.5f
                        PasswordStrengthLabel.STRONG -> 0.78f
                        PasswordStrengthLabel.VERY_STRONG -> 1f
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Strength: ${strength.label.label} (${password.length} chars)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    label = { Text(stringResource(R.string.confirm_password_label)) },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setup_confirm_password_input")
                )

                AnimatedVisibility(visible = errorMessage != null) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Button(
                    onClick = {
                        val p = password
                        val c = confirmPassword
                        onCreateVault(p, c)
                    },
                    enabled = !isBusy && password.isNotEmpty() && confirmPassword.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("create_vault_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(12.dp))
                        Text("Deriving Argon2id Key...")
                    } else {
                        Icon(Icons.Outlined.Shield, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.create_vault_action))
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                VaultCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Already have a VaultMint backup?",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Restore from Google Drive or a .vmvault file directly using your backup Master Password—no temporary password needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = {
                                onRestoreLatestDriveBackup(context as? Activity, launchConsentSheet)
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_restore_drive_button")
                        ) {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Restore from Google Drive")
                        }
                        OutlinedButton(
                            onClick = {
                                openBackupLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_restore_file_button")
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Restore Local File (.vmvault)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VaultLockScreen(
    container: VaultMintContainer,
    biometricEnabled: Boolean,
    biometricCapability: BiometricCapability,
    requiresPostRebootMasterPassword: Boolean,
    isBusy: Boolean,
    errorMessage: String?,
    screenshotProtectionEnabled: Boolean = true,
    quickPinEnabled: Boolean = false,
    onUnlockMasterPassword: (String) -> Unit,
    onUnlockQuickPin: (String) -> Unit = {},
    onLoadBiometricCryptoObject: suspend () -> BiometricCryptoResult,
    onBiometricAuthenticated: (javax.crypto.Cipher) -> Unit
) {
    FlagSecureEffect(screenshotProtectionEnabled)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var quickPin by remember { mutableStateOf("") }
    var usePinMode by remember(quickPinEnabled, requiresPostRebootMasterPassword) {
        mutableStateOf(quickPinEnabled && !requiresPostRebootMasterPassword)
    }
    var showPassword by remember { mutableStateOf(false) }
    var bioStatusError by remember { mutableStateOf<String?>(null) }

    val canUseBioNow = biometricEnabled &&
        biometricCapability == BiometricCapability.AVAILABLE &&
        !requiresPostRebootMasterPassword
    val canUsePinNow = quickPinEnabled && !requiresPostRebootMasterPassword

    fun triggerBiometric() {
        val activity = context as? FragmentActivity ?: return
        scope.launch {
            when (val result = onLoadBiometricCryptoObject()) {
                is BiometricCryptoResult.Ready -> {
                    container.biometricManager.showBiometricPrompt(
                        activity = activity,
                        title = "Unlock VaultMint",
                        subtitle = "Authenticate to unwrap your encrypted vault key",
                        negativeButtonText = "Use Master Password",
                        cryptoObject = result.cryptoObject,
                        onSuccess = { authResult ->
                            authResult.cryptoObject?.cipher?.let(onBiometricAuthenticated)
                        },
                        onError = { msg ->
                            bioStatusError = msg
                        }
                    )
                }
                BiometricCryptoResult.KeyInvalidated -> {
                    bioStatusError = "Biometric key invalidated. Unlock with Master Password."
                }
                BiometricCryptoResult.Unavailable -> {
                    bioStatusError = "Biometric key unavailable. Use Master Password."
                }
            }
        }
    }

    Scaffold { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(72.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Locked Vault",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.unlock_title),
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = stringResource(R.string.unlock_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                if ((biometricEnabled || quickPinEnabled) && requiresPostRebootMasterPassword) {
                    VaultCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.biometric_reboot_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (canUsePinNow && usePinMode) {
                    OutlinedTextField(
                        value = quickPin,
                        onValueChange = { next ->
                            if (next.length <= 8 && next.all { it.isDigit() }) {
                                quickPin = next
                            }
                        },
                        label = { Text("Quick PIN (4–8 digits)") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            autoCorrectEnabled = false
                        ),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = stringResource(if (showPassword) R.string.action_hide else R.string.action_reveal)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlock_quick_pin_input")
                    )

                    (errorMessage ?: bioStatusError)?.let { msg ->
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Button(
                        onClick = {
                            val entered = quickPin
                            quickPin = ""
                            onUnlockQuickPin(entered)
                        },
                        enabled = !isBusy && quickPin.length in 4..8,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("unlock_quick_pin_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Unlocking...")
                        } else {
                            Text(stringResource(R.string.unlock_pin_action))
                        }
                    }

                    TextButton(
                        onClick = { usePinMode = false },
                        modifier = Modifier.testTag("switch_to_master_password_button")
                    ) {
                        Text("Use Master Password instead")
                    }
                } else {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.master_password_label)) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = stringResource(if (showPassword) R.string.action_hide else R.string.action_reveal)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlock_master_password_input")
                    )

                    (errorMessage ?: bioStatusError)?.let { msg ->
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Button(
                        onClick = {
                            val entered = password
                            password = ""
                            onUnlockMasterPassword(entered)
                        },
                        enabled = !isBusy && password.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("unlock_vault_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Unlocking...")
                        } else {
                            Text(stringResource(R.string.unlock_action))
                        }
                    }

                    if (canUsePinNow) {
                        TextButton(
                            onClick = { usePinMode = true },
                            modifier = Modifier.testTag("switch_to_quick_pin_button")
                        ) {
                            Text("Use Quick PIN instead")
                        }
                    }
                }

                if (canUseBioNow) {
                    OutlinedButton(
                        onClick = { triggerBiometric() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("unlock_biometric_button")
                    ) {
                        Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.unlock_biometric_action))
                    }
                }
            }
        }
    }
}
