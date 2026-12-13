package com.echovault.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam

/**
 * Minimal Xposed entry point.
 * Red line: never import UI, database, or AI libraries into hooked target processes.
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: LoadPackageParam) = guardCallback {
        when (lpparam.packageName) {
            SYSTEM_SERVER_PKG -> SystemServerHook.init(lpparam)
            SYSTEM_UI_PKG -> SystemUiPrivacyHook.init(lpparam)
            in VOIP_TARGET_PACKAGES -> VoipAudioHook.init(lpparam)
        }
    }

    companion object {
        private const val SYSTEM_SERVER_PKG = "android"
        private const val SYSTEM_UI_PKG = "com.android.systemui"
        private val VOIP_TARGET_PACKAGES = setOf(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "com.whatsapp"
        )

        internal fun log(message: String) {
            XposedBridge.log("EchoVaultXposed: $message")
        }
    }
}
