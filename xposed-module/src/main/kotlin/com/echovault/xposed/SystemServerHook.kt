package com.echovault.xposed

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.view.KeyEvent
import com.melonhu.echovault.xposed.BuildConfig
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * system_server Xposed hooks (ADR-019):
 * - Boot health heartbeat & async policy cache via IpcBridgeClient
 * - Non-blocking PhoneWindowManager 5x-power SOS review + Vol-Down RAM flashback
 * - Domestic ROM anti-kill protection for `:guardian` (MIUI/HyperOS ProcessManager/ProcessKiller/
 *   ProcessPolicy/Greeze/SmartPower/Millet, ColorOS Hans, AOSP CachedAppOptimizer & OomAdjuster)
 *
 * Red lines:
 * - Never blocks input or AMS main locks (all IPC is async & cached).
 * - Never blocks explicit Settings Force Stop, Uninstall, emergency calls, or alarms.
 * - Allows closing/swiping away the main UI task while protecting `:guardian`.
 */
internal object SystemServerHook {
    private const val TARGET_PACKAGE = BuildConfig.TARGET_PACKAGE
    private val GUARDIAN_PROCESS = AntiKillPolicy.guardianProcessName(TARGET_PACKAGE)

    private val initialized = AtomicBoolean()
    private val heartbeatQueued = AtomicBoolean()

    @Volatile private var guardianPid: Int = -1
    @Volatile private var guardianUid: Int = -1

    // Cached reflection fields for ProcessRecord / ProcessStateRecord hot path.
    @Volatile private var prClassCached: Class<*>? = null
    @Volatile private var prProcessNameField: Field? = null
    @Volatile private var prInfoField: Field? = null
    @Volatile private var prPidField: Field? = null
    @Volatile private var prUidField: Field? = null
    @Volatile private var prStateField: Field? = null
    @Volatile private var prDirectCurAdjField: Field? = null
    @Volatile private var prDirectCurRawAdjField: Field? = null
    @Volatile private var prDirectCachedField: Field? = null
    @Volatile private var stateClassCached: Class<*>? = null
    @Volatile private var stateCurAdjField: Field? = null
    @Volatile private var stateCurRawAdjField: Field? = null
    @Volatile private var stateCachedField: Field? = null

    private class IdentityFields(
        val processName: Field?,
        val altProcessName: Field?,
        val info: Field?,
        val packageName: Field?,
        val altPackageName: Field?
    )

    private val identityFieldCache = ConcurrentHashMap<Class<*>, IdentityFields>()

    fun init(lpparam: LoadPackageParam) {
        if (lpparam.processName != "android" || !initialized.compareAndSet(false, true)) return
        val cl = lpparam.classLoader
        installHeartbeatHook(cl)
        installInputShortcutHook(cl)
        installOomAdjusterHooks(cl)
        installMiuiProcessManagerHooks(cl)
        installAmsKillHooks(cl)
        installFreezerHooks(cl)
        installNotificationRefreshHook(cl)
    }

