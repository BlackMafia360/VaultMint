package com.example.ui.components

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.backup.CsvImportPreview
import com.example.core.backup.ParsedBackupPreview
import com.example.data.models.VaultCategory
import com.example.ui.theme.MonoSecretStyle
import java.text.DateFormat
import java.util.Date

fun VaultCategory.icon(): ImageVector = when (this) {
    VaultCategory.PASSWORD -> Icons.Outlined.Password
    VaultCategory.AUTHENTICATOR -> Icons.Outlined.VerifiedUser
    VaultCategory.PASSKEY -> Icons.Outlined.Fingerprint
    VaultCategory.BANK_CARD -> Icons.Outlined.CreditCard
    VaultCategory.CRYPTO_WALLET -> Icons.Outlined.AccountBalanceWallet
    VaultCategory.SOFTWARE_LICENSE -> Icons.Outlined.WorkspacePremium
    VaultCategory.RECOVERY_CODES -> Icons.Outlined.Restore
    VaultCategory.API_KEY -> Icons.Outlined.Key
    VaultCategory.COOKIE -> Icons.Outlined.Cookie
    VaultCategory.SECURE_NOTE -> Icons.Outlined.Description
    VaultCategory.WIFI -> Icons.Outlined.Wifi
    VaultCategory.PERSONAL_INFO -> Icons.Outlined.Badge
}

@Composable
fun VaultCategory.accentColor(): Color = when (this) {
    VaultCategory.PASSWORD -> MaterialTheme.colorScheme.primary
    VaultCategory.AUTHENTICATOR -> MaterialTheme.colorScheme.secondary
    VaultCategory.PASSKEY -> MaterialTheme.colorScheme.primary
    VaultCategory.BANK_CARD -> MaterialTheme.colorScheme.tertiary
    VaultCategory.CRYPTO_WALLET -> MaterialTheme.colorScheme.secondary
    VaultCategory.SOFTWARE_LICENSE -> MaterialTheme.colorScheme.primary
    VaultCategory.RECOVERY_CODES -> MaterialTheme.colorScheme.tertiary
    VaultCategory.API_KEY -> MaterialTheme.colorScheme.primary
    VaultCategory.COOKIE -> MaterialTheme.colorScheme.secondary
    VaultCategory.SECURE_NOTE -> MaterialTheme.colorScheme.secondary
    VaultCategory.WIFI -> MaterialTheme.colorScheme.tertiary
    VaultCategory.PERSONAL_INFO -> MaterialTheme.colorScheme.primary
}

@Composable
fun VaultCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface
    )
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            shape = MaterialTheme.shapes.medium,
            colors = colors,
            border = border
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    } else {
        Card(
            modifier = modifier,
            shape = MaterialTheme.shapes.medium,
            colors = colors,
            border = border
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    }
}

@Composable
fun ServiceMonogramBadge(
    label: String,
    modifier: Modifier = Modifier,
    sizeDp: androidx.compose.ui.unit.Dp = 40.dp
) {
    val clean = label.trim()
    val initial = clean.firstOrNull()?.uppercaseChar()?.toString() ?: "V"
    val bucket = (clean.lowercase().hashCode() and 0x7FFFFFFF) % 3
    val (bgColor, fgColor) = when (bucket) {
        0 -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        1 -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    }
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = bgColor,
        modifier = modifier.size(sizeDp)
    ) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                color = fgColor
            )
        }
    }
}

