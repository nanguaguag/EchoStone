package com.melonhu.echovault.storage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Explicit immutable notification intent. Never starts a microphone service. */
internal class ShredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RecentAudioShredder.run(context.applicationContext)
            } finally {
                result.finish()
            }
        }
    }
}
