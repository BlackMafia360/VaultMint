package com.example.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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
import com.example.core.security.VaultLockState
import com.example.data.models.VaultCategory
import com.example.features.audit.SecurityAuditScreen
import com.example.features.authenticator.AuthenticatorScreen
import com.example.features.authenticator.QrScannerScreen
import com.example.features.autofill.LinkedAutofillScreen
import com.example.features.dashboard.HomeDashboardScreen
import com.example.features.generator.PasswordGeneratorScreen
import com.example.features.lock.OnboardingSetupScreen
import com.example.features.lock.VaultLockScreen
import com.example.features.settings.SettingsScreen
import com.example.features.vault.TrashScreen
import com.example.features.vault.VaultItemDetailScreen
import com.example.features.vault.VaultItemEditorScreen
import com.example.features.vault.VaultListScreen
import com.example.ui.components.FlagSecureEffect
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
    val preAuthenticated: Boolean = false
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
    FlagSecureEffect(shellSecurityPrefs.screenshotProtectionEnabled)

    val navController = rememberNavController()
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
                            navController.navigate(ItemEditorRoute(initialCategoryName = defaultCat.name))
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
                        val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
                        val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
                        val favoritesOnly by viewModel.favoritesOnly.collectAsStateWithLifecycle()
                        val trashSummaries by viewModel.trashSummaries.collectAsStateWithLifecycle()
                        val passwordHealth by viewModel.passwordHealth.collectAsStateWithLifecycle()

                        VaultListScreen(
                            items = filteredSummaries,
                            searchQuery = searchQuery,
                            selectedCategory = selectedCategory,
                            favoritesOnly = favoritesOnly,
                            trashCount = trashSummaries.size,
                            passwordHealth = passwordHealth,
                            onSearchChange = viewModel::setSearchQuery,
                            onSelectCategory = viewModel::setSelectedCategory,
                            onToggleFavoritesOnly = viewModel::setFavoritesOnly,
                            onToggleItemFavorite = viewModel::toggleFavorite,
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

                        VaultItemDetailScreen(
                            itemId = args.itemId,
                            container = container,
                            requireReauthOnReveal = securityPrefs.requireReauthOnReveal,
                            biometricEnabled = securityPrefs.biometricEnabled,
                            biometricCapability = biometricCapability,
                            unlockEpoch = unlockEpoch,
                            loadItem = viewModel::loadDecryptedItem,
                            verifyMasterPassword = viewModel::verifyMasterPassword,
                            getRemainingLockoutMillis = viewModel::getRemainingUnlockLockoutMillis,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onToggleRecoveryCodeUsed = viewModel::toggleRecoveryCodeUsed,
                            onRestoreHistoricalPassword = viewModel::restoreHistoricalPassword,
                            onShowMessage = viewModel::showMessage,
                            onCopySecret = viewModel::copySecret,
                            onBeginExternalFlow = viewModel::beginExternalSystemFlow,
                            onEdit = { id ->
                                navController.navigate(ItemEditorRoute(itemId = id, preAuthenticated = true))
                            },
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
                        val securityPrefs by viewModel.securityPrefs.collectAsStateWithLifecycle()
                        val biometricCapability by viewModel.biometricCapability.collectAsStateWithLifecycle()

                        VaultItemEditorScreen(
                            existingItemId = args.itemId,
                            initialCategory = initialCategory,
                            preAuthenticated = args.preAuthenticated,
                            requireReauthOnReveal = securityPrefs.requireReauthOnReveal,
                            biometricEnabled = securityPrefs.biometricEnabled,
                            biometricCapability = biometricCapability,
                            container = container,
                            verifyMasterPassword = viewModel::verifyMasterPassword,
                            getRemainingLockoutMillis = viewModel::getRemainingUnlockLockoutMillis,
                            availableAuthFolders = authFolders,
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
