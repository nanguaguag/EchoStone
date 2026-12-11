package com.echovault.xposed

import android.content.Context
import android.net.Uri
import android.os.Bundle
import com.echovault.ipc.ISystemBridge

/**
 * Acquires the kernel-UID-verified Binder from EchoVault's exported directBootAware provider.
 */
internal object IpcBridgeClient {

    private const val AUTHORITY = "com.melonhu.echovault.bridge"
    private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
    private const val EXTRA_BINDER = "binder"

    fun acquireBridge(context: Context): ISystemBridge? {
        return runCatching {
            val uri = Uri.parse("content://$AUTHORITY")
            val result: Bundle? = context.contentResolver.call(
                uri,
                METHOD_ACQUIRE_SYSTEM_BRIDGE,
                null,
                null
            )
            val binder = result?.getBinder(EXTRA_BINDER) ?: return null
            ISystemBridge.Stub.asInterface(binder)
        }.getOrNull()
    }
}