@Composable
fun SecretFieldRow(
    label: String,
    value: String,
    isSecret: Boolean,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (value.isBlank()) return
    VaultCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                if (isSecret && !isRevealed) {
                    Text(
                        text = "••••••••••••",
                        style = MonoSecretStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            text = value,
                            style = if (isSecret) MonoSecretStyle else MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isSecret) {
                    IconButton(
                        onClick = onToggleReveal,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("toggle_reveal_${label.lowercase().replace(" ", "_")}")
                    ) {
                        Icon(
                            imageVector = if (isRevealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (isRevealed) "Hide $label" else "Reveal $label",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_${label.lowercase().replace(" ", "_")}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun MasterPasswordPromptDialog(
    title: String,
    subtitle: String,
    confirmLabel: String,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prompt_master_password_input")
                )
                errorMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val entered = password
                    password = ""
                    onConfirm(entered)
                },
                enabled = password.isNotEmpty(),
                modifier = Modifier.testTag("prompt_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun RestoreConfirmationDialog(
    sourceLabel: String,
    preview: ParsedBackupPreview,
    onDismiss: () -> Unit,
    onConfirmRestore: (merge: Boolean) -> Unit
) {
    val formattedDate = remember(preview.createdAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(preview.createdAtMillis))
    }
    var mergeMode by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm Vault Restore") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Backup verified from $sourceLabel.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Created: $formattedDate • Items: ${preview.items.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(2.dp))

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { mergeMode = true }
                        .testTag("restore_mode_merge")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = mergeMode, onClick = { mergeMode = true })
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Merge with current vault (Recommended)", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "Keeps existing items, adds missing items, updates newer IDs, and skips duplicates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { mergeMode = false }
                        .testTag("restore_mode_replace")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = !mergeMode, onClick = { mergeMode = false })
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Replace entire vault", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "Deletes all current local entries and restores only this backup snapshot.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmRestore(mergeMode) },
                modifier = Modifier.testTag("confirm_restore_button")
            ) {
                Text(if (mergeMode) "Merge & Restore" else "Replace & Restore")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CsvImportConfirmationDialog(
    sourceLabel: String,
    preview: CsvImportPreview,
    isBusy: Boolean = false,
    onDismiss: () -> Unit,
    onConfirmImport: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.FileUpload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Import ${preview.format.displayName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "File: $sourceLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Ready to merge ${preview.items.size} item(s):",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (preview.passwordCount > 0) {
                            Text(
                                "• ${preview.passwordCount} Password account(s) → Vault → Passwords",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.authenticatorCount > 0) {
                            Text(
                                "• ${preview.authenticatorCount} 2FA Authenticator key(s) → Authenticator tab",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.noteCount > 0) {
                            Text(
                                "• ${preview.noteCount} Secure note(s) → Vault → Notes",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.wifiCount > 0) {
                            Text(
                                "• ${preview.wifiCount} Wi-Fi network(s) → Vault → Wi-Fi",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.apiKeyCount > 0) {
                            Text(
                                "• ${preview.apiKeyCount} API key(s) & token(s) → Vault → API Keys",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.recoveryCount > 0) {
                            Text(
                                "• ${preview.recoveryCount} Recovery code set(s) → Vault → Recovery",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.personalInfoCount > 0) {
                            Text(
                                "• ${preview.personalInfoCount} Personal info entry(s) → Vault → Personal",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.cardCount > 0) {
                            Text(
                                "• ${preview.cardCount} Bank card(s) → Vault → Cards",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.cryptoCount > 0) {
                            Text(
                                "• ${preview.cryptoCount} Crypto wallet(s) → Vault → Crypto",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.licenseCount > 0) {
                            Text(
                                "• ${preview.licenseCount} Software license(s) → Vault → Licenses",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.cookieCount > 0) {
                            Text(
                                "• ${preview.cookieCount} Cookie session(s) → Vault → Cookies",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.skippedRows > 0) {
                            Text(
                                "• ${preview.skippedRows} empty/unsupported row(s) ignored",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    "Existing items in your vault stay untouched, and exact duplicates are skipped automatically.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Security tip: Remember to delete the unencrypted .csv file from your device after importing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmImport,
                enabled = !isBusy,
                modifier = Modifier.testTag("confirm_csv_import_button")
            ) {
                Text(if (isBusy) "Importing..." else "Merge into Vault")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isBusy
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CsvImportErrorDialog(
    sourceLabel: String,
    errorMessage: String,
    onDismiss: () -> Unit,
    onTryAgain: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.FileUpload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Could Not Import CSV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "File: $sourceLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = "Your existing vault items and cloud backups were not affected. Export a .csv file from Google Chrome or Bitwarden and try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onTryAgain,
                modifier = Modifier.testTag("retry_csv_import_button")
            ) {
                Text("Choose Another File")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_csv_error_button")
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
fun FlagSecureEffect(enabled: Boolean = true) {
    val context = LocalContext.current
    DisposableEffect(context, enabled) {
        val window = (context as? Activity)?.window
        if (window != null) {
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose { }
    }
}
