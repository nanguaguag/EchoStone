package com.melonhu.echovault.ui

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import com.melonhu.echovault.ipc.GuardianControlClient
import com.melonhu.echovault.ipc.GuardianSnapshot
import com.melonhu.echovault.ipc.LsposedServiceBridge
import com.melonhu.echovault.ipc.LsposedServiceSnapshot
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.DiagnosticEvent
import com.melonhu.echovault.audio.NativeCaptureMetrics
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.boot.ForegroundGuardianAction
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.GeneralSecurityException
import kotlin.math.PI
import kotlin.math.sin

internal data class PrivilegeSnapshot(
    val recordAudioGranted: Boolean = false,
    val captureAudioOutputGranted: Boolean = false,
    val controlInCallGranted: Boolean = false,
    val privilegedBgFgsGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val usageAccessGranted: Boolean = false,
    val bluetooth: Boolean = false,
    val modelFiles: Int = 0,
    val backgroundOps: Boolean? = null,
    val systemInstall: Boolean = false,
    val storageTier: StorageTier = StorageTier.DE_STAGING
)

internal data class VaultSummary(
    val segments: Long = 0,
    val bytes: Long = 0,
    val recentSegments: List<SegmentRecord> = emptyList(),
    val available: Boolean = false
)

internal data class FreezeEvent(val id: Long, val durationMs: Long)

internal data class DiagnosticsUiState(
    val pid: Int = 0,
    val mic: Boolean = false,
    val voipActive: Boolean = false,
    val ramActive: Boolean = false,
    val sosEnabled: Boolean = false,
    val sosReviewPending: Boolean = false,
    val dozeExempt: Boolean = false,
    val backgroundRestricted: Boolean = false,
    val lastExitSummary: String = "暂无异常终止记录",
    val dashcam: Boolean = false,
    val guardianArmed: Boolean = false,
    val serviceRunning: Boolean = false,
    val activeMode: CaptureSourceMode = CaptureSourceMode.IDLE,
    val ambientSourceTag: String = "amb",
    val speakerAntiPollutionEnabled: Boolean = true,
    val minimalNotification: Boolean = true,
    val hideNotification: Boolean = false,
    val preferHotword: Boolean = false,
    val stealthMode: Boolean = false,
    val liveKwsActive: Boolean = false,
    val liveKwsError: String? = null,
    val nativeLoaded: Boolean = false,
    val littleCoresPinned: Boolean? = null,
    val privileges: PrivilegeSnapshot = PrivilegeSnapshot(),
    val events: List<DiagnosticEvent> = emptyList(),
    val nativeMetrics: NativeCaptureMetrics = NativeCaptureMetrics(),
    val bridgeApiVersion: Int? = null,
    val systemUiHookConnected: Boolean = false,
    val voipHookConnected: Boolean = false,
    val lsposed: LsposedServiceSnapshot = LsposedServiceSnapshot(),
    val vault: VaultSummary = VaultSummary(),
    val nativeCheckRunning: Boolean = false,
    val nativeCheckResult: String? = null,
    val freezeEvent: FreezeEvent? = null,
    val ipcError: String? = null
)

class DiagnosticsViewModel(application: Application) : AndroidViewModel(application) {
    private val client = GuardianControlClient(application)
    private val dozeExempt = MutableStateFlow(false)
    private val bgRestricted = MutableStateFlow(false)
    private val lastExit = MutableStateFlow("暂无异常终止记录")
    private val privilegeFlow = MutableStateFlow(PrivilegeSnapshot())
    private val vaultFlow = MutableStateFlow(VaultSummary())
    private val checkRunning = MutableStateFlow(false)
    private val checkResult = MutableStateFlow<String?>(null)
    private val ipcError = MutableStateFlow<String?>(null)
    private val freezeEvent = MutableStateFlow<FreezeEvent?>(null)
    private val freezeSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val ipcMutex = Mutex()

