package com.melonhu.echovault.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (!allowsBridge(method, Binder.getCallingUid())) {
            return null
        }
        return Bundle().apply {
            putBinder(EXTRA_BINDER, systemBridgeBinder)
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

        val SUPPORTED_VOIP_PACKAGES: Set<String> = setOf(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "com.whatsapp"
        )

        fun enabledVoipPackages(context: Context): Set<String> {
            val prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voip_hooks", Context.MODE_PRIVATE)
            return (prefs.getStringSet("packages", emptySet()) ?: emptySet())
                .intersect(SUPPORTED_VOIP_PACKAGES)
        }

        fun setEnabledVoipPackages(context: Context, packages: Set<String>) {
            val allowed = packages.intersect(SUPPORTED_VOIP_PACKAGES)
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voip_hooks", Context.MODE_PRIVATE)
                .edit()
                .putStringSet("packages", allowed)
                .commit()
        }

        private const val TAG = "EchoBridgeProvider"
        private const val PER_USER_RANGE = 100_000
        private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
        private const val EXTRA_BINDER = "binder"

        fun allowsBridge(method: String, uid: Int) =
            method == METHOD_ACQUIRE_SYSTEM_BRIDGE && isAuthorizedSystemUid(uid)

        fun isAuthorizedSystemUid(callingUid: Int): Boolean =
            callingUid >= 0 && callingUid % PER_USER_RANGE == Process.SYSTEM_UID

        @Volatile
        var guardianActiveFlag: Boolean = false
    }
}
