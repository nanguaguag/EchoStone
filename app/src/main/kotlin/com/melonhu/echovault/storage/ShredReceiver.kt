package com.melonhu.echovault.storage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Explicit immutable notification intent. Never starts a microphone service. */
internal class ShredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val detailed = withTimeoutOrNull(8_500L) {
                    RecentAudioShredder.runDetailed(appContext)
                }
                Log.i(
                    "EchoVaultShred",
                    "Notification shred finished: reset=${detailed?.guardianResetOk} purge=${detailed?.localPurgeOk}"
                )
                val msg = when {
                    detailed == null -> "删除近 15 分钟超时，请重试"
                    detailed.success -> "已删除近 15 分钟录音"
                    detailed.localPurgeOk -> "已删除本地近 15 分钟录音"
                    else -> "删除近 15 分钟未完成，请重试"
                }
                Handler(Looper.getMainLooper()).post {
                    runCatching { Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show() }
                }
            } finally {
                result.finish()
            }
        }
    }
}
