package com.example.features.autofill

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.models.VaultItemSummary
import com.example.ui.theme.MonoCodeStyle

private data class NativeAppLinkEntry(
    val itemId: String,
    val itemTitle: String,
    val itemSubtitle: String,
    val bindingKey: String,
    val packageName: String,
    val appLabel: String,
    val certSha256: String
)

private data class ConfirmedWebLinkEntry(
    val itemId: String,
    val itemTitle: String,
    val itemSubtitle: String,
    val websiteHost: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkedAutofillScreen(
    vaultItems: List<VaultItemSummary>,
    linkedAppBindings: Map<String, Set<String>>,
    linkedWebBindings: Map<String, Set<String>>,
    onRemoveAppBinding: (itemId: String, bindingKey: String) -> Unit,
    onRemoveWebBinding: (itemId: String, websiteHost: String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val itemsById = remember(vaultItems) { vaultItems.associateBy { it.id } }

    val nativeLinks = remember(linkedAppBindings, itemsById, context) {
        val pm = context.packageManager
        linkedAppBindings.flatMap { (itemId, bindings) ->
            val summary = itemsById[itemId]
            val title = summary?.title ?: "Removed or unavailable item"
            val subtitle = summary?.subtitle.orEmpty()
            bindings.mapNotNull { bindingKey ->
                val parts = bindingKey.split('|', limit = 2)
                if (parts.size != 2 || parts[0].isBlank()) return@mapNotNull null
                val pkg = parts[0]
                val cert = parts[1]
                val label = runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(pkg)
                NativeAppLinkEntry(
                    itemId = itemId,
                    itemTitle = title,
                    itemSubtitle = subtitle,
                    bindingKey = bindingKey,
                    packageName = pkg,
                    appLabel = label,
                    certSha256 = cert
                )
            }
        }.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.itemTitle.lowercase() }))
    }

    val webLinks = remember(linkedWebBindings, itemsById) {
        linkedWebBindings.flatMap { (itemId, hosts) ->
            val summary = itemsById[itemId]
            val title = summary?.title ?: "Removed or unavailable item"
            val subtitle = summary?.subtitle.orEmpty()
            hosts.map { host ->
                ConfirmedWebLinkEntry(
                    itemId = itemId,
                    itemTitle = title,
                    itemSubtitle = subtitle,
                    websiteHost = host
                )
            }
        }.sortedWith(compareBy({ it.websiteHost.lowercase() }, { it.itemTitle.lowercase() }))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Linked Apps & Websites") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("linked_autofill_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (nativeLinks.isEmpty() && webLinks.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Outlined.LinkOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text("No linked apps or 2FA websites", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "When you manually fill a secret into a native Android app or confirm an unmatched 2FA website and choose to remember the link, it appears here so you can revoke it anytime.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = "VaultMint only auto-fills credentials into native apps pinned by exact signing certificate or websites you explicitly confirmed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (nativeLinks.isNotEmpty()) {
                    item {
                        Text(
                            text = "Linked Native Apps (${nativeLinks.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(
                        items = nativeLinks,
                        key = { "app_${it.itemId}_${it.bindingKey}" }
                    ) { entry ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("native_link_card_${entry.itemId}_${entry.packageName}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Android,
                                    contentDescription = "Native app link",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entry.appLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (entry.appLabel != entry.packageName) {
                                        Text(
                                            text = entry.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (entry.itemSubtitle.isNotBlank()) {
                                            "Vault entry: ${entry.itemTitle} (${entry.itemSubtitle})"
                                        } else {
                                            "Vault entry: ${entry.itemTitle}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "SHA-256: ${BrowserTrustAllowlist.formatColonFingerprint(entry.certSha256).take(29)}...",
                                        style = MonoCodeStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveAppBinding(entry.itemId, entry.bindingKey) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("remove_native_link_${entry.itemId}_${entry.packageName}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remove native app link",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                if (webLinks.isNotEmpty()) {
                    item {
                        Text(
                            text = "Confirmed 2FA Website Links (${webLinks.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    items(
                        items = webLinks,
                        key = { "web_${it.itemId}_${it.websiteHost}" }
                    ) { entry ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("web_link_card_${entry.itemId}_${entry.websiteHost}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = "Confirmed website 2FA link",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entry.websiteHost,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (entry.itemSubtitle.isNotBlank()) {
                                            "2FA key: ${entry.itemTitle} (${entry.itemSubtitle})"
                                        } else {
                                            "2FA key: ${entry.itemTitle}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveWebBinding(entry.itemId, entry.websiteHost) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("remove_web_link_${entry.itemId}_${entry.websiteHost}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remove website 2FA link",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
