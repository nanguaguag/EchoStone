package com.echovault.xposed

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.view.KeyEvent
import com.melonhu.echovault.xposed.BuildConfig
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * system_server libxposed API 102 hooks (ADR-019):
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
    private const val EXTRA_HIDE_GUARDIAN_NOTIFICATION = "echovault_hide_guardian_notification"

    private val initialized = AtomicBoolean()
    private val heartbeatQueued = AtomicBoolean()

    @Volatile private var guardianPid: Int = -1
    @Volatile private var guardianUid: Int = -1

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

    fun init(module: XposedInterface, cl: ClassLoader) {
        if (!initialized.compareAndSet(false, true)) return
        installHeartbeatHook(module, cl)
        installInputShortcutHook(module, cl)
        installOomAdjusterHooks(module, cl)
        installMiuiProcessManagerHooks(module, cl)
        installAmsKillHooks(module, cl)
        installFreezerHooks(module, cl)
        installNotificationRefreshHook(module, cl)
    }

    private fun installHeartbeatHook(module: XposedInterface, cl: ClassLoader) {
        safeHookInstall("SystemServer.startOtherServices") {
            val systemServer = XposedReflect.findClassOrNull("com.android.server.SystemServer", cl)
                ?: return@safeHookInstall
            XposedReflect.hookAllMethods(module, systemServer, "startOtherServices", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    guardCallback {
                        if (!heartbeatQueued.compareAndSet(false, true)) return@guardCallback
                        val server = chain.thisObject ?: return@guardCallback
                        IpcBridgeClient.sendHeartbeatAsync(module.apiVersion) {
                            XposedReflect.findFieldOrNull(server.javaClass, "mSystemContext")?.get(server) as? Context
                        }
                    }
                    return result
                }
            })
        }
    }

    private fun installInputShortcutHook(module: XposedInterface, cl: ClassLoader) {
        safeHookInstall("PhoneWindowManager.interceptKeyBeforeQueueing") {
            val policy = XposedReflect.findClassOrNull("com.android.server.policy.PhoneWindowManager", cl)
                ?: return@safeHookInstall
            val detector = DoubleTapKeyDetector()
            val power = PowerSosDetector()
            IpcBridgeClient.startShortcuts()
            XposedReflect.hookAllMethods(module, policy, "interceptKeyBeforeQueueing", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    guardCallback {
                        val key = chain.args.firstOrNull() as? KeyEvent ?: return@guardCallback
                        if (key.keyCode == KeyEvent.KEYCODE_POWER &&
                            power.observe(key.action == KeyEvent.ACTION_DOWN, key.repeatCount, key.eventTime)
                        ) IpcBridgeClient.requestSosReview()
                        if (key.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && key.action == KeyEvent.ACTION_DOWN &&
                            detector.down(key.eventTime, key.repeatCount)
                        ) IpcBridgeClient.requestFreeze()
                    }
                    return chain.proceed()
                }
            })
        }
    }

    private fun installOomAdjusterHooks(module: XposedInterface, cl: ClassLoader) {
        safeHookInstall("OomAdjuster") {
            val oomAdjuster = XposedReflect.findClassOrNull("com.android.server.am.OomAdjuster", cl)
                ?: return@safeHookInstall
            XposedReflect.hookAllMethods(module, oomAdjuster, "applyOomAdjLSP", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    guardCallback {
                        val app = chain.args.firstOrNull() ?: return@guardCallback
                        protectGuardianOomAdj(app)
                    }
                    return chain.proceed()
                }
            })
        }
    }

    private fun installMiuiProcessManagerHooks(module: XposedInterface, cl: ClassLoader) {
        for (policyClassName in arrayOf(
            "com.android.server.am.ProcessPolicy",
            "com.miui.server.process.ProcessPolicy"
        )) {
            safeHookInstall(policyClassName) {
                val cls = XposedReflect.findClassOrNull(policyClassName, cl) ?: return@safeHookInstall
                for (method in arrayOf("isInProcessStaticWhiteList", "isInSecretlyProtectList")) {
                    XposedReflect.hookAllMethods(module, cls, method, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            var overrideTrue = false
                            guardCallback {
                                if (!IpcBridgeClient.isAntiKillProtectedCached()) return@guardCallback
                                val target = chain.args.firstOrNull() as? String ?: return@guardCallback
                                if (AntiKillPolicy.isGuardianProcess(target, TARGET_PACKAGE)) {
                                    overrideTrue = true
                                }
                            }
                            return if (overrideTrue) true else chain.proceed()
                        }
                    })
                }
            }
        }

        for (killerClassName in arrayOf(
            "com.android.server.am.ProcessKiller",
            "com.miui.server.process.ProcessKiller"
        )) {
            safeHookInstall(killerClassName) {
                val cls = XposedReflect.findClassOrNull(killerClassName, cl) ?: return@safeHookInstall
                hookKillMethods(
                    module,
                    cls,
                    forceStopMethods = arrayOf("forceStopPackage", "killPackageProcesses"),
                    processKillMethods = arrayOf("killApplication", "killBackgroundApplication", "killProcess")
                )
            }
        }

        for (pmsClassName in arrayOf(
            "com.android.server.am.ProcessManagerService",
            "com.miui.server.process.ProcessManagerService"
        )) {
            safeHookInstall(pmsClassName) {
                val cls = XposedReflect.findClassOrNull(pmsClassName, cl) ?: return@safeHookInstall
                hookKillMethods(
                    module,
                    cls,
                    forceStopMethods = arrayOf("forceStopPackage", "killBackgroundProcesses"),
                    processKillMethods = arrayOf("killApplication", "killProcess")
                )
                XposedReflect.hookAllMethods(module, cls, "kill", object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        guardCallback {
                            val config = chain.args.firstOrNull() ?: return@guardCallback
                            handleMiuiProcessConfig(config)
                        }
                        return chain.proceed()
                    }
                })
            }
        }
    }

    private fun installAmsKillHooks(module: XposedInterface, cl: ClassLoader) {
        safeHookInstall("ActivityManagerService") {
            val ams = XposedReflect.findClassOrNull("com.android.server.am.ActivityManagerService", cl)
                ?: return@safeHookInstall
            XposedReflect.hookAllMethods(module, ams, "killBackgroundProcesses", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var block = false
                    guardCallback {
                        val pkg = chain.args.firstOrNull() as? String ?: return@guardCallback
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
                            block = true
                        }
                    }
                    return if (block) safeReturnFor(chain) else chain.proceed()
                }
            })
            XposedReflect.hookAllMethods(module, ams, "appDiedLocked", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var isGuardian = false
                    var dyingPid = -1
                    guardCallback {
                        val app = chain.args.firstOrNull() ?: return@guardCallback
                        val (_, procName) = extractTargetIdentity(listOf(app))
                        if (AntiKillPolicy.isGuardianProcess(procName, TARGET_PACKAGE)) {
                            isGuardian = true
                            ensureProcessRecordFields(app.javaClass)
                            dyingPid = prPidField?.getInt(app) ?: (chain.args.getOrNull(1) as? Int ?: -1)
                        }
                    }
                    val result = chain.proceed()
                    guardCallback {
                        if (isGuardian && (dyingPid <= 0 || dyingPid == guardianPid)) {
                            guardianPid = -1
                        }
                    }
                    return result
                }
            })
            XposedReflect.hookAllMethods(module, ams, "forceStopPackageLocked", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var block = false
                    guardCallback {
                        val pkg = chain.args.firstOrNull() as? String ?: return@guardCallback
                        if (pkg != TARGET_PACKAGE) return@guardCallback
                        val reason = extractReason(chain.args)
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
                            block = true
                        }
                    }
                    return if (block) safeReturnFor(chain) else chain.proceed()
                }
            })
        }
    }

    private fun installFreezerHooks(module: XposedInterface, cl: ClassLoader) {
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
                val cls = XposedReflect.findClassOrNull(className, cl) ?: return@safeHookInstall
                for (methodName in methods) {
                    XposedReflect.hookAllMethods(module, cls, methodName, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            var block = false
                            var replacedArgs: Array<Any?>? = null
                            guardCallback {
                                val action = decideFreezeAction(chain.args, methodName)
                                block = action.block
                                replacedArgs = action.replacedArgs
                            }
                            if (block) return safeReturnFor(chain)
                            val updated = replacedArgs
                            return if (updated != null) chain.proceed(updated) else chain.proceed()
                        }
                    })
                }
            }
        }
    }

    private fun installNotificationRefreshHook(module: XposedInterface, cl: ClassLoader) {
        safeHookInstall("NotificationManagerService.refreshPolicy") {
            val nms = XposedReflect.findClassOrNull(
                "com.android.server.notification.NotificationManagerService", cl
            ) ?: return@safeHookInstall
            XposedReflect.hookAllMethods(module, nms, "enqueueNotificationInternal", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var suppress = false
                    guardCallback {
                        val pkg = chain.args.firstOrNull() as? String ?: return@guardCallback
                        if (pkg != TARGET_PACKAGE) return@guardCallback
                        IpcBridgeClient.refreshSystemPolicyAsync()
                        val notification = chain.args.firstOrNull { it is Notification } as? Notification
                            ?: return@guardCallback
                        val extraHide = notification.extras?.getBoolean(EXTRA_HIDE_GUARDIAN_NOTIFICATION, false) == true
                        val hideEnabled = IpcBridgeClient.isHideNotificationCached() || extraHide
                        if (AntiKillPolicy.shouldHideGuardianNotification(
                                TARGET_PACKAGE, pkg, notification.channelId, hideEnabled
                            )
                        ) {
                            suppress = true
                        }
                    }
                    return if (suppress) null else chain.proceed()
                }
            })
        }
    }

    private fun hookKillMethods(
        module: XposedInterface,
        cls: Class<*>,
        forceStopMethods: Array<String>,
        processKillMethods: Array<String>
    ) {
        for (methodName in forceStopMethods) {
            XposedReflect.hookAllMethods(module, cls, methodName, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var block = false
                    guardCallback { block = shouldBlockKill(chain.args, isPackageWideForceStop = true) }
                    return if (block) safeReturnFor(chain) else chain.proceed()
                }
            })
        }
        for (methodName in processKillMethods) {
            XposedReflect.hookAllMethods(module, cls, methodName, object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var block = false
                    guardCallback { block = shouldBlockKill(chain.args, isPackageWideForceStop = false) }
                    return if (block) safeReturnFor(chain) else chain.proceed()
                }
            })
        }
    }

    private fun shouldBlockKill(args: List<Any?>, isPackageWideForceStop: Boolean): Boolean {
        val protected = IpcBridgeClient.isAntiKillProtectedCached()
        if (!protected) return false
        val (pkgName, procName) = extractTargetIdentity(args)
        if (!AntiKillPolicy.isTargetPackageProcess(pkgName, procName, TARGET_PACKAGE)) return false

        val reason = extractReason(args)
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
            return true
        }
        return false
    }

    private fun handleMiuiProcessConfig(config: Any) {
        if (!IpcBridgeClient.isAntiKillProtectedCached()) return
        val policy = XposedReflect.callNoArgMethodOrNull(config, "getPolicy") as? Int ?: return
        if (!AntiKillPolicy.isProtectedProcessConfigPolicy(policy)) return
        val maps = XposedReflect.callNoArgMethodOrNull(config, "getKillingPackageMaps")
        if (maps is MutableMap<*, *>) {
            for (value in maps.values) {
                if (value is MutableCollection<*>) {
                    runCatching { value.remove(TARGET_PACKAGE) }
                }
            }
        }
    }

    private class FreezeAction(val block: Boolean, val replacedArgs: Array<Any?>? = null)

    private fun decideFreezeAction(args: List<Any?>, methodName: String): FreezeAction {
        val protected = IpcBridgeClient.isAntiKillProtectedCached()
        if (!protected) return FreezeAction(false)
        val gPid = guardianPid
        val gUid = guardianUid

        for (i in args.indices) {
            val arg = args[i] ?: continue
            if (arg is IntArray) {
                val filtered = if (methodName.contains("Uid", ignoreCase = true)) {
                    AntiKillPolicy.filterFreezeUids(arg, gUid, gPid, protected)
                } else {
                    AntiKillPolicy.filterFreezePids(arg, gPid, protected)
                }
                if (filtered != null) {
                    if (filtered.isEmpty()) return FreezeAction(block = true)
                    val copy = args.toTypedArray()
                    copy[i] = filtered
                    return FreezeAction(block = false, replacedArgs = copy)
                }
            }
        }

        val (pkgName, procName) = extractTargetIdentity(args)
        val firstInt = args.firstOrNull { it is Int } as? Int ?: -1
        val targetPid = if (methodName.contains("Uid", ignoreCase = true)) {
            if (gUid > 0 && firstInt == gUid) gPid else -1
        } else {
            firstInt
        }
        return FreezeAction(
            block = AntiKillPolicy.shouldBlockFreeze(TARGET_PACKAGE, pkgName, procName, targetPid, gPid, protected)
        )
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
        XposedReflect.findFieldOrNull(cls, name)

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

    internal fun extractTargetIdentity(args: List<Any?>): Pair<String?, String?> {
        var fallbackPkg: String? = null
        var fallbackProc: String? = null
        var targetPkg: String? = null
        var targetProc: String? = null
        for (arg in args) {
            if (arg == null) continue
            if (arg is String) {
                if (arg == TARGET_PACKAGE) {
                    targetPkg = arg
                } else if (arg.startsWith("$TARGET_PACKAGE:")) {
                    targetProc = arg
                    targetPkg = TARGET_PACKAGE
                } else if (looksLikeBarePackageName(arg) && fallbackPkg == null) {
                    fallbackPkg = arg
                }
                continue
            }
            if (!shouldInspectForIdentity(arg)) continue
            val fields = identityFieldsFor(arg.javaClass)
            val pName = fields.processName?.get(arg) as? String
                ?: fields.altProcessName?.get(arg) as? String
            if (pName != null) {
                if (AntiKillPolicy.isGuardianProcess(pName, TARGET_PACKAGE) ||
                    pName == TARGET_PACKAGE || pName.startsWith("$TARGET_PACKAGE:")
                ) {
                    targetProc = pName
                } else if (fallbackProc == null) {
                    fallbackProc = pName
                }
            }
            val info = fields.info?.get(arg) as? ApplicationInfo
            val pkgCandidate = info?.packageName
                ?: (fields.packageName?.get(arg) as? String)
                ?: (fields.altPackageName?.get(arg) as? String)
            if (pkgCandidate != null) {
                if (pkgCandidate == TARGET_PACKAGE) {
                    targetPkg = TARGET_PACKAGE
                } else if (fallbackPkg == null) {
                    fallbackPkg = pkgCandidate
                }
            }
        }
        return (targetPkg ?: fallbackPkg) to (targetProc ?: fallbackProc)
    }

    private fun extractReason(args: List<Any?>): String? {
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

    private fun safeReturnFor(chain: XposedInterface.Chain): Any? =
        safeReturnForReturnType((chain.executable as? Method)?.returnType)

    internal fun safeReturnForReturnType(returnType: Class<*>?): Any? {
        return when {
            returnType == Boolean::class.javaPrimitiveType || returnType == Boolean::class.javaObjectType -> false
            returnType == Int::class.javaPrimitiveType || returnType == Int::class.javaObjectType -> 0
            returnType == Long::class.javaPrimitiveType || returnType == Long::class.javaObjectType -> 0L
            returnType != null && ArrayList::class.java.isAssignableFrom(returnType) -> ArrayList<Any>()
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
