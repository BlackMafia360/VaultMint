package com.example.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.CsvImportDestination
import com.example.SecurityRecommendationTarget
import com.example.VaultMintContainer
import com.example.VaultViewModel
import com.example.core.biometric.BiometricCapability
import com.example.core.security.VaultLockState
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import com.example.features.audit.SecurityAuditScreen
import com.example.features.authenticator.AuthenticatorScreen
import com.example.features.authenticator.QrScannerScreen
import com.example.features.authenticator.TotpEngine
import com.example.features.autofill.LinkedAutofillScreen
import com.example.features.dashboard.HomeDashboardScreen
import com.example.features.generator.PasswordGeneratorScreen
import com.example.features.lock.OnboardingSetupScreen
import com.example.features.lock.VaultLockScreen
import com.example.features.settings.SettingsScreen
import com.example.features.vault.CookieParserHelper
import com.example.features.vault.QuickCopyTarget
import com.example.features.vault.TrashScreen
import com.example.features.vault.VaultFolderPath
import com.example.features.vault.VaultItemDetailScreen
import com.example.features.vault.VaultItemEditorScreen
import com.example.features.vault.VaultListScreen
import com.example.ui.components.FlagSecureEffect
import com.example.ui.components.MasterPasswordPromptDialog
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object HomeRoute

@Serializable
object VaultRoute

@Serializable
object AuthenticatorRoute

@Serializable
object SettingsRoute

@Serializable
data class ItemDetailRoute(val itemId: String)

@Serializable
data class ItemEditorRoute(
    val itemId: String? = null,
    val initialCategoryName: String = VaultCategory.PASSWORD.name,
    val preAuthenticated: Boolean = false,
    val duplicateFromItemId: String? = null,
    val initialFolderName: String = ""
)

@Serializable
object PasswordGeneratorRoute

@Serializable
object QrScannerRoute

@Serializable
object TrashRoute

@Serializable
object LinkedAutofillRoute

@Serializable
object SecurityAuditRoute

