package com.example.core.security

import android.os.SystemClock
import com.example.core.crypto.VaultCryptoEngine
import com.example.data.models.AutoLockTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class VaultLockState {
    UNINITIALIZED,
    LOCKED,
    UNLOCKED
}

class VaultSessionManager(
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var inactivityWatchJob: Job? = null

    private var activeDek: ByteArray? = null
    private var activeDbKey: ByteArray? = null
    private var activeBackupKey: ByteArray? = null
    private var lastActivityMs: Long = 0L
    private var autoLockTimeout: AutoLockTimeout = AutoLockTimeout.ONE_MINUTE
    private var lockOnBackground: Boolean = true
    private var suppressBackgroundLockUntilMs: Long = 0L

    private val _lockState = MutableStateFlow(VaultLockState.LOCKED)
    val lockState: StateFlow<VaultLockState> = _lockState.asStateFlow()

    private val _unlockEpoch = MutableStateFlow(0L)
    val unlockEpoch: StateFlow<Long> = _unlockEpoch.asStateFlow()

    fun setUninitialized() {
        clearSensitiveKeys()
        _lockState.value = VaultLockState.UNINITIALIZED
    }

    fun setLocked() {
        clearSensitiveKeys()
        _lockState.value = VaultLockState.LOCKED
    }

    fun openSession(dek: ByteArray, dbKey: ByteArray, backupKey: ByteArray? = null) {
        clearSensitiveKeys()
        activeDek = dek.copyOf()
        activeDbKey = dbKey.copyOf()
        activeBackupKey = backupKey?.copyOf()
        suppressBackgroundLockUntilMs = 0L
        lastActivityMs = elapsedRealtimeProvider()
        _lockState.value = VaultLockState.UNLOCKED
        _unlockEpoch.value += 1L
        startInactivityWatcher()
    }

    fun updatePolicy(timeout: AutoLockTimeout, lockOnBg: Boolean) {
        autoLockTimeout = timeout
        lockOnBackground = lockOnBg
        if (_lockState.value == VaultLockState.UNLOCKED) {
            startInactivityWatcher()
        }
    }

    fun beginExternalSystemFlow(maxDurationMs: Long = 5 * 60_000L) {
        if (_lockState.value == VaultLockState.UNLOCKED) {
            val now = elapsedRealtimeProvider()
            lastActivityMs = now
            suppressBackgroundLockUntilMs = now + maxDurationMs
        }
    }

    fun endExternalSystemFlow() {
        suppressBackgroundLockUntilMs = 0L
        recordUserActivity()
    }

    fun isExternalSystemFlowActive(): Boolean {
        return suppressBackgroundLockUntilMs > 0L &&
            elapsedRealtimeProvider() <= suppressBackgroundLockUntilMs
    }

    fun recordUserActivity() {
        if (_lockState.value == VaultLockState.UNLOCKED) {
            lastActivityMs = elapsedRealtimeProvider()
        }
    }

    fun onAppBackgrounded() {
        if (_lockState.value == VaultLockState.UNLOCKED &&
            (lockOnBackground || autoLockTimeout == AutoLockTimeout.IMMEDIATE) &&
            !isExternalSystemFlowActive()
        ) {
            lock()
        }
    }

    fun onAppForegrounded() {
        if (isExternalSystemFlowActive()) {
            endExternalSystemFlow()
            return
        }
        checkTimeoutExpiration()
    }

    fun checkTimeoutExpiration() {
        if (_lockState.value != VaultLockState.UNLOCKED) return
        if (isExternalSystemFlowActive()) return
        val timeoutSeconds = autoLockTimeout.seconds
        if (timeoutSeconds == 0L || timeoutSeconds > 0L) {
            val elapsedMs = elapsedRealtimeProvider() - lastActivityMs
            if (timeoutSeconds > 0L && elapsedMs >= timeoutSeconds * 1000L) {
                lock()
            }
        }
    }

    fun lock() {
        inactivityWatchJob?.cancel()
        inactivityWatchJob = null
        clearSensitiveKeys()
        if (_lockState.value == VaultLockState.UNLOCKED) {
            _lockState.value = VaultLockState.LOCKED
        }
    }

    fun <T> withDek(block: (ByteArray) -> T): T {
        val dek = activeDek ?: throw IllegalStateException("Vault is locked")
        recordUserActivity()
        return block(dek)
    }

    fun copyBackupKeyOrNull(): ByteArray? = activeBackupKey?.copyOf()

    fun setSessionBackupKey(backupKey: ByteArray) {
        activeBackupKey?.fill(0)
        activeBackupKey = backupKey.copyOf()
    }

    fun copyDbKeyOrNull(): ByteArray? = activeDbKey?.copyOf()

    fun isUnlocked(): Boolean = _lockState.value == VaultLockState.UNLOCKED && activeDek != null

    private fun startInactivityWatcher() {
        inactivityWatchJob?.cancel()
        val timeoutSeconds = autoLockTimeout.seconds
        if (timeoutSeconds <= 0L) return
        inactivityWatchJob = scope.launch {
            while (true) {
                delay(5_000L)
                if (_lockState.value != VaultLockState.UNLOCKED) break
                if (isExternalSystemFlowActive()) continue
                val elapsed = elapsedRealtimeProvider() - lastActivityMs
                if (elapsed >= timeoutSeconds * 1000L) {
                    lock()
                    break
                }
            }
        }
    }

    private fun clearSensitiveKeys() {
        VaultCryptoEngine.zeroize(activeDek, activeDbKey, activeBackupKey)
        activeDek = null
        activeDbKey = null
        activeBackupKey = null
    }
}
