package com.example.features.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.VaultPasswordHealth
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.ui.components.ServiceMonogramBadge
import com.example.ui.components.VaultCard
import com.example.ui.components.accentColor
import com.example.ui.components.icon

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultListScreen(
    items: List<VaultItemSummary>,
    searchQuery: String,
    selectedCategory: VaultCategory?,
    favoritesOnly: Boolean,
    trashCount: Int = 0,
    passwordHealth: VaultPasswordHealth = VaultPasswordHealth(),
    onSearchChange: (String) -> Unit,
    onSelectCategory: (VaultCategory?) -> Unit,
    onToggleFavoritesOnly: (Boolean) -> Unit,
    onToggleItemFavorite: (String, Boolean) -> Unit,
    onDeleteItems: (Set<String>) -> Unit = {},
    onOpenItem: (String) -> Unit,
    onOpenTrash: () -> Unit = {},
    onOpenSecurityAudit: () -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    var showHealthDialog by remember { mutableStateOf(false) }
    var selectionModeActive by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    val validIds = remember(items) { items.map { it.id }.toSet() }
    val activeSelection = remember(selectedIds, validIds) { selectedIds.intersect(validIds) }
    val inSelectionMode = selectionModeActive || activeSelection.isNotEmpty()

    BackHandler(enabled = inSelectionMode) {
        selectionModeActive = false
        selectedIds = emptySet()
    }

    if (showBatchDeleteConfirm && activeSelection.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("Move ${activeSelection.size} ${if (activeSelection.size == 1) "Item" else "Items"} to Trash?") },
            text = {
                Text("Selected items will be moved to Trash. You can restore or permanently delete them anytime from Trash.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val idsSnapshot = activeSelection.toSet()
                        showBatchDeleteConfirm = false
                        selectionModeActive = false
                        selectedIds = emptySet()
                        onDeleteItems(idsSnapshot)
                    },
                    modifier = Modifier.testTag("confirm_vault_batch_delete")
                ) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showHealthDialog) {
        PasswordHealthDialog(
            health = passwordHealth,
            onDismiss = { showHealthDialog = false },
            onOpenItem = { id ->
                showHealthDialog = false
                onOpenItem(id)
            },
            onOpenFullAudit = {
                showHealthDialog = false
                onOpenSecurityAudit()
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (inSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                selectionModeActive = false
                                selectedIds = emptySet()
                            },
                            modifier = Modifier.testTag("vault_selection_cancel")
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
                        }
                        Text(
                            text = "${activeSelection.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                val visibleIds = items.map { it.id }.toSet()
                                selectedIds = if (visibleIds.isNotEmpty() && activeSelection.containsAll(visibleIds)) {
                                    emptySet()
                                } else {
                                    visibleIds
                                }
                            },
                            modifier = Modifier.testTag("vault_select_all_button")
                        ) {
                            val allSelected = items.isNotEmpty() && activeSelection.containsAll(items.map { it.id })
                            Text(if (allSelected) "None" else "All")
                        }
                        Button(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = activeSelection.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier.testTag("vault_delete_selected_button")
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Trash")
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (inSelectionMode) 4.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Search accounts or categories") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_search_input")
                )
                if (items.isNotEmpty() && !inSelectionMode) {
                    IconButton(
                        onClick = { selectionModeActive = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("vault_select_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = "Select multiple items",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onOpenTrash,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("vault_open_trash_button")
                ) {
                    BadgedBox(
                        badge = {
                            if (trashCount > 0) {
                                Badge { Text(if (trashCount > 99) "99+" else "$trashCount") }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = if (trashCount > 0) "Trash ($trashCount items)" else "Trash",
                            tint = if (trashCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val issueCount = passwordHealth.reusedItems.size + passwordHealth.weakItems.size
            if (passwordHealth.totalPasswords > 0) {
                AssistChip(
                    onClick = { showHealthDialog = true },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.HealthAndSafety,
                            contentDescription = null,
                            tint = if (issueCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = {
                        if (issueCount > 0) {
                            val parts = buildList {
                                if (passwordHealth.reusedItems.isNotEmpty()) add("${passwordHealth.reusedItems.size} reused")
                                if (passwordHealth.weakItems.isNotEmpty()) add("${passwordHealth.weakItems.size} weak")
                            }
                            Text("Password Health: ${parts.joinToString(" • ")}")
                        } else {
                            Text("Password Health: All ${passwordHealth.totalPasswords} Strong")
                        }
                    },
                    modifier = Modifier.testTag("password_health_chip")
                )
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == null && !favoritesOnly,
                        onClick = {
                            onSelectCategory(null)
                            onToggleFavoritesOnly(false)
                        },
                        label = { Text("All") },
                        modifier = Modifier.testTag("filter_all")
                    )
                }
                item {
                    FilterChip(
                        selected = favoritesOnly,
                        onClick = { onToggleFavoritesOnly(!favoritesOnly) },
                        label = { Text("Favorites") },
                        leadingIcon = {
                            Icon(
                                imageVector = if (favoritesOnly) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("filter_favorites")
                    )
                }
                items(VaultCategory.entries) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = {
                            onSelectCategory(if (selectedCategory == category) null else category)
                        },
                        label = { Text(category.shortLabel) },
                        leadingIcon = {
                            Icon(
                                imageVector = category.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("filter_${category.name.lowercase()}")
                    )
                }
            }
        }

        if (items.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_empty_vault),
                    contentDescription = null,
                    modifier = Modifier
                        .size(120.dp)
                        .clip(RoundedCornerShape(20.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(Modifier.height(16.dp))
                val hasFilters = searchQuery.isNotBlank() || selectedCategory != null || favoritesOnly
                Text(
                    text = if (hasFilters) {
                        "No matching vault items"
                    } else {
                        "Your encrypted vault is empty"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (hasFilters) {
                        "Try clearing your search or category filters to view all items."
                    } else {
                        "Tap the + button below to store passwords, 2FA secrets, recovery codes, API keys, Wi-Fi, notes, or personal info."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hasFilters) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(
                        onClick = {
                            onSearchChange("")
                            onSelectCategory(null)
                            onToggleFavoritesOnly(false)
                        },
                        modifier = Modifier.testTag("vault_clear_filters_button")
                    ) {
                        Text("Clear filters")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    val isSelected = activeSelection.contains(item.id)
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .combinedClickable(
                                onClick = {
                                    if (inSelectionMode) {
                                        selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                    } else {
                                        onOpenItem(item.id)
                                    }
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectionModeActive = true
                                    selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                }
                            )
                            .testTag("vault_item_card_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (inSelectionMode) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = if (isSelected) "Selected" else "Not selected",
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                ServiceMonogramBadge(label = item.title)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.subtitle.ifBlank { item.category.displayName },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!inSelectionMode) {
                                IconButton(
                                    onClick = { onToggleItemFavorite(item.id, !item.isFavorite) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (item.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                        contentDescription = if (item.isFavorite) "Remove from favorites" else "Add to favorites",
                                        tint = if (item.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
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

@Composable
private fun PasswordHealthDialog(
    health: VaultPasswordHealth,
    onDismiss: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenFullAudit: () -> Unit
) {
    val combined = remember(health) {
        val reusedTagged = health.reusedItems.map { "Reused" to it }
        val weakTagged = health.weakItems.map { "Weak" to it }
        reusedTagged + weakTagged
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Password Health Report") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Free offline audit of ${health.totalPasswords} saved passwords. Tap an account to update its password or run a full Breach & 2FA Audit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(combined, key = { "${it.first}:${it.second.id}" }) { (tag, issue) ->
                        Surface(
                            onClick = { onOpenItem(issue.id) },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${issue.title} ($tag)",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = issue.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenFullAudit,
                modifier = Modifier.testTag("password_health_full_audit_button")
            ) {
                Text("Full Security Audit")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
