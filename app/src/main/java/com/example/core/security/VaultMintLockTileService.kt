package com.example.core.security

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.VaultMintApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class VaultMintLockTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: kotlinx.coroutines.Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as? VaultMintApplication ?: return
        syncTileState(app.container.sessionManager.lockState.value)
        listenJob?.cancel()
        listenJob = scope.launch {
            app.container.sessionManager.lockState.collectLatest { state ->
                syncTileState(state)
            }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        listenJob?.cancel()
        listenJob = null
    }

    override fun onClick() {
        super.onClick()
        val app = application as? VaultMintApplication ?: return
        val sessionManager = app.container.sessionManager
        if (sessionManager.isUnlocked()) {
            app.container.vaultRepository.lockVault()
            syncTileState(VaultLockState.LOCKED)
            Toast.makeText(this, "VaultMint locked", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "VaultMint is already locked", Toast.LENGTH_SHORT).show()
            syncTileState(sessionManager.lockState.value)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun syncTileState(state: VaultLockState) {
        val tile = qsTile ?: return
        when (state) {
            VaultLockState.UNLOCKED -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Lock VaultMint"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Unlocked • Tap to lock"
                }
            }
            VaultLockState.LOCKED -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "VaultMint Locked"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Keys wiped"
                }
            }
            VaultLockState.UNINITIALIZED -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.label = "VaultMint"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Setup required"
                }
            }
        }
        tile.updateTile()
    }
}
