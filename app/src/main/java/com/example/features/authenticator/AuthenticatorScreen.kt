package com.example.features.authenticator

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.CachedAuthenticatorAccount
import com.example.R
import com.example.data.models.VaultSecretPayload
import com.example.ui.components.VaultCard
import com.example.ui.theme.MonoCodeStyle
import kotlinx.coroutines.delay

data class AuthenticatorLiveItem(
    val id: String,
    val title: String,
    val accountName: String,
    val issuer: String,
    val isFavorite: Boolean,
    val codeResult: TotpCodeResult
)

@Composable
fun AuthenticatorScreen(
    accounts: List<CachedAuthenticatorAccount>,
    onScanQr: () -> Unit,
    onAddManualAccount: (VaultSecretPayload.AuthenticatorAccount) -> Unit,
    onAddFromUri: (String, (Boolean, String) -> Unit) -> Unit,
    onCopyCode: (String, String) -> Unit,
    onOpenAccount: (String) -> Unit
) {
    var showManualDialog by remember { mutableStateOf(false) }

    // Run TOTP clock strictly while AuthenticatorScreen is composed, aligned to whole seconds
    val nowMillis by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            val now = System.currentTimeMillis()
            value = now
            val nextBoundaryDelay = 1000L - (now % 1000L)
            delay(nextBoundaryDelay.coerceIn(50L, 1000L))
        }
    }

    val liveItems = remember(accounts, nowMillis) {
        accounts.mapNotNull { account ->
            val codeResult = runCatching {
                TotpEngine.generateCode(
                    secretBase32 = account.secretBase32,
                    timeMillis = nowMillis,
                    periodSeconds = account.periodSeconds,
                    digits = account.digits,
                    algorithm = account.algorithm
                )
            }.getOrNull() ?: return@mapNotNull null

            AuthenticatorLiveItem(
                id = account.id,
                title = account.title,
                accountName = account.accountName,
                issuer = account.issuer,
                isFavorite = account.isFavorite,
                codeResult = codeResult
            )
        }
    }

    if (showManualDialog) {
        ManualAuthenticatorDialog(
            onDismiss = { showManualDialog = false },
            onAddManual = { payload ->
                onAddManualAccount(payload)
                showManualDialog = false
            },
            onAddUri = { uri, onError ->
                onAddFromUri(uri) { ok, msg ->
                    if (ok) showManualDialog = false else onError(msg)
                }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onScanQr,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("auth_scan_qr_button")
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.auth_scan_qr))
            }
            FilledTonalButton(
                onClick = { showManualDialog = true },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("auth_manual_entry_button")
            ) {
                Icon(Icons.Outlined.Key, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.auth_manual_entry))
            }
        }

        if (liveItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Outlined.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text("No 2FA Accounts Yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Scan a QR code or enter a setup key manually. All TOTP codes are computed offline inside your encrypted vault.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(liveItems, key = { it.id }) { item ->
                    val animatedProgress by animateFloatAsState(
                        targetValue = item.codeResult.progressFraction,
                        animationSpec = tween(durationMillis = 300, easing = LinearEasing),
                        label = "totp_progress"
                    )
                    val isExpiring = item.codeResult.remainingSeconds <= 5
                    val formattedCode = formatOtpCode(item.codeResult.code)

                    VaultCard(
                        onClick = { onOpenAccount(item.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("totp_card_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.issuer.ifBlank { item.title },
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.accountName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TotpCountdownRing(
                                progress = animatedProgress,
                                remainingSeconds = item.codeResult.remainingSeconds,
                                isExpiring = isExpiring
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formattedCode,
                                style = MonoCodeStyle,
                                color = if (isExpiring) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            IconButton(
                                onClick = { onCopyCode("2FA Code", item.codeResult.code) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_totp_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy 2FA code",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TotpCountdownRing(
    progress: Float,
    remainingSeconds: Int,
    isExpiring: Boolean
) {
    val activeColor = if (isExpiring) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = Modifier.size(40.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = activeColor,
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        Text(
            text = "${remainingSeconds}s",
            style = MaterialTheme.typography.labelSmall,
            color = activeColor
        )
    }
}

private fun formatOtpCode(code: String): String {
    return if (code.length == 6) {
        "${code.substring(0, 3)} ${code.substring(3)}"
    } else if (code.length == 8) {
        "${code.substring(0, 4)} ${code.substring(4)}"
    } else {
        code
    }
}

@Composable
private fun ManualAuthenticatorDialog(
    onDismiss: () -> Unit,
    onAddManual: (VaultSecretPayload.AuthenticatorAccount) -> Unit,
    onAddUri: (String, (String) -> Unit) -> Unit
) {
    var issuer by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var uriOrKeyError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add 2FA Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Enter a Base32 setup key or paste an otpauth:// URI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it; uriOrKeyError = null },
                    label = { Text("Issuer (optional, e.g. GitHub)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it; uriOrKeyError = null },
                    label = { Text("Account Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("manual_totp_account")
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it; uriOrKeyError = null },
                    label = { Text("Secret Key or otpauth:// URI") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("manual_totp_secret")
                )
                uriOrKeyError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedSecret = secret.trim()
                    if (trimmedSecret.startsWith("otpauth://", ignoreCase = true)) {
                        onAddUri(trimmedSecret) { err -> uriOrKeyError = err }
                    } else if (account.isBlank() && issuer.isBlank()) {
                        uriOrKeyError = "Enter an account name or issuer."
                    } else if (!Base32Codec.isValid(trimmedSecret)) {
                        uriOrKeyError = "Invalid Base32 secret key."
                    } else {
                        onAddManual(
                            VaultSecretPayload.AuthenticatorAccount(
                                accountName = account.trim().ifBlank { issuer.trim() },
                                issuer = issuer.trim(),
                                secretBase32 = trimmedSecret.replace(" ", "").replace("-", "").uppercase()
                            )
                        )
                    }
                },
                modifier = Modifier.testTag("manual_totp_save")
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
