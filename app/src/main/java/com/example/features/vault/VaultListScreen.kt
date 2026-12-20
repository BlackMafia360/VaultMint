package com.example.features.vault

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.CachedAuthenticatorAccount
import com.example.R
import com.example.UNFILED_FOLDER_KEY
import com.example.VaultPasswordHealth
import com.example.data.models.AccountStatus
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.features.authenticator.TotpEngine
import com.example.ui.components.ServiceMonogramBadge
import com.example.ui.components.icon
import com.example.ui.theme.MonoSecretStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun VaultListScreen(
    items: List<VaultItemSummary>,
    allItems: List<VaultItemSummary> = items,
    folders: List<String> = emptyList(),
    folderCounts: Map<String, Int> = emptyMap(),
    linkedCategoriesByParentId: Map<String, List<VaultCategory>> = emptyMap(),
    authenticatorAccounts: List<CachedAuthenticatorAccount> = emptyList(),
    searchQuery: String,
    selectedCategory: VaultCategory?,
    selectedFolder: String? = null,
    selectedStatus: AccountStatus? = null,
    linkedOnly: Boolean = false,
    favoritesOnly: Boolean,
    trashCount: Int = 0,
    passwordHealth: VaultPasswordHealth = VaultPasswordHealth(),
    onSearchChange: (String) -> Unit,
    onSelectCategory: (VaultCategory?) -> Unit,
    onSelectFolder: (String?) -> Unit = {},
    onSelectStatus: (AccountStatus?) -> Unit = {},
    onToggleLinkedOnly: (Boolean) -> Unit = {},
    onToggleFavoritesOnly: (Boolean) -> Unit,
    onClearAllFilters: () -> Unit = {
        onSearchChange("")
        onSelectCategory(null)
        onSelectFolder(null)
        onSelectStatus(null)
        onToggleLinkedOnly(false)
        onToggleFavoritesOnly(false)
    },
    onToggleItemFavorite: (String, Boolean) -> Unit,
    onCreateFolder: (String) -> Unit = {},
    onRenameFolder: (String, String) -> Unit = { _, _ -> },
    onDeleteFolder: (String) -> Unit = {},
    onMoveItemsToFolder: (Set<String>, String) -> Unit = { _, _ -> },
    onSetItemsStatus: (Set<String>, AccountStatus) -> Unit = { _, _ -> },
    onLinkItemsToParent: (Set<String>, String?, Boolean) -> Unit = { _, _, _ -> },
    onQuickCopyItem: (VaultItemSummary, QuickCopyTarget) -> Unit = { _, _ -> },
    onDeleteItems: (Set<String>) -> Unit = {},
    onOpenItem: (String) -> Unit,
    onOpenTrash: () -> Unit = {},
    onOpenSecurityAudit: () -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    var showHealthDialog by remember { mutableStateOf(false) }
    var showFiltersPanel by remember { mutableStateOf(false) }
    var showManageFoldersDialog by remember { mutableStateOf(false) }
    var showQuickCreateFolderDialog by remember { mutableStateOf(false) }
    var showFolderHeaderMenu by remember { mutableStateOf(false) }
    var showAllItemsAtRoot by remember { mutableStateOf(false) }
    var selectionModeActive by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showBatchFolderDialog by remember { mutableStateOf(false) }
    var showBatchStatusDialog by remember { mutableStateOf(false) }
    var showBatchLinkDialog by remember { mutableStateOf(false) }
    var pullTargetFolder by remember { mutableStateOf<String?>(null) }
    var createFolderParent by remember { mutableStateOf<String?>(null) }
    var folderActionTarget by remember { mutableStateOf<String?>(null) }
    var renameTargetFolder by remember { mutableStateOf<String?>(null) }

    val authById = remember(authenticatorAccounts) {
        authenticatorAccounts.associateBy { it.id }
    }
    val allItemsById = remember(allItems) { allItems.associateBy { it.id } }
    val validIds = remember(items) { items.map { it.id }.toSet() }
    val activeSelection = remember(selectedIds, validIds) { selectedIds.intersect(validIds) }
    val inSelectionMode = selectionModeActive || activeSelection.isNotEmpty()

    val activeFilterCount = remember(selectedCategory, selectedStatus, favoritesOnly, linkedOnly) {
        var count = 0
        if (selectedCategory != null) count++
        if (selectedStatus != null) count++
        if (favoritesOnly) count++
        if (linkedOnly) count++
        count
    }

    val isSpecialFolderUnfiled = selectedFolder == UNFILED_FOLDER_KEY
    val activeRealFolder = remember(selectedFolder) {
        selectedFolder?.takeIf { it != UNFILED_FOLDER_KEY }?.let(VaultFolderPath::normalize)?.takeIf { it.isNotEmpty() }
    }
    val parentFolderOfCurrent = remember(activeRealFolder) {
        activeRealFolder?.let(VaultFolderPath::parentOf)
    }

    val isSearchingOrFiltering = searchQuery.isNotBlank() || activeFilterCount > 0
    val isFolderBrowseMode = !isSearchingOrFiltering && !isSpecialFolderUnfiled && !(activeRealFolder == null && showAllItemsAtRoot)

    val immediateSubfolders = remember(activeRealFolder, folders, allItems, isFolderBrowseMode) {
        if (isFolderBrowseMode) {
            VaultFolderPath.immediateChildrenOf(activeRealFolder, folders, allItems)
        } else {
            emptyList()
        }
    }

    val directItemsHere = remember(items, activeRealFolder, isFolderBrowseMode, isSpecialFolderUnfiled, allItems) {
        when {
            !isFolderBrowseMode -> items
            isSpecialFolderUnfiled -> items
            activeRealFolder == null -> allItems.filter { it.folderName.isBlank() }
            else -> items.filter { VaultFolderPath.isDirectMatch(it.folderName, activeRealFolder) }
        }
    }

    val hasAnyVisibleFolders = remember(folders, allItems) {
        folders.isNotEmpty() || allItems.any { it.folderName.isNotBlank() }
    }
    val unfiledCount = remember(allItems) {
        allItems.count { it.folderName.isBlank() }
    }

    // Single lightweight shared ticker ONLY while visible items actually contain 2FA codes
    val hasVisibleTotp = remember(directItemsHere) {
        directItemsHere.any { it.category == VaultCategory.AUTHENTICATOR }
    }
    var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(hasVisibleTotp) {
        while (hasVisibleTotp) {
            nowSeconds = System.currentTimeMillis() / 1000L
            delay(1000L)
        }
    }

    val parentCandidatesForLink = remember(allItems, activeSelection) {
        allItems.filter { it.category == VaultCategory.PASSWORD && !activeSelection.contains(it.id) }
            .ifEmpty { allItems.filter { !activeSelection.contains(it.id) } }
    }

    // Back button exits selection mode first, otherwise steps cleanly up the folder tree
    BackHandler(enabled = inSelectionMode || selectedFolder != null) {
        when {
            inSelectionMode -> {
                selectionModeActive = false
                selectedIds = emptySet()
            }
            isSpecialFolderUnfiled -> onSelectFolder(null)
            activeRealFolder != null -> onSelectFolder(parentFolderOfCurrent)
        }
    }

    if (showManageFoldersDialog) {
        ManageFoldersDialog(
            folders = folders,
            folderCounts = folderCounts,
            initialParentFolder = activeRealFolder,
            onDismiss = { showManageFoldersDialog = false },
            onCreateFolder = onCreateFolder,
            onRenameFolder = onRenameFolder,
            onDeleteFolder = onDeleteFolder
        )
    }

    if (showQuickCreateFolderDialog) {
        val parentForCreate = createFolderParent ?: activeRealFolder
        QuickCreateFolderDialog(
            parentFolder = parentForCreate,
            onDismiss = {
                showQuickCreateFolderDialog = false
                createFolderParent = null
            },
            onCreate = { name ->
                val fullPath = VaultFolderPath.join(parentForCreate, name)
                onCreateFolder(fullPath)
                showQuickCreateFolderDialog = false
                createFolderParent = null
            }
        )
    }

    pullTargetFolder?.let { targetFolder ->
        val pullCandidates = remember(allItems, targetFolder) {
            allItems.filter { !VaultFolderPath.isDirectMatch(it.folderName, targetFolder) }
        }
        PullItemsToFolderDialog(
            targetFolderPath = targetFolder,
            candidates = pullCandidates,
            onDismiss = { pullTargetFolder = null },
            onConfirmMove = { pickedIds ->
                pullTargetFolder = null
                onMoveItemsToFolder(pickedIds, targetFolder)
            }
        )
    }

    renameTargetFolder?.let { targetPath ->
        QuickRenameFolderDialog(
            folderPath = targetPath,
            onDismiss = { renameTargetFolder = null },
            onRename = { newLeafName ->
                val parent = VaultFolderPath.parentOf(targetPath)
                val updated = VaultFolderPath.join(parent, newLeafName)
                onRenameFolder(targetPath, updated)
                renameTargetFolder = null
            }
        )
    }

    folderActionTarget?.let { targetPath ->
        val label = VaultFolderPath.displayName(targetPath)
        val count = VaultFolderPath.countItemsRecursive(targetPath, allItems)
        AlertDialog(
            onDismissRequest = { folderActionTarget = null },
            icon = { Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${VaultFolderPath.displayBreadcrumb(targetPath)} • $count ${if (count == 1) "item" else "items"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        onClick = {
                            folderActionTarget = null
                            pullTargetFolder = targetPath
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("folder_action_add_existing")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                "Add Existing Items Here",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            folderActionTarget = null
                            onSelectFolder(targetPath)
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Folder, contentDescription = null)
                            Text("Open Folder", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Surface(
                        onClick = {
                            folderActionTarget = null
                            createFolderParent = targetPath
                            showQuickCreateFolderDialog = true
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                            Text("New Subfolder Inside", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Surface(
                        onClick = {
                            folderActionTarget = null
                            renameTargetFolder = targetPath
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = null)
                            Text("Rename Folder", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        folderActionTarget = null
                        onDeleteFolder(targetPath)
                    }
                ) { Text("Delete Folder", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { folderActionTarget = null }) { Text("Close") }
            }
        )
    }

    if (showBatchFolderDialog && activeSelection.isNotEmpty()) {
        val selectedSummaries = remember(allItems, activeSelection) {
            allItems.filter { activeSelection.contains(it.id) }
        }
        val suggestedEmail = remember(selectedSummaries) {
            VaultFolderPath.suggestSubfolderName(selectedSummaries)
        }
        MoveToFolderDialog(
            title = "Move ${activeSelection.size} ${if (activeSelection.size == 1) "Item" else "Items"}",
            existingFolders = folders,
            initialBrowseFolder = activeRealFolder,
            suggestedSubfolderName = suggestedEmail,
            allItems = allItems,
            onDismiss = { showBatchFolderDialog = false },
            onSelectFolder = { targetFolder ->
                val idsSnapshot = activeSelection.toSet()
                showBatchFolderDialog = false
                selectionModeActive = false
                selectedIds = emptySet()
                onMoveItemsToFolder(idsSnapshot, targetFolder)
            }
        )
    }

    if (showBatchStatusDialog && activeSelection.isNotEmpty()) {
        SetStatusDialog(
            title = "Set Status (${activeSelection.size} selected)",
            onDismiss = { showBatchStatusDialog = false },
            onSelectStatus = { status ->
                val idsSnapshot = activeSelection.toSet()
                showBatchStatusDialog = false
                selectionModeActive = false
                selectedIds = emptySet()
                onSetItemsStatus(idsSnapshot, status)
            }
        )
    }

    if (showBatchLinkDialog && activeSelection.isNotEmpty()) {
        val batchMatchHints = remember(allItems, activeSelection) {
            allItems
                .filter { activeSelection.contains(it.id) }
                .flatMap { item ->
                    listOf(
                        item.title,
                        item.subtitle,
                        item.folderName
                    )
                }
                .filter { it.isNotBlank() }
        }
        PickParentAccountDialog(
            title = "Link ${activeSelection.size} ${if (activeSelection.size == 1) "Item" else "Items"} to Account",
            parentCandidates = parentCandidatesForLink,
            currentParentId = null,
            matchHints = batchMatchHints,
            onDismiss = { showBatchLinkDialog = false },
            onSelectParent = { parentId, syncFolder ->
                val idsSnapshot = activeSelection.toSet()
                showBatchLinkDialog = false
                selectionModeActive = false
                selectedIds = emptySet()
                onLinkItemsToParent(idsSnapshot, parentId, syncFolder)
            }
        )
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
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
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
                        TextButton(
                            onClick = {
                                val visibleIds = directItemsHere.map { it.id }.toSet()
                                    .ifEmpty { items.map { it.id }.toSet() }
                                selectedIds = if (visibleIds.isNotEmpty() && activeSelection.containsAll(visibleIds)) {
                                    emptySet()
                                } else {
                                    visibleIds
                                }
                            },
                            modifier = Modifier.testTag("vault_select_all_button")
                        ) {
                            val selectableIds = directItemsHere.map { it.id }.ifEmpty { items.map { it.id } }
                            val allSelected = selectableIds.isNotEmpty() && activeSelection.containsAll(selectableIds)
                            Text(if (allSelected) "None" else "All")
                        }
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item {
                            TextButton(
                                onClick = { showBatchFolderDialog = true },
                                enabled = activeSelection.isNotEmpty(),
                                modifier = Modifier.testTag("vault_move_selected_folder_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Move")
                            }
                        }
                        item {
                            TextButton(
                                onClick = { showBatchStatusDialog = true },
                                enabled = activeSelection.isNotEmpty(),
                                modifier = Modifier.testTag("vault_status_selected_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Status")
                            }
                        }
                        item {
                            TextButton(
                                onClick = { showBatchLinkDialog = true },
                                enabled = activeSelection.isNotEmpty(),
                                modifier = Modifier.testTag("vault_link_selected_button")
                            ) {
                                Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Link")
                            }
                        }
                        item {
                            TextButton(
                                onClick = { showBatchDeleteConfirm = true },
                                enabled = activeSelection.isNotEmpty(),
                                modifier = Modifier.testTag("vault_delete_selected_button")
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Trash", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        } else {
            // Clean Header Row (Title / Breadcrumb + Action Icons) — keeps Search Bar 100% full width!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (selectedFolder != null) 4.dp else 16.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedFolder != null) {
                    IconButton(
                        onClick = {
                            if (isSpecialFolderUnfiled) onSelectFolder(null)
                            else onSelectFolder(parentFolderOfCurrent)
                        },
                        modifier = Modifier.testTag("vault_folder_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back up one folder")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isSpecialFolderUnfiled -> "Unfiled Items"
                                else -> VaultFolderPath.displayName(activeRealFolder.orEmpty())
                            },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                isSpecialFolderUnfiled -> "Not assigned to any folder yet"
                                parentFolderOfCurrent != null -> "Vault › ${VaultFolderPath.displayBreadcrumb(parentFolderOfCurrent)}"
                                else -> "Vault › Folder"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vault",
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }

                IconButton(
                    onClick = { showFiltersPanel = !showFiltersPanel },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("vault_toggle_filters_button")
                ) {
                    BadgedBox(
                        badge = {
                            if (activeFilterCount > 0) {
                                Badge { Text("$activeFilterCount") }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FilterList,
                            contentDescription = "Filters",
                            tint = if (showFiltersPanel || activeFilterCount > 0) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                if (directItemsHere.isNotEmpty() || items.isNotEmpty()) {
                    IconButton(
                        onClick = { selectionModeActive = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("vault_select_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = "Select multiple items to move",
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
                if (activeRealFolder != null) {
                    IconButton(
                        onClick = { showFolderHeaderMenu = true },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Folder options")
                    }
                    DropdownMenu(
                        expanded = showFolderHeaderMenu,
                        onDismissRequest = { showFolderHeaderMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add Existing Items") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                showFolderHeaderMenu = false
                                pullTargetFolder = activeRealFolder
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Subfolder Here") },
                            leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                            onClick = {
                                showFolderHeaderMenu = false
                                createFolderParent = activeRealFolder
                                showQuickCreateFolderDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename Folder") },
                            onClick = {
                                showFolderHeaderMenu = false
                                renameTargetFolder = activeRealFolder
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Manage All Folders") },
                            onClick = {
                                showFolderHeaderMenu = false
                                showManageFoldersDialog = true
                            }
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Full-width single-line Search Bar (never wraps!)
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        text = when {
                            activeRealFolder != null -> "Search in ${VaultFolderPath.displayName(activeRealFolder)}..."
                            else -> "Search accounts, emails, folders..."
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_search_input")
            )

            // Clean Navigation / Quick Actions Row
            if (activeRealFolder == null && !isSearchingOrFiltering) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasAnyVisibleFolders) {
                        item {
                            FilterChip(
                                selected = selectedFolder == null && !showAllItemsAtRoot,
                                onClick = {
                                    onSelectFolder(null)
                                    showAllItemsAtRoot = false
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Folders") },
                                modifier = Modifier.testTag("folder_chip_browse")
                            )
                        }
                    }
                    item {
                        FilterChip(
                            selected = selectedFolder == null && (!hasAnyVisibleFolders || showAllItemsAtRoot),
                            onClick = {
                                onSelectFolder(null)
                                showAllItemsAtRoot = true
                            },
                            label = { Text("All (${allItems.size})") },
                            modifier = Modifier.testTag("folder_chip_all")
                        )
                    }
                    if (hasAnyVisibleFolders && unfiledCount > 0) {
                        item {
                            FilterChip(
                                selected = isSpecialFolderUnfiled,
                                onClick = {
                                    onSelectFolder(if (isSpecialFolderUnfiled) null else UNFILED_FOLDER_KEY)
                                },
                                label = { Text("Unfiled ($unfiledCount)") },
                                modifier = Modifier.testTag("folder_chip_unfiled")
                            )
                        }
                    }
                    item {
                        AssistChip(
                            onClick = { showQuickCreateFolderDialog = true },
                            leadingIcon = {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("New Folder") },
                            modifier = Modifier.testTag("vault_manage_folders_button")
                        )
                    }
                }
            } else if (activeRealFolder != null && !inSelectionMode) {
                // Quick actions chip bar inside a folder
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        AssistChip(
                            onClick = { pullTargetFolder = activeRealFolder },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Add Existing") },
                            modifier = Modifier.testTag("vault_add_existing_to_folder_button")
                        )
                    }
                    item {
                        AssistChip(
                            onClick = {
                                createFolderParent = activeRealFolder
                                showQuickCreateFolderDialog = true
                            },
                            leadingIcon = {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("New Subfolder") },
                            modifier = Modifier.testTag("vault_new_subfolder_button")
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showFiltersPanel || activeFilterCount > 0) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Filter by type & status", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (activeFilterCount > 0) {
                                TextButton(onClick = {
                                    onSelectCategory(null)
                                    onSelectStatus(null)
                                    onToggleLinkedOnly(false)
                                    onToggleFavoritesOnly(false)
                                }) {
                                    Text("Reset")
                                }
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            item {
                                FilterChip(
                                    selected = linkedOnly,
                                    onClick = { onToggleLinkedOnly(!linkedOnly) },
                                    label = { Text("Linked") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    modifier = Modifier.testTag("filter_linked")
                                )
                            }
                            items(AccountStatus.selectable) { status ->
                                FilterChip(
                                    selected = selectedStatus == status,
                                    onClick = { onSelectStatus(if (selectedStatus == status) null else status) },
                                    label = { Text(status.label) },
                                    modifier = Modifier.testTag("filter_status_${status.key.lowercase()}")
                                )
                            }
                        }
                        HorizontalDivider()
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                }
            }

            val issueCount = passwordHealth.reusedItems.size + passwordHealth.weakItems.size
            if (activeRealFolder == null && passwordHealth.totalPasswords > 0 && issueCount > 0 && !inSelectionMode && !isSearchingOrFiltering) {
                AssistChip(
                    onClick = { showHealthDialog = true },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.HealthAndSafety,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = {
                        val parts = buildList {
                            if (passwordHealth.reusedItems.isNotEmpty()) add("${passwordHealth.reusedItems.size} reused")
                            if (passwordHealth.weakItems.isNotEmpty()) add("${passwordHealth.weakItems.size} weak")
                        }
                        Text("Health Alert: ${parts.joinToString(" • ")}")
                    },
                    modifier = Modifier.testTag("password_health_chip")
                )
            }
        }

        val showEmptyState = immediateSubfolders.isEmpty() && directItemsHere.isEmpty()
        if (showEmptyState) {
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
                val hasFilters = searchQuery.isNotBlank() || activeFilterCount > 0
                Text(
                    text = when {
                        hasFilters -> "No matching vault items"
                        activeRealFolder != null -> "This folder is empty"
                        else -> "Your encrypted vault is empty"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        hasFilters -> "Try clearing your search or filters."
                        activeRealFolder != null -> "Add existing passwords, 2FA codes, or recovery codes here from anywhere in your vault, or tap + below to create a new one."
                        else -> "Tap the + button below to store logins, 2FA secrets, recovery codes, cookies, notes, and more."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (hasFilters) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(
                        onClick = onClearAllFilters,
                        modifier = Modifier.testTag("vault_clear_filters_button")
                    ) {
                        Text("Clear filters")
                    }
                } else if (activeRealFolder != null) {
                    Spacer(Modifier.height(14.dp))
                    FilledTonalButton(
                        onClick = { pullTargetFolder = activeRealFolder },
                        modifier = Modifier.testTag("vault_empty_add_existing_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add Existing Items")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Subfolders / Top-level Folders Section
                if (immediateSubfolders.isNotEmpty()) {
                    item(key = "section_folders_header") {
                        Text(
                            text = if (activeRealFolder == null) {
                                "Folders (${immediateSubfolders.size})"
                            } else {
                                "Accounts in ${VaultFolderPath.displayName(activeRealFolder)} (${immediateSubfolders.size})"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                        )
                    }
                    items(immediateSubfolders, key = { "folder_card_${it.lowercase()}" }) { folderPath ->
                        val count = folderCounts[folderPath.lowercase()] ?: 0
                        val subCount = VaultFolderPath.countImmediateSubfolders(folderPath, folders, allItems)
                        val catCounts = VaultFolderPath.categoryCountsForFolder(folderPath, allItems)
                        VaultFolderRowCard(
                            path = folderPath,
                            itemCount = count,
                            subfolderCount = subCount,
                            categoryCounts = catCounts,
                            onClick = { onSelectFolder(folderPath) },
                            onMoreClick = { folderActionTarget = folderPath },
                            modifier = Modifier.testTag("vault_folder_card_${folderPath.lowercase().replace("/", "_").replace(" ", "_")}")
                        )
                    }
                }

                // Direct Items Section (Accounts inside this folder, or Unfiled/All/Search results)
                if (directItemsHere.isNotEmpty()) {
                    if (immediateSubfolders.isNotEmpty()) {
                        item(key = "section_items_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (activeRealFolder == null) {
                                        "Unfiled Items (${directItemsHere.size})"
                                    } else {
                                        "Items in ${VaultFolderPath.displayName(activeRealFolder)} (${directItemsHere.size})"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Long-press to move",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    items(directItemsHere, key = { it.id }) { item ->
                        val isSelected = activeSelection.contains(item.id)
                        val linkedCats = linkedCategoriesByParentId[item.id].orEmpty()
                        val parentTitle = item.linkedParentId?.let { allItemsById[it]?.title }
                        val status = AccountStatus.fromKey(item.accountStatus)
                        val authInfo = if (item.category == VaultCategory.AUTHENTICATOR) authById[item.id] else null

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
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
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
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            AccountStatusPill(status = status)
                                        }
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

                                // Live 6-digit 2FA Code right inside Vault cards!
                                if (authInfo != null && !inSelectionMode) {
                                    val period = authInfo.periodSeconds.coerceAtLeast(15)
                                    val remaining = period - (nowSeconds % period).toInt()
                                    val progress = remaining.toFloat() / period.toFloat()
                                    val code = remember(authInfo.secretBase32, nowSeconds / period, authInfo.algorithm, authInfo.digits) {
                                        runCatching {
                                            TotpEngine.generateCode(
                                                secretBase32 = authInfo.secretBase32,
                                                timeMillis = nowSeconds * 1000L,
                                                periodSeconds = period,
                                                digits = authInfo.digits,
                                                algorithm = authInfo.algorithm
                                            ).code
                                        }.getOrDefault("------")
                                    }
                                    val formatted = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = formatted,
                                                    style = MonoSecretStyle.copy(
                                                        fontSize = MaterialTheme.typography.titleLarge.fontSize,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    text = "${remaining}s",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(
                                                onClick = { onQuickCopyItem(item, QuickCopyTarget.LINKED_2FA) },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Icon(
                                                    Icons.Outlined.ContentCopy,
                                                    contentDescription = "Copy 2FA code",
                                                    modifier = Modifier.size(18.dp),
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth(),
                                            color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                val showMetaRow = (item.folderName.isNotBlank() && isSearchingOrFiltering) ||
                                    (item.folderName.isNotBlank() && activeRealFolder == null && showAllItemsAtRoot) ||
                                    linkedCats.isNotEmpty() ||
                                    parentTitle != null ||
                                    (!inSelectionMode && (
                                        item.category == VaultCategory.PASSWORD ||
                                            item.category == VaultCategory.COOKIE
                                        )) ||
                                    authInfo == null
                                if (showMetaRow) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            if (item.folderName.isNotBlank() && (isSearchingOrFiltering || (activeRealFolder == null && showAllItemsAtRoot))) {
                                                CompactMetaBadge(
                                                    label = VaultFolderPath.displayBreadcrumb(item.folderName),
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                            if (parentTitle != null) {
                                                CompactMetaBadge(
                                                    label = "↗ $parentTitle",
                                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                                )
                                            }
                                            linkedCats.take(3).forEach { cat ->
                                                CompactMetaBadge(
                                                    label = cat.shortBadgeLabel(),
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                            if (linkedCats.isEmpty() && parentTitle == null && selectedCategory == null) {
                                                CompactMetaBadge(label = item.category.shortBadgeLabel())
                                            }
                                        }
                                        if (!inSelectionMode) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                when (item.category) {
                                                    VaultCategory.PASSWORD -> {
                                                        if (item.subtitle.isNotBlank()) {
                                                            IconButton(
                                                                onClick = { onQuickCopyItem(item, QuickCopyTarget.USERNAME_OR_EMAIL) },
                                                                modifier = Modifier.minimumInteractiveComponentSize()
                                                            ) {
                                                                Icon(
                                                                    Icons.Outlined.ContentCopy,
                                                                    contentDescription = "Copy username/email",
                                                                    modifier = Modifier.size(18.dp),
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                        }
                                                        IconButton(
                                                            onClick = { onQuickCopyItem(item, QuickCopyTarget.PASSWORD) },
                                                            modifier = Modifier.minimumInteractiveComponentSize()
                                                        ) {
                                                            Icon(
                                                                Icons.Outlined.Key,
                                                                contentDescription = "Copy password",
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                        if (linkedCats.contains(VaultCategory.AUTHENTICATOR)) {
                                                            IconButton(
                                                                onClick = { onQuickCopyItem(item, QuickCopyTarget.LINKED_2FA) },
                                                                modifier = Modifier.minimumInteractiveComponentSize()
                                                            ) {
                                                                Icon(
                                                                    Icons.Outlined.VerifiedUser,
                                                                    contentDescription = "Copy linked 2FA code",
                                                                    modifier = Modifier.size(18.dp),
                                                                    tint = MaterialTheme.colorScheme.secondary
                                                                )
                                                            }
                                                        }
                                                    }
                                                    VaultCategory.COOKIE -> {
                                                        IconButton(
                                                            onClick = { onQuickCopyItem(item, QuickCopyTarget.COOKIE_HEADER) },
                                                            modifier = Modifier.minimumInteractiveComponentSize()
                                                        ) {
                                                            Icon(
                                                                Icons.Outlined.ContentCopy,
                                                                contentDescription = "Copy cookie header",
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                    }
                                                    else -> Unit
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
        }
    }
}

enum class QuickCopyTarget {
    USERNAME_OR_EMAIL,
    PASSWORD,
    LINKED_2FA,
    COOKIE_HEADER
}

@Composable
private fun QuickCreateFolderDialog(
    parentFolder: String?,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Text(
                if (parentFolder == null) "Create Folder"
                else "New Subfolder in ${VaultFolderPath.displayName(parentFolder)}"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (parentFolder == null) {
                        "Example: GitHub, Proton Mail, ChatGPT, or Micro-Jobs."
                    } else {
                        "Example: test1@gmail.com or Main Account — all passwords, 2FA, and recovery codes for this account can live inside."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(if (parentFolder == null) "Folder name" else "Account email or name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_create_folder_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(input.trim()) },
                enabled = input.isNotBlank(),
                modifier = Modifier.testTag("quick_create_folder_confirm")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun QuickRenameFolderDialog(
    folderPath: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit
) {
    var input by remember(folderPath) { mutableStateOf(VaultFolderPath.displayName(folderPath)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Rename Folder") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("New name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onRename(input.trim()) },
                enabled = input.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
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
