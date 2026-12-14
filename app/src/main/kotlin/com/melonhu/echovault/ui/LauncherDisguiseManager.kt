package com.melonhu.echovault.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Toggles between the default EchoStone launcher entry and the disguised System Diagnostics alias.
 */
internal object LauncherDisguiseManager {
    const val DEFAULT_ALIAS = "com.melonhu.echovault.ui.LauncherDefaultAlias"
    const val DISGUISE_ALIAS = "com.melonhu.echovault.ui.LauncherDisguiseAlias"

    fun isDisguised(context: Context): Boolean {
        val pm = context.packageManager
        val state = pm.getComponentEnabledSetting(ComponentName(context.packageName, DISGUISE_ALIAS))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    fun setDisguised(context: Context, disguised: Boolean) {
        val pm = context.packageManager
        val defaultComponent = ComponentName(context.packageName, DEFAULT_ALIAS)
        val disguiseComponent = ComponentName(context.packageName, DISGUISE_ALIAS)
        val enableFirst = if (disguised) disguiseComponent else defaultComponent
        val disableSecond = if (disguised) defaultComponent else disguiseComponent
        pm.setComponentEnabledSetting(
            enableFirst,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        pm.setComponentEnabledSetting(
            disableSecond,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
    }
}
