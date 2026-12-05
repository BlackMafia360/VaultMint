package com.example.features.authenticator

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.CachedAuthenticatorAccount
import com.example.R
import com.example.data.models.VaultSecretPayload
import com.example.ui.components.ServiceMonogramBadge
import com.example.ui.theme.MonoCodeStyle
import kotlinx.coroutines.delay

private const val FILTER_ALL = "__ALL__"
private const val FILTER_UNFILED = "__UNFILED__"

private data class CachedTotpStep(
    val step: Long,
    val code: String,
    val nextFormatted: String?
)

data class AuthenticatorLiveItem(
    val id: String,
    val title: String,
    val accountName: String,
    val issuer: String,
    val folderName: String,
    val isFavorite: Boolean,
    val codeResult: TotpCodeResult,
    val nextCodeFormatted: String? = null
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AuthenticatorScreen(
    accounts: List<CachedAuthenticatorAccount>,
    folders: List<String> = emptyList(),
    trashCount: Int = 0,
    onScanQr: () -> Unit,
    onAddManualAccount: (VaultSecretPayload.AuthenticatorAccount) -> Unit,
    onAddFromUri: (String, (Boolean, String) -> Unit) -> Unit,
    onCreateFolder: (String) -> Unit = {},
    onMoveAccountsToFolder: (Set<String>, String) -> Unit = { _, _ -> },
    onDeleteAccounts: (Set<String>) -> Unit = {},
    onDeleteEmptyFolder: (String) -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onCopyCode: (String, String) -> Unit,
    onOpenAccount: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var showManualDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showMoveToFolderDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var selectedFolderFilter by remember { mutableStateOf(FILTER_ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var selectionModeActive by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var copiedAccountId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedAccountId) {
        if (copiedAccountId != null) {
            delay(1800L)
            copiedAccountId = null
        }
    }

    // Prune stale selections if accounts list changes
    val validAccountIds = remember(accounts) { accounts.map { it.id }.toSet() }
    val activeSelection = remember(selectedIds, validAccountIds) { selectedIds.intersect(validAccountIds) }
    val inSelectionMode = selectionModeActive || activeSelection.isNotEmpty()

    BackHandler(enabled = inSelectionMode) {
        selectionModeActive = false
        selectedIds = emptySet()
    }

    val filteredAccounts = remember(accounts, selectedFolderFilter, searchQuery) {
        val folderFiltered = when (selectedFolderFilter) {
            FILTER_ALL -> accounts
            FILTER_UNFILED -> accounts.filter { it.folderName.isBlank() }
            else -> accounts.filter { it.folderName.equals(selectedFolderFilter, ignoreCase = true) }
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            folderFiltered
        } else {
            folderFiltered.filter { acc ->
                acc.issuer.lowercase().contains(q) ||
                    acc.accountName.lowercase().contains(q) ||
                    acc.title.lowercase().contains(q) ||
                    acc.folderName.lowercase().contains(q)
            }
        }
    }

    // Run TOTP clock strictly while AuthenticatorScreen is composed, aligned to whole seconds
    val nowMillis by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            val now = System.currentTimeMillis()
            value = now
            val nextBoundaryDelay = 1000L - (now % 1000L)
            delay(nextBoundaryDelay.coerceIn(50L, 1000L))
        }
    }

    val stepCache = remember(accounts) { HashMap<String, CachedTotpStep>(accounts.size) }

    val liveItems = remember(filteredAccounts, nowMillis) {
        val epochSeconds = Math.floorDiv(nowMillis, 1000L)
        filteredAccounts.mapNotNull { account ->
            val period = account.periodSeconds.coerceIn(5, 300)
            val counter = Math.floorDiv(epochSeconds, period.toLong())
            val elapsedInStep = Math.floorMod(epochSeconds, period.toLong()).toInt()
            val remainingSeconds = period - elapsedInStep
            val progressFraction = remainingSeconds.toFloat() / period.toFloat()

            var cached = stepCache[account.id]
            if (cached == null || cached.step != counter) {
                val code = runCatching {
                    TotpEngine.generateCode(
                        secretBase32 = account.secretBase32,
                        timeMillis = nowMillis,
                        periodSeconds = period,
                        digits = account.digits,
                        algorithm = account.algorithm
                    ).code
                }.getOrNull() ?: return@mapNotNull null

                val nextFormatted = if (remainingSeconds <= 5) {
                    runCatching {
                        TotpEngine.generateCode(
                            secretBase32 = account.secretBase32,
                            timeMillis = nowMillis + period * 1000L,
                            periodSeconds = period,
                            digits = account.digits,
                            algorithm = account.algorithm
                        ).code
                    }.getOrNull()?.let(::formatOtpCode)
                } else {
                    null
                }
                cached = CachedTotpStep(step = counter, code = code, nextFormatted = nextFormatted)
                stepCache[account.id] = cached
            } else if (remainingSeconds <= 5 && cached.nextFormatted == null) {
                val nextFormatted = runCatching {
                    TotpEngine.generateCode(
                        secretBase32 = account.secretBase32,
                        timeMillis = nowMillis + period * 1000L,
                        periodSeconds = period,
                        digits = account.digits,
                        algorithm = account.algorithm
                    ).code
                }.getOrNull()?.let(::formatOtpCode)
                if (nextFormatted != null) {
                    cached = cached.copy(nextFormatted = nextFormatted)
                    stepCache[account.id] = cached
                }
            }

            AuthenticatorLiveItem(
                id = account.id,
                title = account.title,
                accountName = account.accountName,
                issuer = account.issuer,
                folderName = account.folderName,
                isFavorite = account.isFavorite,
                codeResult = TotpCodeResult(
                    code = cached.code,
                    remainingSeconds = remainingSeconds,
                    progressFraction = progressFraction,
                    periodSeconds = period
                ),
                nextCodeFormatted = if (remainingSeconds <= 5) cached.nextFormatted else null
            )
        }
    }

    if (showManualDialog) {
        val defaultFolder = if (selectedFolderFilter != FILTER_ALL && selectedFolderFilter != FILTER_UNFILED) {
            selectedFolderFilter
        } else {
            ""
        }
        ManualAuthenticatorDialog(
            initialFolder = defaultFolder,
            availableFolders = folders,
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

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            onDismiss = { showCreateFolderDialog = false },
            onCreate = { name ->
                onCreateFolder(name)
                selectedFolderFilter = name.trim()
                showCreateFolderDialog = false
            }
        )
    }

    if (showMoveToFolderDialog && activeSelection.isNotEmpty()) {
        MoveToFolderDialog(
            selectedCount = activeSelection.size,
            folders = folders,
            onDismiss = { showMoveToFolderDialog = false },
            onSelectFolder = { target ->
                val idsSnapshot = activeSelection.toSet()
                selectionModeActive = false
                selectedIds = emptySet()
                showMoveToFolderDialog = false
                onMoveAccountsToFolder(idsSnapshot, target)
            }
        )
    }

    if (showBatchDeleteConfirm && activeSelection.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("Move ${activeSelection.size} 2FA ${if (activeSelection.size == 1) "Key" else "Keys"} to Trash?") },
            text = {
                Text("Selected 2FA keys will be moved to Trash. You can restore or permanently erase them anytime from Trash.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val idsSnapshot = activeSelection.toSet()
                        showBatchDeleteConfirm = false
                        selectionModeActive = false
                        selectedIds = emptySet()
                        onDeleteAccounts(idsSnapshot)
                    },
                    modifier = Modifier.testTag("confirm_auth_batch_delete")
                ) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (inSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                shape = MaterialTheme.shapes.medium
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
                            }
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
                        }
                        Text(
                            text = "${activeSelection.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                val visibleIds = liveItems.map { it.id }.toSet()
                                selectedIds = if (visibleIds.isNotEmpty() && activeSelection.containsAll(visibleIds)) {
                                    emptySet()
                                } else {
                                    visibleIds
                                }
                            }
                        ) {
                            val allSelected = liveItems.isNotEmpty() && activeSelection.containsAll(liveItems.map { it.id })
                            Text(if (allSelected) "None" else "All")
                        }
                        FilledTonalButton(
                            onClick = { showMoveToFolderDialog = true },
                            enabled = activeSelection.isNotEmpty(),
                            modifier = Modifier.testTag("auth_move_to_folder_button")
                        ) {
                            Icon(Icons.Outlined.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Move")
                        }
                        IconButton(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = activeSelection.isNotEmpty(),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("auth_delete_selected_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Move selected 2FA keys to Trash",
                                tint = if (activeSelection.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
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
        }

        if (accounts.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search 2FA keys or folders") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search 2FA") },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("auth_search_input")
                )
                if (!inSelectionMode) {
                    IconButton(
                        onClick = { selectionModeActive = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("auth_select_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = "Select multiple 2FA keys",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onOpenTrash,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("auth_open_trash_button")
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
            }
        } else if (trashCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onOpenTrash,
                    modifier = Modifier.testTag("auth_empty_state_open_trash")
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Trash ($trashCount)")
                }
            }
        }

        // Folder Filter Strip
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "chip_all") {
                FilterChip(
                    selected = selectedFolderFilter == FILTER_ALL,
                    onClick = { selectedFolderFilter = FILTER_ALL },
                    label = { Text("All (${accounts.size})") },
                    modifier = Modifier.testTag("auth_folder_all")
                )
            }
            if (folders.isNotEmpty()) {
                val unfiledCount = accounts.count { it.folderName.isBlank() }
                if (unfiledCount > 0) {
                    item(key = "chip_unfiled") {
                        FilterChip(
                            selected = selectedFolderFilter == FILTER_UNFILED,
                            onClick = {
                                selectedFolderFilter = if (selectedFolderFilter == FILTER_UNFILED) FILTER_ALL else FILTER_UNFILED
                            },
                            label = { Text("Unfiled ($unfiledCount)") }
                        )
                    }
                }
            }
            items(folders, key = { "folder_${it.lowercase()}" }) { folder ->
                val count = accounts.count { it.folderName.equals(folder, ignoreCase = true) }
                FilterChip(
                    selected = selectedFolderFilter.equals(folder, ignoreCase = true),
                    onClick = {
                        selectedFolderFilter = if (selectedFolderFilter.equals(folder, ignoreCase = true)) FILTER_ALL else folder
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (selectedFolderFilter.equals(folder, ignoreCase = true)) {
                                Icons.Outlined.FolderOpen
                            } else {
                                Icons.Outlined.Folder
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("$folder ($count)") },
                    modifier = Modifier.testTag("auth_folder_chip_${folder.lowercase()}")
                )
            }
            item(key = "chip_new_folder") {
                AssistChip(
                    onClick = { showCreateFolderDialog = true },
                    leadingIcon = {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("New Folder") },
                    modifier = Modifier.testTag("auth_new_folder_button")
                )
            }
        }

        Spacer(Modifier.height(6.dp))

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
                Text(
                    text = when {
                        accounts.isEmpty() -> "No 2FA Accounts Yet"
                        searchQuery.isNotBlank() -> "No Matching 2FA Keys"
                        else -> "No 2FA Keys in This Folder"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        accounts.isEmpty() -> "Scan a QR code or enter a setup key manually. Long-press any 2FA card to organize keys into folders."
                        searchQuery.isNotBlank() -> "Try a different service name, email, or folder."
                        else -> "Long-press any 2FA key in \"All\" and tap Move to organize keys into this folder."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (accounts.isNotEmpty() &&
                    searchQuery.isBlank() &&
                    selectedFolderFilter != FILTER_ALL &&
                    selectedFolderFilter != FILTER_UNFILED
                ) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val folderToRemove = selectedFolderFilter
                            selectedFolderFilter = FILTER_ALL
                            onDeleteEmptyFolder(folderToRemove)
                        }
                    ) {
                        Text("Delete Empty Folder")
                    }
                }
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
                    val isSelected = activeSelection.contains(item.id)
                    val isRecentlyCopied = copiedAccountId == item.id
                    val displayName = item.issuer.ifBlank { item.title }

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
                                        onOpenAccount(item.id)
                                    }
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectionModeActive = true
                                    selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                }
                            )
                            .testTag("totp_card_${item.id}")
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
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
                                        ServiceMonogramBadge(label = displayName)
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = displayName,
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
                                        if (item.folderName.isNotBlank() && selectedFolderFilter == FILTER_ALL) {
                                            Text(
                                                text = "Folder: ${item.folderName}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                TotpCountdownRing(
                                    progress = animatedProgress,
                                    remainingSeconds = item.codeResult.remainingSeconds,
                                    isExpiring = isExpiring
                                )
                            }

                            Spacer(Modifier.height(12.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(enabled = !inSelectionMode) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        copiedAccountId = item.id
                                        onCopyCode("2FA Code", item.codeResult.code)
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = formattedCode,
                                        style = MonoCodeStyle,
                                        color = if (isExpiring) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                    if (item.nextCodeFormatted != null) {
                                        Text(
                                            text = "Next: ${item.nextCodeFormatted}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AnimatedVisibility(visible = isRecentlyCopied) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "Copied",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            copiedAccountId = item.id
                                            onCopyCode("2FA Code", item.codeResult.code)
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("copy_totp_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = if (isRecentlyCopied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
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
    }
}

@Composable
private fun CreateFolderDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create 2FA Folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Group related 2FA keys (for example: ChatGPT, GitHub, Work).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_folder_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(folderName.trim()) },
                enabled = folderName.isNotBlank(),
                modifier = Modifier.testTag("create_folder_confirm")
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
private fun MoveToFolderDialog(
    selectedCount: Int,
    folders: List<String>,
    onDismiss: () -> Unit,
    onSelectFolder: (String) -> Unit
) {
    var newFolderName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move $selectedCount ${if (selectedCount == 1) "Key" else "Keys"} to Folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (folders.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        folders.forEach { folder ->
                            FilledTonalButton(
                                onClick = { onSelectFolder(folder) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("move_folder_option_${folder.lowercase()}")
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(folder)
                            }
                        }
                    }
                    HorizontalDivider()
                }

                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Or create new folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (newFolderName.isNotBlank()) {
                    Button(
                        onClick = { onSelectFolder(newFolderName.trim()) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Move to \"${newFolderName.trim()}\"")
                    }
                }
                TextButton(
                    onClick = { onSelectFolder("") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Remove from folder (Unfiled)")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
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
    initialFolder: String = "",
    availableFolders: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onAddManual: (VaultSecretPayload.AuthenticatorAccount) -> Unit,
    onAddUri: (String, (String) -> Unit) -> Unit
) {
    var issuer by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(initialFolder) }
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
                    label = { Text("Issuer (optional, e.g. ChatGPT)") },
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
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showSecret) "Hide Secret Key" else "Reveal Secret Key"
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("manual_totp_secret")
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Folder (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (availableFolders.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(availableFolders) { existing ->
                            FilterChip(
                                selected = folder.trim().equals(existing, ignoreCase = true),
                                onClick = { folder = if (folder.trim().equals(existing, ignoreCase = true)) "" else existing },
                                label = { Text(existing) }
                            )
                        }
                    }
                }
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
                                secretBase32 = trimmedSecret.replace(" ", "").replace("-", "").uppercase(),
                                folderName = folder.trim()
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
