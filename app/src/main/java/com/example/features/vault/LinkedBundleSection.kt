package com.example.features.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.models.AccountStatus
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import com.example.ui.components.VaultCard
import com.example.ui.components.icon
import com.example.ui.theme.MonoSecretStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItemOrganizationChipsBar(
    folderName: String,
    status: AccountStatus,
    parentSummary: VaultItemSummary?,
    showParentAction: Boolean,
    onChangeFolderClick: () -> Unit,
    onChangeStatusClick: () -> Unit,
    onParentClick: () -> Unit,
    onLinkToParentClick: () -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        AssistChip(
            onClick = onChangeFolderClick,
            leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp)) },
            label = {
                Text(
                    if (folderName.isBlank()) "Add Folder"
                    else VaultFolderPath.displayBreadcrumb(folderName),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            modifier = Modifier.testTag("detail_folder_chip")
        )
        AssistChip(
            onClick = onChangeStatusClick,
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null, modifier = Modifier.size(16.dp)) },
            label = { Text(if (status == AccountStatus.NONE) "Set Status" else status.label) },
            modifier = Modifier.testTag("detail_status_chip")
        )
        if (parentSummary != null) {
            AssistChip(
                onClick = onParentClick,
                leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("In: ${parentSummary.title}") },
                modifier = Modifier.testTag("detail_parent_chip")
            )
            AssistChip(
                onClick = onLinkToParentClick,
                label = { Text("Change Link") },
                modifier = Modifier.testTag("detail_change_parent_chip")
            )
        } else if (showParentAction) {
            AssistChip(
                onClick = onLinkToParentClick,
                leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Link to Account") },
                modifier = Modifier.testTag("detail_link_parent_chip")
            )
        }
    }
}

