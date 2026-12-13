package com.melonhu.echovault.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.sos.SosCoordinator
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.echovault.ipc.ISystemBridge
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.CaptureControls

/**
 * Direct-Boot-aware IPC broker exposing ISystemBridge exclusively to kernel-verified system_server (UID 1000).
 */
class EchoBridgeProvider : ContentProvider() {

    private val systemBridgeBinder = object : ISystemBridge.Stub() {
        override fun onHookHeartbeat(xposedApiVersion: Int, bootTimeMs: Long) {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return
            EchoRuntimeCoordinator.noteBridgeHeartbeat(xposedApiVersion)
            Log.i(TAG, "SystemBridge heartbeat received: api=$xposedApiVersion")
        }

        override fun onSilentSosTriggered(triggerEpochMs: Long, pressCount: Int) {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return
            val app = context?.applicationContext ?: return
            if (pressCount == 5 && isSosShortcutEnabled()) {
                CoroutineScope(Dispatchers.IO).launch { SosCoordinator.request(app) }
            }
        }

        override fun isSosShortcutEnabled(): Boolean {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return false
            val app = context ?: return false
            return sosPreferences(app).getBoolean("enabled", false)
        }

        override fun onRamFlashbackTriggered(triggerEpochMs: Long) {
            if (isAuthorizedSystemUid(Binder.getCallingUid()) && guardianActiveFlag) CaptureControls.requestFreeze()
        }

        override fun isGuardianActive(): Boolean = isAuthorizedSystemUid(Binder.getCallingUid()) && guardianActiveFlag

        override fun isAntiKillProtected(): Boolean {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return false
            val app = context ?: return guardianActiveFlag
            return guardianActiveFlag || RecordingStartPolicy.isGuardianArmedInDePrefs(app)
        }

        override fun isStealthModeEnabled(): Boolean {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return false
            val app = context ?: return false
            return RecordingStartPolicy.isStealthModeInDePrefs(app)
        }
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val callingUid = Binder.getCallingUid()
        return when (method) {
            METHOD_ACQUIRE_SYSTEM_BRIDGE -> {
                if (!isAuthorizedSystemUid(callingUid)) return null
                Bundle().apply { putBinder(EXTRA_BINDER, systemBridgeBinder) }
            }
            METHOD_QUERY_STEALTH_STATE -> {
                val app = context ?: return null
                if (!isAuthorizedSystemUid(callingUid) && !isAuthorizedSystemUiCaller(app, callingUid)) {
                    return null
                }
                Bundle().apply {
                    putBoolean(EXTRA_STEALTH_ENABLED, RecordingStartPolicy.isStealthModeInDePrefs(app))
                    putBoolean(
                        EXTRA_GUARDIAN_ACTIVE,
                        guardianActiveFlag || RecordingStartPolicy.isGuardianArmedInDePrefs(app)
                    )
                }
            }
            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    internal companion object {

        fun sosPreferences(context: Context) =
            context.createDeviceProtectedStorageContext().getSharedPreferences("sos", Context.MODE_PRIVATE)

        private const val TAG = "EchoBridgeProvider"
        private const val PER_USER_RANGE = 100_000
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
        private const val METHOD_QUERY_STEALTH_STATE = "query_stealth_state"
        private const val EXTRA_BINDER = "binder"
        private const val EXTRA_STEALTH_ENABLED = "stealth_enabled"
        private const val EXTRA_GUARDIAN_ACTIVE = "guardian_active"

        fun isAuthorizedSystemUid(callingUid: Int): Boolean =
            callingUid >= 0 && callingUid % PER_USER_RANGE == Process.SYSTEM_UID

        fun isAuthorizedSystemUiPackages(packages: Array<String>?, isSystemPackage: Boolean): Boolean =
            isSystemPackage && packages?.any { it == SYSTEM_UI_PACKAGE } == true

        private fun isAuthorizedSystemUiCaller(context: Context, callingUid: Int): Boolean {
            if (callingUid < 0) return false
            val pm = context.packageManager
            val packages = pm.getPackagesForUid(callingUid)
            val isSystem = runCatching {
                val flags = pm.getApplicationInfo(SYSTEM_UI_PACKAGE, 0).flags
                flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }.getOrDefault(false)
            return isAuthorizedSystemUiPackages(packages, isSystem)
        }

        @Volatile
        var guardianActiveFlag: Boolean = false
    }
}
