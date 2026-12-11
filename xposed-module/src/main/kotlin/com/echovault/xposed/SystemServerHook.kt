package com.echovault.xposed

import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam

/**
 * V1 skeleton for system_server hooks:
 * - V2: PhoneWindowManager 5x-power silent SOS + double-tap volume-down RAM flashback flush
 * - Optional ROM keep-alive: OomAdjuster oom_score_adj reinforcement
 * - Optional privacy indicator policy
 * All input/key interception must stay non-blocking and dispatch via IpcBridgeClient.
 */
internal object SystemServerHook {

    @Volatile
    private var initialized = false

    fun init(lpparam: LoadPackageParam) {
        if (initialized || lpparam.processName != "android") {
            return
        }
        initialized = true
        HookEntry.log("SystemServerHook attached to system_server (V1 skeleton)")
    }
}
