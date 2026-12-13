package com.melonhu.echovault.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melonhu.echovault.R
import com.melonhu.echovault.sos.SosActivity
import com.melonhu.echovault.ui.theme.EchoVaultTheme

open class MainActivity : FragmentActivity() {

    protected open val armOnLaunch: Boolean = false
    private var handledArmRequest = false
    private var handledAutoPermissionPrompt = false
    private var awaitingArmPermission = false

    private val timeline: TimelineViewModel by viewModels()
    private val viewModel: DiagnosticsViewModel by viewModels()
    internal val gate = AppLockGate(this, ::onUnlocked, closeStore = { timeline.closeStoreForDuress() })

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
                when {
                    gate.decoyMode -> DecoyEmptyScreen()
                    else -> Box(Modifier.fillMaxSize()) {
                        if (gate.everUnlocked) {
                            val state by viewModel.uiState.collectAsStateWithLifecycle()
                            val review = state.sosReviewPending
                            LaunchedEffect(review) {
                                if (review && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                    startActivity(Intent(this@MainActivity, SosActivity::class.java))
                                }
                            }
                            MemoryScreen(timeline, { startActivity(Intent(this@MainActivity, SosActivity::class.java)) }) { confirmDeletion, navigate ->
                                DebugConsoleScreen(
                                    onReview = { startActivity(Intent(this@MainActivity, SosActivity::class.java)) },
                                    state = state,
                                    navigate = navigate,
                                    onToggleGuardian = ::handleGuardianToggle,
                                    onToggleSpeakerAntiPollution = viewModel::setSpeakerAntiPollution,
                                    onToggleMinimalNotification = viewModel::setMinimalNotification,
                                    onPreferHotword = viewModel::setPreferHotword,
                                    onToggleStealthMode = viewModel::setStealthMode,
                                    onRunNativeSmoke = viewModel::runNativeSmokeCheck,
                                    onRunRamFreeze = viewModel::runRamFreezeCheck,
                                    onRequestPermissions = ::requestRequiredPermissions,
                                    onOpenUsageAccess = {
                                        gate.suppressNextStopLock()
                                        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                    },
                                    onDashcam = viewModel::setDashcam,
                                    onFreeze = viewModel::freeze,
                                    onShred = confirmDeletion,
                                    onRefresh = viewModel::refreshDiagnostics
                                )
                            }
                        }
                        if (!gate.open) {
                            LockOverlay(gate)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gate.resume()
    }

    private fun onUnlocked() {
        if (gate.decoyMode) return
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
        timeline.pause()
        super.onPause()
    }

    override fun onStop() {
        gate.onStop()
        super.onStop()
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
        gate.suppressNextStopLock()
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}

@Composable
private fun LockOverlay(gate: AppLockGate) {
    var pin by remember { mutableStateOf("") }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.app_lock_title), style = MaterialTheme.typography.headlineSmall)
            if (gate.message.isNotEmpty()) {
                Text(gate.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (gate.ready) {
                Button({ gate.authenticate(false) }) { Text(stringResource(R.string.app_lock_biometric_button)) }
                if (gate.pinConfigured) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) pin = it },
                        label = { Text(stringResource(R.string.app_lock_pin_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            val entered = pin
                            pin = ""
                            gate.submitPin(entered)
                        },
                        enabled = pin.length >= 4
                    ) { Text(stringResource(R.string.app_lock_pin_submit)) }
                }
            }
        }
    }
}

@Composable
private fun DecoyEmptyScreen() {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.disguise_app_name), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.decoy_empty_message), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

class GuardianArmActivity : MainActivity() {
    override val armOnLaunch: Boolean = true
}
