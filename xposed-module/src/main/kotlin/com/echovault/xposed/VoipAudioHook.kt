package com.echovault.xposed

import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam

/**
 * V1 empty shell for V3 VoIP playback/record bypass hooks.
 */
internal object VoipAudioHook {

    fun init(lpparam: LoadPackageParam) {
        HookEntry.log("VoipAudioHook stub loaded in ${lpparam.packageName} (no-op in V1)")
    }
}