    private var lastStorageEvent: DiagnosticEvent? = null
    private val runtime = client.snapshots().onEach { state ->
        val event = state.events.firstOrNull { it.source == "Storage" }
        if (event != lastStorageEvent) {
            lastStorageEvent = event
            refreshVault()
        }
    }.flowOn(Dispatchers.IO).map { snapshot ->
        DiagnosticsUiState(
            pid = snapshot.pid, mic = snapshot.mic, voipActive = snapshot.voipActive, dashcam = snapshot.ramEnabled,
            ramActive = snapshot.ramActive, sosEnabled = snapshot.sosEnabled, sosReviewPending = snapshot.review, serviceRunning = snapshot.running,
            guardianArmed = snapshot.armed, activeMode = snapshot.mode, ambientSourceTag = snapshot.ambientTag, speakerAntiPollutionEnabled = snapshot.speaker,
            preferHotword = snapshot.preferHotword,
            minimalNotification = snapshot.minimalNotification,
            hideNotification = snapshot.hideNotification,
            stealthMode = snapshot.stealthMode,
            liveKwsActive = snapshot.liveKwsActive, liveKwsError = snapshot.liveKwsError,
            nativeLoaded = snapshot.loaded, littleCoresPinned = snapshot.pinned, nativeMetrics = snapshot.metrics,
            bridgeApiVersion = snapshot.bridge,
            systemUiHookConnected = snapshot.systemUiHook,
            voipHookConnected = snapshot.voipHook,
            events = snapshot.events
        )
    }

