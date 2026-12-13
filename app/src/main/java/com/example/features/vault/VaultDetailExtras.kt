package com.example.features.vault

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.models.CustomFieldEntry
import com.example.data.models.PasswordHistoryEntry
import com.example.ui.components.SecretFieldRow
import com.example.ui.components.VaultCard
import com.example.ui.theme.MonoSecretStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun normalizeHttpUrl(rawUrl: String): Uri? {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank() || trimmed.contains(' ')) return null
    val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    val parsed = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return null
    val scheme = parsed.scheme?.lowercase(Locale.US) ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = parsed.host?.trim().orEmpty()
    if (host.isEmpty() || !host.contains('.')) return null
    return parsed
}

internal fun openWebsiteSafely(
    context: Context,
    rawUrl: String,
    onError: (String) -> Unit
) {
    val uri = normalizeHttpUrl(rawUrl)
    if (uri == null) {
        onError("Enter a valid http:// or https:// website URL first.")
        return
    }
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { onError("No browser app found to open $uri") }
}

@Composable
internal fun CustomFieldsDetailSection(
    customFields: List<CustomFieldEntry>,
    revealedFields: Map<String, Boolean>,
    onToggleReveal: (String) -> Unit,
    onCopy: (fieldKey: String?, isSecret: Boolean, label: String, value: String) -> Unit
) {
    val nonBlank = customFields.filter { it.label.isNotBlank() || it.value.isNotBlank() }
    if (nonBlank.isEmpty()) return
    nonBlank.forEachIndexed { index, field ->
        val key = "custom_$index"
        val label = field.label.ifBlank { "Custom Field ${index + 1}" }
        SecretFieldRow(
            label = label,
            value = field.value,
            isSecret = field.isHidden,
            isRevealed = !field.isHidden || (revealedFields[key] == true),
            onToggleReveal = { onToggleReveal(key) },
            onCopy = { onCopy(key, field.isHidden, label, field.value) }
        )
    }
}

@Composable
internal fun PasswordHistoryDetailCard(
    history: List<PasswordHistoryEntry>,
    revealedFields: Map<String, Boolean>,
    onToggleReveal: (String) -> Unit,
    onCopy: (fieldKey: String, label: String, value: String) -> Unit,
    onRestorePassword: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    VaultCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("password_history_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Password History (${history.size})",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = if (history.isEmpty()) {
                            "No previous passwords yet — saved automatically whenever you update this password"
                        } else {
                            "Previous passwords kept automatically (up to 10)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (history.isNotEmpty()) {
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_password_history_button")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse history" else "Expand history"
                    )
                }
            }
        }

        if (expanded && history.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            history.forEachIndexed { idx, entry ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val key = "pw_history_$idx"
                val revealed = revealedFields[key] == true
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (revealed) entry.password else "••••••••••••",
                            style = MonoSecretStyle,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Replaced ${dateFmt.format(Date(entry.changedAtMillis))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onToggleReveal(key) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (revealed) "Hide previous password" else "Reveal previous password",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { onCopy(key, "Previous Password", entry.password) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy previous password",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { onRestorePassword(entry.password) }) {
                            Icon(Icons.Outlined.Restore, contentDescription = null)
                            Text("Restore")
                        }
                    }
                }
            }
        }
    }
}
