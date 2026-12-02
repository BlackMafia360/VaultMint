package com.example.features.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.R
import com.example.VaultMintContainer
import com.example.core.biometric.BiometricCapability
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.ui.components.MasterPasswordPromptDialog
import com.example.ui.components.SecretFieldRow
import com.example.ui.components.VaultCard
import com.example.ui.components.icon
import com.example.ui.theme.MonoSecretStyle
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultItemDetailScreen(
    itemId: String,
    container: VaultMintContainer,
    requireReauthOnReveal: Boolean,
    biometricEnabled: Boolean,
    biometricCapability: BiometricCapability,
    unlockEpoch: Long,
    loadItem: suspend (String) -> DecryptedVaultItem?,
    verifyMasterPassword: suspend (String) -> Boolean,
    onToggleFavorite: (String, Boolean) -> Unit,
    onToggleRecoveryCodeUsed: (String, Int) -> Unit,
    onCopySecret: (String, String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var item by remember { mutableStateOf<DecryptedVaultItem?>(null) }
    val revealedFields = remember { mutableStateMapOf<String, Boolean>() }
    var pendingRevealKey by remember { mutableStateOf<String?>(null) }
    var reauthError by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Ensure revealed secrets are hidden whenever leaving or re-locking
    DisposableEffect(itemId, unlockEpoch) {
        revealedFields.clear()
        onDispose {
            revealedFields.clear()
        }
    }

    LaunchedEffect(itemId, unlockEpoch) {
        item = loadItem(itemId)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            item = loadItem(itemId)
        }
    }

    fun requestReveal(fieldKey: String) {
        val currentlyRevealed = revealedFields[fieldKey] == true
        if (currentlyRevealed) {
            revealedFields[fieldKey] = false
            return
        }
        if (!requireReauthOnReveal) {
            revealedFields[fieldKey] = true
            return
        }
        val activity = context as? FragmentActivity
        if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE && activity != null) {
            container.biometricManager.showBiometricPrompt(
                activity = activity,
                title = "Verify Identity",
                subtitle = "Authenticate to reveal protected secret",
                negativeButtonText = "Use Master Password",
                onSuccess = { revealedFields[fieldKey] = true },
                onError = {
                    reauthError = null
                    pendingRevealKey = fieldKey
                }
            )
        } else {
            reauthError = null
            pendingRevealKey = fieldKey
        }
    }

    pendingRevealKey?.let { keyToReveal ->
        MasterPasswordPromptDialog(
            title = stringResource(R.string.reauth_title),
            subtitle = stringResource(R.string.reauth_subtitle),
            confirmLabel = "Reveal",
            errorMessage = reauthError,
            onDismiss = {
                pendingRevealKey = null
                reauthError = null
            },
            onConfirm = { entered ->
                scope.launch {
                    if (verifyMasterPassword(entered)) {
                        revealedFields[keyToReveal] = true
                        pendingRevealKey = null
                        reauthError = null
                    } else {
                        reauthError = "Incorrect Master Password."
                    }
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Move Item to Trash?") },
            text = { Text("\"${item?.title.orEmpty()}\" will be moved to Trash. You can restore it or permanently delete it anytime from Trash.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(itemId)
                    },
                    modifier = Modifier.testTag("confirm_delete_item")
                ) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item?.category?.shortLabel ?: "Secret") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    item?.let { loaded ->
                        IconButton(onClick = {
                            val nextFav = !loaded.isFavorite
                            item = loaded.copy(isFavorite = nextFav)
                            onToggleFavorite(loaded.id, nextFav)
                        }) {
                            Icon(
                                imageVector = if (loaded.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = stringResource(R.string.action_favorite),
                                tint = if (loaded.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { onEdit(loaded.id) },
                            modifier = Modifier.testTag("detail_edit_button")
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit")
                        }
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("detail_delete_button")
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete")
                        }
                    }
                }
            )
        }
    ) { padding ->
        val loaded = item
        if (loaded == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Loading encrypted entry...", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = loaded.category.icon(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(loaded.title, style = MaterialTheme.typography.headlineSmall)
                }

                when (val p = loaded.payload) {
                    is VaultSecretPayload.PasswordAccount -> {
                        SecretFieldRow("Username", p.username, false, true, {}, { onCopySecret("Username", p.username) })
                        SecretFieldRow("Email", p.email, false, true, {}, { onCopySecret("Email", p.email) })
                        SecretFieldRow(
                            label = "Password",
                            value = p.password,
                            isSecret = true,
                            isRevealed = revealedFields["password"] == true,
                            onToggleReveal = { requestReveal("password") },
                            onCopy = { onCopySecret("Password", p.password) }
                        )
                        SecretFieldRow("Website URL", p.websiteUrl, false, true, {}, { onCopySecret("URL", p.websiteUrl) })
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, { onCopySecret("Category", p.categoryLabel) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { onCopySecret("Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.AuthenticatorAccount -> {
                        SecretFieldRow("Issuer", p.issuer, false, true, {}, { onCopySecret("Issuer", p.issuer) })
                        SecretFieldRow("Account", p.accountName, false, true, {}, { onCopySecret("Account", p.accountName) })
                        if (p.folderName.isNotBlank()) {
                            SecretFieldRow("Folder", p.folderName, false, true, {}, {})
                        }
                        SecretFieldRow(
                            label = "Secret Key",
                            value = p.secretBase32,
                            isSecret = true,
                            isRevealed = revealedFields["totp_secret"] == true,
                            onToggleReveal = { requestReveal("totp_secret") },
                            onCopy = { onCopySecret("TOTP Secret", p.secretBase32) }
                        )
                        SecretFieldRow(
                            label = "TOTP Configuration",
                            value = "${p.algorithm.name} • ${p.digits} digits • ${p.periodSeconds}s",
                            isSecret = false,
                            isRevealed = true,
                            onToggleReveal = {},
                            onCopy = {}
                        )
                    }

                    is VaultSecretPayload.RecoveryCodes -> {
                        val revealed = revealedFields["recovery_codes"] == true
                        VaultCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Recovery Codes", style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { requestReveal("recovery_codes") }) {
                                    Text(if (revealed) "Hide Codes" else "Reveal Codes")
                                }
                            }
                            p.codes.forEachIndexed { index, entry ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Checkbox(
                                            checked = entry.used,
                                            onCheckedChange = {
                                                val updated = p.codes.mapIndexed { idx, rec ->
                                                    if (idx == index) rec.copy(used = !rec.used) else rec
                                                }
                                                item = loaded.copy(payload = p.copy(codes = updated))
                                                onToggleRecoveryCodeUsed(loaded.id, index)
                                            }
                                        )
                                        Text(
                                            text = if (revealed) entry.code else "••••-••••",
                                            style = MonoSecretStyle.copy(
                                                textDecoration = if (entry.used) TextDecoration.LineThrough else TextDecoration.None
                                            ),
                                            color = if (entry.used) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (revealed) {
                                        TextButton(onClick = { onCopySecret("Recovery Code", entry.code) }) {
                                            Text("Copy")
                                        }
                                    }
                                }
                            }
                        }
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { onCopySecret("Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.ApiKeyToken -> {
                        SecretFieldRow(
                            label = "API Key",
                            value = p.apiKey,
                            isSecret = true,
                            isRevealed = revealedFields["api_key"] == true,
                            onToggleReveal = { requestReveal("api_key") },
                            onCopy = { onCopySecret("API Key", p.apiKey) }
                        )
                        SecretFieldRow(
                            label = "Access Token",
                            value = p.accessToken,
                            isSecret = true,
                            isRevealed = revealedFields["access_token"] == true,
                            onToggleReveal = { requestReveal("access_token") },
                            onCopy = { onCopySecret("Access Token", p.accessToken) }
                        )
                        SecretFieldRow(
                            label = "Secret",
                            value = p.secret,
                            isSecret = true,
                            isRevealed = revealedFields["secret"] == true,
                            onToggleReveal = { requestReveal("secret") },
                            onCopy = { onCopySecret("Secret", p.secret) }
                        )
                        SecretFieldRow("Endpoint / URL", p.endpointUrl, false, true, {}, { onCopySecret("Endpoint", p.endpointUrl) })
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, { onCopySecret("Category", p.categoryLabel) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { onCopySecret("Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.SecureNote -> {
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, {})
                        SecretFieldRow(
                            label = "Secure Note Content",
                            value = p.content,
                            isSecret = true,
                            isRevealed = revealedFields["note_content"] == true,
                            onToggleReveal = { requestReveal("note_content") },
                            onCopy = { onCopySecret("Secure Note", p.content) }
                        )
                    }

                    is VaultSecretPayload.WifiNetwork -> {
                        SecretFieldRow("Network Name (SSID)", p.networkName, false, true, {}, { onCopySecret("SSID", p.networkName) })
                        SecretFieldRow(
                            label = "Wi-Fi Password",
                            value = p.password,
                            isSecret = true,
                            isRevealed = revealedFields["wifi_pass"] == true,
                            onToggleReveal = { requestReveal("wifi_pass") },
                            onCopy = { onCopySecret("Wi-Fi Password", p.password) }
                        )
                        SecretFieldRow("Security Type", p.securityType, false, true, {}, {})
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { onCopySecret("Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.PersonalInfo -> {
                        SecretFieldRow("Full Name", p.fullName, false, true, {}, { onCopySecret("Name", p.fullName) })
                        SecretFieldRow("Email", p.email, false, true, {}, { onCopySecret("Email", p.email) })
                        SecretFieldRow(
                            label = "Phone",
                            value = p.phone,
                            isSecret = true,
                            isRevealed = revealedFields["phone"] == true,
                            onToggleReveal = { requestReveal("phone") },
                            onCopy = { onCopySecret("Phone", p.phone) }
                        )
                        SecretFieldRow(
                            label = "Address",
                            value = p.address,
                            isSecret = true,
                            isRevealed = revealedFields["address"] == true,
                            onToggleReveal = { requestReveal("address") },
                            onCopy = { onCopySecret("Address", p.address) }
                        )
                        SecretFieldRow(
                            label = "Additional Info",
                            value = p.additionalInfo,
                            isSecret = true,
                            isRevealed = revealedFields["extra"] == true,
                            onToggleReveal = { requestReveal("extra") },
                            onCopy = { onCopySecret("Info", p.additionalInfo) }
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                val dateFmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                Text(
                    text = "Created ${dateFmt.format(Date(loaded.createdAt))} • Updated ${dateFmt.format(Date(loaded.updatedAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.screenshot_protection_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
