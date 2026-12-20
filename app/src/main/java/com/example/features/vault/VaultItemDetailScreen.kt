package com.example.features.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.R
import com.example.VaultMintContainer
import com.example.core.biometric.BiometricCapability
import com.example.data.models.AccountStatus
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import com.example.ui.components.MasterPasswordPromptDialog
import com.example.ui.components.QrCodeDialog
import com.example.ui.components.QrCodePayloadFormatter
import com.example.ui.components.SecretFieldRow
import com.example.ui.components.VaultCard
import com.example.ui.components.icon
import com.example.ui.theme.MonoSecretStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private data class PendingDetailAuthAction(
    val title: String,
    val subtitle: String,
    val confirmLabel: String,
    val onAuthorized: () -> Unit
)

private data class PendingQrModalData(
    val title: String,
    val subtitle: String,
    val payload: String,
    val warningNote: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultItemDetailScreen(
    itemId: String,
    container: VaultMintContainer,
    requireReauthOnReveal: Boolean,
    biometricEnabled: Boolean,
    biometricCapability: BiometricCapability,
    unlockEpoch: Long,
    loadItem: suspend (String) -> DecryptedVaultItem?,
    verifyMasterPassword: suspend (String) -> Boolean,
    getRemainingLockoutMillis: suspend () -> Long = { 0L },
    onToggleFavorite: (String, Boolean) -> Unit,
    onToggleRecoveryCodeUsed: (String, Int) -> Unit,
    onRestoreHistoricalPassword: (String, String, () -> Unit) -> Unit = { _, _, onDone -> onDone() },
    onShowMessage: (String) -> Unit = {},
    onCopySecret: (String, String) -> Unit,
    onBeginExternalFlow: () -> Unit = {},
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit,
    allItems: List<VaultItemSummary> = emptyList(),
    folders: List<String> = emptyList(),
    loadLinkedChildren: suspend (String) -> List<DecryptedVaultItem> = { emptyList() },
    findSuggestedBundleItems: (DecryptedVaultItem) -> List<VaultItemSummary> = { emptyList() },
    findRelatedEmailAccounts: suspend (String, String) -> List<VaultItemSummary> = { _, _ -> emptyList() },
    onMoveItemToFolder: (String, String) -> Unit = { _, _ -> },
    onSetItemStatus: (String, AccountStatus) -> Unit = { _, _ -> },
    onLinkItemsToParent: (Set<String>, String?, Boolean) -> Unit = { _, _, _ -> },
    onDuplicate: (String) -> Unit = {},
    onOpenItem: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var item by remember { mutableStateOf<DecryptedVaultItem?>(null) }
    var linkedChildren by remember { mutableStateOf<List<DecryptedVaultItem>>(emptyList()) }
    var suggestedMatches by remember { mutableStateOf<List<VaultItemSummary>>(emptyList()) }
    var relatedAccounts by remember { mutableStateOf<List<VaultItemSummary>>(emptyList()) }
    val revealedFields = remember { mutableStateMapOf<String, Boolean>() }
    var pendingAuthAction by remember { mutableStateOf<PendingDetailAuthAction?>(null) }
    var pendingQrModal by remember { mutableStateOf<PendingQrModalData?>(null) }
    var reauthError by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showStatusDialog by remember { mutableStateOf(false) }
    var showLinkChildrenDialog by remember { mutableStateOf(false) }
    var showPickParentDialog by remember { mutableStateOf(false) }
    var showFullScreenNote by remember { mutableStateOf(false) }

    suspend fun refreshEntryAndRelations() {
        val loaded = loadItem(itemId)
        item = loaded
        if (loaded != null) {
            linkedChildren = loadLinkedChildren(loaded.id)
            suggestedMatches = if (loaded.category == VaultCategory.PASSWORD) {
                findSuggestedBundleItems(loaded)
            } else {
                emptyList()
            }
            val emailForLookup = when (val p = loaded.payload) {
                is VaultSecretPayload.PasswordAccount -> p.email
                is VaultSecretPayload.PersonalInfo -> p.email
                else -> ""
            }
            relatedAccounts = if (emailForLookup.isNotBlank()) {
                findRelatedEmailAccounts(emailForLookup, loaded.id)
            } else {
                emptyList()
            }
        } else {
            linkedChildren = emptyList()
            suggestedMatches = emptyList()
            relatedAccounts = emptyList()
        }
    }

    // Ensure revealed secrets are hidden whenever leaving or re-locking
    DisposableEffect(itemId, unlockEpoch) {
        revealedFields.clear()
        showFullScreenNote = false
        onDispose {
            revealedFields.clear()
            showFullScreenNote = false
        }
    }

    LaunchedEffect(itemId, unlockEpoch, allItems) {
        refreshEntryAndRelations()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            refreshEntryAndRelations()
        }
    }

    fun executeWithReauth(
        promptSubtitle: String,
        confirmLabel: String,
        action: () -> Unit
    ) {
        val activity = context as? FragmentActivity
        if (biometricEnabled && biometricCapability == BiometricCapability.AVAILABLE && activity != null) {
            container.biometricManager.showBiometricPrompt(
                activity = activity,
                title = "Verify Identity",
                subtitle = promptSubtitle,
                negativeButtonText = "Use Master Password",
                onSuccess = { action() },
                onError = {
                    reauthError = null
                    pendingAuthAction = PendingDetailAuthAction(
                        title = "Verify Identity",
                        subtitle = promptSubtitle,
                        confirmLabel = confirmLabel,
                        onAuthorized = action
                    )
                }
            )
        } else {
            reauthError = null
            pendingAuthAction = PendingDetailAuthAction(
                title = "Verify Identity",
                subtitle = promptSubtitle,
                confirmLabel = confirmLabel,
                onAuthorized = action
            )
        }
    }

    fun requestReveal(fieldKey: String) {
        val currentlyRevealed = revealedFields[fieldKey] == true
        if (currentlyRevealed) {
            revealedFields[fieldKey] = false
            return
        }
        if (!requireReauthOnReveal) {
            revealedFields[fieldKey] = true
            return
        }
        executeWithReauth(
            promptSubtitle = "Authenticate to reveal protected secret",
            confirmLabel = "Reveal"
        ) {
            revealedFields[fieldKey] = true
        }
    }

    fun requestCopy(
        fieldKey: String?,
        isSecret: Boolean,
        label: String,
        value: String
    ) {
        val isAlreadyRevealed = fieldKey != null && revealedFields[fieldKey] == true
        if (!isSecret || !requireReauthOnReveal || isAlreadyRevealed) {
            onCopySecret(label, value)
            return
        }
        executeWithReauth(
            promptSubtitle = "Authenticate to copy hidden $label",
            confirmLabel = "Copy"
        ) {
            onCopySecret(label, value)
        }
    }

    fun requestEdit(loaded: DecryptedVaultItem) {
        val needsGate = requireReauthOnReveal ||
            loaded.category == VaultCategory.RECOVERY_CODES ||
            loaded.category == VaultCategory.SECURE_NOTE
        if (!needsGate) {
            onEdit(loaded.id)
            return
        }
        executeWithReauth(
            promptSubtitle = "Authenticate to edit ${loaded.title}",
            confirmLabel = "Edit"
        ) {
            onEdit(loaded.id)
        }
    }

    fun requestDuplicate(loaded: DecryptedVaultItem) {
        val needsGate = requireReauthOnReveal ||
            loaded.category == VaultCategory.RECOVERY_CODES ||
            loaded.category == VaultCategory.SECURE_NOTE
        if (!needsGate) {
            onDuplicate(loaded.id)
            return
        }
        executeWithReauth(
            promptSubtitle = "Authenticate to duplicate ${loaded.title} as a template",
            confirmLabel = "Duplicate"
        ) {
            onDuplicate(loaded.id)
        }
    }

    pendingAuthAction?.let { authAction ->
        MasterPasswordPromptDialog(
            title = authAction.title,
            subtitle = authAction.subtitle,
            confirmLabel = authAction.confirmLabel,
            errorMessage = reauthError,
            onDismiss = {
                pendingAuthAction = null
                reauthError = null
            },
            onConfirm = { entered ->
                scope.launch {
                    val lockoutMs = getRemainingLockoutMillis()
                    if (lockoutMs > 0L) {
                        val secs = ((lockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                        reauthError = "Too many failed attempts. Wait ${secs}s before retrying."
                        return@launch
                    }
                    if (verifyMasterPassword(entered)) {
                        pendingAuthAction = null
                        reauthError = null
                        authAction.onAuthorized()
                    } else {
                        val nextLockoutMs = getRemainingLockoutMillis()
                        reauthError = if (nextLockoutMs > 0L) {
                            val secs = ((nextLockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                            "Incorrect Master Password. Wait ${secs}s before retrying."
                        } else {
                            "Incorrect Master Password."
                        }
                    }
                }
            }
        )
    }

    pendingQrModal?.let { qr ->
        QrCodeDialog(
            title = qr.title,
            subtitle = qr.subtitle,
            payload = qr.payload,
            warningNote = qr.warningNote,
            onDismiss = { pendingQrModal = null }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Move Item to Trash?") },
            text = { Text("\"${item?.title.orEmpty()}\" will be moved to Trash. You can restore it or permanently delete it anytime from Trash.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(itemId)
                    },
                    modifier = Modifier.testTag("confirm_delete_item")
                ) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    item?.let { loaded ->
        if (showFolderDialog) {
            MoveToFolderDialog(
                title = "Move \"${loaded.title}\"",
                existingFolders = folders,
                currentFolder = loaded.folderName,
                initialBrowseFolder = loaded.folderName.takeIf { it.isNotBlank() }?.let(VaultFolderPath::parentOf),
                suggestedSubfolderName = loaded.subtitle.takeIf { it.contains('@') && !it.contains(' ') },
                allItems = allItems,
                onDismiss = { showFolderDialog = false },
                onSelectFolder = { nextFolder ->
                    showFolderDialog = false
                    val updatedPayload = if (loaded.payload is VaultSecretPayload.AuthenticatorAccount) {
                        loaded.payload.copy(folderName = nextFolder)
                    } else {
                        loaded.payload
                    }
                    item = loaded.copy(folderName = nextFolder, payload = updatedPayload)
                    onMoveItemToFolder(loaded.id, nextFolder)
                }
            )
        }

        if (showStatusDialog) {
            SetStatusDialog(
                title = "Account Status",
                currentStatus = AccountStatus.fromKey(loaded.accountStatus),
                onDismiss = { showStatusDialog = false },
                onSelectStatus = { nextStatus ->
                    showStatusDialog = false
                    item = loaded.copy(accountStatus = nextStatus.key)
                    onSetItemStatus(loaded.id, nextStatus)
                }
            )
        }

        if (showLinkChildrenDialog) {
            val childCandidates = remember(allItems, loaded.id, linkedChildren) {
                val alreadyLinked = linkedChildren.map { it.id }.toSet()
                allItems.filter { candidate ->
                    candidate.id != loaded.id &&
                        !alreadyLinked.contains(candidate.id) &&
                        candidate.category != VaultCategory.PASSWORD
                }
            }
            val suggestedSet = remember(suggestedMatches) { suggestedMatches.map { it.id }.toSet() }
            LinkItemsPickerDialog(
                title = "Link to ${loaded.title}",
                subtitle = "Attach existing 2FA keys, recovery codes, passkeys, cookies, or notes into this account bundle.",
                candidates = childCandidates,
                suggestedIds = suggestedSet,
                onDismiss = { showLinkChildrenDialog = false },
                onConfirm = { pickedIds, syncFolder ->
                    showLinkChildrenDialog = false
                    onLinkItemsToParent(pickedIds, loaded.id, syncFolder)
                    scope.launch { refreshEntryAndRelations() }
                }
            )
        }

        if (showPickParentDialog) {
            val parentCandidates = remember(allItems, loaded.id) {
                allItems.filter { it.id != loaded.id && it.category == VaultCategory.PASSWORD }
                    .ifEmpty { allItems.filter { it.id != loaded.id } }
            }
            val matchHints = remember(loaded) {
                buildList {
                    add(loaded.title)
                    add(loaded.subtitle)
                    if (loaded.folderName.isNotBlank()) add(loaded.folderName)
                    when (val p = loaded.payload) {
                        is VaultSecretPayload.AuthenticatorAccount -> {
                            add(p.issuer)
                            add(p.accountName)
                            if (p.folderName.isNotBlank()) add(p.folderName)
                        }
                        is VaultSecretPayload.RecoveryCodes -> add(p.serviceName)
                        is VaultSecretPayload.CookieSession -> {
                            add(p.serviceName)
                            add(p.accountLabel)
                        }
                        is VaultSecretPayload.PasskeyCredential -> {
                            add(p.relyingPartyName)
                            add(p.userName)
                        }
                        is VaultSecretPayload.ApiKeyToken -> add(p.serviceName)
                        is VaultSecretPayload.SoftwareLicense -> {
                            add(p.productName)
                            add(p.registeredEmail)
                        }
                        is VaultSecretPayload.PersonalInfo -> add(p.email)
                        else -> Unit
                    }
                }.filter { it.isNotBlank() }
            }
            PickParentAccountDialog(
                title = "Link \"${loaded.title}\" to Account",
                parentCandidates = parentCandidates,
                currentParentId = loaded.linkedParentId,
                matchHints = matchHints,
                onDismiss = { showPickParentDialog = false },
                onSelectParent = { parentId, syncFolder ->
                    showPickParentDialog = false
                    item = loaded.copy(linkedParentId = parentId)
                    onLinkItemsToParent(setOf(loaded.id), parentId, syncFolder)
                    scope.launch { refreshEntryAndRelations() }
                }
            )
        }

        if (showFullScreenNote && loaded.payload is VaultSecretPayload.SecureNote && revealedFields["note_content"] == true) {
            FullScreenNoteDialog(
                title = loaded.title,
                content = loaded.payload.content,
                onCopy = { requestCopy("note_content", true, "Secure Note", loaded.payload.content) },
                onDismiss = { showFullScreenNote = false }
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item?.category?.shortLabel ?: "Secret") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    item?.let { loaded ->
                        IconButton(onClick = {
                            val nextFav = !loaded.isFavorite
                            item = loaded.copy(isFavorite = nextFav)
                            onToggleFavorite(loaded.id, nextFav)
                        }) {
                            Icon(
                                imageVector = if (loaded.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = stringResource(R.string.action_favorite),
                                tint = if (loaded.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { requestEdit(loaded) },
                            modifier = Modifier.testTag("detail_edit_button")
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit")
                        }
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("detail_delete_button")
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete")
                        }
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.testTag("detail_more_button")
                        ) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Move to Folder") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showFolderDialog = true
                                },
                                modifier = Modifier.testTag("detail_menu_move_folder")
                            )
                            if (loaded.category != VaultCategory.PASSWORD) {
                                DropdownMenuItem(
                                    text = { Text("Link to Account") },
                                    leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showPickParentDialog = true
                                    },
                                    modifier = Modifier.testTag("detail_menu_link_account")
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Attach 2FA / Recovery / Cookie") },
                                    leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showLinkChildrenDialog = true
                                    },
                                    modifier = Modifier.testTag("detail_menu_attach_items")
                                )
                            }
                            if (loaded.category != VaultCategory.PASSKEY) {
                                DropdownMenuItem(
                                    text = { Text("Duplicate as Template") },
                                    leadingIcon = { Icon(Icons.Outlined.LibraryAdd, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        requestDuplicate(loaded)
                                    },
                                    modifier = Modifier.testTag("detail_duplicate_button")
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        val loaded = item
        if (loaded == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Loading encrypted entry...", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = loaded.category.icon(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(loaded.title, style = MaterialTheme.typography.headlineSmall)
                }

                val parentSummary = remember(allItems, loaded.linkedParentId) {
                    loaded.linkedParentId?.let { pid -> allItems.firstOrNull { it.id == pid } }
                }
                ItemOrganizationChipsBar(
                    folderName = loaded.folderName,
                    status = AccountStatus.fromKey(loaded.accountStatus),
                    parentSummary = parentSummary,
                    showParentAction = loaded.category != VaultCategory.PASSWORD,
                    onChangeFolderClick = { showFolderDialog = true },
                    onChangeStatusClick = { showStatusDialog = true },
                    onParentClick = { parentSummary?.let { onOpenItem(it.id) } },
                    onLinkToParentClick = { showPickParentDialog = true }
                )

                when (val p = loaded.payload) {
                    is VaultSecretPayload.PasswordAccount -> {
                        SecretFieldRow("Username", p.username, false, true, {}, { requestCopy(null, false, "Username", p.username) })
                        SecretFieldRow("Email", p.email, false, true, {}, { requestCopy(null, false, "Email", p.email) })
                        SecretFieldRow(
                            label = "Password",
                            value = p.password,
                            isSecret = true,
                            isRevealed = revealedFields["password"] == true,
                            onToggleReveal = { requestReveal("password") },
                            onCopy = { requestCopy("password", true, "Password", p.password) }
                        )
                        SecretFieldRow("Website URL", p.websiteUrl, false, true, {}, { requestCopy(null, false, "URL", p.websiteUrl) })
                        if (normalizeHttpUrl(p.websiteUrl) != null) {
                            FilledTonalButton(
                                onClick = {
                                    onBeginExternalFlow()
                                    openWebsiteSafely(context, p.websiteUrl, onShowMessage)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_open_website_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Open & Login")
                            }
                        }
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, { requestCopy(null, false, "Category", p.categoryLabel) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                        PasswordHistoryDetailCard(
                            history = p.passwordHistory,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = { key, lbl, valStr -> requestCopy(key, true, lbl, valStr) },
                            onRestorePassword = { historicalPw ->
                                val performRestore: () -> Unit = {
                                    onRestoreHistoricalPassword(loaded.id, historicalPw) {
                                        scope.launch {
                                            item = loadItem(itemId)
                                        }
                                    }
                                }
                                if (requireReauthOnReveal) {
                                    executeWithReauth(
                                        promptSubtitle = "Authenticate to restore this previous password",
                                        confirmLabel = "Restore",
                                        action = performRestore
                                    )
                                } else {
                                    performRestore()
                                }
                            }
                        )
                    }

                    is VaultSecretPayload.AuthenticatorAccount -> {
                        val period = p.periodSeconds.coerceAtLeast(15)
                        var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
                        LaunchedEffect(p.secretBase32, period) {
                            while (true) {
                                nowSeconds = System.currentTimeMillis() / 1000L
                                delay(1000L)
                            }
                        }
                        val remaining = period - (nowSeconds % period).toInt()
                        val progress = remaining.toFloat() / period.toFloat()
                        val liveCode = remember(p.secretBase32, nowSeconds / period, p.algorithm, p.digits) {
                            runCatching {
                                TotpEngine.generateCode(
                                    secretBase32 = p.secretBase32,
                                    timeMillis = nowSeconds * 1000L,
                                    periodSeconds = period,
                                    digits = p.digits,
                                    algorithm = p.algorithm
                                ).code
                            }.getOrDefault("------")
                        }
                        val formattedLiveCode = if (liveCode.length == 6) "${liveCode.substring(0, 3)} ${liveCode.substring(3)}" else liveCode
                        VaultCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "Live 2FA Code",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = formattedLiveCode,
                                        style = MonoSecretStyle.copy(
                                            fontSize = MaterialTheme.typography.headlineLarge.fontSize,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { requestCopy(null, false, "2FA Code", liveCode) },
                                    modifier = Modifier.testTag("detail_copy_live_2fa_button")
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy")
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Refreshes in ${remaining}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        SecretFieldRow("Issuer", p.issuer, false, true, {}, { requestCopy(null, false, "Issuer", p.issuer) })
                        SecretFieldRow("Account", p.accountName, false, true, {}, { requestCopy(null, false, "Account", p.accountName) })
                        if (p.folderName.isNotBlank()) {
                            SecretFieldRow("Folder", VaultFolderPath.displayBreadcrumb(p.folderName), false, true, {}, {})
                        }
                        SecretFieldRow(
                            label = "Secret Key",
                            value = p.secretBase32,
                            isSecret = true,
                            isRevealed = revealedFields["totp_secret"] == true,
                            onToggleReveal = { requestReveal("totp_secret") },
                            onCopy = { requestCopy("totp_secret", true, "TOTP Secret", p.secretBase32) }
                        )
                        SecretFieldRow(
                            label = "TOTP Configuration",
                            value = "${p.algorithm.name} • ${p.digits} digits • ${p.periodSeconds}s",
                            isSecret = false,
                            isRevealed = true,
                            onToggleReveal = {},
                            onCopy = {}
                        )
                        FilledTonalButton(
                            onClick = {
                                val showQr = {
                                    pendingQrModal = PendingQrModalData(
                                        title = "Export 2FA QR Code",
                                        subtitle = "Scan with another authenticator app to transfer ${p.issuer.ifBlank { p.accountName }}",
                                        payload = QrCodePayloadFormatter.formatOtpAuthUri(p),
                                        warningNote = "Warning: Anyone who scans this QR code receives your 2FA secret key."
                                    )
                                }
                                if (requireReauthOnReveal) {
                                    executeWithReauth(
                                        promptSubtitle = "Authenticate to show your 2FA export QR code",
                                        confirmLabel = "Show QR",
                                        action = showQr
                                    )
                                } else {
                                    showQr()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_export_2fa_qr_button")
                        ) {
                            Icon(Icons.Outlined.QrCode2, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Export 2FA QR Code")
                        }
                    }

                    is VaultSecretPayload.PasskeyCredential -> {
                        SecretFieldRow("Relying Party ID", p.relyingPartyId, false, true, {}, { requestCopy(null, false, "Domain", p.relyingPartyId) })
                        SecretFieldRow("Display Name", p.relyingPartyName, false, true, {}, {})
                        SecretFieldRow("Username", p.userName, false, true, {}, { requestCopy(null, false, "Username", p.userName) })
                        SecretFieldRow("User Display Name", p.userDisplayName, false, true, {}, {})
                        SecretFieldRow("Origin", p.origin, false, true, {}, { requestCopy(null, false, "Origin", p.origin) })
                        SecretFieldRow("Caller App", p.packageName, false, true, {}, {})
                        SecretFieldRow("Signature Counter", p.signCount.toString(), false, true, {}, {})
                        SecretFieldRow(
                            label = "Credential ID",
                            value = p.credentialIdBase64,
                            isSecret = true,
                            isRevealed = revealedFields["passkey_cred_id"] == true,
                            onToggleReveal = { requestReveal("passkey_cred_id") },
                            onCopy = { requestCopy("passkey_cred_id", true, "Credential ID", p.credentialIdBase64) }
                        )
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.BankCard -> {
                        SecretFieldRow("Cardholder Name", p.cardholderName, false, true, {}, { requestCopy(null, false, "Cardholder", p.cardholderName) })
                        SecretFieldRow(
                            label = "Card Number",
                            value = p.cardNumber,
                            isSecret = true,
                            isRevealed = revealedFields["card_number"] == true,
                            onToggleReveal = { requestReveal("card_number") },
                            onCopy = { requestCopy("card_number", true, "Card Number", p.cardNumber) }
                        )
                        val expiry = listOf(p.expiryMonth.trim(), p.expiryYear.trim()).filter { it.isNotEmpty() }.joinToString("/")
                        SecretFieldRow("Expiry Date", expiry, false, true, {}, { requestCopy(null, false, "Expiry", expiry) })
                        SecretFieldRow(
                            label = "CVV / Security Code",
                            value = p.cvv,
                            isSecret = true,
                            isRevealed = revealedFields["card_cvv"] == true,
                            onToggleReveal = { requestReveal("card_cvv") },
                            onCopy = { requestCopy("card_cvv", true, "CVV", p.cvv) }
                        )
                        SecretFieldRow(
                            label = "PIN",
                            value = p.pin,
                            isSecret = true,
                            isRevealed = revealedFields["card_pin"] == true,
                            onToggleReveal = { requestReveal("card_pin") },
                            onCopy = { requestCopy("card_pin", true, "PIN", p.pin) }
                        )
                        SecretFieldRow("Billing ZIP / Postal Code", p.billingZip, false, true, {}, { requestCopy(null, false, "Billing ZIP", p.billingZip) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }

                    is VaultSecretPayload.CryptoWallet -> {
                        SecretFieldRow("Network / Chain", p.network, false, true, {}, { requestCopy(null, false, "Network", p.network) })
                        SecretFieldRow("Public Address", p.publicAddress, false, true, {}, { requestCopy(null, false, "Public Address", p.publicAddress) })
                        SecretFieldRow(
                            label = "Recovery Seed Phrase",
                            value = p.seedPhrase,
                            isSecret = true,
                            isRevealed = revealedFields["crypto_seed"] == true,
                            onToggleReveal = { requestReveal("crypto_seed") },
                            onCopy = { requestCopy("crypto_seed", true, "Seed Phrase", p.seedPhrase) }
                        )
                        SecretFieldRow(
                            label = "Private Key",
                            value = p.privateKey,
                            isSecret = true,
                            isRevealed = revealedFields["crypto_priv"] == true,
                            onToggleReveal = { requestReveal("crypto_priv") },
                            onCopy = { requestCopy("crypto_priv", true, "Private Key", p.privateKey) }
                        )
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }

                    is VaultSecretPayload.SoftwareLicense -> {
                        SecretFieldRow(
                            label = "License Key",
                            value = p.licenseKey,
                            isSecret = true,
                            isRevealed = revealedFields["license_key"] == true,
                            onToggleReveal = { requestReveal("license_key") },
                            onCopy = { requestCopy("license_key", true, "License Key", p.licenseKey) }
                        )
                        SecretFieldRow("Registered Email", p.registeredEmail, false, true, {}, { requestCopy(null, false, "Email", p.registeredEmail) })
                        SecretFieldRow("Edition / Plan", p.edition, false, true, {}, { requestCopy(null, false, "Edition", p.edition) })
                        SecretFieldRow("Expiration / Renewal", p.expiryDate, false, true, {}, { requestCopy(null, false, "Expiry", p.expiryDate) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }

                    is VaultSecretPayload.RecoveryCodes -> {
                        val revealed = revealedFields["recovery_codes"] == true
                        VaultCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Recovery Codes", style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { requestReveal("recovery_codes") }) {
                                    Text(if (revealed) "Hide Codes" else "Reveal Codes")
                                }
                            }
                            p.codes.forEachIndexed { index, entry ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Checkbox(
                                            checked = entry.used,
                                            onCheckedChange = {
                                                val updated = p.codes.mapIndexed { idx, rec ->
                                                    if (idx == index) rec.copy(used = !rec.used) else rec
                                                }
                                                item = loaded.copy(payload = p.copy(codes = updated))
                                                onToggleRecoveryCodeUsed(loaded.id, index)
                                            }
                                        )
                                        Text(
                                            text = if (revealed) entry.code else "••••-••••",
                                            style = MonoSecretStyle.copy(
                                                textDecoration = if (entry.used) TextDecoration.LineThrough else TextDecoration.None
                                            ),
                                            color = if (entry.used) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (revealed) {
                                        TextButton(onClick = {
                                            requestCopy("recovery_codes", true, "Recovery Code", entry.code)
                                        }) {
                                            Text("Copy")
                                        }
                                    }
                                }
                            }
                        }
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.ApiKeyToken -> {
                        SecretFieldRow(
                            label = "API Key",
                            value = p.apiKey,
                            isSecret = true,
                            isRevealed = revealedFields["api_key"] == true,
                            onToggleReveal = { requestReveal("api_key") },
                            onCopy = { requestCopy("api_key", true, "API Key", p.apiKey) }
                        )
                        SecretFieldRow(
                            label = "Access Token",
                            value = p.accessToken,
                            isSecret = true,
                            isRevealed = revealedFields["access_token"] == true,
                            onToggleReveal = { requestReveal("access_token") },
                            onCopy = { requestCopy("access_token", true, "Access Token", p.accessToken) }
                        )
                        SecretFieldRow(
                            label = "Secret",
                            value = p.secret,
                            isSecret = true,
                            isRevealed = revealedFields["secret"] == true,
                            onToggleReveal = { requestReveal("secret") },
                            onCopy = { requestCopy("secret", true, "Secret", p.secret) }
                        )
                        SecretFieldRow("Endpoint / URL", p.endpointUrl, false, true, {}, { requestCopy(null, false, "Endpoint", p.endpointUrl) })
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, { requestCopy(null, false, "Category", p.categoryLabel) })
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }

                    is VaultSecretPayload.SecureNote -> {
                        SecretFieldRow("Category", p.categoryLabel, false, true, {}, {})
                        FullSecureNoteCard(
                            title = loaded.title,
                            content = p.content,
                            isRevealed = revealedFields["note_content"] == true,
                            onToggleReveal = {
                                if (revealedFields["note_content"] == true) {
                                    showFullScreenNote = false
                                }
                                requestReveal("note_content")
                            },
                            onCopy = { requestCopy("note_content", true, "Secure Note", p.content) },
                            onOpenFullScreen = { showFullScreenNote = true }
                        )
                    }

                    is VaultSecretPayload.WifiNetwork -> {
                        SecretFieldRow("Network Name (SSID)", p.networkName, false, true, {}, { requestCopy(null, false, "SSID", p.networkName) })
                        SecretFieldRow(
                            label = "Wi-Fi Password",
                            value = p.password,
                            isSecret = true,
                            isRevealed = revealedFields["wifi_pass"] == true,
                            onToggleReveal = { requestReveal("wifi_pass") },
                            onCopy = { requestCopy("wifi_pass", true, "Wi-Fi Password", p.password) }
                        )
                        SecretFieldRow("Security Type", p.securityType, false, true, {}, {})
                        FilledTonalButton(
                            onClick = {
                                val showQr = {
                                    pendingQrModal = PendingQrModalData(
                                        title = "Wi-Fi Network QR Code",
                                        subtitle = "Scan with any phone camera to join \"${p.networkName}\"",
                                        payload = QrCodePayloadFormatter.formatWifiQrPayload(p),
                                        warningNote = "Warning: Anyone who scans this QR code can view your Wi-Fi password."
                                    )
                                }
                                if (requireReauthOnReveal) {
                                    executeWithReauth(
                                        promptSubtitle = "Authenticate to show Wi-Fi sharing QR code",
                                        confirmLabel = "Show QR",
                                        action = showQr
                                    )
                                } else {
                                    showQr()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_wifi_qr_button")
                        ) {
                            Icon(Icons.Outlined.QrCode2, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Show Wi-Fi QR Code")
                        }
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                    }

                    is VaultSecretPayload.PersonalInfo -> {
                        SecretFieldRow("Full Name", p.fullName, false, true, {}, { requestCopy(null, false, "Name", p.fullName) })
                        SecretFieldRow("Email", p.email, false, true, {}, { requestCopy(null, false, "Email", p.email) })
                        SecretFieldRow(
                            label = "Phone",
                            value = p.phone,
                            isSecret = true,
                            isRevealed = revealedFields["phone"] == true,
                            onToggleReveal = { requestReveal("phone") },
                            onCopy = { requestCopy("phone", true, "Phone", p.phone) }
                        )
                        SecretFieldRow(
                            label = "Address",
                            value = p.address,
                            isSecret = true,
                            isRevealed = revealedFields["address"] == true,
                            onToggleReveal = { requestReveal("address") },
                            onCopy = { requestCopy("address", true, "Address", p.address) }
                        )
                        SecretFieldRow(
                            label = "Additional Info",
                            value = p.additionalInfo,
                            isSecret = true,
                            isRevealed = revealedFields["extra"] == true,
                            onToggleReveal = { requestReveal("extra") },
                            onCopy = { requestCopy("extra", true, "Info", p.additionalInfo) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }

                    is VaultSecretPayload.CookieSession -> {
                        val parsedCookies = remember(p.cookiesData) { CookieParserHelper.parse(p.cookiesData) }
                        SecretFieldRow("Account Label", p.accountLabel, false, true, {}, { requestCopy(null, false, "Account Label", p.accountLabel) })
                        SecretFieldRow("Website URL", p.websiteUrl, false, true, {}, { requestCopy(null, false, "URL", p.websiteUrl) })
                        if (normalizeHttpUrl(p.websiteUrl) != null) {
                            FilledTonalButton(
                                onClick = {
                                    onBeginExternalFlow()
                                    openWebsiteSafely(context, p.websiteUrl, onShowMessage)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_open_cookie_website_button")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Open Website")
                            }
                        }
                        VaultCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Session Summary", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(6.dp))
                            val effectiveFormat = p.formatLabel.ifBlank { parsedCookies.formatLabel }
                            val countText = if (parsedCookies.cookieCount > 0) "${parsedCookies.cookieCount} cookie(s)" else "Raw payload"
                            Text(
                                text = "$effectiveFormat • $countText",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val displayExpiry = p.expiresAt.ifBlank { parsedCookies.earliestExpiryIso }
                            if (displayExpiry.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Earliest Expiration: $displayExpiry",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (parsedCookies.cookieNamesPreview.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Cookie Keys: ${parsedCookies.cookieNamesPreview.joinToString(", ")}" +
                                        if (parsedCookies.cookieCount > parsedCookies.cookieNamesPreview.size) ", …" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        SecretFieldRow(
                            label = "Raw Cookies Payload",
                            value = p.cookiesData,
                            isSecret = true,
                            isRevealed = revealedFields["cookies_raw"] == true,
                            onToggleReveal = { requestReveal("cookies_raw") },
                            onCopy = { requestCopy("cookies_raw", true, "Cookies Payload", p.cookiesData) }
                        )
                        if (parsedCookies.headerString.isNotBlank()) {
                            FilledTonalButton(
                                onClick = {
                                    requestCopy("cookies_raw", true, "HTTP Cookie Header", parsedCookies.headerString)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_copy_cookie_header_button")
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Copy as HTTP Cookie Header")
                            }
                        }
                        SecretFieldRow(
                            label = "Notes",
                            value = p.notes,
                            isSecret = true,
                            isRevealed = revealedFields["notes"] == true,
                            onToggleReveal = { requestReveal("notes") },
                            onCopy = { requestCopy("notes", true, "Notes", p.notes) }
                        )
                        CustomFieldsDetailSection(
                            customFields = p.customFields,
                            revealedFields = revealedFields,
                            onToggleReveal = ::requestReveal,
                            onCopy = ::requestCopy
                        )
                    }
                }

                if (loaded.category == VaultCategory.PASSWORD || linkedChildren.isNotEmpty() || suggestedMatches.isNotEmpty()) {
                    LinkedAccountBundleCard(
                        linkedChildren = linkedChildren,
                        suggestedMatches = suggestedMatches,
                        revealedFields = revealedFields,
                        onToggleReveal = ::requestReveal,
                        onCopySecret = ::requestCopy,
                        onOpenItem = onOpenItem,
                        onUnlinkChild = { childId ->
                            onLinkItemsToParent(setOf(childId), null, false)
                            scope.launch { refreshEntryAndRelations() }
                        },
                        onLinkSuggested = { ids ->
                            onLinkItemsToParent(ids, loaded.id, true)
                            scope.launch { refreshEntryAndRelations() }
                        },
                        onOpenLinkPicker = { showLinkChildrenDialog = true }
                    )
                }

                val lookupEmail = when (val p = loaded.payload) {
                    is VaultSecretPayload.PasswordAccount -> p.email
                    is VaultSecretPayload.PersonalInfo -> p.email
                    else -> ""
                }
                if (relatedAccounts.isNotEmpty() && lookupEmail.isNotBlank()) {
                    RelatedEmailAccountsCard(
                        email = lookupEmail,
                        relatedAccounts = relatedAccounts,
                        onOpenAccount = onOpenItem
                    )
                }

                Spacer(Modifier.height(4.dp))
                val dateFmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                Text(
                    text = "Created ${dateFmt.format(Date(loaded.createdAt))} • Updated ${dateFmt.format(Date(loaded.updatedAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.screenshot_protection_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
