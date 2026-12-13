package com.example.features.audit

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.PhonelinkLock
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.security.SecurityAuditReport
import com.example.data.models.DecryptedVaultItem
import com.example.ui.theme.DarkWarning
import com.example.ui.theme.LightWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityAuditScreen(
    report: SecurityAuditReport,
    isCheckingBreaches: Boolean,
    lastBreachCheckMillis: Long?,
    breachCheckError: String?,
    onRunBreachCheck: () -> Unit,
    onItemClick: (String) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Security Audit Center") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        val goodColor = MaterialTheme.colorScheme.primary
        val warningColor = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) DarkWarning else LightWarning

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                val scoreColor = when {
                    report.score >= 85 -> goodColor
                    report.score >= 60 -> warningColor
                    else -> MaterialTheme.colorScheme.error
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Vault Health Score", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${report.totalPasswordItems} password accounts audited",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${report.score}%",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = scoreColor
                            )
                        }
                        LinearProgressIndicator(
                            progress = { report.score / 100f },
                            color = scoreColor,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.PrivacyTip, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Zero-Knowledge Breach Check", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = "Checks your passwords against known public data breaches using k-Anonymity. Only the first 5 characters of a SHA-1 hash prefix ever leave your phone — your actual passwords never leave VaultMint.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (lastBreachCheckMillis != null) {
                            val dateStr = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
                                .format(Date(lastBreachCheckMillis))
                            Text(
                                text = "Last checked: $dateStr",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        breachCheckError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = onRunBreachCheck,
                            enabled = !isCheckingBreaches && report.totalPasswordItems > 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_breach_check_button")
                        ) {
                            if (isCheckingBreaches) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Checking Hash Prefixes...")
                            } else {
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Scan for Breached Passwords")
                            }
                        }
                    }
                }
            }

            if (report.totalIssueCount == 0) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = goodColor)
                            Column {
                                Text("No Security Risks Detected", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "No breached, weak, reused, stale, or missing-2FA passwords were found.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (report.breachedItems.isNotEmpty()) {
                item {
                    AuditSectionHeader(
                        title = "Exposed in Data Breaches (${report.breachedItems.size})",
                        subtitle = "Change these passwords immediately and do not reuse them.",
                        icon = Icons.Outlined.GppBad,
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                items(report.breachedItems, key = { "breach_${it.id}" }) { item ->
                    AuditIssueCard(item = item, badge = "BREACHED", badgeColor = MaterialTheme.colorScheme.error) {
                        onItemClick(item.id)
                    }
                }
            }

            if (report.weakItems.isNotEmpty()) {
                item {
                    AuditSectionHeader(
                        title = "Weak Passwords (${report.weakItems.size})",
                        subtitle = "Low entropy or short passwords that can be guessed quickly.",
                        icon = Icons.Outlined.WarningAmber,
                        tint = warningColor
                    )
                }
                items(report.weakItems, key = { "weak_${it.id}" }) { item ->
                    AuditIssueCard(item = item, badge = "WEAK", badgeColor = warningColor) {
                        onItemClick(item.id)
                    }
                }
            }

            if (report.reusedItems.isNotEmpty()) {
                item {
                    AuditSectionHeader(
                        title = "Reused Passwords (${report.reusedItems.size})",
                        subtitle = "Same password shared across multiple services.",
                        icon = Icons.Outlined.ContentCopy,
                        tint = warningColor
                    )
                }
                items(report.reusedItems, key = { "reuse_${it.id}" }) { item ->
                    AuditIssueCard(item = item, badge = "REUSED", badgeColor = warningColor) {
                        onItemClick(item.id)
                    }
                }
            }

            if (report.missing2faItems.isNotEmpty()) {
                item {
                    AuditSectionHeader(
                        title = "Missing 2FA Protection (${report.missing2faItems.size})",
                        subtitle = "Sites supporting 2FA where no matching authenticator is saved.",
                        icon = Icons.Outlined.PhonelinkLock,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                items(report.missing2faItems, key = { "2fa_${it.id}" }) { item ->
                    AuditIssueCard(item = item, badge = "NO 2FA", badgeColor = MaterialTheme.colorScheme.primary) {
                        onItemClick(item.id)
                    }
                }
            }

            if (report.oldPasswordItems.isNotEmpty()) {
                item {
                    AuditSectionHeader(
                        title = "Old Passwords (> 180 Days) (${report.oldPasswordItems.size})",
                        subtitle = "Consider rotating older passwords for critical accounts.",
                        icon = Icons.Outlined.LockClock,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
                items(report.oldPasswordItems, key = { "old_${it.id}" }) { item ->
                    AuditIssueCard(item = item, badge = "OLD", badgeColor = MaterialTheme.colorScheme.secondary) {
                        onItemClick(item.id)
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun AuditSectionHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color
) {
    Row(
        modifier = Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = tint)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AuditIssueCard(
    item: DecryptedVaultItem,
    badge: String,
    badgeColor: Color,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium)
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = badgeColor.copy(alpha = 0.14f)
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
