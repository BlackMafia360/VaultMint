package com.example.core.backup

import com.example.VaultMintApplication
import com.example.data.models.BackupSyncState
import kotlinx.coroutines.flow.first

object AutoBackupTrigger {

    suspend fun scheduleIfEnabled(app: VaultMintApplication) {
        val prefs = app.container.preferencesStore
        if (!prefs.getAutoBackupEnabled()) return
        val status = prefs.backupStatus.first()
        if (!status.driveConnected) return
        if (!app.container.sessionManager.isUnlocked()) return

        val appBindings = prefs.getLinkedAppBindings()
        val webBindings = prefs.getLinkedWebBindings()
        val folders = prefs.getCustomAuthFoldersOnce()
        val vaultFolders = prefs.getCustomVaultFoldersOnce()

        val bytes = app.container.vaultRepository.createAutoBackupPackageBytes(
            linkedAppBindings = appBindings,
            linkedWebBindings = webBindings,
            customAuthFolders = folders,
            customVaultFolders = vaultFolders
        ) ?: return

        app.container.driveBackupClient.stagePendingEncryptedBackup(bytes)
        prefs.updateBackupSyncStatus(syncState = BackupSyncState.QUEUED_OFFLINE)
        DriveBackupWorker.enqueueUpload(app)
    }
}
