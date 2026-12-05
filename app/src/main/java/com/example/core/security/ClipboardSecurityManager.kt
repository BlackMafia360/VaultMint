package com.example.core.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class ClipboardClearWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val generation = inputData.getLong(KEY_GENERATION, -1L)
        ClipboardSecurityManager(applicationContext).clearIfUnchanged(
            expectedSecret = null,
            expectedGeneration = generation
        )
        return Result.success()
    }

    companion object {
        const val KEY_GENERATION = "clipboard_generation"
    }
}

class ClipboardSecurityManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var clearJob: Job? = null
    private val guardPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun copySensitive(label: String, secretValue: String, clearAfterSeconds: Int) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, secretValue).apply {
            description.extras = PersistableBundle().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                } else {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)

        val clipTimestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clipboard.primaryClipDescription?.timestamp ?: System.currentTimeMillis()
        } else {
            System.currentTimeMillis()
        }
        val nextGeneration = guardPrefs.getLong(KEY_GENERATION, 0L) + 1L
        guardPrefs.edit()
            .putLong(KEY_GENERATION, nextGeneration)
            .putLong(KEY_CLIP_TIMESTAMP, clipTimestamp)
            .apply()

        clearJob?.cancel()
        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull()
        if (clearAfterSeconds > 0) {
            clearJob = scope.launch {
                delay(clearAfterSeconds * 1000L)
                clearIfUnchanged(
                    expectedSecret = secretValue,
                    expectedGeneration = nextGeneration
                )
            }
            val request = OneTimeWorkRequestBuilder<ClipboardClearWorker>()
                .setInitialDelay(clearAfterSeconds.toLong(), TimeUnit.SECONDS)
                .setInputData(Data.Builder().putLong(ClipboardClearWorker.KEY_GENERATION, nextGeneration).build())
                .build()
            workManager?.enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        } else {
            workManager?.cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }

    fun clearIfUnchanged(expectedSecret: String? = null, expectedGeneration: Long? = null) {
        val savedGeneration = guardPrefs.getLong(KEY_GENERATION, 0L)
        if (expectedGeneration != null && expectedGeneration > 0L && savedGeneration != expectedGeneration) {
            return
        }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val savedTimestamp = guardPrefs.getLong(KEY_CLIP_TIMESTAMP, 0L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && savedTimestamp > 0L) {
            val currentDescTimestamp = clipboard.primaryClipDescription?.timestamp ?: 0L
            if (currentDescTimestamp > 0L && abs(currentDescTimestamp - savedTimestamp) > TIMESTAMP_TOLERANCE_MS) {
                // User copied newer content after VaultMint's copy; leave it intact.
                return
            }
        }

        // On Android 10+, reading primaryClip in background returns null; only skip clearing
        // when we CAN read a non-null clip text that differs from expectedSecret.
        val primaryClip = runCatching { clipboard.primaryClip }.getOrNull()
        val readableText = if (primaryClip != null && primaryClip.itemCount > 0) {
            primaryClip.getItemAt(0)?.text?.toString()
        } else {
            null
        }
        if (expectedSecret != null && readableText != null && readableText != expectedSecret) {
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { clipboard.clearPrimaryClip() }
                .onFailure {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    companion object {
        private const val PREFS_NAME = "vaultmint_clipboard_guard"
        private const val KEY_GENERATION = "generation"
        private const val KEY_CLIP_TIMESTAMP = "clip_timestamp"
        private const val UNIQUE_WORK_NAME = "vaultmint_clipboard_clear"
        private const val TIMESTAMP_TOLERANCE_MS = 3_000L
    }
}
