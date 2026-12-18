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
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.echovault.ipc.ISystemBridge
import com.echovault.ipc.IVoipStreamSink
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.CaptureControls
import com.melonhu.echovault.audio.VoipCaptureReceiver

/**
 * Direct-Boot-aware IPC broker exposing:
 * - ISystemBridge exclusively to kernel-verified system_server (UID 1000)
 * - IVoipStreamSink exclusively to kernel-UID-verified, user-enabled whitelisted VoIP packages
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

        override fun isHideNotificationEnabled(): Boolean {
            if (!isAuthorizedSystemUid(Binder.getCallingUid())) return false
            val app = context ?: return false
            return RecordingStartPolicy.isHideNotificationInDePrefs(app)
        }
    }

    private fun createVoipSinkBinder(boundUid: Int, boundPackage: String): IVoipStreamSink.Stub =
        object : IVoipStreamSink.Stub() {
            private fun isAuthorized(pkg: String): Boolean {
                val app = context ?: return false
                val uid = Binder.getCallingUid()
                if (uid != boundUid || pkg != boundPackage) return false
                val callerPkgs = app.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
                return allowsVoipCaller(METHOD_ACQUIRE_VOIP_SINK, uid, callerPkgs, enabledVoipPackages(app), pkg)
            }

            override fun isPackageEnabled(pkg: String): Boolean = isAuthorized(pkg)

            override fun onVoipCallStateChanged(
                pkg: String,
                active: Boolean,
                sampleRateHz: Int,
                channels: Int,
                sessionToken: IBinder
            ) {
                val app = context ?: return
                if (!isAuthorized(pkg)) return
                VoipCaptureReceiver.onCallStateChanged(app, pkg, active, sampleRateHz, channels, sessionToken)
            }

            override fun acquireAudioPipe(
                pkg: String,
                sampleRateHz: Int,
                channels: Int,
                sessionToken: IBinder
            ): ParcelFileDescriptor? {
                val app = context ?: return null
                if (!isAuthorized(pkg)) return null
                return VoipCaptureReceiver.acquireAudioPipe(app, pkg, sampleRateHz, channels, sessionToken)
            }
        }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid()
        if (allowsBridge(method, uid)) {
            return Bundle().apply {
                putBinder(EXTRA_BINDER, systemBridgeBinder)
            }
        }
        if (method == METHOD_QUERY_STEALTH_STATE) {
            val app = context ?: return null
            val isSystem = isAuthorizedSystemUid(uid)
            val isSystemUi = !isSystem && isAuthorizedSystemUiCaller(app, uid)
            if (!isSystem && !isSystemUi) {
                return null
            }
            if (isSystemUi) EchoRuntimeCoordinator.noteSystemUiHookSeen()
            return Bundle().apply {
                putBoolean(EXTRA_STEALTH_ENABLED, RecordingStartPolicy.isStealthModeInDePrefs(app))
                putBoolean(
                    EXTRA_GUARDIAN_ACTIVE,
                    guardianActiveFlag || RecordingStartPolicy.isGuardianArmedInDePrefs(app)
                )
            }
        }
        if (method == METHOD_ACQUIRE_VOIP_SINK) {
            val app = context ?: return null
            val callerPkgs = app.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
            val enabled = enabledVoipPackages(app)
            val targetPkg = arg?.takeIf { it.isNotBlank() } ?: callerPkgs.firstOrNull { it in enabled }
            if (targetPkg != null && allowsVoipCaller(method, uid, callerPkgs, enabled, targetPkg)) {
                EchoRuntimeCoordinator.noteVoipHookSeen(targetPkg)
                return Bundle().apply {
                    putBinder(EXTRA_BINDER, createVoipSinkBinder(uid, targetPkg))
                }
            }
        }
        return null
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

        private val RESERVED_NON_VOIP_PACKAGES: Set<String> = setOf(
            "android",
            "system",
            "com.android.systemui"
        )

        private fun isValidVoipPackageName(pkg: String): Boolean {
            if (pkg.isBlank() || pkg.length > 128 || pkg in RESERVED_NON_VOIP_PACKAGES) return false
            if (!pkg.contains('.')) return false
            return pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
        }

        @Synchronized
        fun enabledVoipPackages(context: Context): Set<String> {
            val ownPkg = context.packageName
            val prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voip_hooks", Context.MODE_PRIVATE)
            return (prefs.getStringSet("packages", emptySet()) ?: emptySet())
                .filter { isValidVoipPackageName(it) && it != ownPkg }
                .toSet()
        }

        @Synchronized
        fun setEnabledVoipPackages(context: Context, packages: Set<String>): Boolean {
            val ownPkg = context.packageName
            val allowed = packages.map { it.trim() }
                .filter { isValidVoipPackageName(it) && it != ownPkg }
                .toSet()
            return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voip_hooks", Context.MODE_PRIVATE)
                .edit()
                .putStringSet("packages", allowed)
                .commit()
        }

        private const val TAG = "EchoBridgeProvider"
        private const val PER_USER_RANGE = 100_000
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
        private const val METHOD_QUERY_STEALTH_STATE = "query_stealth_state"
        private const val METHOD_ACQUIRE_VOIP_SINK = "acquire_voip_sink"
        private const val EXTRA_BINDER = "binder"
        private const val EXTRA_STEALTH_ENABLED = "stealth_enabled"
        private const val EXTRA_GUARDIAN_ACTIVE = "guardian_active"

        fun appIdForUid(callingUid: Int): Int =
            if (callingUid >= 0) callingUid % PER_USER_RANGE else -1

        fun allowsBridge(method: String, uid: Int) =
            method == METHOD_ACQUIRE_SYSTEM_BRIDGE && isAuthorizedSystemUid(uid)

        fun allowsVoipCaller(
            method: String,
            callingUid: Int,
            callerPackages: Set<String>,
            enabledPackages: Set<String>,
            requestedPackage: String
        ): Boolean {
            if (method != METHOD_ACQUIRE_VOIP_SINK) return false
            val appId = appIdForUid(callingUid)
            if (appId < Process.FIRST_APPLICATION_UID) return false
            if (!isValidVoipPackageName(requestedPackage)) return false
            if (requestedPackage !in enabledPackages) return false
            return requestedPackage in callerPackages
        }

        fun isAuthorizedSystemUid(callingUid: Int): Boolean =
            appIdForUid(callingUid) == Process.SYSTEM_UID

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