private data class TopLevelTab<T : Any>(
    val route: T,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_LEVEL_TABS = listOf(
    TopLevelTab(HomeRoute, "Home", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    TopLevelTab(VaultRoute, "Vault", Icons.Filled.Lock, Icons.Outlined.Lock, "nav_vault"),
    TopLevelTab(AuthenticatorRoute, "Authenticator", Icons.Filled.VerifiedUser, Icons.Outlined.VerifiedUser, "nav_authenticator"),
    TopLevelTab(SettingsRoute, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
fun VaultMintAppRoot(
    container: VaultMintContainer,
    viewModel: VaultViewModel
) {
    val lockState by viewModel.lockState.collectAsStateWithLifecycle()
    val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
    val authError by viewModel.authError.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val requiresPostReboot by viewModel.requiresPostRebootMasterPassword.collectAsStateWithLifecycle()
    val biometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()
    val pendingRestore by viewModel.pendingRestore.collectAsStateWithLifecycle()
    val driveHistory by viewModel.driveHistory.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    when (lockState) {
        VaultLockState.UNINITIALIZED -> {
            OnboardingSetupScreen(
                isBusy = isBusy,
                errorMessage = authError,
                screenshotProtectionEnabled = securityPrefs.screenshotProtectionEnabled,
                pendingRestore = pendingRestore,
                driveHistory = driveHistory,
                statusMessage = statusMessage,
                onClearStatusMessage = viewModel::clearStatusMessage,
                onCreateVault = viewModel::createVault,
                onPrepareRestoreFromUri = viewModel::prepareRestoreFromUri,
                onRestoreLatestDriveBackup = { activity, onNeedsConsent ->
                    viewModel.restoreLatestDriveBackup(
                        activity = activity,
                        onNeedsConsent = onNeedsConsent,
                        connectDriveAccount = true
                    )
                },
                onDriveConsentResult = viewModel::handleOnboardingDriveConsentResult,
                onDownloadDriveSnapshot = viewModel::downloadDriveBackupForRestore,
                onDecryptPendingRestore = viewModel::decryptPendingRestoreForOnboarding,
                onConfirmOnboardingRestore = viewModel::confirmOnboardingRestore,
                onCancelPendingRestore = viewModel::cancelPendingRestore
            )
        }

        VaultLockState.LOCKED -> {
            VaultLockScreen(
                container = container,
                biometricEnabled = securityPrefs.biometricEnabled,
                biometricCapability = biometricCapability,
                requiresPostRebootMasterPassword = requiresPostReboot,
                isBusy = isBusy,
                errorMessage = authError,
                screenshotProtectionEnabled = securityPrefs.screenshotProtectionEnabled,
                quickPinEnabled = securityPrefs.quickPinEnabled,
                onUnlockMasterPassword = viewModel::unlockWithMasterPassword,
                onUnlockQuickPin = viewModel::unlockWithQuickPin,
                onLoadBiometricCryptoObject = viewModel::getBiometricUnlockCryptoObject,
                onBiometricAuthenticated = viewModel::unlockWithBiometricCipher
            )
        }

        VaultLockState.UNLOCKED -> {
            UnlockedVaultShell(container = container, viewModel = viewModel)
        }
    }
}

@Composable
private fun UnlockedVaultShell(
    container: VaultMintContainer,
    viewModel: VaultViewModel
) {
    val shellSecurityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
    val shellBiometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()
    FlagSecureEffect(shellSecurityPrefs.screenshotProtectionEnabled)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    var pendingQuickCopyAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var quickCopyAuthError by remember { mutableStateOf<String?>(null) }
    var fabAddChoiceFolder by remember { mutableStateOf<String?>(null) }
    var fabCreateEmailInFolder by remember { mutableStateOf<String?>(null) }
    var fabNewEmailInput by remember { mutableStateOf("") }

    fabAddChoiceFolder?.let { parentFolder ->
        val folderTitle = VaultFolderPath.displayName(parentFolder)
        AlertDialog(
            onDismissRequest = { fabAddChoiceFolder = null },
            icon = { Icon(Icons.Outlined.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Add in $folderTitle") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = {
                            fabAddChoiceFolder = null
                            fabNewEmailInput = ""
                            fabCreateEmailInFolder = parentFolder
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("fab_choice_new_email_folder")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Outlined.CreateNewFolder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Column {
                                Text(
                                    "New Email Folder",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "Keep one account's password, 2FA & recovery together",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = {
                            fabAddChoiceFolder = null
                            val defaultCat = viewModel.defaultAddCategory()
                            navController.navigate(
                                ItemEditorRoute(
                                    initialCategoryName = defaultCat.name,
                                    initialFolderName = parentFolder
                                )
                            )
                        },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("fab_choice_new_item")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null)
                            Column {
                                Text(
                                    "New Password / 2FA / Recovery",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    "Add an entry directly in $folderTitle",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { fabAddChoiceFolder = null }) { Text("Cancel") }
            }
        )
    }

    fabCreateEmailInFolder?.let { parentFolder ->
        val folderTitle = VaultFolderPath.displayName(parentFolder)
        AlertDialog(
            onDismissRequest = { fabCreateEmailInFolder = null },
            icon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Add Email in $folderTitle") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Example: me@gmail.com — opens immediately so you can add Password, 2FA, and Recovery codes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = fabNewEmailInput,
                        onValueChange = { fabNewEmailInput = it },
                        label = { Text("Email address") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fab_new_email_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = fabNewEmailInput.trim()
                        if (trimmed.isNotEmpty()) {
                            val fullPath = VaultFolderPath.join(parentFolder, trimmed)
                            viewModel.createVaultFolder(fullPath)
                            viewModel.setSelectedFolder(fullPath)
                        }
                        fabCreateEmailInFolder = null
                        fabNewEmailInput = ""
                    },
                    enabled = fabNewEmailInput.isNotBlank(),
                    modifier = Modifier.testTag("fab_new_email_confirm")
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { fabCreateEmailInFolder = null }) { Text("Cancel") }
            }
        )
    }

    pendingQuickCopyAction?.let { (label, onAuthorized) ->
        MasterPasswordPromptDialog(
            title = "Verify Identity",
            subtitle = "Authenticate to copy $label",
            confirmLabel = "Copy",
            errorMessage = quickCopyAuthError,
            onDismiss = {
                pendingQuickCopyAction = null
                quickCopyAuthError = null
            },
            onConfirm = { entered ->
                scope.launch {
                    val lockoutMs = viewModel.getRemainingUnlockLockoutMillis()
                    if (lockoutMs > 0L) {
                        val secs = ((lockoutMs + 999L) / 1000L).coerceAtLeast(1L)
                        quickCopyAuthError = "Too many failed attempts. Wait ${secs}s before retrying."
                        return@launch
                    }
                    if (viewModel.verifyMasterPassword(entered)) {
                        pendingQuickCopyAction = null
                        quickCopyAuthError = null
                        onAuthorized()
                    } else {
                        val nextLockoutMs = viewModel.getRemainingUnlockLockoutMillis()
                        quickCopyAuthError = if (nextLockoutMs > 0L) {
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

    fun executeSecretQuickCopy(label: String, action: () -> Unit) {
        if (!shellSecurityPrefs.requireReauthOnReveal) {
            action()
            return
        }
        val activity = context as? FragmentActivity
        if (shellSecurityPrefs.biometricEnabled && shellBiometricCapability == BiometricCapability.AVAILABLE && activity != null) {
            container.biometricManager.showBiometricPrompt(
                activity = activity,
                title = "Verify Identity",
                subtitle = "Authenticate to copy $label",
                negativeButtonText = "Use Master Password",
                onSuccess = { action() },
                onError = {
                    quickCopyAuthError = null
                    pendingQuickCopyAction = label to action
                }
            )
        } else {
            quickCopyAuthError = null
            pendingQuickCopyAction = label to action
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }

    fun navigateTopLevel(route: Any) {
        viewModel.recordActivity()
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val csvImportDestinationHint by viewModel.csvImportDestinationHint.collectAsStateWithLifecycle()
    LaunchedEffect(statusMessage, csvImportDestinationHint) {
        statusMessage?.let { msg ->
            val destHint = csvImportDestinationHint
            val actionLabel = when (destHint) {
                CsvImportDestination.VAULT -> "Open Vault"
                CsvImportDestination.AUTHENTICATOR -> "Open 2FA"
                null -> null
            }
            val result = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            viewModel.clearStatusMessage()
            if (result == SnackbarResult.ActionPerformed && destHint != null) {
                when (destHint) {
                    CsvImportDestination.VAULT -> navigateTopLevel(VaultRoute)
                    CsvImportDestination.AUTHENTICATOR -> navigateTopLevel(AuthenticatorRoute)
                }
            }
        }
    }

    val isTopLevel = currentDestination?.let { dest ->
        dest.hasRoute<HomeRoute>() ||
            dest.hasRoute<VaultRoute>() ||
            dest.hasRoute<AuthenticatorRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: true

    val showFab = currentDestination?.let { dest ->
        dest.hasRoute<HomeRoute>() || dest.hasRoute<VaultRoute>()
    } ?: false

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (showFab) {
                    FloatingActionButton(
                        onClick = {
                            val defaultCat = viewModel.defaultAddCategory()
                            val activeFolder = if (currentDestination?.hasRoute<VaultRoute>() == true) {
                                viewModel.selectedFolder.value
                                    ?.takeIf { it != com.example.UNFILED_FOLDER_KEY }
                                    .orEmpty()
                            } else {
                                ""
                            }
                            if (activeFolder.isNotBlank() && VaultFolderPath.segments(activeFolder).size == 1) {
                                fabAddChoiceFolder = activeFolder
                            } else {
                                navController.navigate(
                                    ItemEditorRoute(
                                        initialCategoryName = defaultCat.name,
                                        initialFolderName = activeFolder
                                    )
                                )
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_add_vault_item")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add Vault Item")
                    }
                }
            },
            bottomBar = {
                if (!useRail && isTopLevel) {
                    NavigationBar {
                        TOP_LEVEL_TABS.forEach { tab ->
                            val selected = currentDestination?.hierarchy?.any {
                                it.hasRoute(tab.route::class)
                            } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail && isTopLevel) {
                    NavigationRail {
                        TOP_LEVEL_TABS.forEach { tab ->
                            val selected = currentDestination?.hierarchy?.any {
                                it.hasRoute(tab.route::class)
                            } == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<HomeRoute> {
                        val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
                        val favorites by viewModel.favoriteSummaries.collectAsStateWithLifecycle()
                        val recentItems by viewModel.recentSummaries.collectAsStateWithLifecycle()
                        val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
                        val backupStatus by viewModel.backupStatus.collectAsStateWithLifecycle()
                        val securityScore by viewModel.securityScore.collectAsStateWithLifecycle()

                        HomeDashboardScreen(
                            metrics = metrics,
                            favorites = favorites,
                            recentItems = recentItems,
                            securityPrefs = securityPrefs,
                            backupStatus = backupStatus,
                            securityScore = securityScore,
                            onLockVault = viewModel::lockVault,
                            onAddItem = { navController.navigate(ItemEditorRoute()) },
                            onOpenGenerator = { navController.navigate(PasswordGeneratorRoute) },
                            onOpenQrScanner = { navController.navigate(QrScannerRoute) },
                            onOpenBackupSettings = { navigateTopLevel(SettingsRoute) },
                            onOpenSecurityAudit = { navController.navigate(SecurityAuditRoute) },
                            onRecommendationClick = { target ->
                                when (target) {
                                    SecurityRecommendationTarget.SETTINGS -> navigateTopLevel(SettingsRoute)
                                    SecurityRecommendationTarget.VAULT_HEALTH -> {
                                        viewModel.setSelectedCategory(VaultCategory.PASSWORD)
                                        navigateTopLevel(VaultRoute)
                                    }
                                }
                            },
                            onOpenItem = { id -> navController.navigate(ItemDetailRoute(id)) }
                        )
                    }

                    composable<VaultRoute> {
                        val filteredSummaries by viewModel.filteredSummaries.collectAsStateWithLifecycle()
                        val allSummaries by viewModel.allSummaries.collectAsStateWithLifecycle()
                        val vaultFolders by viewModel.vaultFolders.collectAsStateWithLifecycle()
                        val folderCounts by viewModel.folderCounts.collectAsStateWithLifecycle()
                        val linkedCategoriesByParentId by viewModel.linkedCategoriesByParentId.collectAsStateWithLifecycle()
                        val authenticatorAccounts by viewModel.authenticatorAccounts.collectAsStateWithLifecycle()
                        val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
                        val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
                        val selectedFolder by viewModel.selectedFolder.collectAsStateWithLifecycle()
                        val selectedStatus by viewModel.selectedStatus.collectAsStateWithLifecycle()
                        val linkedOnly by viewModel.linkedOnly.collectAsStateWithLifecycle()
                        val favoritesOnly by viewModel.favoritesOnly.collectAsStateWithLifecycle()
                        val trashSummaries by viewModel.trashSummaries.collectAsStateWithLifecycle()
                        val passwordHealth by viewModel.passwordHealth.collectAsStateWithLifecycle()

                        VaultListScreen(
                            items = filteredSummaries,
                            allItems = allSummaries,
                            folders = vaultFolders,
                            folderCounts = folderCounts,
                            linkedCategoriesByParentId = linkedCategoriesByParentId,
                            authenticatorAccounts = authenticatorAccounts,
                            searchQuery = searchQuery,
                            selectedCategory = selectedCategory,
                            selectedFolder = selectedFolder,
                            selectedStatus = selectedStatus,
                            linkedOnly = linkedOnly,
                            favoritesOnly = favoritesOnly,
                            trashCount = trashSummaries.size,
                            passwordHealth = passwordHealth,
                            onSearchChange = viewModel::setSearchQuery,
                            onSelectCategory = viewModel::setSelectedCategory,
                            onSelectFolder = viewModel::setSelectedFolder,
                            onSelectStatus = viewModel::setSelectedStatus,
                            onToggleLinkedOnly = viewModel::setLinkedOnly,
                            onToggleFavoritesOnly = viewModel::setFavoritesOnly,
                            onClearAllFilters = viewModel::clearVaultFilters,
                            onToggleItemFavorite = viewModel::toggleFavorite,
                            onCreateFolder = viewModel::createVaultFolder,
                            onRenameFolder = viewModel::renameVaultFolder,
                            onDeleteFolder = viewModel::deleteVaultFolder,
                            onMoveItemsToFolder = viewModel::moveItemsToFolder,
                            onSetItemsStatus = viewModel::setItemsStatus,
                            onLinkItemsToParent = { ids, parentId, syncFolder ->
                                viewModel.linkItemsToParent(ids, parentId, syncFolder)
                            },
                            onQuickCopyItem = { item, target ->
                                when (target) {
                                    QuickCopyTarget.USERNAME_OR_EMAIL -> {
                                        scope.launch {
                                            val dec = viewModel.loadDecryptedItem(item.id)
                                            val value = when (val p = dec?.payload) {
                                                is VaultSecretPayload.PasswordAccount -> p.email.ifBlank { p.username }
                                                is VaultSecretPayload.PersonalInfo -> p.email.ifBlank { p.phone }
                                                else -> item.subtitle
                                            }
                                            if (value.isNotBlank()) {
                                                viewModel.copySecret("Email/Username", value)
                                            } else {
                                                viewModel.showMessage("No email or username saved for ${item.title}.")
                                            }
                                        }
                                    }
                                    QuickCopyTarget.PASSWORD -> {
                                        executeSecretQuickCopy("${item.title} Password") {
                                            scope.launch {
                                                val dec = viewModel.loadDecryptedItem(item.id)
                                                val pw = (dec?.payload as? VaultSecretPayload.PasswordAccount)?.password.orEmpty()
                                                if (pw.isNotBlank()) {
                                                    viewModel.copySecret("Password", pw)
                                                } else {
                                                    viewModel.showMessage("No password saved for ${item.title}.")
                                                }
                                            }
                                        }
                                    }
                                    QuickCopyTarget.LINKED_2FA -> {
                                        val totp = viewModel.getLiveTotpForItem(item.id)
                                        if (totp != null) {
                                            val code = runCatching {
                                                TotpEngine.generateCode(
                                                    secretBase32 = totp.secretBase32,
                                                    timeMillis = System.currentTimeMillis(),
                                                    periodSeconds = totp.periodSeconds,
                                                    digits = totp.digits,
                                                    algorithm = totp.algorithm
                                                ).code
                                            }.getOrDefault("")
                                            if (code.isNotBlank()) {
                                                viewModel.copySecret("${totp.issuer.ifBlank { item.title }} 2FA Code", code)
                                            } else {
                                                viewModel.showMessage("Could not generate 2FA code for ${item.title}.")
                                            }
                                        } else {
                                            viewModel.showMessage("No 2FA key linked to ${item.title}.")
                                        }
                                    }
                                    QuickCopyTarget.COOKIE_HEADER -> {
                                        executeSecretQuickCopy("${item.title} Cookie Header") {
                                            scope.launch {
                                                val dec = viewModel.loadDecryptedItem(item.id)
                                                val raw = (dec?.payload as? VaultSecretPayload.CookieSession)?.cookiesData.orEmpty()
                                                val parsed = CookieParserHelper.parse(raw)
                                                val header = parsed.headerString.ifBlank { raw }
                                                if (header.isNotBlank()) {
                                                    viewModel.copySecret("Cookie Header", header)
                                                } else {
                                                    viewModel.showMessage("No cookie data saved for ${item.title}.")
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            onDeleteItems = viewModel::deleteItems,
                            onOpenItem = { id -> navController.navigate(ItemDetailRoute(id)) },
                            onOpenTrash = { navController.navigate(TrashRoute) },
                            onOpenSecurityAudit = { navController.navigate(SecurityAuditRoute) }
                        )
                    }

                    composable<AuthenticatorRoute> {
                        val authenticatorAccounts by viewModel.authenticatorAccounts.collectAsStateWithLifecycle()
                        val authFolders by viewModel.authFolders.collectAsStateWithLifecycle()
                        val trashSummaries by viewModel.trashSummaries.collectAsStateWithLifecycle()

                        AuthenticatorScreen(
                            accounts = authenticatorAccounts,
                            folders = authFolders,
                            trashCount = trashSummaries.size,
                            onScanQr = { navController.navigate(QrScannerRoute) },
                            onAddManualAccount = { account ->
                                viewModel.saveItem(null, account, isFavorite = false)
                            },
                            onAddFromUri = viewModel::addAuthenticatorFromUri,
                            onCreateFolder = viewModel::createAuthFolder,
                            onMoveAccountsToFolder = viewModel::moveAuthenticatorAccountsToFolder,
                            onDeleteAccounts = viewModel::deleteItems,
                            onDeleteEmptyFolder = viewModel::deleteCustomAuthFolder,
                            onOpenTrash = { navController.navigate(TrashRoute) },
                            onCopyCode = viewModel::copySecret,
                            onOpenAccount = { id -> navController.navigate(ItemDetailRoute(id)) }
                        )
                    }

                    composable<SettingsRoute> {
                        val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
                        val biometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()
                        val backupStatus by viewModel.backupStatus.collectAsStateWithLifecycle()
                        val driveHistory by viewModel.driveHistory.collectAsStateWithLifecycle()
                        val pendingRestore by viewModel.pendingRestore.collectAsStateWithLifecycle()
                        val pendingCsvImport by viewModel.pendingCsvImport.collectAsStateWithLifecycle()
                        val settingsBusy by viewModel.isBusy.collectAsStateWithLifecycle()
                        val trashSummaries by viewModel.trashSummaries.collectAsStateWithLifecycle()
                        val trustedBrowserCerts by viewModel.trustedBrowserCerts.collectAsStateWithLifecycle()
                        val linkedAppBindings by viewModel.linkedAppBindings.collectAsStateWithLifecycle()
                        val linkedWebBindings by viewModel.linkedWebBindings.collectAsStateWithLifecycle()
                        val linkedCount = linkedAppBindings.values.sumOf { it.size } +
                            linkedWebBindings.values.sumOf { it.size }

                        SettingsScreen(
                            container = container,
                            prefs = securityPrefs,
                            biometricCapability = biometricCapability,
                            backupStatus = backupStatus,
                            driveHistory = driveHistory,
                            pendingRestore = pendingRestore,
                            pendingCsvImport = pendingCsvImport,
                            isBusy = settingsBusy,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetAutoLock = viewModel::setAutoLockTimeout,
                            onSetLockOnBackground = viewModel::setLockOnBackground,
                            onSetRequireReauth = viewModel::setRequireReauthOnReveal,
                            onSetClipboardTimeout = viewModel::setClipboardTimeout,
                            onSetScreenshotProtection = viewModel::setScreenshotProtectionEnabled,
                            onEnableBiometricCipher = viewModel::enableBiometricWithCipher,
                            onDisableBiometric = viewModel::disableBiometric,
                            onChangeMasterPassword = viewModel::changeMasterPassword,
                            onExportBackupToUri = viewModel::exportEncryptedBackupToUri,
                            onPrepareRestoreFromUri = viewModel::prepareRestoreFromUri,
                            onDecryptPendingRestore = viewModel::decryptPendingRestore,
                            onConfirmPendingRestore = viewModel::confirmPendingRestore,
                            onCancelPendingRestore = viewModel::cancelPendingRestore,
                            onPrepareCsvImportFromUri = viewModel::prepareCsvImportFromUri,
                            onConfirmPendingCsvImport = viewModel::confirmPendingCsvImport,
                            onCancelPendingCsvImport = viewModel::cancelPendingCsvImport,
                            onBeginExternalFlow = viewModel::beginExternalSystemFlow,
                            onEndExternalFlow = viewModel::endExternalSystemFlow,
                            onRequestDriveAuth = viewModel::requestDriveAuthorization,
                            onDriveConsentResult = viewModel::handleDriveConsentIntentResult,
                            onDriveConnectedDirect = viewModel::completeDriveConnection,
                            onDisconnectDrive = viewModel::disconnectDrive,
                            onUploadDriveBackup = viewModel::uploadEncryptedDriveBackup,
                            onRestoreLatestDriveBackup = viewModel::restoreLatestDriveBackup,
                            onRefreshDriveHistory = { viewModel.refreshDriveBackupHistory(quiet = true) },
                            onDownloadDriveBackup = viewModel::downloadDriveBackupForRestore,
                            trashCount = trashSummaries.size,
                            trustedBrowserCerts = trustedBrowserCerts,
                            linkedAutofillCount = linkedCount,
                            onSetTrustedBrowserCert = viewModel::setTrustedBrowserCert,
                            onApproveInstalledBrowsers = viewModel::trustAllInstalledBrowsers,
                            verifyMasterPassword = viewModel::verifyMasterPassword,
                            getRemainingLockoutMillis = viewModel::getRemainingUnlockLockoutMillis,
                            onEnableQuickPin = viewModel::enableQuickPin,
                            onDisableQuickPin = viewModel::disableQuickPin,
                            onSetAutoCopy2faOnAutofill = viewModel::setAutoCopy2faOnAutofill,
                            isAutoBackupKeyConfigured = viewModel::isAutoBackupKeyConfigured,
                            onToggleAutoBackup = viewModel::toggleAutoBackup,
                            onExportPortableCsvToUri = viewModel::exportPortableCsvToUri,
                            onExportPortableJsonToUri = viewModel::exportPortableJsonToUri,
                            onOpenTrash = { navController.navigate(TrashRoute) },
                            onOpenLinkedAutofill = { navController.navigate(LinkedAutofillRoute) },
                            onShowMessage = viewModel::showMessage
                        )
                    }

                    composable<TrashRoute> {
                        val trashSummaries by viewModel.trashSummaries.collectAsStateWithLifecycle()
                        TrashScreen(
                            trashItems = trashSummaries,
                            onRestore = viewModel::restoreItem,
                            onRestoreItems = viewModel::restoreItems,
                            onPermanentlyDelete = viewModel::permanentlyDeleteItem,
                            onPermanentlyDeleteItems = viewModel::permanentlyDeleteItems,
                            onEmptyTrash = viewModel::emptyTrash,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LinkedAutofillRoute> {
                        val vaultItems by viewModel.allSummaries.collectAsStateWithLifecycle()
                        val linkedAppBindings by viewModel.linkedAppBindings.collectAsStateWithLifecycle()
                        val linkedWebBindings by viewModel.linkedWebBindings.collectAsStateWithLifecycle()
                        LinkedAutofillScreen(
                            vaultItems = vaultItems,
                            linkedAppBindings = linkedAppBindings,
                            linkedWebBindings = linkedWebBindings,
                            onRemoveAppBinding = viewModel::removeLinkedAppBinding,
                            onRemoveWebBinding = viewModel::removeLinkedWebBinding,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<ItemDetailRoute> { entry ->
                        val args = entry.toRoute<ItemDetailRoute>()
                        val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
                        val biometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()
                        val unlockEpoch by viewModel.unlockEpoch.collectAsStateWithLifecycle()
                        val allSummaries by viewModel.allSummaries.collectAsStateWithLifecycle()
                        val vaultFolders by viewModel.vaultFolders.collectAsStateWithLifecycle()

                        VaultItemDetailScreen(
                            itemId = args.itemId,
                            container = container,
                            requireReauthOnReveal = securityPrefs.requireReauthOnReveal,
                            biometricEnabled = securityPrefs.biometricEnabled,
                            biometricCapability = biometricCapability,
                            unlockEpoch = unlockEpoch,
                            allItems = allSummaries,
                            folders = vaultFolders,
                            loadItem = viewModel::loadDecryptedItem,
                            loadLinkedChildren = viewModel::loadDecryptedChildrenForParent,
                            findSuggestedBundleItems = viewModel::findSuggestedBundleItems,
                            findRelatedEmailAccounts = viewModel::findRelatedEmailAccounts,
                            verifyMasterPassword = viewModel::verifyMasterPassword,
                            getRemainingLockoutMillis = viewModel::getRemainingUnlockLockoutMillis,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onToggleRecoveryCodeUsed = viewModel::toggleRecoveryCodeUsed,
                            onRestoreHistoricalPassword = viewModel::restoreHistoricalPassword,
                            onMoveItemToFolder = { id, folder -> viewModel.moveItemsToFolder(setOf(id), folder) },
                            onSetItemStatus = { id, status -> viewModel.setItemsStatus(setOf(id), status) },
                            onLinkItemsToParent = { childIds, parentId, syncFolder ->
                                viewModel.linkItemsToParent(childIds, parentId, syncFolder)
                            },
                            onShowMessage = viewModel::showMessage,
                            onCopySecret = viewModel::copySecret,
                            onBeginExternalFlow = viewModel::beginExternalSystemFlow,
                            onEdit = { id ->
                                navController.navigate(ItemEditorRoute(itemId = id, preAuthenticated = true))
                            },
                            onDuplicate = { id ->
                                navController.navigate(ItemEditorRoute(duplicateFromItemId = id, preAuthenticated = true))
                            },
                            onOpenItem = { id -> navController.navigate(ItemDetailRoute(id)) },
                            onDelete = { id ->
                                viewModel.deleteItem(id) {
                                    if (navController.currentBackStackEntry?.destination?.hasRoute<ItemDetailRoute>() == true) {
                                        navController.popBackStack()
                                    }
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<ItemEditorRoute> { entry ->
                        val args = entry.toRoute<ItemEditorRoute>()
                        val initialCategory = runCatching {
                            VaultCategory.valueOf(args.initialCategoryName)
                        }.getOrDefault(VaultCategory.PASSWORD)
                        val authFolders by viewModel.authFolders.collectAsStateWithLifecycle()
                        val vaultFolders by viewModel.vaultFolders.collectAsStateWithLifecycle()
                        val allSummaries by viewModel.allSummaries.collectAsStateWithLifecycle()
                        val parentCandidates = remember(allSummaries) {
                            allSummaries.filter { it.category == VaultCategory.PASSWORD }
                                .ifEmpty { allSummaries }
                        }
                        val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
                        val biometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()

                        VaultItemEditorScreen(
                            existingItemId = args.itemId,
                            duplicateFromItemId = args.duplicateFromItemId,
                            initialFolderName = args.initialFolderName,
                            initialCategory = initialCategory,
                            preAuthenticated = args.preAuthenticated,
                            requireReauthOnReveal = securityPrefs.requireReauthOnReveal,
                            biometricEnabled = securityPrefs.biometricEnabled,
                            biometricCapability = biometricCapability,
                            container = container,
                            verifyMasterPassword = viewModel::verifyMasterPassword,
                            getRemainingLockoutMillis = viewModel::getRemainingUnlockLockoutMillis,
                            availableAuthFolders = authFolders,
                            availableFolders = vaultFolders,
                            allParentCandidates = parentCandidates,
                            findReusedPasswordServices = viewModel::findReusedPasswordServices,
                            onUserActivity = viewModel::recordActivity,
                            loadItem = viewModel::loadDecryptedItem,
                            onSave = { id, payload, fav, onError ->
                                viewModel.saveItem(
                                    id = id,
                                    payload = payload,
                                    isFavorite = fav,
                                    onError = onError,
                                    onDone = {
                                        if (navController.currentBackStackEntry?.destination?.hasRoute<ItemEditorRoute>() == true) {
                                            navController.popBackStack()
                                        }
                                    }
                                )
                            },
                            onSaveWithOrg = { id, payload, fav, folder, status, parentId, onError ->
                                viewModel.saveItemWithOrganization(
                                    id = id,
                                    payload = payload,
                                    isFavorite = fav,
                                    folderName = folder,
                                    accountStatus = status,
                                    linkedParentId = parentId,
                                    onError = onError,
                                    onDone = {
                                        if (navController.currentBackStackEntry?.destination?.hasRoute<ItemEditorRoute>() == true) {
                                            navController.popBackStack()
                                        }
                                    }
                                )
                            },
                            onCancel = { navController.popBackStack() }
                        )
                    }

                    composable<PasswordGeneratorRoute> {
                        PasswordGeneratorScreen(
                            onCopyPassword = { pw -> viewModel.copySecret("Generated Password", pw) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<QrScannerRoute> {
                        QrScannerScreen(
                            onBeginExternalFlow = viewModel::beginExternalSystemFlow,
                            onEndExternalFlow = viewModel::endExternalSystemFlow,
                            onQrScanned = viewModel::addAuthenticatorFromUri,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<SecurityAuditRoute> {
                        val report by viewModel.securityAuditReport.collectAsStateWithLifecycle()
                        val isCheckingBreaches by viewModel.isCheckingBreaches.collectAsStateWithLifecycle()
                        val lastBreachCheckMillis by viewModel.lastBreachCheckMillis.collectAsStateWithLifecycle()
                        val breachCheckError by viewModel.breachCheckError.collectAsStateWithLifecycle()
                        SecurityAuditScreen(
                            report = report,
                            isCheckingBreaches = isCheckingBreaches,
                            lastBreachCheckMillis = lastBreachCheckMillis,
                            breachCheckError = breachCheckError,
                            onRunBreachCheck = viewModel::runBreachCheck,
                            onItemClick = { id -> navController.navigate(ItemDetailRoute(id)) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
