package com.example.features.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.models.AccountStatus
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.ui.components.icon

@Composable
fun accountStatusColors(status: AccountStatus): Pair<Color, Color> = when (status) {
    AccountStatus.ACTIVE -> Color(0xFF0E6F4E).copy(alpha = 0.16f) to Color(0xFF10B981)
    AccountStatus.MAIN -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    AccountStatus.BACKUP -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    AccountStatus.LIMITED -> Color(0xFFB45309).copy(alpha = 0.16f) to Color(0xFFF59E0B)
    AccountStatus.SUSPENDED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    AccountStatus.NONE -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun AccountStatusPill(
    status: AccountStatus,
    modifier: Modifier = Modifier
) {
    if (status == AccountStatus.NONE) return
    val (bg, fg) = accountStatusColors(status)
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        modifier = modifier
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun CompactMetaBadge(
    label: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

fun VaultCategory.shortBadgeLabel(): String = when (this) {
    VaultCategory.PASSWORD -> "Login"
    VaultCategory.AUTHENTICATOR -> "2FA"
    VaultCategory.PASSKEY -> "Passkey"
    VaultCategory.RECOVERY_CODES -> "Recovery"
    VaultCategory.COOKIE -> "Cookie"
    VaultCategory.BANK_CARD -> "Card"
    VaultCategory.CRYPTO_WALLET -> "Crypto"
    VaultCategory.SOFTWARE_LICENSE -> "License"
    VaultCategory.API_KEY -> "API"
    VaultCategory.SECURE_NOTE -> "Note"
    VaultCategory.WIFI -> "Wi-Fi"
    VaultCategory.PERSONAL_INFO -> "Info"
}

@Composable
fun VaultFolderRowCard(
    path: String,
    itemCount: Int,
    subfolderCount: Int = 0,
    categoryCounts: Map<VaultCategory, Int> = emptyMap(),
    onClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val label = VaultFolderPath.displayName(path)
    val isEmailFolder = label.contains('@')
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = if (onMoreClick != null) 4.dp else 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isEmailFolder) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                },
                modifier = Modifier.size(42.dp)
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isEmailFolder) {
                            androidx.compose.material.icons.Icons.Outlined.AlternateEmail
                        } else {
                            Icons.Outlined.Folder
                        },
                        contentDescription = null,
                        tint = if (isEmailFolder) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitleText = buildString {
                    if (subfolderCount > 0) {
                        append("$subfolderCount ${if (subfolderCount == 1) "email" else "emails"} • ")
                    }
                    append("$itemCount ${if (itemCount == 1) "item" else "items"}")
                }
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (categoryCounts.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val order = listOf(
                            VaultCategory.PASSWORD,
                            VaultCategory.AUTHENTICATOR,
                            VaultCategory.RECOVERY_CODES,
                            VaultCategory.COOKIE,
                            VaultCategory.PASSKEY
                        )
                        order.forEach { cat ->
                            val cnt = categoryCounts[cat] ?: 0
                            if (cnt > 0) {
                                CompactMetaBadge(
                                    label = if (cnt > 1) "${cat.shortBadgeLabel()} ×$cnt" else cat.shortBadgeLabel(),
                                    containerColor = if (cat == VaultCategory.AUTHENTICATOR) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                                    },
                                    contentColor = if (cat == VaultCategory.AUTHENTICATOR) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Outlined.MoreVert,
                        contentDescription = "Folder options for $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun MoveToFolderDialog(
    title: String,
    existingFolders: List<String>,
    currentFolder: String = "",
    initialBrowseFolder: String? = null,
    suggestedSubfolderName: String? = null,
    allItems: List<VaultItemSummary> = emptyList(),
    onDismiss: () -> Unit,
    onSelectFolder: (String) -> Unit
) {
    var browseFolder by remember(initialBrowseFolder) {
        mutableStateOf(initialBrowseFolder?.let(VaultFolderPath::normalize)?.takeIf { it.isNotEmpty() })
    }
    var folderQuery by remember { mutableStateOf("") }
    var newFolderInput by remember { mutableStateOf("") }

    val childFolders = remember(browseFolder, existingFolders, allItems) {
        VaultFolderPath.immediateChildrenOf(browseFolder, existingFolders, allItems)
    }
    val visibleChildren = remember(childFolders, folderQuery) {
        val q = folderQuery.trim().lowercase()
        if (q.isEmpty()) childFolders
        else childFolders.filter { VaultFolderPath.displayName(it).lowercase().contains(q) }
    }
    val parentOfBrowse = browseFolder?.let(VaultFolderPath::parentOf)
    val cleanSuggested = suggestedSubfolderName?.trim()?.takeIf { it.isNotEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (browseFolder != null) {
                    Text(
                        text = VaultFolderPath.displayBreadcrumb(browseFolder!!),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (browseFolder != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                browseFolder = parentOfBrowse
                                folderQuery = ""
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (parentOfBrowse == null) "All Folders" else VaultFolderPath.displayName(parentOfBrowse))
                        }
                        TextButton(
                            onClick = { onSelectFolder(browseFolder!!) },
                            modifier = Modifier.testTag("move_here_button")
                        ) {
                            Text("Move here")
                        }
                    }
                }

                if (cleanSuggested != null && browseFolder != null) {
                    val suggestedFull = VaultFolderPath.join(browseFolder, cleanSuggested)
                    Surface(
                        onClick = { onSelectFolder(suggestedFull) },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AlternateEmail,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Move to \"$cleanSuggested\"",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = newFolderInput,
                        onValueChange = { newFolderInput = it },
                        label = {
                            Text(
                                if (browseFolder == null) "New folder (e.g., GitHub)"
                                else "New email (e.g., me@gmail.com)"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("new_folder_name_input")
                    )
                    Button(
                        onClick = {
                            val clean = VaultFolderPath.normalize(newFolderInput)
                            if (clean.isNotEmpty()) {
                                onSelectFolder(VaultFolderPath.join(browseFolder, clean))
                            }
                        },
                        enabled = newFolderInput.isNotBlank(),
                        modifier = Modifier.testTag("create_and_move_folder_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Create and move", modifier = Modifier.size(18.dp))
                    }
                }

                if (childFolders.size >= 6) {
                    OutlinedTextField(
                        value = folderQuery,
                        onValueChange = { folderQuery = it },
                        placeholder = { Text(if (browseFolder == null) "Search folder..." else "Search email...") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (folderQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { folderQuery = "" },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Outlined.Clear, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider()

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (browseFolder == null && folderQuery.isBlank()) {
                        item(key = "__unfiled__") {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (currentFolder.isBlank()) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectFolder("") }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Outlined.FolderOff, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Text("No Folder", modifier = Modifier.weight(1f))
                                    if (currentFolder.isBlank()) {
                                        Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }

                    if (visibleChildren.isEmpty()) {
                        item(key = "__empty_folders__") {
                            Text(
                                text = when {
                                    folderQuery.isNotBlank() -> "No folder matches \"$folderQuery\"."
                                    browseFolder != null -> "No emails in ${VaultFolderPath.displayName(browseFolder!!)} yet. Type an email above to add one, or tap \"Move here\"."
                                    else -> "No folders yet. Type a name above to create one."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    } else {
                        items(visibleChildren, key = { it.lowercase() }) { folder ->
                            val isCurrent = currentFolder.isNotBlank() && VaultFolderPath.isEqual(currentFolder, folder)
                            val display = VaultFolderPath.displayName(folder)
                            val isEmailLeaf = display.contains('@')
                            val subCount = VaultFolderPath.countImmediateSubfolders(folder, existingFolders, allItems)
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            if (subCount > 0) {
                                                // Drill into folder first so user sees all email subfolders inside (e.g. GitHub -> emails)
                                                browseFolder = folder
                                                folderQuery = ""
                                            } else {
                                                onSelectFolder(folder)
                                            }
                                        }
                                        .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isEmailLeaf) Icons.Outlined.AlternateEmail else Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = if (isEmailLeaf) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = display,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        if (subCount > 0) {
                                            Text(
                                                "$subCount ${if (subCount == 1) "email" else "emails"} • Tap to choose",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    if (isCurrent) {
                                        Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    if (subCount > 0) {
                                        IconButton(
                                            onClick = {
                                                browseFolder = folder
                                                folderQuery = ""
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                                contentDescription = "Open $display",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                browseFolder = folder
                                                folderQuery = ""
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.CreateNewFolder,
                                                contentDescription = "Add email inside $display",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}


@Composable
fun ManageFoldersDialog(
    folders: List<String>,
    folderCounts: Map<String, Int>,
    initialParentFolder: String? = null,
    onDismiss: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameFolder: (String, String) -> Unit,
    onDeleteFolder: (String) -> Unit
) {
    var newFolderName by remember { mutableStateOf("") }
    var editingFolder by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var targetParent by remember(initialParentFolder) {
        mutableStateOf(initialParentFolder?.let(VaultFolderPath::normalize)?.takeIf { it.isNotEmpty() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Manage Folders") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (targetParent != null) {
                    Text(
                        text = "New folder will be created inside \"${VaultFolderPath.displayBreadcrumb(targetParent!!)}\"",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = {
                            Text(
                                if (targetParent == null) "New folder (e.g., GitHub)"
                                else "Subfolder (e.g., email@gmail.com)"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manage_folders_new_input")
                    )
                    Button(
                        onClick = {
                            val clean = VaultFolderPath.normalize(newFolderName)
                            if (clean.isNotEmpty()) {
                                onCreateFolder(VaultFolderPath.join(targetParent, clean))
                                newFolderName = ""
                            }
                        },
                        enabled = newFolderName.isNotBlank(),
                        modifier = Modifier.testTag("manage_folders_add_button")
                    ) {
                        Text("Add")
                    }
                }
                if (folders.isEmpty()) {
                    Text(
                        "No folders yet. Create a service folder (like \"GitHub\"), then add email subfolders inside it (like \"GitHub/me@gmail.com\").",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(folders, key = { it.lowercase() }) { folder ->
                            val count = folderCounts[folder.lowercase()] ?: 0
                            val depth = (VaultFolderPath.segments(folder).size - 1).coerceAtLeast(0)
                            val shortName = VaultFolderPath.displayName(folder)
                            val parentPath = VaultFolderPath.parentOf(folder)
                            if (editingFolder == folder) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = renameInput,
                                        onValueChange = { renameInput = it },
                                        singleLine = true,
                                        label = { Text("Folder name") },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = {
                                        val clean = VaultFolderPath.normalize(renameInput)
                                        if (clean.isNotEmpty()) {
                                            val updatedPath = if (parentPath != null && !clean.contains('/')) {
                                                VaultFolderPath.join(parentPath, clean)
                                            } else {
                                                clean
                                            }
                                            onRenameFolder(folder, updatedPath)
                                        }
                                        editingFolder = null
                                    }) { Text("Save") }
                                }
                            } else {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (depth * 14).dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (shortName.contains('@')) {
                                                androidx.compose.material.icons.Icons.Outlined.AlternateEmail
                                            } else {
                                                Icons.Outlined.Folder
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(shortName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "$count ${if (count == 1) "item" else "items"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                editingFolder = folder
                                                renameInput = shortName
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "Rename $shortName", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = { onDeleteFolder(folder) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete $shortName",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
fun SetStatusDialog(
    title: String,
    currentStatus: AccountStatus = AccountStatus.NONE,
    onDismiss: () -> Unit,
    onSelectStatus: (AccountStatus) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AccountStatus.entries.forEach { status ->
                    val isCurrent = status == currentStatus
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectStatus(status) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (status == AccountStatus.NONE) {
                                Text("Clear Status", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                AccountStatusPill(status = status)
                            }
                            if (isCurrent) {
                                Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun LinkItemsPickerDialog(
    title: String,
    subtitle: String,
    candidates: List<VaultItemSummary>,
    suggestedIds: Set<String> = emptySet(),
    confirmLabel: String = "Link Selected",
    onDismiss: () -> Unit,
    onConfirm: (selectedIds: Set<String>, syncFolder: Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(suggestedIds) { mutableStateOf(suggestedIds) }
    var syncFolder by remember { mutableStateOf(true) }

    val filtered = remember(candidates, query, suggestedIds) {
        val q = query.trim().lowercase()
        val matched = if (q.isEmpty()) {
            candidates
        } else {
            candidates.filter {
                it.title.lowercase().contains(q) ||
                    it.subtitle.lowercase().contains(q) ||
                    it.category.displayName.lowercase().contains(q) ||
                    it.folderName.lowercase().contains(q)
            }
        }
        matched.sortedByDescending { if (suggestedIds.contains(it.id)) 1 else 0 }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search items to link") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text(
                        "No available items found to link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            val checked = selected.contains(item.id)
                            val isSuggested = suggestedIds.contains(item.id)
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (checked) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                border = if (isSuggested) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (checked) selected - item.id else selected + item.id
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            selected = if (checked) selected - item.id else selected + item.id
                                        }
                                    )
                                    Icon(item.category.icon(), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                            if (isSuggested) {
                                                CompactMetaBadge("Match", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                                            }
                                        }
                                        Text(
                                            "${item.category.shortBadgeLabel()} • ${item.subtitle.ifBlank { item.folderName.ifBlank { "Standalone" } }}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Sync folder to parent account", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = syncFolder, onCheckedChange = { syncFolder = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selected, syncFolder) },
                enabled = selected.isNotEmpty()
            ) {
                Text("$confirmLabel (${selected.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PickParentAccountDialog(
    title: String,
    parentCandidates: List<VaultItemSummary>,
    currentParentId: String?,
    matchHints: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSelectParent: (parentId: String?, syncFolder: Boolean) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var syncFolder by remember { mutableStateOf(true) }

    val scoredCandidates = remember(parentCandidates, matchHints) {
        parentCandidates
            .map { candidate ->
                candidate to VaultFolderPath.scoreParentMatch(candidate, matchHints)
            }
            .sortedWith(
                compareByDescending<Pair<VaultItemSummary, Int>> { if (it.first.id == currentParentId) 1 else 0 }
                    .thenByDescending { it.second }
                    .thenBy { it.first.title.lowercase() }
                    .thenBy { it.first.subtitle.lowercase() }
            )
    }

    val filtered = remember(scoredCandidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) scoredCandidates
        else scoredCandidates.filter { (item, _) ->
            item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.folderName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search account (e.g., GitHub)") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.Clear, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_parent_search_input")
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "No matching accounts found.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!currentParentId.isNullOrBlank()) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { onSelectParent(null, false) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Outlined.LinkOff, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                        Text("Unlink from current account", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        items(filtered, key = { it.first.id }) { (parent, score) ->
                            val isCurrent = parent.id == currentParentId
                            val isMatch = score > 0
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = when {
                                    isCurrent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    isMatch -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                border = if (isMatch && !isCurrent) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectParent(parent.id, syncFolder) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        if (isCurrent) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isCurrent || isMatch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = parent.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (isMatch) {
                                                CompactMetaBadge(
                                                    label = "Match",
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                        }
                                        Text(
                                            buildString {
                                                append(parent.subtitle.ifBlank { parent.category.shortLabel })
                                                if (parent.folderName.isNotBlank()) {
                                                    append(" • ${VaultFolderPath.displayBreadcrumb(parent.folderName)}")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Also move into parent's folder", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = syncFolder, onCheckedChange = { syncFolder = it })
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private enum class PullItemsFilter {
    ALL,
    MATCHES,
    UNFILED
}

@Composable
fun PullItemsToFolderDialog(
    targetFolderPath: String,
    candidates: List<VaultItemSummary>,
    onDismiss: () -> Unit,
    onConfirmMove: (Set<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf(PullItemsFilter.ALL) }
    var selected by remember(targetFolderPath) { mutableStateOf<Set<String>>(emptySet()) }

    val scored = remember(candidates, targetFolderPath) {
        candidates
            .map { item -> item to VaultFolderPath.scoreItemMatchForFolder(item, targetFolderPath) }
            .sortedWith(
                compareByDescending<Pair<VaultItemSummary, Int>> { it.second }
                    .thenBy { if (it.first.folderName.isBlank()) 0 else 1 }
                    .thenBy { it.first.title.lowercase() }
                    .thenBy { it.first.subtitle.lowercase() }
            )
    }

    val matchCount = remember(scored) { scored.count { it.second > 0 } }
    val unfiledCount = remember(scored) { scored.count { it.first.folderName.isBlank() } }

    val filtered = remember(scored, query, filterMode) {
        val q = query.trim().lowercase()
        scored.filter { (item, score) ->
            val passesFilter = when (filterMode) {
                PullItemsFilter.ALL -> true
                PullItemsFilter.MATCHES -> score > 0
                PullItemsFilter.UNFILED -> item.folderName.isBlank()
            }
            val passesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.category.displayName.lowercase().contains(q) ||
                item.category.shortBadgeLabel().lowercase().contains(q) ||
                item.folderName.lowercase().contains(q)
            passesFilter && passesQuery
        }
    }

    val folderLeafName = remember(targetFolderPath) { VaultFolderPath.displayName(targetFolderPath) }
    val breadcrumb = remember(targetFolderPath) { VaultFolderPath.displayBreadcrumb(targetFolderPath) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Move into $folderLeafName",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = breadcrumb,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search name, email, folder...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.Clear, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pull_items_search_input")
                )

                if (matchCount > 0 || unfiledCount > 0) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = filterMode == PullItemsFilter.ALL,
                                onClick = { filterMode = PullItemsFilter.ALL },
                                label = { Text("All (${scored.size})") },
                                modifier = Modifier.testTag("pull_items_filter_all")
                            )
                        }
                        if (matchCount > 0) {
                            item {
                                FilterChip(
                                    selected = filterMode == PullItemsFilter.MATCHES,
                                    onClick = { filterMode = PullItemsFilter.MATCHES },
                                    label = { Text("Matches ($matchCount)") },
                                    modifier = Modifier.testTag("pull_items_filter_matches")
                                )
                            }
                        }
                        if (unfiledCount > 0) {
                            item {
                                FilterChip(
                                    selected = filterMode == PullItemsFilter.UNFILED,
                                    onClick = { filterMode = PullItemsFilter.UNFILED },
                                    label = { Text("Unfiled ($unfiledCount)") },
                                    modifier = Modifier.testTag("pull_items_filter_unfiled")
                                )
                            }
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    Text(
                        text = if (candidates.isEmpty()) {
                            "Every item in your vault is already inside \"$folderLeafName\"."
                        } else {
                            "No matching items found. Try clearing search or switching filter."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.first.id }) { (item, score) ->
                            val checked = selected.contains(item.id)
                            val isMatch = score > 0
                            val status = AccountStatus.fromKey(item.accountStatus)
                            val locationLabel = if (item.folderName.isBlank()) {
                                "Unfiled"
                            } else {
                                VaultFolderPath.displayBreadcrumb(item.folderName)
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = when {
                                    checked -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.50f)
                                    isMatch -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                border = if (isMatch && !checked) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        selected = if (checked) selected - item.id else selected + item.id
                                    }
                                    .testTag("pull_item_row_${item.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 4.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            selected = if (checked) selected - item.id else selected + item.id
                                        }
                                    )
                                    Icon(
                                        imageVector = item.category.icon(),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (isMatch) {
                                                CompactMetaBadge(
                                                    label = "Match",
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            } else if (status != AccountStatus.NONE) {
                                                AccountStatusPill(status = status)
                                            }
                                        }
                                        Text(
                                            text = buildString {
                                                append(item.category.shortBadgeLabel())
                                                if (item.subtitle.isNotBlank()) {
                                                    append(" • ${item.subtitle}")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        CompactMetaBadge(
                                            label = locationLabel,
                                            containerColor = if (item.folderName.isBlank()) {
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                            },
                                            contentColor = if (item.folderName.isBlank()) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmMove(selected) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.testTag("pull_items_confirm_button")
            ) {
                Text(if (selected.isEmpty()) "Move Here" else "Move Here (${selected.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

