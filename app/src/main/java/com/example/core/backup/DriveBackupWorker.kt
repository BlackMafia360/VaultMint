package com.example.core.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.VaultPreferencesStore
import com.example.data.models.BackupSyncState
import java.util.concurrent.TimeUnit

class DriveBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefsStore = VaultPreferencesStore(applicationContext)
        val driveClient = GoogleDriveBackupClient(applicationContext)
        val stagedFile = GoogleDriveBackupClient.pendingBackupFile(applicationContext)

        if (!stagedFile.exists()) {
            return Result.success()
        }

        val encryptedBytes = runCatching { stagedFile.readBytes() }.getOrNull()
        if (encryptedBytes == null || encryptedBytes.isEmpty()) {
            driveClient.clearPendingEncryptedBackup()
            return Result.failure()
        }

        // Verify backup envelope structure before attempting upload
        val envelope = runCatching { BackupPackageManager.validateEnvelopeFormat(encryptedBytes) }
            .getOrElse {
                driveClient.clearPendingEncryptedBackup()
                prefsStore.updateBackupSyncStatus(
                    syncState = BackupSyncState.FAILED,
                    errorMessage = "Invalid staged backup snapshot"
                )
                return Result.failure()
            }

        prefsStore.updateBackupSyncStatus(syncState = BackupSyncState.SYNCING)

        return when (val auth = driveClient.requestDriveAuthorization()) {
            is DriveAuthOutcome.Authorized -> {
                val uploadResult = driveClient.uploadEncryptedSnapshot(
                    accessToken = auth.accessToken,
                    encryptedBytes = encryptedBytes,
                    versionTag = envelope.backupId
                )
                uploadResult.fold(
                    onSuccess = { uploaded ->
                        driveClient.clearPendingEncryptedBackup()
                        prefsStore.updateBackupSyncStatus(
                            syncState = BackupSyncState.SYNCED,
                            timestamp = System.currentTimeMillis(),
                            versionId = uploaded.id
                        )
                        Result.success()
                    },
                    onFailure = { err ->
                        prefsStore.updateBackupSyncStatus(
                            syncState = BackupSyncState.FAILED,
                            errorMessage = err.localizedMessage ?: "Upload failed; will retry"
                        )
                        Result.retry()
                    }
                )
            }

            is DriveAuthOutcome.NeedsUserConsent -> {
                prefsStore.updateBackupSyncStatus(
                    syncState = BackupSyncState.FAILED,
                    errorMessage = "Google Drive authorization requires user confirmation"
                )
                Result.failure()
            }

            is DriveAuthOutcome.Failed -> {
                prefsStore.updateBackupSyncStatus(
                    syncState = BackupSyncState.FAILED,
                    errorMessage = auth.message
                )
                Result.retry()
            }
        }
    }

    companion object {
        private const val UNIQUE_BACKUP_WORK = "vaultmint_drive_backup_upload"

        fun enqueueUpload(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_BACKUP_WORK,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
