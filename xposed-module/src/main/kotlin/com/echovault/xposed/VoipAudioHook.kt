package com.echovault.xposed

import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam

/** Compatibility entry point. No access to third-party audio, package data or capture policies. */
internal object VoipAudioHook {
    @Suppress("UNUSED_PARAMETER")
    fun init(lpparam: LoadPackageParam) = Unit
}
