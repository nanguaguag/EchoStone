package com.melonhu.echovault.boot

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.service.EchoKeepAliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class EchoGuardianTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listeningJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listeningJob?.cancel()
        listeningJob = scope.launch {
            EchoRuntimeCoordinator.serviceRunning.collectLatest { running ->
                qsTile?.apply {
                    state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        listeningJob?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::toggleGuardian) else toggleGuardian()
    }

    private fun toggleGuardian() {
        if (EchoRuntimeCoordinator.serviceRunning.value) {
            val app = applicationContext
            scope.launch(Dispatchers.IO) {
                RecordingStartPolicy.setGuardianArmedInDePrefs(app, false)
                app.stopService(Intent(app, EchoKeepAliveService::class.java))
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(RecordingStartPolicy.armingPendingIntent(this))
        } else {
            launchLegacyArmer()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // Called only on API 29–33.
    @Suppress("DEPRECATION")
    private fun launchLegacyArmer() {
        startActivityAndCollapse(RecordingStartPolicy.armingIntent(this))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
