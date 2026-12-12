package com.melonhu.echovault.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import com.melonhu.echovault.sos.SosActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.ui.theme.EchoVaultTheme

open class MainActivity : ComponentActivity() {

    protected open val armOnLaunch: Boolean = false
    private var handledArmRequest = false
    private var handledAutoPermissionPrompt = false
    private var awaitingArmPermission = false

    internal val gate = AppLockGate(this, ::onUnlocked)
    private val timeline: TimelineViewModel by viewModels()
    private val viewModel: DiagnosticsViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshDiagnostics()
        if (awaitingArmPermission) {
            awaitingArmPermission = false
            if (hasMicrophonePermission()) viewModel.setGuardianEnabled(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        handledArmRequest = savedInstanceState?.getBoolean("handledArmRequest") ?: false
        handledAutoPermissionPrompt = savedInstanceState?.getBoolean("handledAutoPermissionPrompt") ?: false
        awaitingArmPermission = savedInstanceState?.getBoolean("awaitingArmPermission") ?: false
        enableEdgeToEdge()

        setContent {
            EchoVaultTheme {
                if (!gate.open) {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        androidx.compose.material3.Button({ gate.resume() }) {
                            androidx.compose.material3.Text(gate.message.ifEmpty { "解锁回响库" })
                        }
                    }
                    return@EchoVaultTheme
                }
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val review = state.sosReviewPending
                LaunchedEffect(review) {
                    if (review && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        startActivity(Intent(this@MainActivity, SosActivity::class.java))
                    }
                }
                MemoryScreen(timeline, { startActivity(Intent(this, SosActivity::class.java)) }) { confirmDeletion ->
                    DebugConsoleScreen(
                        onReview = { startActivity(Intent(this, SosActivity::class.java)) },
                        state = state,
                        onToggleGuardian = ::handleGuardianToggle,
                        onToggleSpeakerAntiPollution = viewModel::setSpeakerAntiPollution,
                        onRunNativeSmoke = viewModel::runNativeSmokeCheck,
                        onRunRamFreeze = viewModel::runRamFreezeCheck,
                        onRequestPermissions = ::requestRequiredPermissions,
                        onOpenUsageAccess = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                        onDashcam = viewModel::setDashcam,
                        onFreeze = viewModel::freeze,
                        onShred = confirmDeletion,
                        onRefresh = viewModel::refreshDiagnostics
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gate.resume()
    }

    private fun onUnlocked() {
        armAfterUnlock()
        viewModel.refreshDiagnostics()
        if (!armOnLaunch && !awaitingArmPermission) {
            viewModel.reconcileArmedGuardianOnForeground(
                hasMicPermission = hasMicrophonePermission(),
                allowPermissionPrompt = !handledAutoPermissionPrompt
            ) {
                handledAutoPermissionPrompt = true
                awaitingArmPermission = true
                requestRequiredPermissions()
            }
        }
    }

    override fun onPause() {
        gate.pause()
        timeline.pause()
        super.onPause()
    }

    private fun armAfterUnlock() {
        if (!armOnLaunch || handledArmRequest) return
        handledArmRequest = true
        if (hasMicrophonePermission()) {
            viewModel.setGuardianEnabled(true)
        } else {
            awaitingArmPermission = true
            requestRequiredPermissions()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("handledArmRequest", handledArmRequest)
        outState.putBoolean("handledAutoPermissionPrompt", handledAutoPermissionPrompt)
        outState.putBoolean("awaitingArmPermission", awaitingArmPermission)
    }

    private fun handleGuardianToggle(enabled: Boolean) {
        if (!enabled || hasMicrophonePermission()) {
            awaitingArmPermission = false
            viewModel.setGuardianEnabled(enabled)
        } else {
            awaitingArmPermission = true
            requestRequiredPermissions()
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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

class GuardianArmActivity : MainActivity() {
    override val armOnLaunch: Boolean = true
}
