package com.example

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.AppSecurityPreferences
import com.example.navigation.VaultMintAppRoot
import com.example.ui.theme.VaultMintTheme

class MainActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels {
        val app = application as VaultMintApplication
        VaultViewModel.Factory(applicationContext, app.container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val app = application as VaultMintApplication
        setContent {
            val prefs by viewModel.securityPrefs.collectAsStateWithLifecycle(
                initialValue = AppSecurityPreferences()
            )
            LaunchedEffect(prefs.screenshotProtectionEnabled) {
                if (prefs.screenshotProtectionEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            VaultMintTheme(themeMode = prefs.themeMode) {
                VaultMintAppRoot(
                    container = app.container,
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshBiometricState()
    }
}
