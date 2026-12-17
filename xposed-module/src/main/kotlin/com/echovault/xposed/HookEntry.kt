package com.echovault.xposed

import android.util.Log
import com.melonhu.echovault.xposed.BuildConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * Modern libxposed API 102 module entry point.
 * Red line: never import UI, database, or AI libraries into hooked target processes.
 */
class HookEntry : XposedModule() {

    @Volatile
    private var currentProcessName: String = ""

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) = guardCallback {
        activeModule = this
        currentProcessName = param.processName
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) = guardCallback {
        activeModule = this
        SystemServerHook.init(this, param.classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) = guardCallback {
        activeModule = this
        if (!param.isFirstPackage) return@guardCallback
        val pkg = param.packageName
        when {
            pkg == SYSTEM_UI_PKG -> SystemUiPrivacyHook.init(this, pkg, currentProcessName, param.classLoader)
            pkg != SYSTEM_SERVER_PKG && pkg != SYSTEM_VIRTUAL_PKG && pkg != BuildConfig.TARGET_PACKAGE ->
                VoipAudioHook.init(this, pkg, currentProcessName)
        }
    }

    companion object {
        private const val TAG = "EchoVaultXposed"
        private const val SYSTEM_SERVER_PKG = "android"
        private const val SYSTEM_VIRTUAL_PKG = "system"
        private const val SYSTEM_UI_PKG = "com.android.systemui"

        @Volatile
        private var activeModule: XposedInterface? = null

        internal fun log(message: String) {
            runCatching { activeModule?.log(Log.INFO, TAG, message) }
        }
    }
}
