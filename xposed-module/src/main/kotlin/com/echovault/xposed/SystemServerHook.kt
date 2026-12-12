package com.echovault.xposed

import android.content.Context
import android.view.KeyEvent
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.util.concurrent.atomic.AtomicBoolean

/**
 * V1 system_server hook sends a health signal when Android starts its services.
 * - V2: PhoneWindowManager 5x-power SOS review + double-tap volume-down RAM flashback flush
 * - System emergency behavior and privacy indicators remain untouched.
 * All input/key interception must stay non-blocking and dispatch via IpcBridgeClient.
 */
internal object SystemServerHook {
    private val initialized = AtomicBoolean()
    private val heartbeatQueued = AtomicBoolean()

    fun init(lpparam: LoadPackageParam) {
        if (lpparam.processName != "android" || !initialized.compareAndSet(false, true)) return
        try {
            val systemServer = XposedHelpers.findClass("com.android.server.SystemServer", lpparam.classLoader)
            XposedBridge.hookAllMethods(systemServer, "startOtherServices", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = guardCallback {
                    if (!heartbeatQueued.compareAndSet(false, true)) return@guardCallback
                    val server = param.thisObject
                    IpcBridgeClient.sendHeartbeatAsync(XposedBridge.getXposedVersion()) {
                        XposedHelpers.findFieldIfExists(server.javaClass, "mSystemContext")?.get(server) as? Context
                    }
                }
            })
            val policy = XposedHelpers.findClassIfExists(
                "com.android.server.policy.PhoneWindowManager", lpparam.classLoader
            ) ?: return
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
        } catch (_: LinkageError) {
            HookEntry.log("SystemServer heartbeat hook unavailable")
        } catch (_: RuntimeException) {
            HookEntry.log("SystemServer heartbeat hook unavailable")
        }
    }
}


// A callback runs after hook registration and needs its own compatibility boundary.
internal inline fun guardCallback(action: () -> Unit) {
    try {
        action()
    } catch (_: LinkageError) {
        // Leave Android's result untouched on incompatible framework builds.
    } catch (_: RuntimeException) {
        // Malformed hook parameters must not escape into system_server.
    }
}
