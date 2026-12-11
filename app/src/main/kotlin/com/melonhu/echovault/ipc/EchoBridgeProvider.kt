package com.melonhu.echovault.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.echovault.ipc.ISystemBridge

/**
 * Direct-Boot-aware IPC broker exposing ISystemBridge exclusively to kernel-verified system_server (UID 1000).
 */
class EchoBridgeProvider : ContentProvider() {

    private val systemBridgeBinder = object : ISystemBridge.Stub() {
        override fun onHookHeartbeat(xposedApiVersion: Int, bootTimeMs: Long) {
            Log.i(TAG, "SystemBridge heartbeat received: api=$xposedApiVersion")
        }

        override fun onSilentSosTriggered(triggerEpochMs: Long, pressCount: Int) {
            // V2 will dispatch to SOS subsystem; V1 keeps stub non-blocking.
            Log.i(TAG, "Silent SOS stub event received: count=$pressCount")
        }

        override fun isGuardianActive(): Boolean = guardianActiveFlag
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_ACQUIRE_SYSTEM_BRIDGE) {
            return null
        }
        val callingAppId = Binder.getCallingUid() % PER_USER_RANGE
        if (callingAppId != Process.SYSTEM_UID) {
            Log.w(TAG, "Rejected unauthorized bridge acquisition from appId=$callingAppId")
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
        private const val TAG = "EchoBridgeProvider"
        private const val PER_USER_RANGE = 100_000
        private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
        private const val EXTRA_BINDER = "binder"

        @Volatile
        var guardianActiveFlag: Boolean = false
    }
}
