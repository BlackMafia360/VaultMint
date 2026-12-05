package com.example

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.core.backup.GoogleDriveBackupClient
import com.example.core.biometric.KeystoreBiometricManager
import com.example.core.security.ClipboardSecurityManager
import com.example.core.security.VaultSessionManager
import com.example.data.local.VaultPreferencesStore
import com.example.data.repository.VaultRepositoryImpl
import com.example.domain.repository.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class VaultMintContainer(application: Application) {
    val preferencesStore = VaultPreferencesStore(application)
    val sessionManager = VaultSessionManager()
    val biometricManager = KeystoreBiometricManager(application)
    val clipboardManager = ClipboardSecurityManager(application)
    val driveBackupClient = GoogleDriveBackupClient(application)
    val vaultRepository: VaultRepository = VaultRepositoryImpl(
        context = application,
        preferencesStore = preferencesStore,
        sessionManager = sessionManager,
        biometricManager = biometricManager
    )
}

class VaultMintApplication : Application(), DefaultLifecycleObserver {

    lateinit var container: VaultMintContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super<Application>.onCreate()
        container = VaultMintContainer(this)

        appScope.launch(Dispatchers.IO) {
            com.example.features.generator.PasswordGenerator.loadEffWordListFromAssets(this@VaultMintApplication)
        }

        appScope.launch {
            val initialized = container.vaultRepository.isVaultInitialized()
            if (!container.sessionManager.isUnlocked()) {
                if (!initialized) {
                    container.sessionManager.setUninitialized()
                } else {
                    container.sessionManager.setLocked()
                }
            }
            container.preferencesStore.securityPreferences.collect { prefs ->
                container.sessionManager.updatePolicy(
                    timeout = prefs.autoLockTimeout,
                    lockOnBg = prefs.lockOnBackground
                )
            }
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) {
        appScope.launch {
            val prefs = container.preferencesStore.securityPreferences.first()
            if ((prefs.lockOnBackground || prefs.autoLockTimeout == com.example.data.models.AutoLockTimeout.IMMEDIATE) &&
                container.sessionManager.isUnlocked() &&
                !container.sessionManager.isExternalSystemFlowActive()
            ) {
                container.vaultRepository.lockVault()
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        container.sessionManager.onAppForegrounded()
        if (!container.sessionManager.isUnlocked()) {
            // Ensure DB handle is closed if inactivity expired
            container.vaultRepository.lockVault()
        }
    }
}