@Composable
internal fun LinkedAccountBundleCard(
    linkedChildren: List<DecryptedVaultItem>,
    suggestedMatches: List<VaultItemSummary>,
    revealedFields: Map<String, Boolean>,
    onToggleReveal: (String) -> Unit,
    onCopySecret: (fieldKey: String?, isSecret: Boolean, label: String, value: String) -> Unit,
    onOpenItem: (String) -> Unit,
    onUnlinkChild: (String) -> Unit,
    onLinkSuggested: (Set<String>) -> Unit,
    onOpenLinkPicker: () -> Unit
) {
    if (linkedChildren.isEmpty() && suggestedMatches.isEmpty()) {
        VaultCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Account Bundle", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Attach existing 2FA key, recovery codes, passkey, or cookies to keep this entire account on one screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = onOpenLinkPicker,
                    modifier = Modifier.testTag("detail_add_bundle_item_button")
                ) {
                    Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Link")
                }
            }
        }
        return
    }

    var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    val hasTotpChild = remember(linkedChildren) {
        linkedChildren.any { it.payload is VaultSecretPayload.AuthenticatorAccount }
    }
    LaunchedEffect(hasTotpChild) {
        while (hasTotpChild) {
            nowSeconds = System.currentTimeMillis() / 1000L
            delay(1000L)
        }
    }

    VaultCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Linked Account Bundle (${linkedChildren.size})",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    "Everything attached to this account in one place",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onOpenLinkPicker,
                modifier = Modifier.testTag("detail_add_bundle_item_button")
            ) {
                Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Link")
            }
        }

        if (suggestedMatches.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(
                            "Found ${suggestedMatches.size} matching unlinked ${if (suggestedMatches.size == 1) "item" else "items"}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        suggestedMatches.take(3).joinToString(", ") { "${it.title} (${it.category.shortBadgeLabel()})" } +
                            if (suggestedMatches.size > 3) " +${suggestedMatches.size - 3} more" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                    FilledTonalButton(
                        onClick = { onLinkSuggested(suggestedMatches.map { it.id }.toSet()) },
                        modifier = Modifier.testTag("detail_link_suggested_button")
                    ) {
                        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Link All Matches Here")
                    }
                }
            }
        }

        if (linkedChildren.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            linkedChildren.forEachIndexed { idx, child ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                when (val cp = child.payload) {
                    is VaultSecretPayload.AuthenticatorAccount -> {
                        val period = cp.periodSeconds.coerceAtLeast(15)
                        val remaining = period - (nowSeconds % period).toInt()
                        val progress = remaining.toFloat() / period.toFloat()
                        val code = remember(cp.secretBase32, nowSeconds / period, cp.algorithm, cp.digits) {
                            runCatching {
                                TotpEngine.generateCode(
                                    secretBase32 = cp.secretBase32,
                                    timeMillis = nowSeconds * 1000L,
                                    periodSeconds = period,
                                    digits = cp.digits,
                                    algorithm = cp.algorithm
                                ).code
                            }.getOrDefault("------")
                        }
                        val formattedCode = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onOpenItem(child.id) }
                                ) {
                                    Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text("Live 2FA • ${child.title}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            text = formattedCode,
                                            style = MonoSecretStyle.copy(
                                                fontSize = MaterialTheme.typography.headlineSmall.fontSize,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onCopySecret(null, false, "2FA Code", code) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy 2FA code", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(
                                        onClick = { onUnlinkChild(child.id) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Outlined.LinkOff, contentDescription = "Unlink 2FA", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            Text("Refreshes in ${remaining}s • Tap title to open key", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    is VaultSecretPayload.RecoveryCodes -> {
                        val key = "bundle_rec_${child.id}"
                        val revealed = revealedFields[key] == true
                        val unused = cp.codes.count { !it.used }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onOpenItem(child.id) }
                                ) {
                                    Text("Recovery Codes • ${child.title}", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "$unused unused of ${cp.codes.size} • Tap to manage checkboxes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = { onToggleReveal(key) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = if (revealed) "Hide recovery codes" else "Reveal recovery codes",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(
                                        onClick = { onUnlinkChild(child.id) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Outlined.LinkOff, contentDescription = "Unlink recovery codes", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            if (revealed) {
                                SelectionContainer {
                                    Text(
                                        text = cp.codes.joinToString("\n") { if (it.used) "${it.code} (used)" else it.code },
                                        style = MonoSecretStyle,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    is VaultSecretPayload.CookieSession -> {
                        val parsed = remember(cp.cookiesData) { CookieParserHelper.parse(cp.cookiesData) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenItem(child.id) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(child.category.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Column {
                                    Text("Cookie • ${child.title}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append("${parsed.cookieCount} cookie(s)")
                                            val exp = cp.expiresAt.ifBlank { parsed.earliestExpiryIso }
                                            if (exp.isNotBlank()) append(" • exp $exp")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row {
                                if (parsed.headerString.isNotBlank()) {
                                    IconButton(
                                        onClick = { onCopySecret("bundle_ck_${child.id}", true, "Cookie Header", parsed.headerString) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy cookie header", tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                IconButton(
                                    onClick = { onUnlinkChild(child.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Outlined.LinkOff, contentDescription = "Unlink cookie", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenItem(child.id) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(child.category.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(child.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${child.category.shortBadgeLabel()} • ${child.subtitle.ifBlank { "Tap to open" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onUnlinkChild(child.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.LinkOff, contentDescription = "Unlink item", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RelatedEmailAccountsCard(
    email: String,
    relatedAccounts: List<VaultItemSummary>,
    onOpenAccount: (String) -> Unit
) {
    if (relatedAccounts.isEmpty()) return
    VaultCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Outlined.AlternateEmail, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
            Column {
                Text("Same Email Across Sites (${relatedAccounts.size})", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Other accounts using $email",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        relatedAccounts.forEach { acc ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clickable { onOpenAccount(acc.id) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(acc.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (acc.folderName.isNotBlank()) {
                            Text(acc.folderName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    AccountStatusPill(status = AccountStatus.fromKey(acc.accountStatus))
                }
            }
        }
    }
}

@Composable
internal fun FullSecureNoteCard(
    title: String,
    content: String,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopy: () -> Unit,
    onOpenFullScreen: () -> Unit
) {
    val lineCount = remember(content) { if (content.isEmpty()) 0 else content.lines().size }
    VaultCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Secure Note Content", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "${content.length} chars • $lineCount ${if (lineCount == 1) "line" else "lines"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleReveal,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_reveal_secure_note_content")
                ) {
                    Icon(
                        if (isRevealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (isRevealed) "Hide note" else "Reveal note",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (isRevealed && content.isNotBlank()) {
                    IconButton(
                        onClick = onOpenFullScreen,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_secure_note_button")
                    ) {
                        Icon(Icons.Outlined.Fullscreen, contentDescription = "Read full screen", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_secure_note_content")
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy note", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (!isRevealed) {
            Text(
                text = "•••••••••••• (Tap eye icon to reveal full note)",
                style = MonoSecretStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (content.isBlank()) {
            Text(
                text = "Empty note",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            SelectionContainer {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenNoteDialog(
    title: String,
    content: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close full screen")
                        }
                    },
                    actions = {
                        IconButton(onClick = onCopy) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy note")
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