    private fun installHeartbeatHook(cl: ClassLoader) {
        safeHookInstall("SystemServer.startOtherServices") {
            val systemServer = XposedHelpers.findClassIfExists("com.android.server.SystemServer", cl)
                ?: return@safeHookInstall
            XposedBridge.hookAllMethods(systemServer, "startOtherServices", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    if (!heartbeatQueued.compareAndSet(false, true)) return@guardCallback
                    val server = param.thisObject
                    IpcBridgeClient.sendHeartbeatAsync(XposedBridge.getXposedVersion()) {
                        XposedHelpers.findFieldIfExists(server.javaClass, "mSystemContext")?.get(server) as? Context
                    }
                }
            })
        }
    }

    private fun installInputShortcutHook(cl: ClassLoader) {
        safeHookInstall("PhoneWindowManager.interceptKeyBeforeQueueing") {
            val policy = XposedHelpers.findClassIfExists(
                "com.android.server.policy.PhoneWindowManager", cl
            ) ?: return@safeHookInstall
            val detector = DoubleTapKeyDetector()
            val power = PowerSosDetector()
            IpcBridgeClient.startShortcuts()
            XposedBridge.hookAllMethods(policy, "interceptKeyBeforeQueueing", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    val key = param.args.firstOrNull() as? KeyEvent ?: return@guardCallback
                    if (key.keyCode == KeyEvent.KEYCODE_POWER &&
                        power.observe(key.action == KeyEvent.ACTION_DOWN, key.repeatCount, key.eventTime)
                    ) IpcBridgeClient.requestSosReview()
                    if (key.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && key.action == KeyEvent.ACTION_DOWN &&
                        detector.down(key.eventTime, key.repeatCount)
                    ) IpcBridgeClient.requestFreeze()
                }
            })
        }
    }

    private fun installOomAdjusterHooks(cl: ClassLoader) {
        safeHookInstall("OomAdjuster") {
            val oomAdjuster = XposedHelpers.findClassIfExists("com.android.server.am.OomAdjuster", cl)
                ?: return@safeHookInstall
            XposedBridge.hookAllMethods(oomAdjuster, "applyOomAdjLSP", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    val app = param.args.firstOrNull() ?: return@guardCallback
                    protectGuardianOomAdj(app)
                }
            })
        }
    }

    private fun installMiuiProcessManagerHooks(cl: ClassLoader) {
        // 1. ProcessPolicy: whitelist ONLY :guardian process (never lock UI card in Recents).
        for (policyClassName in arrayOf(
            "com.android.server.am.ProcessPolicy",
            "com.miui.server.process.ProcessPolicy"
        )) {
            safeHookInstall(policyClassName) {
                val cls = XposedHelpers.findClassIfExists(policyClassName, cl) ?: return@safeHookInstall
                for (method in arrayOf("isInProcessStaticWhiteList", "isInSecretlyProtectList")) {
                    XposedBridge.hookAllMethods(cls, method, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                            if (!IpcBridgeClient.isAntiKillProtectedCached()) return@guardCallback
                            val target = param.args.firstOrNull() as? String ?: return@guardCallback
                            if (AntiKillPolicy.isGuardianProcess(target, TARGET_PACKAGE)) {
                                param.result = true
                            }
                        }
                    })
                }
            }
        }

        // 2. ProcessKiller: surgical guard allowing UI task/main kill while protecting :guardian.
        for (killerClassName in arrayOf(
            "com.android.server.am.ProcessKiller",
            "com.miui.server.process.ProcessKiller"
        )) {
            safeHookInstall(killerClassName) {
                val cls = XposedHelpers.findClassIfExists(killerClassName, cl) ?: return@safeHookInstall
                hookKillMethods(
                    cls,
                    forceStopMethods = arrayOf("forceStopPackage", "killPackageProcesses"),
                    processKillMethods = arrayOf("killApplication", "killBackgroundApplication", "killProcess")
                )
            }
        }

        // 3. ProcessManagerService: strip EchoVault from multi-app clean maps & guard kill entrypoints.
        for (pmsClassName in arrayOf(
            "com.android.server.am.ProcessManagerService",
            "com.miui.server.process.ProcessManagerService"
        )) {
            safeHookInstall(pmsClassName) {
                val cls = XposedHelpers.findClassIfExists(pmsClassName, cl) ?: return@safeHookInstall
                hookKillMethods(
                    cls,
                    forceStopMethods = arrayOf("forceStopPackage", "killBackgroundProcesses"),
                    processKillMethods = arrayOf("killApplication", "killProcess")
                )
                XposedBridge.hookAllMethods(cls, "kill", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                        val config = param.args.firstOrNull() ?: return@guardCallback
                        handleMiuiProcessConfig(config)
                    }
                })
            }
        }
    }

    private fun installAmsKillHooks(cl: ClassLoader) {
        safeHookInstall("ActivityManagerService") {
            val ams = XposedHelpers.findClassIfExists("com.android.server.am.ActivityManagerService", cl)
                ?: return@safeHookInstall
            XposedBridge.hookAllMethods(ams, "killBackgroundProcesses", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    val pkg = param.args.firstOrNull() as? String ?: return@guardCallback
                    val decision = AntiKillPolicy.decideProcessKill(
                        targetPackage = TARGET_PACKAGE,
                        packageName = pkg,
                        processName = null,
                        reason = "background",
                        isPackageWideForceStop = true,
                        antiKillProtected = IpcBridgeClient.isAntiKillProtectedCached()
                    )
                    if (decision == KillDecision.BLOCK_PACKAGE_FORCE_STOP) {
                        IpcBridgeClient.refreshSystemPolicyAsync()
                        skipWithSafeReturn(param)
                    }
                }
            })
            XposedBridge.hookAllMethods(ams, "appDiedLocked", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    val app = param.args.firstOrNull() ?: return@guardCallback
                    val (_, procName) = extractTargetIdentity(arrayOf(app))
                    if (AntiKillPolicy.isGuardianProcess(procName, TARGET_PACKAGE)) {
                        ensureProcessRecordFields(app.javaClass)
                        val dyingPid = prPidField?.getInt(app) ?: (param.args.getOrNull(1) as? Int ?: -1)
                        if (dyingPid <= 0 || dyingPid == guardianPid) {
                            guardianPid = -1
                        }
                    }
                }
            })
            XposedBridge.hookAllMethods(ams, "forceStopPackageLocked", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    val pkg = param.args.firstOrNull() as? String ?: return@guardCallback
                    if (pkg != TARGET_PACKAGE) return@guardCallback
                    val reason = extractReason(param.args)
                    val decision = AntiKillPolicy.decideProcessKill(
                        targetPackage = TARGET_PACKAGE,
                        packageName = pkg,
                        processName = null,
                        reason = reason,
                        isPackageWideForceStop = true,
                        antiKillProtected = IpcBridgeClient.isAntiKillProtectedCached()
                    )
                    if (decision == KillDecision.BLOCK_PACKAGE_FORCE_STOP) {
                        IpcBridgeClient.refreshSystemPolicyAsync()
                        skipWithSafeReturn(param)
                    }
                }
            })
        }
    }

    private fun installFreezerHooks(cl: ClassLoader) {
        val targets = arrayOf(
            "com.miui.server.greeze.GreezeManagerService" to arrayOf("freezeProcess", "freezePids", "freezeUids", "freezeApp"),
            "com.miui.server.greeze.FreezeUtils" to arrayOf("freezePid", "freezeProcess"),
            "com.miui.server.smartpower.SmartPowerService" to arrayOf("freezeProcess", "hibernateProcess", "killProcess"),
            "com.android.server.am.SmartPowerService" to arrayOf("freezeProcess", "hibernateProcess", "killProcess"),
            "com.miui.server.smartpower.AppStateManager" to arrayOf("freezeProcess", "hibernateProcess", "killProcess"),
            "com.android.server.am.MilletManager" to arrayOf("freezePid", "freezeProcess", "freezeUid"),
            "com.miui.powerkeeper.millet.MilletManager" to arrayOf("freezePid", "freezeProcess", "freezeUid"),
            "com.android.server.am.CachedAppOptimizer" to arrayOf("freezeAppAsyncLSP", "freezeAppAsyncInternalLSP"),
            "com.oplus.hans.HansManager" to arrayOf("freeze", "hansFreeze"),
            "com.android.server.am.OplusHansManager" to arrayOf("freeze", "hansFreeze")
        )
        for ((className, methods) in targets) {
            safeHookInstall(className) {
                val cls = XposedHelpers.findClassIfExists(className, cl) ?: return@safeHookInstall
                for (methodName in methods) {
                    XposedBridge.hookAllMethods(cls, methodName, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                            handleFreezeInvocation(param, methodName)
                        }
                    })
                }
            }
        }
    }

    private fun installNotificationRefreshHook(cl: ClassLoader) {
        safeHookInstall("NotificationManagerService.refreshPolicy") {
            val nms = XposedHelpers.findClassIfExists(
                "com.android.server.notification.NotificationManagerService", cl
            ) ?: return@safeHookInstall
            XposedBridge.hookAllMethods(nms, "enqueueNotificationInternal", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    val pkg = param.args.firstOrNull() as? String ?: return@guardCallback
                    if (pkg == TARGET_PACKAGE) {
                        IpcBridgeClient.refreshSystemPolicyAsync()
                    }
                }
            })
        }
    }

    private fun hookKillMethods(
        cls: Class<*>,
        forceStopMethods: Array<String>,
        processKillMethods: Array<String>
    ) {
        for (methodName in forceStopMethods) {
            XposedBridge.hookAllMethods(cls, methodName, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    handleKillInvocation(param, isPackageWideForceStop = true)
                }
            })
        }
        for (methodName in processKillMethods) {
            XposedBridge.hookAllMethods(cls, methodName, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = guardCallback {
                    handleKillInvocation(param, isPackageWideForceStop = false)
                }
            })
        }
    }

    private fun handleKillInvocation(param: XC_MethodHook.MethodHookParam, isPackageWideForceStop: Boolean) {
        val protected = IpcBridgeClient.isAntiKillProtectedCached()
        if (!protected) return
        val (pkgName, procName) = extractTargetIdentity(param.args)
        if (!AntiKillPolicy.isTargetPackageProcess(pkgName, procName, TARGET_PACKAGE)) return

        val reason = extractReason(param.args)
        // Package-wide forceStop without an explicit reason may come from Settings App Info; never block it.
        // Single-process ProcessKiller calls without reason come from Recents/background cleaners.
        val effectiveReason = if (isPackageWideForceStop) reason else (reason ?: "SwipeUpClean")
        val decision = AntiKillPolicy.decideProcessKill(
            targetPackage = TARGET_PACKAGE,
            packageName = pkgName,
            processName = procName,
            reason = effectiveReason,
            isPackageWideForceStop = isPackageWideForceStop,
            antiKillProtected = protected
        )
        if (decision != KillDecision.ALLOW) {
            IpcBridgeClient.refreshSystemPolicyAsync()
            skipWithSafeReturn(param)
        }
    }

    private fun handleMiuiProcessConfig(config: Any) {
        if (!IpcBridgeClient.isAntiKillProtectedCached()) return
        val policy = runCatching { XposedHelpers.callMethod(config, "getPolicy") as? Int }.getOrNull() ?: return
        if (!AntiKillPolicy.isProtectedProcessConfigPolicy(policy)) return
        // Strip EchoVault from multi-app cleanup maps (OneKeyClean / LockScreenClean / AutoClean).
        // Single-app SwipeUpClean still proceeds so Recents removes the UI task while ProcessKiller protects :guardian.
        val maps = runCatching { XposedHelpers.callMethod(config, "getKillingPackageMaps") }.getOrNull()
        if (maps is MutableMap<*, *>) {
            for (value in maps.values) {
                if (value is MutableCollection<*>) {
                    runCatching { value.remove(TARGET_PACKAGE) }
                }
            }
        }
    }

    private fun handleFreezeInvocation(param: XC_MethodHook.MethodHookParam, methodName: String) {
        val protected = IpcBridgeClient.isAntiKillProtectedCached()
        if (!protected) return
        val gPid = guardianPid
        val gUid = guardianUid

        for (i in param.args.indices) {
            val arg = param.args[i] ?: continue
            if (arg is IntArray) {
                if (methodName.contains("Uid", ignoreCase = true)) {
                    val filtered = AntiKillPolicy.filterFreezeUids(arg, gUid, gPid, protected)
                    if (filtered != null) {
                        if (filtered.isEmpty()) {
                            skipWithSafeReturn(param)
                        } else {
                            param.args[i] = filtered
                        }
                        return
                    }
                } else {
                    val filtered = AntiKillPolicy.filterFreezePids(arg, gPid, protected)
                    if (filtered != null) {
                        if (filtered.isEmpty()) {
                            skipWithSafeReturn(param)
                        } else {
                            param.args[i] = filtered
                        }
                        return
                    }
                }
            }
        }

        val (pkgName, procName) = extractTargetIdentity(param.args)
        val firstInt = param.args.firstOrNull { it is Int } as? Int ?: -1
        val targetPid = if (methodName.contains("Uid", ignoreCase = true)) {
            if (gUid > 0 && firstInt == gUid) gPid else -1
        } else {
            firstInt
        }
        if (AntiKillPolicy.shouldBlockFreeze(TARGET_PACKAGE, pkgName, procName, targetPid, gPid, protected)) {
            skipWithSafeReturn(param)
        }
    }

    private fun protectGuardianOomAdj(app: Any) {
        ensureProcessRecordFields(app.javaClass)
        val processName = prProcessNameField?.get(app) as? String ?: return
        if (!AntiKillPolicy.isGuardianProcess(processName, TARGET_PACKAGE)) return

        val pid = prPidField?.getInt(app) ?: -1
        guardianPid = if (pid > 0) pid else -1
        val uid = prUidField?.getInt(app) ?: -1
        if (uid > 0) guardianUid = uid

        val protected = IpcBridgeClient.isAntiKillProtectedCached()
        if (!protected) return

        val stateObj = prStateField?.get(app)
        if (stateObj != null) {
            ensureStateFields(stateObj.javaClass)
            val adjField = stateCurAdjField ?: return
            val curAdj = adjField.getInt(stateObj)
            if (AntiKillPolicy.shouldProtectOomAdj(TARGET_PACKAGE, processName, curAdj, true)) {
                adjField.setInt(stateObj, AntiKillPolicy.PROTECTED_OOM_ADJ)
                stateCurRawAdjField?.let { raw ->
                    if (raw.getInt(stateObj) > AntiKillPolicy.PROTECTED_OOM_ADJ) {
                        raw.setInt(stateObj, AntiKillPolicy.PROTECTED_OOM_ADJ)
                    }
                }
                stateCachedField?.setBoolean(stateObj, false)
            }
        } else {
            val adjField = prDirectCurAdjField ?: return
            val curAdj = adjField.getInt(app)
            if (AntiKillPolicy.shouldProtectOomAdj(TARGET_PACKAGE, processName, curAdj, true)) {
                adjField.setInt(app, AntiKillPolicy.PROTECTED_OOM_ADJ)
                prDirectCurRawAdjField?.let { raw ->
                    if (raw.getInt(app) > AntiKillPolicy.PROTECTED_OOM_ADJ) {
                        raw.setInt(app, AntiKillPolicy.PROTECTED_OOM_ADJ)
                    }
                }
                prDirectCachedField?.setBoolean(app, false)
            }
        }
    }

    private fun ensureProcessRecordFields(cls: Class<*>) {
        if (prClassCached === cls) return
        prProcessNameField = findAccessibleField(cls, "processName")
        prInfoField = findAccessibleField(cls, "info")
        prPidField = findAccessibleField(cls, "mPid") ?: findAccessibleField(cls, "pid")
        prUidField = findAccessibleField(cls, "uid")
        prStateField = findAccessibleField(cls, "mState")
        prDirectCurAdjField = findAccessibleField(cls, "curAdj")
        prDirectCurRawAdjField = findAccessibleField(cls, "curRawAdj")
        prDirectCachedField = findAccessibleField(cls, "cached")
        prClassCached = cls
    }

    private fun ensureStateFields(stateCls: Class<*>) {
        if (stateClassCached === stateCls) return
        stateCurAdjField = findAccessibleField(stateCls, "mCurAdj")
        stateCurRawAdjField = findAccessibleField(stateCls, "mCurRawAdj")
        stateCachedField = findAccessibleField(stateCls, "mCached")
        stateClassCached = stateCls
    }

    private fun findAccessibleField(cls: Class<*>, name: String): Field? =
        XposedHelpers.findFieldIfExists(cls, name)?.apply { isAccessible = true }

    private fun shouldInspectForIdentity(arg: Any): Boolean =
        arg !is Number && arg !is Boolean && arg !is Char && arg !is IBinder &&
            arg !is Collection<*> && arg !is Map<*, *> && !arg.javaClass.isArray && !arg.javaClass.isPrimitive

    private fun identityFieldsFor(cls: Class<*>): IdentityFields =
        identityFieldCache.computeIfAbsent(cls) { c ->
            IdentityFields(
                processName = findAccessibleField(c, "processName"),
                altProcessName = findAccessibleField(c, "mProcessName"),
                info = findAccessibleField(c, "info"),
                packageName = findAccessibleField(c, "packageName"),
                altPackageName = findAccessibleField(c, "mPackageName")
            )
        }

    private fun extractTargetIdentity(args: Array<Any?>): Pair<String?, String?> {
        var pkg: String? = null
        var proc: String? = null
        for (arg in args) {
            if (arg == null) continue
            if (arg is String) {
                if (arg == TARGET_PACKAGE && pkg == null) pkg = arg
                else if (arg.startsWith("$TARGET_PACKAGE:") && proc == null) proc = arg
                continue
            }
            if (!shouldInspectForIdentity(arg)) continue
            val fields = identityFieldsFor(arg.javaClass)
            val pName = fields.processName?.get(arg) as? String
                ?: fields.altProcessName?.get(arg) as? String
            if (pName != null && proc == null) proc = pName
            val info = fields.info?.get(arg) as? ApplicationInfo
            if (info?.packageName != null && pkg == null) pkg = info.packageName
            val rawPkg = fields.packageName?.get(arg) as? String
                ?: fields.altPackageName?.get(arg) as? String
            if (rawPkg != null && pkg == null) pkg = rawPkg
        }
        return pkg to proc
    }

    private fun extractReason(args: Array<Any?>): String? {
        var fallback: String? = null
        for (i in args.indices) {
            val s = args[i] as? String ?: continue
            if (s == TARGET_PACKAGE || s.startsWith("$TARGET_PACKAGE:")) continue
            if (AntiKillPolicy.isExplicitUserForceStopOrUninstall(s) ||
                AntiKillPolicy.isBackgroundCleanReason(s)
            ) return s
            if (fallback == null && !looksLikeBarePackageName(s)) fallback = s
        }
        return fallback
    }

    private fun looksLikeBarePackageName(value: String): Boolean {
        if (value.isEmpty() || value.contains(' ') || !value.contains('.')) return false
        return value.all { it.isLetterOrDigit() || it == '.' || it == '_' }
    }

    private fun skipWithSafeReturn(param: XC_MethodHook.MethodHookParam) {
        val returnType = (param.method as? Method)?.returnType
        param.result = when {
            returnType == Boolean::class.javaPrimitiveType || returnType == Boolean::class.javaObjectType -> false
            returnType == Int::class.javaPrimitiveType || returnType == Int::class.javaObjectType -> 0
            returnType == Long::class.javaPrimitiveType || returnType == Long::class.javaObjectType -> 0L
            returnType != null && List::class.java.isAssignableFrom(returnType) -> emptyList<Any>()
            else -> null
        }
    }

    private fun safeHookInstall(name: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is VirtualMachineError) throw error
            HookEntry.log("$name hook unavailable")
        }
    }
}

// A callback runs after hook registration and needs its own compatibility boundary.
internal inline fun guardCallback(action: () -> Unit) {
    try {
        action()
    } catch (error: Throwable) {
        if (error is VirtualMachineError) throw error
        // Incompatible ROM signatures or reflective errors must not escape into system_server.
    }
}
