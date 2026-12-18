package com.example.features.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.PendingCsvImportState
import com.example.PendingRestoreState
import com.example.R
import com.example.VaultMintContainer
import com.example.core.backup.DriveAuthOutcome
import com.example.core.biometric.BiometricCapability
import com.example.data.local.AppSecurityPreferences
import com.example.data.models.AutoLockTimeout
import com.example.data.models.BackupHistoryEntry
import com.example.data.models.BackupSyncState
import com.example.data.models.ClipboardTimeout
import com.example.data.models.ThemeMode
import com.example.data.models.VaultBackupStatus
import com.example.features.autofill.BrowserTrustAllowlist
import com.example.features.autofill.InstalledBrowserCertInfo
import com.example.ui.components.CsvImportConfirmationDialog
import com.example.ui.components.CsvImportErrorDialog
import com.example.ui.components.MasterPasswordPromptDialog
import com.example.ui.components.RestoreConfirmationDialog
import com.example.ui.components.VaultCard
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class PendingSecurityDowngrade {
    DISABLE_REAUTH,
    DISABLE_SCREENSHOT_PROTECTION
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: VaultMintContainer,
    prefs: AppSecurityPreferences,
    biometricCapability: BiometricCapability,
    backupStatus: VaultBackupStatus,
    driveHistory: List<BackupHistoryEntry>,
    pendingRestore: PendingRestoreState?,
    pendingCsvImport: PendingCsvImportState? = null,
    isBusy: Boolean = false,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetAutoLock: (AutoLockTimeout) -> Unit,
    onSetLockOnBackground: (Boolean) -> Unit,
    onSetRequireReauth: (Boolean) -> Unit,
    onSetClipboardTimeout: (ClipboardTimeout) -> Unit,
    onSetScreenshotProtection: (Boolean) -> Unit = {},
    onEnableBiometricCipher: (javax.crypto.Cipher) -> Unit,
    onDisableBiometric: () -> Unit,
    onChangeMasterPassword: (String, String, String, (Boolean, String) -> Unit) -> Unit,
    onExportBackupToUri: (Uri, String) -> Unit,
    onPrepareRestoreFromUri: (Uri) -> Unit,
    onDecryptPendingRestore: (String) -> Unit,
    onConfirmPendingRestore: (Boolean) -> Unit,
    onCancelPendingRestore: () -> Unit,
    onPrepareCsvImportFromUri: (Uri) -> Unit = {},
    onConfirmPendingCsvImport: () -> Unit = {},
    onCancelPendingCsvImport: () -> Unit = {},
    onBeginExternalFlow: () -> Unit,
    onEndExternalFlow: () -> Unit,
    onRequestDriveAuth: suspend (Activity?) -> DriveAuthOutcome,
    onDriveConsentResult: (Intent?) -> Unit,
    onDriveConnectedDirect: (String) -> Unit,
    onDisconnectDrive: () -> Unit,
    onUploadDriveBackup: (String, Activity?, (IntentSenderRequest) -> Unit) -> Unit,
    onRestoreLatestDriveBackup: (Activity?, (IntentSenderRequest) -> Unit) -> Unit,
    onRefreshDriveHistory: () -> Unit,
    onDownloadDriveBackup: (String, String, Activity?, (IntentSenderRequest) -> Unit) -> Unit,
    trashCount: Int = 0,
    trustedBrowserCerts: Set<String> = emptySet(),
    linkedAutofillCount: Int = 0,
    onSetTrustedBrowserCert: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onApproveInstalledBrowsers: ((List<InstalledBrowserCertInfo>) -> Unit)? = null,
    verifyMasterPassword: suspend (String) -> Boolean = { false },
    getRemainingLockoutMillis: suspend () -> Long = { 0L },
    onEnableQuickPin: (String) -> Unit = {},
    onDisableQuickPin: () -> Unit = {},
    onSetAutoCopy2faOnAutofill: (Boolean) -> Unit = {},
    isAutoBackupKeyConfigured: suspend () -> Boolean = { false },
    onToggleAutoBackup: (Boolean, String?) -> Unit = { _, _ -> },
    onExportPortableCsvToUri: (Uri, String, (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onExportPortableJsonToUri: (Uri, String, (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onOpenTrash: () -> Unit = {},
    onOpenLinkedAutofill: () -> Unit = {},
    autofillEnabledOverride: Boolean? = null,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showQuickPinSetupDialog by remember { mutableStateOf(false) }
    var showAutoBackupPasswordPrompt by remember { mutableStateOf(false) }
    var autoBackupPasswordError by remember { mutableStateOf<String?>(null) }
    var pendingCsvExportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingJsonExportUri by remember { mutableStateOf<Uri?>(null) }
    var portableExportError by remember { mutableStateOf<String?>(null) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showBackupVersionsDialog by remember { mutableStateOf(false) }
    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var showDriveBackupPasswordPrompt by remember { mutableStateOf(false) }
    var showDisableScreenshotWarning by remember { mutableStateOf(false) }
    var showTrustedBrowsersDialog by remember { mutableStateOf(false) }
    var showAutofillSetupDialog by remember { mutableStateOf(false) }
    var pendingSecurityDowngrade by remember { mutableStateOf<PendingSecurityDowngrade?>(null) }
    var showDowngradeMasterPasswordPrompt by remember { mutableStateOf(false) }
    var downgradeAuthError by remember { mutableStateOf<String?>(null) }
    var isAutofillEnabled by remember(autofillEnabledOverride) {
        mutableStateOf(
            autofillEnabledOverride ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true
            } else {
                false
            }
        )
    }
    var browserRefreshTick by remember { mutableStateOf(0) }
    val installedBrowsers = remember(trustedBrowserCerts, browserRefreshTick) {
        BrowserTrustAllowlist.inspectInstalledKnownBrowsers(context, trustedBrowserCerts)
    }
    val trustedInstalledBrowserCount = installedBrowsers.count { it.isPinnedInBuild || it.isUserTrusted }
    val untrustedInstalledBrowsers = installedBrowsers.filter { !it.isPinnedInBuild && !it.isUserTrusted }
    val hasUntrustedBrowserWarning = isAutofillEnabled &&
        installedBrowsers.isNotEmpty() &&
        trustedInstalledBrowserCount == 0
    val approveAllInstalled: () -> Unit = {
        val handler = onApproveInstalledBrowsers
        if (handler != null) {
            handler(installedBrowsers)
        } else {
            untrustedInstalledBrowsers.forEach { info ->
                onSetTrustedBrowserCert(info.packageName, info.certSha256, true)
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        browserRefreshTick++
        if (autofillEnabledOverride == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            isAutofillEnabled =
                context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true
        }
    }

    fun applySecurityDowngrade(target: PendingSecurityDowngrade) {
        when (target) {
            PendingSecurityDowngrade.DISABLE_REAUTH -> {
                onSetRequireReauth(false)
                onShowMessage("Re-auth on reveal disabled.")
            }
            PendingSecurityDowngrade.DISABLE_SCREENSHOT_PROTECTION -> {
                onSetScreenshotProtection(false)
                onShowMessage("Screenshot protection temporarily disabled.")
            }
        }
    }

    fun requestSecurityDowngradeAuth(target: PendingSecurityDowngrade) {
        pendingSecurityDowngrade = target
        downgradeAuthError = null
        val activity = context as? FragmentActivity
        if (prefs.biometricEnabled &&
            biometricCapability == BiometricCapability.AVAILABLE &&
            activity != null
        ) {
            container.biometricManager.showBiometricPrompt(
                activity = activity,
                title = "Verify Identity",
                subtitle = when (target) {
                    PendingSecurityDowngrade.DISABLE_REAUTH ->
                        "Authenticate to disable re-auth protection"
                    PendingSecurityDowngrade.DISABLE_SCREENSHOT_PROTECTION ->
                        "Authenticate to disable screenshot protection"
                },
                negativeButtonText = "Use Master Password",
                onSuccess = {
                    pendingSecurityDowngrade = null
                    applySecurityDowngrade(target)
                },
                onError = {
                    showDowngradeMasterPasswordPrompt = true
                }
            )
        } else {
            showDowngradeMasterPasswordPrompt = true
        }
    }

    LaunchedEffect(backupStatus.driveConnected) {
        if (backupStatus.driveConnected) {
            onRefreshDriveHistory()
        }
    }

    val createExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        onEndExternalFlow()
        if (uri != null) {
            pendingExportUri = uri
        }
    }

    val openImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onEndExternalFlow()
        if (uri != null) {
            onPrepareRestoreFromUri(uri)
        }
    }

    val openCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onEndExternalFlow()
        if (uri != null) {
            onPrepareCsvImportFromUri(uri)
        }
    }

    val createCsvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        onEndExternalFlow()
        if (uri != null) {
            portableExportError = null
            pendingCsvExportUri = uri
        }
    }

    val createJsonExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        onEndExternalFlow()
        if (uri != null) {
            portableExportError = null
            pendingJsonExportUri = uri
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        onEndExternalFlow()
        onDriveConsentResult(result.data)
    }

    val launchConsentSheet: (IntentSenderRequest) -> Unit = { req ->
        onBeginExternalFlow()
        driveConsentLauncher.launch(req)
    }

    pendingExportUri?.let { targetUri ->
        MasterPasswordPromptDialog(
            title = "Encrypt Portable Backup",
            subtitle = "Enter your Master Password to derive the Argon2id backup encryption key.",
            confirmLabel = "Export",
            onDismiss = { pendingExportUri = null },
            onConfirm = { pw ->
                pendingExportUri = null
                onExportBackupToUri(targetUri, pw)
            }
        )
    }

    if (showQuickPinSetupDialog) {
        QuickPinSetupDialog(
            isUpdatingExisting = prefs.quickPinEnabled,
            onDismiss = { showQuickPinSetupDialog = false },
            onConfirmPin = { newPin ->
                showQuickPinSetupDialog = false
                onEnableQuickPin(newPin)
            }
        )
    }

    if (showAutoBackupPasswordPrompt) {
        MasterPasswordPromptDialog(
            title = "Enable Auto-Backup Key",
            subtitle = "Confirm your Master Password once to store a wrapped key for automatic encrypted Drive backups.",
            confirmLabel = "Enable Auto-Backup",
            errorMessage = autoBackupPasswordError,
            onDismiss = {
                showAutoBackupPasswordPrompt = false
                autoBackupPasswordError = null
            },
            onConfirm = { pw ->
                scope.launch {
                    if (verifyMasterPassword(pw)) {
                        showAutoBackupPasswordPrompt = false
                        autoBackupPasswordError = null
                        onToggleAutoBackup(true, pw)
                    } else {
                        autoBackupPasswordError = "Incorrect Master Password."
                    }
                }
            }
        )
    }

    pendingCsvExportUri?.let { targetUri ->
        UnencryptedPortableExportDialog(
            formatLabel = "CSV",
            errorMessage = portableExportError,
            onDismiss = {
                pendingCsvExportUri = null
                portableExportError = null
            },
            onConfirm = { pw ->
                onExportPortableCsvToUri(targetUri, pw) { ok, msg ->
                    if (ok) {
                        pendingCsvExportUri = null
                        portableExportError = null
                        onShowMessage(msg)
                    } else {
                        portableExportError = msg
                    }
                }
            }
        )
    }

    pendingJsonExportUri?.let { targetUri ->
        UnencryptedPortableExportDialog(
            formatLabel = "JSON",
            errorMessage = portableExportError,
            onDismiss = {
                pendingJsonExportUri = null
                portableExportError = null
            },
            onConfirm = { pw ->
                onExportPortableJsonToUri(targetUri, pw) { ok, msg ->
                    if (ok) {
                        pendingJsonExportUri = null
                        portableExportError = null
                        onShowMessage(msg)
                    } else {
                        portableExportError = msg
                    }
                }
            }
        )
    }

    if (showDriveBackupPasswordPrompt) {
        MasterPasswordPromptDialog(
            title = "Seal Google Drive Backup",
            subtitle = "Confirm your Master Password so this backup remains recoverable on any device without Android Keystore.",
            confirmLabel = "Encrypt & Upload",
            onDismiss = { showDriveBackupPasswordPrompt = false },
            onConfirm = { pw ->
                showDriveBackupPasswordPrompt = false
                onUploadDriveBackup(pw, context as? Activity, launchConsentSheet)
            }
        )
    }

    pendingRestore?.let { restoreState ->
        val preview = restoreState.preview
        if (preview == null) {
            MasterPasswordPromptDialog(
                title = "Decrypt Backup",
                subtitle = "Enter the Master Password used when creating ${restoreState.sourceLabel}.",
                confirmLabel = "Verify Backup",
                errorMessage = restoreState.error,
                onDismiss = onCancelPendingRestore,
                onConfirm = onDecryptPendingRestore
            )
        } else {
            RestoreConfirmationDialog(
                sourceLabel = restoreState.sourceLabel,
                preview = preview,
                onDismiss = onCancelPendingRestore,
                onConfirmRestore = onConfirmPendingRestore
            )
        }
    }

    pendingCsvImport?.let { csvState ->
        val preview = csvState.preview
        val error = csvState.error
        if (preview != null) {
            CsvImportConfirmationDialog(
                sourceLabel = csvState.sourceLabel,
                preview = preview,
                isBusy = isBusy,
                onDismiss = onCancelPendingCsvImport,
                onConfirmImport = onConfirmPendingCsvImport
            )
        } else if (error != null) {
            CsvImportErrorDialog(
                sourceLabel = csvState.sourceLabel,
                errorMessage = error,
                onDismiss = onCancelPendingCsvImport,
                onTryAgain = {
                    onCancelPendingCsvImport()
                    onBeginExternalFlow()
                    openCsvLauncher.launch(
                        arrayOf(
                            "text/csv",
                            "text/comma-separated-values",
                            "application/csv",
                            "text/tab-separated-values",
                            "application/vnd.ms-excel",
                            "text/plain",
                            "*/*"
                        )
                    )
                }
            )
        }
    }

    if (showBackupVersionsDialog) {
        AlertDialog(
            onDismissRequest = { showBackupVersionsDialog = false },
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
                                    showBackupVersionsDialog = false
                                    onDownloadDriveBackup(
                                        entry.fileId,
                                        dateText,
                                        context as? Activity,
                                        launchConsentSheet
                                    )
                                }
                            ) {
                                Text("Restore")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBackupVersionsDialog = false }) { Text("Close") }
            }
        )
    }

    if (showChangePasswordDialog) {
        ChangeMasterPasswordDialog(
            onDismiss = { showChangePasswordDialog = false },
            onSubmit = { curr, next, conf, onDone ->
                onChangeMasterPassword(curr, next, conf) { ok, msg ->
                    onDone(ok, msg)
                    if (ok) {
                        showChangePasswordDialog = false
                        onShowMessage(msg)
                    }
                }
            }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy & Security Architecture") },
            text = {
                Text(
                    "• Zero proprietary VaultMint servers, analytics, or ad SDKs.\n" +
                        "• Vault database encrypted with SQLCipher + AES-256-GCM across passwords, 2FA, passkeys, cookies, cards, and wallets.\n" +
                        "• Keys derived locally via Argon2id; Master Password and Quick PIN are never stored or transmitted.\n" +
                        "• Optional Breach Check uses k-anonymity (only the first 5 characters of a password's SHA-1 hash are queried).\n" +
                        "• 2FA QR codes are scanned locally on-device with Google ML Kit (QR images/codes never leave your phone; Google ML Kit SDK may send minimal anonymized usage/diagnostic telemetry to Google).\n" +
                        "• Google Drive backups use the least-privilege appDataFolder scope and are encrypted before upload.\n" +
                        "• FLAG_SECURE blocks OS screenshots on sensitive screens (hardware cameras cannot be blocked)."
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Close") }
            }
        )
    }

    if (showDisableScreenshotWarning) {
        AlertDialog(
            onDismissRequest = { showDisableScreenshotWarning = false },
            title = { Text("Disable Screenshot Protection?") },
            text = {
                Text(
                    "Turning off Screenshot & Recording Protection removes Android FLAG_SECURE. " +
                        "Any app or OS preview may capture visible passwords or 2FA codes until you turn it back ON.\n\n" +
                        "Only disable this temporarily (for example, to take documentation screenshots) and re-enable it immediately afterward."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisableScreenshotWarning = false
                        requestSecurityDowngradeAuth(PendingSecurityDowngrade.DISABLE_SCREENSHOT_PROTECTION)
                    },
                    modifier = Modifier.testTag("confirm_disable_screenshot_protection")
                ) {
                    Text("Verify & Disable")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableScreenshotWarning = false }) {
                    Text("Keep Protected")
                }
            }
        )
    }

    if (showDowngradeMasterPasswordPrompt && pendingSecurityDowngrade != null) {
        val targetDowngrade = pendingSecurityDowngrade!!
        MasterPasswordPromptDialog(
            title = "Verify Master Password",
            subtitle = when (targetDowngrade) {
                PendingSecurityDowngrade.DISABLE_REAUTH ->
                    "Confirm your Master Password before disabling re-auth on secret reveal."
                PendingSecurityDowngrade.DISABLE_SCREENSHOT_PROTECTION ->
                    "Confirm your Master Password before disabling screenshot protection."
            },
            confirmLabel = "Confirm",
            errorMessage = downgradeAuthError,
            onDismiss = {
                showDowngradeMasterPasswordPrompt = false
                pendingSecurityDowngrade = null
                downgradeAuthError = null
            },
            onConfirm = { password ->
                scope.launch {
                    val remaining = getRemainingLockoutMillis()
                    if (remaining > 0L) {
                        val secs = ((remaining + 999L) / 1000L).coerceAtLeast(1L)
                        downgradeAuthError = "Too many failed attempts. Wait ${secs}s."
                        return@launch
                    }
                    if (verifyMasterPassword(password)) {
                        showDowngradeMasterPasswordPrompt = false
                        pendingSecurityDowngrade = null
                        downgradeAuthError = null
                        applySecurityDowngrade(targetDowngrade)
                    } else {
                        val afterRemaining = getRemainingLockoutMillis()
                        downgradeAuthError = if (afterRemaining > 0L) {
                            val secs = ((afterRemaining + 999L) / 1000L).coerceAtLeast(1L)
                            "Incorrect Master Password. Wait ${secs}s."
                        } else {
                            "Incorrect Master Password."
                        }
                    }
                }
            }
        )
    }

    if (showTrustedBrowsersDialog) {
        val installedBrowsers = remember(trustedBrowserCerts, showTrustedBrowsersDialog) {
            BrowserTrustAllowlist.inspectInstalledKnownBrowsers(context, trustedBrowserCerts)
        }
        AlertDialog(
            onDismissRequest = { showTrustedBrowsersDialog = false },
            title = { Text("Trusted Browsers for Autofill") },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            "VaultMint works across Chrome, Firefox, Brave, Edge, Samsung Internet, Opera, Vivaldi, DuckDuckGo, and native apps. For security, VaultMint checks each browser's signing certificate before filling website passwords.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (untrustedInstalledBrowsers.isNotEmpty()) {
                        item {
                            Button(
                                onClick = approveAllInstalled,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("approve_all_installed_browsers_dialog_button")
                            ) {
                                Text("Approve All Installed (${untrustedInstalledBrowsers.size})")
                            }
                        }
                    }
                    if (installedBrowsers.isEmpty()) {
                        item {
                            Text(
                                "No known browsers detected on this device.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else {
                        items(installedBrowsers, key = { it.packageName }) { info ->
                            val trusted = info.isPinnedInBuild || info.isUserTrusted
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(info.appLabel, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            info.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            "SHA-256: ${BrowserTrustAllowlist.formatColonFingerprint(info.certSha256).take(29)}...",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            when {
                                                info.isPinnedInBuild -> "Status: Pinned in build"
                                                info.isUserTrusted -> "Status: Approved by you"
                                                else -> "Status: Untrusted (domain suggestions blocked)"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (trusted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                        )
                                    }
                                    Switch(
                                        checked = trusted,
                                        enabled = !info.isPinnedInBuild,
                                        onCheckedChange = { allow ->
                                            onSetTrustedBrowserCert(info.packageName, info.certSha256, allow)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTrustedBrowsersDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAutofillSetupDialog) {
        AlertDialog(
            onDismissRequest = { showAutofillSetupDialog = false },
            title = { Text("VaultMint Autofill is Active") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("autofill_active_dialog"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "VaultMint is already selected as your Android Autofill service. If suggestions do not appear on a website, check these steps:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "1. Android Autofill Service: Active",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                if (installedBrowsers.isNotEmpty()) {
                                    "2. Approved Browsers: $trustedInstalledBrowserCount of ${installedBrowsers.size} installed browser(s) trusted"
                                } else {
                                    "2. Approved Browsers: ${trustedBrowserCerts.size} trusted"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasUntrustedBrowserWarning) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                    Text(
                        "3. Chrome Setup (Important): Modern Google Chrome defaults to Google Password Manager and blocks third-party Save/Fill prompts until enabled. Tap \"Open Chrome Autofill Settings\" below and select \"Autofill using another service\". (Firefox, Brave, Edge, Samsung Internet, Opera, Vivaldi, and DuckDuckGo work immediately after Step 2.)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "4. Saving & Native Apps: Once active, creating or signing into a website prompts to save your login in VaultMint. For native Android apps, tap \"Search VaultMint...\" once to link the app securely.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (installedBrowsers.any { it.packageName.startsWith("com.android.chrome") || it.packageName.startsWith("com.chrome.") }) {
                        FilledTonalButton(
                            onClick = {
                                onBeginExternalFlow()
                                val chromeIntent = Intent(Intent.ACTION_APPLICATION_PREFERENCES).apply {
                                    addCategory(Intent.CATEGORY_DEFAULT)
                                    addCategory(Intent.CATEGORY_APP_BROWSER)
                                    addCategory(Intent.CATEGORY_PREFERENCE)
                                    setPackage("com.android.chrome")
                                }
                                runCatching { context.startActivity(chromeIntent) }
                                    .onFailure {
                                        onEndExternalFlow()
                                        onShowMessage("Open Chrome ⋮ → Settings → Autofill services → \"Autofill using another service\".")
                                    }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_dialog_chrome_settings_button")
                        ) {
                            Text("Open Chrome Autofill Settings")
                        }
                    }
                    if (untrustedInstalledBrowsers.isNotEmpty()) {
                        Button(
                            onClick = approveAllInstalled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_dialog_approve_all_button")
                        ) {
                            Text("Approve Installed Browsers (${untrustedInstalledBrowsers.size})")
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            showAutofillSetupDialog = false
                            showTrustedBrowsersDialog = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("autofill_dialog_trust_browsers_button")
                    ) {
                        Text("Review Trusted Browsers (${trustedBrowserCerts.size})")
                    }
                    OutlinedButton(
                        onClick = {
                            onBeginExternalFlow()
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_SETTINGS))
                            }.onFailure {
                                onEndExternalFlow()
                                onShowMessage("Open Android Settings → System → Passwords & autofill.")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("autofill_dialog_system_settings_button")
                    ) {
                        Text("Open Android Settings")
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.getSystemService(AutofillManager::class.java)?.disableAutofillServices()
                                }
                                if (autofillEnabledOverride == null) {
                                    isAutofillEnabled = false
                                }
                                showAutofillSetupDialog = false
                                onShowMessage("VaultMint Autofill turned off. You can re-enable it anytime.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_dialog_disable_button")
                        ) {
                            Text("Turn Off VaultMint Autofill")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showAutofillSetupDialog = false },
                    modifier = Modifier.testTag("autofill_dialog_done_button")
                ) {
                    Text("Done")
                }
            }
        )
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text("Open-Source Licenses") },
            text = {
                Text(
                    "VaultMint is licensed under the Apache License 2.0.\n\n" +
                        "Key Open-Source Libraries:\n" +
                        "• AndroidX Jetpack Compose, Room, Biometric, WorkManager (Apache 2.0)\n" +
                        "• SQLCipher for Android (BSD-style)\n" +
                        "• Bouncy Castle Crypto APIs (MIT)\n" +
                        "• Retrofit, OkHttp, Moshi (Apache 2.0)\n" +
                        "• Kotlinx Serialization & Coroutines (Apache 2.0)"
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicensesDialog = false }) { Text("Close") }
            }
        )
    }

    if (isBusy) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_lazy_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Security & Unlock
        item {
            SectionHeader(stringResource(R.string.settings_security))
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                SettingsActionRow(
                    icon = Icons.Outlined.LockReset,
                    title = "Change Master Password",
                    subtitle = "Re-wrap vault encryption key with a fresh Argon2id salt",
                    onClick = { showChangePasswordDialog = true },
                    testTag = "settings_change_master_password"
                )
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                SettingsActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    title = if (trashCount > 0) "Trash / Recycle Bin ($trashCount)" else "Trash / Recycle Bin",
                    subtitle = "Restore deleted items or permanently erase them",
                    onClick = onOpenTrash,
                    testTag = "settings_open_trash"
                )
                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("Biometric Unlock", style = MaterialTheme.typography.titleSmall)
                            Text(
                                when (biometricCapability) {
                                    BiometricCapability.AVAILABLE -> "Hardware Keystore protection active"
                                    BiometricCapability.NOT_ENROLLED -> "No fingerprint or biometric enrolled in OS"
                                    else -> "Biometric hardware unavailable"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = prefs.biometricEnabled,
                        enabled = biometricCapability == BiometricCapability.AVAILABLE || prefs.biometricEnabled,
                        onCheckedChange = { enable ->
                            if (!enable) {
                                onDisableBiometric()
                            } else {
                                val activity = context as? FragmentActivity
                                val cryptoObj = container.biometricManager.createEncryptCryptoObject()
                                if (activity != null && cryptoObj != null) {
                                    container.biometricManager.showBiometricPrompt(
                                        activity = activity,
                                        title = "Enable Biometric Unlock",
                                        subtitle = "Authenticate to bind your vault key to Android Keystore",
                                        negativeButtonText = "Cancel",
                                        cryptoObject = cryptoObj,
                                        onSuccess = { res ->
                                            res.cryptoObject?.cipher?.let(onEnableBiometricCipher)
                                        },
                                        onError = { msg -> onShowMessage(msg) }
                                    )
                                } else {
                                    onShowMessage("Strong biometric hardware is not available.")
                                }
                            }
                        },
                        modifier = Modifier.testTag("settings_biometric_switch")
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Pin, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("Quick PIN Unlock", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (prefs.quickPinEnabled) {
                                    "4–8 digit PIN active (locks after 10 wrong tries or reboot)"
                                } else {
                                    "Optional 4–8 digit PIN for quick unlock & autofill"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = prefs.quickPinEnabled,
                        onCheckedChange = { enable ->
                            if (enable) {
                                showQuickPinSetupDialog = true
                            } else {
                                onDisableQuickPin()
                            }
                        },
                        modifier = Modifier.testTag("settings_quick_pin_switch")
                    )
                }
                if (prefs.quickPinEnabled) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { showQuickPinSetupDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_change_quick_pin_button")
                    ) {
                        Text("Change Quick PIN")
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Require Re-Auth on Reveal", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Verify identity before unmasking passwords, API secrets, or recovery codes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.requireReauthOnReveal,
                        onCheckedChange = { enable ->
                            if (enable) {
                                onSetRequireReauth(true)
                                onShowMessage("Re-auth on reveal enabled.")
                            } else {
                                requestSecurityDowngradeAuth(PendingSecurityDowngrade.DISABLE_REAUTH)
                            }
                        },
                        modifier = Modifier.testTag("settings_reauth_switch")
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lock on Background", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Automatically lock vault when switching apps",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.lockOnBackground,
                        onCheckedChange = onSetLockOnBackground
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Screenshot & Recording Protection", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (prefs.screenshotProtectionEnabled) {
                                "FLAG_SECURE active: blocks screenshots, recordings & task-switcher previews"
                            } else {
                                "Warning: Screenshots and screen recordings are currently allowed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (prefs.screenshotProtectionEnabled) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    Switch(
                        checked = prefs.screenshotProtectionEnabled,
                        onCheckedChange = { enable ->
                            if (enable) {
                                onSetScreenshotProtection(true)
                                onShowMessage("Screenshot protection enabled.")
                            } else {
                                showDisableScreenshotWarning = true
                            }
                        },
                        modifier = Modifier.testTag("settings_screenshot_protection_switch")
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Text("Auto-Lock Timeout", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        AutoLockTimeout.IMMEDIATE,
                        AutoLockTimeout.ONE_MINUTE,
                        AutoLockTimeout.FIVE_MINUTES,
                        AutoLockTimeout.FIFTEEN_MINUTES,
                        AutoLockTimeout.THIRTY_MINUTES
                    ).forEach { timeout ->
                        FilterChip(
                            selected = prefs.autoLockTimeout == timeout,
                            onClick = { onSetAutoLock(timeout) },
                            label = {
                                Text(
                                    when (timeout) {
                                        AutoLockTimeout.IMMEDIATE -> "Now"
                                        AutoLockTimeout.ONE_MINUTE -> "1m"
                                        AutoLockTimeout.FIVE_MINUTES -> "5m"
                                        AutoLockTimeout.FIFTEEN_MINUTES -> "15m"
                                        AutoLockTimeout.THIRTY_MINUTES -> "30m"
                                        AutoLockTimeout.NEVER -> "Off"
                                    }
                                )
                            }
                        )
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Text("Clipboard Auto-Clear", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ClipboardTimeout.entries.forEach { timeout ->
                        FilterChip(
                            selected = prefs.clipboardTimeout == timeout,
                            onClick = { onSetClipboardTimeout(timeout) },
                            label = {
                                Text(if (timeout.seconds > 0) "${timeout.seconds}s" else "Off")
                            }
                        )
                    }
                }
            }
        }

        // Appearance
        item {
            SectionHeader(stringResource(R.string.settings_appearance))
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Theme", style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.themeMode == mode,
                            onClick = { onSetThemeMode(mode) },
                            label = {
                                Text(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> "System"
                                        ThemeMode.DARK -> "Dark"
                                        ThemeMode.LIGHT -> "Light"
                                    }
                                )
                            },
                            modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Backup & Portability
        item {
            SectionHeader(stringResource(R.string.settings_backup))
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Text("Google Drive Encrypted Backup", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (backupStatus.driveConnected) {
                        "Connected: ${backupStatus.accountEmail ?: "Google Account"}"
                    } else {
                        "Store end-to-end encrypted snapshots privately in your Google Drive app folder."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (backupStatus.driveConnected) {
                    Spacer(Modifier.height(10.dp))
                    val latestTimeMs = backupStatus.lastSuccessTimestamp
                        ?: driveHistory.firstOrNull()?.modifiedTimeMillis
                    val formattedBackupTime = latestTimeMs?.takeIf { it > 0L }?.let {
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
                    }
                    val backupSummaryText = when (backupStatus.syncState) {
                        BackupSyncState.SYNCED -> if (formattedBackupTime != null) {
                            "Backup complete • $formattedBackupTime"
                        } else {
                            "Backup complete"
                        }
                        BackupSyncState.SYNCING -> "Backing up encrypted vault..."
                        BackupSyncState.QUEUED_OFFLINE -> "Backup queued • Waiting for internet"
                        BackupSyncState.FAILED -> "Backup failed"
                        else -> when {
                            formattedBackupTime != null -> "Backup complete • $formattedBackupTime"
                            driveHistory.isNotEmpty() -> "${driveHistory.size} cloud backup(s) available • Tap Restore"
                            else -> "Connected • No cloud snapshots found yet"
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = backupSummaryText,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            backupStatus.lastRestoreTimestamp?.let { restoreTs ->
                                val restoreTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                    .format(Date(restoreTs))
                                val count = backupStatus.lastRestoreItemCount
                                val countLabel = if (count != null) "$count items • " else ""
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Restore complete • $countLabel$restoreTime",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                backupStatus.lastErrorMessage?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(10.dp))

                if (!backupStatus.driveConnected) {
                    Button(
                        onClick = {
                            scope.launch {
                                when (val auth = onRequestDriveAuth(context as? Activity)) {
                                    is DriveAuthOutcome.Authorized -> onDriveConnectedDirect(auth.accessToken)
                                    is DriveAuthOutcome.NeedsUserConsent -> launchConsentSheet(auth.intentSenderRequest)
                                    is DriveAuthOutcome.Failed -> onShowMessage(auth.message)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("connect_drive_button")
                    ) {
                        Text("Connect Drive")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showDriveBackupPasswordPrompt = true },
                            modifier = Modifier.weight(1f).testTag("drive_backup_now_button")
                        ) {
                            Icon(Icons.Outlined.CloudUpload, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Backup Now")
                        }
                        FilledTonalButton(
                            onClick = {
                                onRestoreLatestDriveBackup(context as? Activity, launchConsentSheet)
                            },
                            modifier = Modifier.weight(1f).testTag("drive_restore_latest_button")
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Restore")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onDisconnectDrive) {
                            Text("Disconnect")
                        }
                        if (driveHistory.size > 1) {
                            TextButton(onClick = { showBackupVersionsDialog = true }) {
                                Text("Older snapshots")
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Backup on Vault Changes", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Automatically upload an encrypted snapshot when items are saved or deleted",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.autoBackupEnabled,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    onToggleAutoBackup(false, null)
                                } else {
                                    scope.launch {
                                        if (isAutoBackupKeyConfigured()) {
                                            onToggleAutoBackup(true, null)
                                        } else {
                                            autoBackupPasswordError = null
                                            showAutoBackupPasswordPrompt = true
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.testTag("settings_auto_backup_switch")
                        )
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Local Encrypted Backup (.vmvault)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Export or restore an Argon2id + AES-256-GCM encrypted file via Android's file picker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onBeginExternalFlow()
                            createExportLauncher.launch("vaultmint_backup_${System.currentTimeMillis()}.vmvault")
                        },
                        modifier = Modifier.weight(1f).testTag("export_local_backup_button")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                    OutlinedButton(
                        onClick = {
                            onBeginExternalFlow()
                            openImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.weight(1f).testTag("import_local_backup_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Restore")
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Import Passwords (Chrome / Bitwarden CSV)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Import passwords, 2FA keys, and secure notes exported as CSV from Google Chrome or Bitwarden and merge them safely into your vault.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        onBeginExternalFlow()
                        openCsvLauncher.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "application/csv",
                                "text/tab-separated-values",
                                "application/vnd.ms-excel",
                                "text/plain",
                                "*/*"
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth().testTag("import_csv_button")
                ) {
                    Icon(Icons.Outlined.FileUpload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Import CSV")
                }

                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Portable Unencrypted Export (CSV / JSON)", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Export plain-text CSV or JSON for migrating to other tools. Always verify your Master Password and delete the file after moving.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onBeginExternalFlow()
                            createCsvExportLauncher.launch("vaultmint_export_${System.currentTimeMillis()}.csv")
                        },
                        modifier = Modifier.weight(1f).testTag("export_portable_csv_button")
                    ) {
                        Text("Export CSV")
                    }
                    OutlinedButton(
                        onClick = {
                            onBeginExternalFlow()
                            createJsonExportLauncher.launch("vaultmint_export_${System.currentTimeMillis()}.json")
                        },
                        modifier = Modifier.weight(1f).testTag("export_portable_json_button")
                    ) {
                        Text("Export JSON")
                    }
                }
            }
        }

        // Android Autofill
        item(key = "autofill") {
            SectionHeader(stringResource(R.string.settings_autofill))
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Outlined.Password, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Android Autofill Service", style = MaterialTheme.typography.titleSmall)
                            if (isAutofillEnabled) {
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.testTag("autofill_active_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = "Active",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            if (isAutofillEnabled) {
                                "VaultMint is active as your system Autofill service."
                            } else {
                                "Optional: Enable VaultMint in Android Settings to fill logins after authentication."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (hasUntrustedBrowserWarning) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("autofill_untrusted_browser_warning")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.WarningAmber,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "Tap once below to approve your installed browsers so website logins auto-match safely.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = approveAllInstalled,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("approve_all_browsers_banner_button")
                                    ) {
                                        Text("Approve All (${untrustedInstalledBrowsers.size})")
                                    }
                                    TextButton(
                                        onClick = { showTrustedBrowsersDialog = true }
                                    ) {
                                        Text("Choose")
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            if (isAutofillEnabled) {
                                showAutofillSetupDialog = true
                            } else {
                                onBeginExternalFlow()
                                val intent = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(intent) }
                                    .onFailure {
                                        onEndExternalFlow()
                                        onShowMessage("Open Android Settings → System → Passwords & autofill.")
                                    }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("configure_autofill_button")
                    ) {
                        Text(if (isAutofillEnabled) "Autofill Status & Setup Guide" else "Enable Autofill in Android Settings")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showTrustedBrowsersDialog = true },
                        modifier = Modifier.fillMaxWidth().testTag("configure_trusted_browsers_button")
                    ) {
                        Text("Trusted Browsers & Certificates (${trustedBrowserCerts.size})")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onOpenLinkedAutofill,
                        modifier = Modifier.fillMaxWidth().testTag("configure_linked_autofill_button")
                    ) {
                        Text("Linked Apps & Websites ($linkedAutofillCount)")
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Copy 2FA Code on Autofill", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "When filling a website/app password, copy matching 2FA code to clipboard automatically",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.autoCopy2faOnAutofill,
                            onCheckedChange = onSetAutoCopy2faOnAutofill,
                            modifier = Modifier.testTag("settings_auto_copy_2fa_switch")
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                onBeginExternalFlow()
                                val credIntent = Intent(Settings.ACTION_CREDENTIAL_PROVIDER).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(credIntent) }
                                    .onFailure {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                            .onFailure {
                                                onEndExternalFlow()
                                                onShowMessage("Open Android Settings → Passwords, passkeys & autofill.")
                                            }
                                    }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("configure_passkey_provider_button")
                        ) {
                            Text("Android 14+ Passkey & Credential Provider")
                        }
                    }
                }
            }
        }

        // About & Privacy
        item {
            SectionHeader(stringResource(R.string.settings_about))
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                SettingsActionRow(
                    icon = Icons.Outlined.PrivacyTip,
                    title = "Privacy & Security Guarantees",
                    subtitle = "Offline-first design, zero tracking, configurable FLAG_SECURE",
                    onClick = { showPrivacyDialog = true }
                )
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                SettingsActionRow(
                    icon = Icons.Outlined.Info,
                    title = "About VaultMint & Open-Source Licenses",
                    subtitle = "Version 1.0 • Apache License 2.0",
                    onClick = { showLicensesDialog = true }
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun SettingsActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String? = null
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .let { if (testTag != null) it.testTag(testTag) else it }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChangeMasterPasswordDialog(
    onDismiss: () -> Unit,
    onSubmit: (String, String, String, (Boolean, String) -> Unit) -> Unit
) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change Master Password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = current,
                    onValueChange = { current = it; error = null },
                    label = { Text("Current Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = next,
                    onValueChange = { next = it; error = null },
                    label = { Text("New Master Password (12+ chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = { Text("Confirm New Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(current, next, confirm) { ok, msg ->
                        if (!ok) error = msg
                    }
                },
                enabled = current.isNotEmpty() && next.isNotEmpty() && confirm.isNotEmpty()
            ) {
                Text("Update")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
