package com.melonhu.echovault.ipc

import android.content.Context
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal data class ScopedAppInfo(
    val packageName: String,
    val displayName: String,
    val isSystemTarget: Boolean,
    val running: Boolean
)

internal data class LsposedServiceSnapshot(
    val bound: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val scopePackages: List<String> = emptyList(),
    val runningProcesses: List<String> = emptyList(),
    val scopedApps: List<ScopedAppInfo> = emptyList()
) {
    val hasSystemScope: Boolean
        get() = "system" in scopePackages || "android" in scopePackages

    val hasSystemUiScope: Boolean
        get() = "com.android.systemui" in scopePackages

    val voipScopedPackages: List<String>
        get() = scopePackages.filterNot { isReservedSystemScope(it) }

    companion object {
        fun isReservedSystemScope(pkg: String): Boolean =
            pkg == "system" || pkg == "android" || pkg == "com.android.systemui"
    }
}

/**
 * Connects to the modern libxposed API 102 XposedService in the main app process.
 * Reads authoritative framework info, checked module scope (`getScope()`), and running targets
 * (`getRunningTargets()`), and automatically mirrors scoped user apps to DE VoIP hook policy.
 */
internal object LsposedServiceBridge {
    private const val TAG = "LsposedServiceBridge"
    private val registered = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var appContext: Context? = null
    @Volatile private var activeService: XposedService? = null

    private val mutable = MutableStateFlow(LsposedServiceSnapshot())
    val state: StateFlow<LsposedServiceSnapshot> = mutable.asStateFlow()

    private val knownLabels = mapOf(
        "system" to "系统框架 (System Server)",
        "android" to "系统框架 (Android)",
        "com.android.systemui" to "系统界面 (SystemUI)",
        "com.tencent.mm" to "微信 (WeChat)",
        "com.tencent.mobileqq" to "QQ",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram Web",
        "com.whatsapp" to "WhatsApp",
        "com.ss.android.lark" to "飞书",
        "com.alibaba.android.rimet" to "钉钉",
        "com.discord" to "Discord",
        "com.tencent.wemeet.app" to "腾讯会议"
    )

    fun register(context: Context) {
        appContext = context.applicationContext
        if (!registered.compareAndSet(false, true)) return
        runCatching {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    activeService = service
                    scope.launch { pullFromService(service) }
                }

                override fun onServiceDied(service: XposedService) {
                    if (activeService === service) activeService = null
                    mutable.value = LsposedServiceSnapshot(bound = false)
                }
            })
        }.onFailure {
            Log.w(TAG, "XposedServiceHelper registration unavailable")
        }
    }

    fun refresh(context: Context? = null) {
        if (context != null) appContext = context.applicationContext
        val service = activeService ?: return
        scope.launch { pullFromService(service) }
    }

    fun resolveLabel(context: Context?, pkg: String): String {
        knownLabels[pkg]?.let { return it }
        if (context != null) {
            runCatching {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                val label = context.packageManager.getApplicationLabel(info).toString().trim()
                if (label.isNotEmpty() && label != pkg) return label
            }
        }
        return pkg
    }

    private suspend fun pullFromService(service: XposedService) {
        val ctx = appContext
        val snap = runCatching {
            val api = service.apiVersion
            val fwName = service.frameworkName
            val fwVer = service.frameworkVersion
            val rawScope = service.scope.distinct()
            val running = if (api >= XposedService.API_102) {
                runCatching { service.runningTargets.map { it.processName }.distinct() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val runningSet = running.toSet()
            val appEntries = rawScope
                .filterNot { ctx != null && it == ctx.packageName }
                .sortedWith(
                    compareBy<String>(
                        {
                            when (it) {
                                "system", "android" -> 0
                                "com.android.systemui" -> 1
                                else -> 2
                            }
                        },
                        { it }
                    )
                )
                .map { pkg ->
                    val isSys = LsposedServiceSnapshot.isReservedSystemScope(pkg)
                    val isRunning = when (pkg) {
                        "system", "android" -> "android" in runningSet || "system_server" in runningSet
                        else -> runningSet.any { proc -> proc == pkg || proc.startsWith("$pkg:") }
                    }
                    ScopedAppInfo(
                        packageName = pkg,
                        displayName = resolveLabel(ctx, pkg),
                        isSystemTarget = isSys,
                        running = isRunning
                    )
                }
            LsposedServiceSnapshot(
                bound = true,
                frameworkName = fwName,
                frameworkVersion = fwVer,
                apiVersion = api,
                scopePackages = rawScope,
                runningProcesses = running,
                scopedApps = appEntries
            )
        }.getOrNull() ?: return

        mutable.value = snap

        // Sync LSPosed-checked user apps strictly through :guardian's single-point GuardianControlService.
        if (ctx != null) {
            val voipPkgs = snap.voipScopedPackages
                .filterNot { it == ctx.packageName }
                .toSet()
            val synced = runCatching {
                GuardianControlClient(ctx).call { it.setVoipHookPackages(voipPkgs.toTypedArray()) }
            }.getOrNull() == true
            if (!synced) {
                Log.w(TAG, "Failed to sync VoIP hook packages to guardian service")
            }
        }
    }
}
