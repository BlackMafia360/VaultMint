package com.example.features.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.models.VaultItemSummary
import com.example.ui.components.accentColor
import com.example.ui.components.icon
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(
    trashItems: List<VaultItemSummary>,
    onRestore: (String) -> Unit,
    onRestoreItems: (Set<String>) -> Unit = { ids -> ids.forEach(onRestore) },
    onPermanentlyDelete: (String) -> Unit,
    onPermanentlyDeleteItems: (Set<String>) -> Unit = { ids -> ids.forEach(onPermanentlyDelete) },
    onEmptyTrash: () -> Unit,
    onBack: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var pendingDeleteItem by remember { mutableStateOf<VaultItemSummary?>(null) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }
    var showRestoreAllConfirm by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var selectionModeActive by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val validIds = remember(trashItems) { trashItems.map { it.id }.toSet() }
    val activeSelection = remember(selectedIds, validIds) { selectedIds.intersect(validIds) }
    val inSelectionMode = selectionModeActive || activeSelection.isNotEmpty()

    BackHandler(enabled = inSelectionMode) {
        selectionModeActive = false
        selectedIds = emptySet()
    }

    pendingDeleteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text("Delete Permanently?") },
            text = {
                Text("\"${target.title}\" will be permanently erased from your encrypted database and cannot be recovered.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteItem = null
                        onPermanentlyDelete(target.id)
                    }
                ) {
                    Text("Delete Forever", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) { Text("Cancel") }
            }
        )
    }

    if (showBatchDeleteConfirm && activeSelection.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("Delete ${activeSelection.size} ${if (activeSelection.size == 1) "Item" else "Items"} Forever?") },
            text = {
                Text("Selected items will be permanently erased from your encrypted database and cannot be recovered.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val idsSnapshot = activeSelection.toSet()
                        showBatchDeleteConfirm = false
                        selectionModeActive = false
                        selectedIds = emptySet()
                        onPermanentlyDeleteItems(idsSnapshot)
                    },
                    modifier = Modifier.testTag("confirm_trash_batch_delete")
                ) {
                    Text("Delete Forever", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showRestoreAllConfirm && trashItems.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showRestoreAllConfirm = false },
            title = { Text("Restore All ${trashItems.size} Items?") },
            text = {
                Text("All items in Trash will be restored to your active encrypted vault.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val allIds = trashItems.map { it.id }.toSet()
                        showRestoreAllConfirm = false
                        selectionModeActive = false
                        selectedIds = emptySet()
                        onRestoreItems(allIds)
                    },
                    modifier = Modifier.testTag("confirm_restore_all_trash")
                ) {
                    Text("Restore All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreAllConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            title = { Text("Empty Trash?") },
            text = {
                Text("Permanently erase all ${trashItems.size} items in Trash? This cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyTrashConfirm = false
                        selectionModeActive = false
                        selectedIds = emptySet()
                        onEmptyTrash()
                    }
                ) {
                    Text("Empty Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        topBar = {
            if (inSelectionMode) {
                TopAppBar(
                    title = { Text("${activeSelection.size} selected") },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                selectionModeActive = false
                                selectedIds = emptySet()
                            },
                            modifier = Modifier.testTag("trash_selection_cancel")
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                val allIds = trashItems.map { it.id }.toSet()
                                selectedIds = if (allIds.isNotEmpty() && activeSelection.containsAll(allIds)) {
                                    emptySet()
                                } else {
                                    allIds
                                }
                            },
                            modifier = Modifier.testTag("trash_select_all_button")
                        ) {
                            val allSelected = trashItems.isNotEmpty() && activeSelection.containsAll(trashItems.map { it.id })
                            Text(if (allSelected) "None" else "All")
                        }
                        TextButton(
                            onClick = {
                                val idsSnapshot = activeSelection.toSet()
                                selectionModeActive = false
                                selectedIds = emptySet()
                                onRestoreItems(idsSnapshot)
                            },
                            enabled = activeSelection.isNotEmpty(),
                            modifier = Modifier.testTag("trash_restore_selected_button")
                        ) {
                            Text("Restore")
                        }
                        IconButton(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = activeSelection.isNotEmpty(),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("trash_delete_selected_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteForever,
                                contentDescription = "Permanently delete selected items",
                                tint = if (activeSelection.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = { Text("Trash (${trashItems.size})") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (trashItems.isNotEmpty()) {
                            IconButton(
                                onClick = { selectionModeActive = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("trash_select_mode_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Checklist,
                                    contentDescription = "Select multiple trash items"
                                )
                            }
                            TextButton(
                                onClick = { showRestoreAllConfirm = true },
                                modifier = Modifier.testTag("restore_all_trash_button")
                            ) {
                                Text("Restore All")
                            }
                            TextButton(
                                onClick = { showEmptyTrashConfirm = true },
                                modifier = Modifier.testTag("empty_trash_button")
                            ) {
                                Text("Empty", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                )
            }
        }
    ) { padding ->
        if (trashItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text("Trash is empty", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Deleted vault items and 2FA keys appear here so you can restore them anytime. Items are automatically permanently deleted after 30 days.",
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
                item(key = "trash_retention_banner") {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Items in Trash are automatically permanently deleted after 30 days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
                items(trashItems, key = { it.id }) { item ->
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
                                    }
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectionModeActive = true
                                    selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                }
                            )
                            .testTag("trash_item_card_${item.id}")
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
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
                                    Icon(
                                        imageVector = item.category.icon(),
                                        contentDescription = item.category.displayName,
                                        tint = item.category.accentColor()
                                    )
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
                                    item.deletedAt?.let { ts ->
                                        val dateStr = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(ts))
                                        Text(
                                            text = "Moved to Trash • $dateStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            if (!inSelectionMode) {
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = { onRestore(item.id) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("restore_trash_item_${item.id}")
                                    ) {
                                        Icon(Icons.Outlined.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Restore")
                                    }
                                    OutlinedButton(
                                        onClick = { pendingDeleteItem = item },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("purge_trash_item_${item.id}")
                                    ) {
                                        Icon(
                                            Icons.Outlined.DeleteForever,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

