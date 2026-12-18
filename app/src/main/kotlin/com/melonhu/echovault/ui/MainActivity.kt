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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.R
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.sos.SosActivity
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.components.VaultSurfaceTone
import com.melonhu.echovault.ui.theme.AppearancePrefs
import com.melonhu.echovault.ui.theme.EchoVaultTheme
import com.melonhu.echovault.ui.theme.VaultDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class MainActivity : FragmentActivity() {

    protected open val armOnLaunch: Boolean = false
    private var handledArmRequest = false
    private var handledAutoPermissionPrompt = false
    private var awaitingArmPermission = false

    private val timelineLazy: Lazy<TimelineViewModel> = viewModels()
    private val timeline: TimelineViewModel get() = timelineLazy.value
    private val viewModel: DiagnosticsViewModel by viewModels()
    private val lockRetention: AppLockRetentionViewModel by viewModels()
    internal val gate = AppLockGate(
        activity = this,
        enter = ::onUnlocked,
        closeStore = {
            withContext(Dispatchers.Main.immediate) {
                if (timelineLazy.isInitialized()) {
                    timeline.closeStoreForDuress()
                }
            }
        },
        onForcedRelock = {
            if (disguiseEnabled && !armOnLaunch) {
                vaultRevealedFromMemo = false
            }
            if (timelineLazy.isInitialized()) {
                timeline.pauseOnBackground()
            }
        }
    )

    private var disguiseChecked by mutableStateOf(false)
    private var disguiseEnabled by mutableStateOf(false)
    private var vaultRevealedFromMemo by mutableStateOf(false)
    private var permissionResultTick by mutableIntStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        gate.markSafCallback()
        OnboardingPrefs.markPermissionPromptedSync(applicationContext)
        permissionResultTick++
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
        vaultRevealedFromMemo = savedInstanceState?.getBoolean("vaultRevealedFromMemo") ?: false
        if (savedInstanceState != null && lockRetention.hasState) {
            disguiseEnabled = lockRetention.disguiseEnabled
            disguiseChecked = true
            gate.restoreFromConfigChange(lockRetention)
            lockRetention.clear()
        }
        enableEdgeToEdge()

        setContent {
            val appearance by AppearancePrefs.observe(applicationContext).collectAsStateWithLifecycle()
            EchoVaultTheme(appearance = appearance) {
                LaunchedEffect(Unit) {
                    val (decoyActive, disguised) = withContext(Dispatchers.IO) {
                        val decoy = DuressWipeManager.isDuressTripped() ||
                            DuressWipeManager.isDuressDecoyActive(applicationContext)
                        val memo = runCatching { LauncherDisguiseManager.isDisguised(applicationContext) }.getOrDefault(false)
                        decoy to memo
                    }
                    if (decoyActive && !armOnLaunch) {
                        DuressWipeManager.tripDuress()
                        gate.activateDuressDecoy()
                        disguiseEnabled = true
                        disguiseChecked = true
                        return@LaunchedEffect
                    }
                    disguiseEnabled = disguised
                    disguiseChecked = true
                    if (!disguiseEnabled || vaultRevealedFromMemo || armOnLaunch) {
                        gate.resume()
                    }
                }
                val showMemoDisguise = !armOnLaunch && disguiseChecked && disguiseEnabled && !vaultRevealedFromMemo
                when {
                    gate.decoyMode -> MemoDisguiseScreen(decoyOnly = true, onEnterVault = {})
                    showMemoDisguise -> MemoDisguiseScreen(
                        decoyOnly = false,
                        onEnterVault = {
                            vaultRevealedFromMemo = true
                            gate.resume()
                        }
                    )
                    !disguiseChecked && !armOnLaunch -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    else -> Box(Modifier.fillMaxSize()) {
                        if (gate.everUnlocked) {
                            val state by viewModel.uiState.collectAsStateWithLifecycle()
                            val review = state.sosReviewPending
                            val scope = rememberCoroutineScope()
                            var onboardingCompleted by remember { mutableStateOf<Boolean?>(null) }
                            var replayOnboarding by rememberSaveable { mutableStateOf(false) }

                            LaunchedEffect(Unit) {
                                onboardingCompleted = OnboardingPrefs.isCompleted(applicationContext)
                            }
                            LaunchedEffect(review, gate.open, gate.decoyMode, showMemoDisguise) {
                                if (review && gate.open && !gate.decoyMode && !showMemoDisguise &&
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                ) {
                                    gate.suppressNextStopLock()
                                    runCatching {
                                        startActivity(Intent(this@MainActivity, SosActivity::class.java))
                                    }.onFailure { gate.clearSuppressedStopLock() }
                                }
                            }

                            val actions = remember {
                                GuardianActions(
                                    onToggleGuardian = ::handleGuardianToggle,
                                    onToggleSpeakerAntiPollution = viewModel::setSpeakerAntiPollution,
                                    onToggleMinimalNotification = viewModel::setMinimalNotification,
                                    onToggleHideNotification = viewModel::setHideNotification,
                                    onPreferHotword = viewModel::setPreferHotword,
                                    onToggleStealthMode = viewModel::setStealthMode,
                                    onRunNativeSmoke = viewModel::runNativeSmokeCheck,
                                    onRunRamFreeze = viewModel::runRamFreezeCheck,
                                    onRequestPermissions = ::requestRequiredPermissions,
                                    onOpenUsageAccess = {
                                        gate.suppressNextStopLock()
                                        runCatching {
                                            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                        }.onFailure { gate.clearSuppressedStopLock() }
                                    },
                                    onDashcam = viewModel::setDashcam,
                                    onFreeze = viewModel::freeze,
                                    onRefresh = viewModel::refreshDiagnostics,
                                    onOpenSos = {
                                        gate.suppressNextStopLock()
                                        runCatching {
                                            startActivity(Intent(this@MainActivity, SosActivity::class.java))
                                        }.onFailure { gate.clearSuppressedStopLock() }
                                    },
                                    onReplayOnboarding = { replayOnboarding = true },
                                    onDisguiseModeChanged = { enabled ->
                                        disguiseEnabled = enabled
                                        if (enabled) {
                                            vaultRevealedFromMemo = false
                                            gate.lockForDisguise()
                                            if (timelineLazy.isInitialized()) timeline.pauseOnBackground()
                                        }
                                    },
                                    onDismissIpcError = viewModel::clearIpcError
                                )
                            }

                            val showOnboarding = !armOnLaunch && (replayOnboarding || onboardingCompleted == false)
                            val rootTarget = when {
                                showOnboarding -> 0
                                onboardingCompleted == true || armOnLaunch -> 1
                                else -> -1
                            }
                            AnimatedContent(
                                targetState = rootTarget,
                                transitionSpec = { slideFadeSpec(forward = targetState >= initialState) },
                                label = "根页面切换"
                            ) { target ->
                                when (target) {
                                    0 -> OnboardingFlow(
                                        diagnostics = state,
                                        actions = actions,
                                        timelineVm = timeline,
                                        permissionResultTick = permissionResultTick,
                                        onComplete = { ramMode, startGuardian ->
                                            replayOnboarding = false
                                            onboardingCompleted = true
                                            scope.launch { OnboardingPrefs.markCompleted(applicationContext, true) }
                                            if (startGuardian && !hasMicrophonePermission()) {
                                                awaitingArmPermission = true
                                                viewModel.completeOnboarding(ramMode, startGuardian = false)
                                                requestRequiredPermissions()
                                            } else {
                                                awaitingArmPermission = false
                                                viewModel.completeOnboarding(ramMode, startGuardian = startGuardian)
                                            }
                                        }
                                    )
                                    1 -> MemoryScreen(
                                        vm = timeline,
                                        diagnosticsState = state,
                                        actions = actions
                                    )
                                }
                            }
                        }
                        AnimatedVisibility(
                            visible = !gate.open,
                            enter = EnterTransition.None,
                            exit = fadeOut(tween(180))
                        ) {
                            LockOverlay(gate)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (gate.decoyMode) return
        val forcedRelock = gate.evaluateExternalReturnOnResume()
        if (forcedRelock && disguiseEnabled && !armOnLaunch) {
            vaultRevealedFromMemo = false
        }
        if (armOnLaunch || (disguiseChecked && (!disguiseEnabled || vaultRevealedFromMemo))) {
            gate.resume()
            if (gate.open && !gate.decoyMode) {
                timeline.refresh()
                timeline.maybeStartForegroundAsr()
            }
        }
    }

    private fun onUnlocked() {
        if (gate.decoyMode || DuressWipeManager.isDuressTripped()) return
        armAfterUnlock()
        viewModel.refreshDiagnostics()
        timeline.refreshAiPipeline()
        timeline.maybeStartForegroundAsr()
        if (!armOnLaunch && !awaitingArmPermission) {
            lifecycleScope.launch {
                val done = OnboardingPrefs.isCompleted(applicationContext)
                if (!gate.open || gate.decoyMode) return@launch
                viewModel.reconcileArmedGuardianOnForeground(
                    hasMicPermission = hasMicrophonePermission(),
                    allowPermissionPrompt = done && !handledAutoPermissionPrompt
                ) {
                    handledAutoPermissionPrompt = true
                    awaitingArmPermission = true
                    requestRequiredPermissions()
                }
            }
        }
    }

    override fun onPause() {
        if (timelineLazy.isInitialized()) timeline.pauseOnBackground()
        super.onPause()
    }

    override fun onStop() {
        if (isChangingConfigurations) {
            lockRetention.save(gate, disguiseEnabled)
        } else {
            lockRetention.clear()
            val suppressed = gate.onStop()
            if (!suppressed && disguiseEnabled && !armOnLaunch) {
                vaultRevealedFromMemo = false
            }
        }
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
        outState.putBoolean("vaultRevealedFromMemo", vaultRevealedFromMemo)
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
        gate.suppressNextStopLockForSaf()
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        runCatching { permissionLauncher.launch(perms.toTypedArray()) }
            .onFailure { gate.clearSuppressedStopLock() }
    }
}

@Composable
private fun LockOverlay(gate: AppLockGate) {
    var pin by remember { mutableStateOf("") }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            TonalSectionCard(
                modifier = Modifier.widthIn(max = 420.dp),
                tone = VaultSurfaceTone.Low,
                shape = MaterialTheme.shapes.extraLarge,
                contentPadding = VaultDimens.HeroPadding,
                contentSpacing = 16.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = stringResource(R.string.app_lock_title),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "本地声学档案已受硬件密钥与应用锁保护，请验证身份后继续。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
                if (gate.message.isNotEmpty()) {
                    InlineStatusBanner(
                        message = gate.message,
                        icon = Icons.Outlined.Info,
                        tone = BadgeTone.Error
                    )
                }
                if (gate.ready) {
                    Button(
                        onClick = { gate.authenticate(false) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.app_lock_biometric_button))
                    }
                    if (gate.pinConfigured) {
                        VaultDivider()
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { if (it.length <= 12 && it.all(Char::isDigit)) pin = it },
                            label = { Text(stringResource(R.string.app_lock_pin_label)) },
                            supportingText = { Text("支持 4–12 位数字口令") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                if (pin.length >= 4) {
                                    val entered = pin
                                    pin = ""
                                    gate.submitPin(entered)
                                }
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        FilledTonalButton(
                            onClick = {
                                val entered = pin
                                pin = ""
                                gate.submitPin(entered)
                            },
                            enabled = !gate.submittingPin && pin.length >= 4,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (gate.submittingPin) "正在验证…" else stringResource(R.string.app_lock_pin_submit)) }
                    }
                }
            }
        }
    }
}

class GuardianArmActivity : MainActivity() {
    override val armOnLaunch: Boolean = true
}
