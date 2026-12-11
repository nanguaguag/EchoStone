package com.melonhu.echovault.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.ui.theme.EchoVaultTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DiagnosticsViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshDiagnostics()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            EchoVaultTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                DebugConsoleScreen(
                    state = state,
                    onToggleGuardian = viewModel::setGuardianEnabled,
                    onToggleSpeakerAntiPollution = viewModel::setSpeakerAntiPollution,
                    onRunNativeSmoke = viewModel::runNativeSmokeCheck,
                    onRequestPermissions = ::requestRequiredPermissions,
                    onRefresh = viewModel::refreshDiagnostics
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDiagnostics()
    }

    private fun requestRequiredPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}