    internal val uiState: StateFlow<DiagnosticsUiState> = combine(
        runtime, privilegeFlow, vaultFlow, checkRunning, checkResult
    ) { state, privileges, vault, checking, result ->
        state.copy(privileges = privileges, vault = vault, nativeCheckRunning = checking, nativeCheckResult = result)
    }.combine(combine(dozeExempt, bgRestricted, lastExit, ipcError, LsposedServiceBridge.state) { d, b, e, err, lsp ->
        arrayOf<Any?>(d, b, e, err, lsp)
    }) { state, keepAlive ->
        state.copy(
            dozeExempt = keepAlive[0] as Boolean,
            backgroundRestricted = keepAlive[1] as Boolean,
            lastExitSummary = keepAlive[2] as String,
            ipcError = keepAlive[3] as String?,
            lsposed = keepAlive[4] as LsposedServiceSnapshot
        )
    }.combine(freezeEvent) { state, freezeEvt ->
        state.copy(freezeEvent = freezeEvt)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), DiagnosticsUiState())

    private fun runIpcToggle(failMessage: String, block: (com.melonhu.echovault.ipc.IGuardianControl) -> Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            ipcMutex.withLock {
                val ok = client.call(block) == true
                ipcError.value = if (ok) null else failMessage
            }
        }
    }

    fun clearIpcError() {
        ipcError.value = null
    }

    fun setDashcam(enabled: Boolean) = runIpcToggle("无法切换内存回溯模式，请先暂停录音守护") { it.setRamMode(enabled) }

    fun freeze() {
        viewModelScope.launch(Dispatchers.IO) {
            ipcMutex.withLock {
                val result = client.call { it.freezeRamFlashback() }
                if (result == null) {
                    ipcError.value = "无法连接录音守护进程，请确认守护正在运行"
                } else {
                    ipcError.value = null
                    freezeEvent.value = FreezeEvent(freezeSeq.incrementAndGet(), result)
                    if (result > 0L) refreshVault()
                }
            }
        }
    }

    fun refreshDiagnostics() {
        LsposedServiceBridge.refresh(getApplication())
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            dozeExempt.value = context.getSystemService(android.os.PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
            val am = context.getSystemService(android.app.ActivityManager::class.java)
            bgRestricted.value = am?.isBackgroundRestricted == true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && am != null) {
                val latestExit = runCatching {
                    am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                        .firstOrNull { it.processName.endsWith(":guardian") }
                }.getOrNull()
                lastExit.value = when (latestExit?.reason) {
                    null -> "暂无异常终止记录"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "最近因低内存 (LMK) 被回收"
                    android.app.ApplicationExitInfo.REASON_ANR -> "最近因 ANR 终止"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "最近由用户手动停止"
                    android.app.ApplicationExitInfo.REASON_CRASH,
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "最近发生异常退出"
                    else -> "最近退出代码 ${latestExit.reason}"
                }
            }
            val appFlags = context.applicationInfo.flags
            val storage = StorageTierManager.create(context)
            val ops = runCatching {
                val manager = requireNotNull(context.getSystemService(AppOpsManager::class.java))
                listOf("android:run_in_background", "android:run_any_in_background").all {
                    manager.unsafeCheckOpNoThrow(it, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
                }
            }.getOrNull()
            val files = if (storage.currentTier() == StorageTier.CE_HOT_VAULT) runCatching {
                com.melonhu.echovault.core.ai.ModelManager.assets.count {
                    File(storage.ceModelsDir(), it.name).length() == it.size
                }
            }.getOrDefault(0) else 0
            privilegeFlow.value = PrivilegeSnapshot(
                bluetooth = Build.VERSION.SDK_INT < 31 || hasPermission(Manifest.permission.BLUETOOTH_CONNECT),
                modelFiles = files,
                backgroundOps = ops,
                recordAudioGranted = hasPermission(Manifest.permission.RECORD_AUDIO),
                captureAudioOutputGranted = hasPermission("android.permission.CAPTURE_AUDIO_OUTPUT"),
                controlInCallGranted = hasPermission("android.permission.CONTROL_INCALL_EXPERIENCE"),
                privilegedBgFgsGranted = RecordingStartPolicy.hasPrivilegedBackgroundFgsGrant(context),
                notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    hasPermission(Manifest.permission.POST_NOTIFICATIONS),
                usageAccessGranted = usageAccessAllowed(context),
                systemInstall = appFlags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                storageTier = StorageTierManager.create(context).currentTier()
            )
            refreshVault()
        }
    }

    private fun refreshVault() {
        val context = getApplication<Application>()
        val storage = StorageTierManager.create(context)
        val tier = storage.currentTier()
        if (tier == StorageTier.DE_STAGING) {
            val staged = storage.resolveActivePaths().audioOutputDir.listFiles { file -> file.extension == "opus" || file.name.endsWith(".opus.enc") }
                .orEmpty()
            vaultFlow.value = VaultSummary(staged.size.toLong(), staged.sumOf(File::length), available = true)
            return
        }
        vaultFlow.value = if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
            VaultSummary()
        } else try {
            SqlcipherSegmentStore(context, storage).use { store ->
                val (count, bytes) = store.vaultTotals()
                VaultSummary(count, bytes, store.recentSegments(8), available = true)
            }
        } catch (_: SQLiteException) {
            VaultSummary()
        } catch (_: IOException) {
            VaultSummary()
        } catch (_: IllegalStateException) {
            VaultSummary()
        } catch (_: GeneralSecurityException) {
            VaultSummary()
        }
    }

    fun reconcileArmedGuardianOnForeground(
        hasMicPermission: Boolean,
        allowPermissionPrompt: Boolean,
        onRequestMicPermission: () -> Unit
    ) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val status = client.call { GuardianSnapshot.from(it.snapshot()) } ?: return@launch
            when (
                RecordingStartPolicy.decideForegroundGuardianAction(
                    guardianArmed = status.armed,
                    serviceRunning = status.running,
                    hasMicPermission = hasMicPermission
                )
            ) {
                ForegroundGuardianAction.RESUME_SERVICE -> {
                    RecordingStartPolicy.startGuardian(ctx)
                }
                ForegroundGuardianAction.REQUEST_MIC_PERMISSION -> {
                    if (allowPermissionPrompt) {
                        withContext(Dispatchers.Main) { onRequestMicPermission() }
                    }
                }
                ForegroundGuardianAction.NONE -> Unit
            }
        }
    }

    fun setGuardianEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            ipcMutex.withLock {
                val ok = client.call { it.setArmed(enabled) } == true
                ipcError.value = if (ok) null else "无法更新录音守护状态，请检查守护连接"
                if (ok && enabled) RecordingStartPolicy.startGuardian(ctx)
            }
        }
    }

    fun completeOnboarding(ramMode: Boolean, startGuardian: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            ipcMutex.withLock {
                val snap = client.call { GuardianSnapshot.from(it.snapshot()) }
                if (snap?.running != true) {
                    val ramOk = client.call { it.setRamMode(ramMode) } == true
                    if (!ramOk) {
                        ipcError.value = "无法应用工作模式，请检查守护连接"
                        if (!startGuardian) return@withLock
                    }
                }
                if (startGuardian) {
                    val armOk = client.call { it.setArmed(true) } == true
                    ipcError.value = if (armOk) null else "无法启用录音守护，请检查守护连接"
                    if (armOk) RecordingStartPolicy.startGuardian(ctx)
                }
            }
        }
    }

    fun setSpeakerAntiPollution(enabled: Boolean) =
        runIpcToggle("无法更新外放暂停设置") { it.setSpeakerAntiPollution(enabled) }

    fun setMinimalNotification(enabled: Boolean) =
        runIpcToggle("无法更新低打扰通知设置") { it.setMinimalNotification(enabled) }

    fun setHideNotification(enabled: Boolean) =
        runIpcToggle("无法更新隐藏守护通知设置") { it.setHideNotification(enabled) }

    fun setPreferHotword(enabled: Boolean) =
        runIpcToggle("无法更新免唤醒麦设置") { it.setPreferHotword(enabled) }

    fun setStealthMode(enabled: Boolean) =
        runIpcToggle("无法更新绿点隐藏设置") { it.setStealthMode(enabled) }

    fun runNativeSmokeCheck() = runNativeCheck(freezeRam = false)

    fun runRamFreezeCheck() = runNativeCheck(freezeRam = true)

    private fun runNativeCheck(freezeRam: Boolean) {
        if (!checkRunning.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch(Dispatchers.IO) {
            val label = if (freezeRam) "内存回溯" else "Opus 写入"
            try {
                val passed = performNativeCheck(freezeRam)
                val result = if (passed) "${label}通过" else "${label}失败"
                checkResult.value = result
                Log.i("EchoVaultVerify", result)
            } catch (_: IOException) {
                checkResult.value = "${label}存储不可用"
            } finally {
                checkRunning.value = false
            }
        }
    }

    private fun performNativeCheck(freezeRam: Boolean): Boolean {
        if (!NativeAudioEngine.ensureLoaded()) return false
        val context = getApplication<Application>()
        val cacheContext = if (StorageTierManager.create(context).currentTier() == StorageTier.DE_STAGING) {
            context.createDeviceProtectedStorageContext()
        } else {
            context
        }
        val directory = Files.createTempDirectory(cacheContext.cacheDir.toPath(), "ev-check-").toFile()
        var handle = 0L
        try {
            handle = NativeAudioEngine.nativeCreate(16000, 1, 24000, 120f, -42f, 0, directory.absolutePath, "amb")
            if (handle == 0L) return false
            if (freezeRam && NativeAudioEngine.nativeSetRamFlashbackMode(handle, true, 64 * 1024) != 0) return false
            val pcm = ByteBuffer.allocateDirect(16000).order(ByteOrder.LITTLE_ENDIAN)
            repeat(8000) { sample ->
                pcm.putShort((9000 * sin(2 * PI * 800 * sample / 16000)).toInt().toShort())
            }
            val now = System.currentTimeMillis()
            if (NativeAudioEngine.nativeProcessPcmDirect(handle, pcm, pcm.capacity(), now) != 0) return false
            if (freezeRam) {
                if (!directory.list().orEmpty().isEmpty()) return false
                if (NativeAudioEngine.nativeFreezeRamFlashback(handle, directory.absolutePath, now + 500) == null) {
                    return false
                }
            } else if (NativeAudioEngine.nativeFlushSegment(handle) != 0) {
                return false
            }
            val completed = NativeAudioEngine.nativePollCompletedSegment(handle) ?: return false
            val file = File(completed.filePath)
            val header = ByteArray(4)
            val read = file.inputStream().use { it.read(header) }
            return NativeAudioEngine.nativeGetStats(handle)[0] == 25L && completed.durationMs == 500L &&
                read == 4 && header.contentEquals("OggS".toByteArray()) && file.length() == completed.sizeBytes
        } finally {
            if (handle != 0L) NativeAudioEngine.nativeDestroy(handle)
            directory.deleteRecursively()
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), permission) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION") // The permission check must also run on Android 10–15.
    private fun usageAccessAllowed(context: Application): Boolean =
        context.getSystemService(AppOpsManager::class.java)?.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
        ) == AppOpsManager.MODE_ALLOWED
}
