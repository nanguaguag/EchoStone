package com.melonhu.echovault.ipc

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import com.melonhu.echovault.audio.CaptureControls
import com.melonhu.echovault.audio.EchoRuntimeCoordinator as Runtime
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.service.EchoKeepAliveService
import com.melonhu.echovault.sos.SosCoordinator as Sos
import kotlinx.coroutines.runBlocking

/** Non-exported. Transactions execute on Binder workers, never on the audio owner. */
internal class GuardianControlService : Service() {
    private val control = object : IGuardianControl.Stub() {
        override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
            if (Binder.getCallingUid() != Process.myUid()) throw SecurityException("Private control")
            return super.onTransact(code, data, reply, flags)
        }

        override fun snapshot() = Bundle().apply {
            putInt("pid", Process.myPid())
            putBoolean("armed", RecordingStartPolicy.isGuardianArmedInDePrefs(applicationContext))
            putBoolean("running", Runtime.serviceRunning.value)
            putString("mode", Runtime.arbitrator.activeMode.value.name)
            putBoolean("mic", Runtime.ambientMicOpen.value)
            putString("ambientTag", Runtime.ambientSourceTag.value)
            putString("foreground", Runtime.foregroundPackage.value)
            putBoolean("speaker", Runtime.arbitrator.signals.value.speakerAntiPollutionEnabled)
            putBoolean("native", Runtime.nativeLoaded.value)
            Runtime.littleCoresPinned.value?.let { putBoolean("pinned", it) }
            Runtime.bridgeApiVersion.value?.let { putInt("bridge", it) }
            putBoolean("systemUiHook", Runtime.systemUiHookSeen.value)
            putBoolean("voipHook", Runtime.voipHookSeen.value)
            with(Runtime.captureMetrics.value) {
                putLongArray("metrics", longArrayOf(framesProcessed, framesGated, framesEncoded,
                    bytesEncoded, segmentsWritten))
            }
            putStringArray("events", Runtime.events.value.flatMap {
                listOf(it.id.toString(), it.timestampText, it.source, it.message)
            }.toTypedArray())
            putBoolean("ramEnabled", CaptureControls.preferences(applicationContext).getBoolean("enabled", false))
            putBoolean("ramActive", CaptureControls.ramActive)
            putBoolean("sosEnabled", EchoBridgeProvider.sosPreferences(applicationContext).getBoolean("enabled", false))
            putBoolean("available", Sos.available.value)
            putBoolean("recording", Sos.recording.value)
            putBoolean("review", Sos.review.value)
            putBoolean("voipActive", com.melonhu.echovault.audio.VoipCaptureReceiver.isVoipActive)
            putStringArray("queue", Sos.queued.value.toTypedArray())
            putBoolean("minimalNotification", RecordingStartPolicy.isMinimalNotificationInDePrefs(applicationContext))
            putBoolean("preferHotword", RecordingStartPolicy.preferHotword(applicationContext))
            putBoolean("stealthMode", RecordingStartPolicy.isStealthModeInDePrefs(applicationContext))
        }

        override fun setArmed(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setGuardianArmedInDePrefs(applicationContext, enabled)
            if (!enabled) stopService(Intent(applicationContext, EchoKeepAliveService::class.java))
            return saved
        }

        override fun setSpeakerAntiPollution(enabled: Boolean) {
            Runtime.arbitrator.updateSignals { it.copy(speakerAntiPollutionEnabled = enabled) }
            Runtime.recordEvent("Arbiter", "Speaker anti-pollution=$enabled")
        }

        override fun setRamMode(enabled: Boolean) = !Runtime.serviceRunning.value &&
            CaptureControls.preferences(applicationContext).edit().putBoolean("enabled", enabled).commit()

        override fun requestRamFreeze() = CaptureControls.requestFreeze()

        override fun shredActiveCapture() = runCatching {
            runBlocking { CaptureControls.shredActive() }
            Sos.queued.value = emptyList()
        }.isSuccess

        override fun setSosEnabled(enabled: Boolean) = !Runtime.serviceRunning.value &&
            EchoBridgeProvider.sosPreferences(applicationContext).edit().putBoolean("enabled", enabled).commit()

        override fun beginSosRecording(owner: IBinder) = Sos.startReviewCapture(owner)

        override fun stopSosRecording(owner: IBinder) = Sos.endReviewCapture(owner)

        override fun clearSosReview() {
            Sos.review.value = false
            getSystemService(NotificationManager::class.java)?.cancel(Sos.NOTIFICATION)
        }

        override fun setMinimalNotification(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setMinimalNotificationInDePrefs(applicationContext, enabled)
            if (saved && Runtime.serviceRunning.value) {
                runCatching {
                    startService(
                        Intent(applicationContext, EchoKeepAliveService::class.java)
                            .setAction(EchoKeepAliveService.ACTION_REFRESH_NOTIFICATION)
                    )
                }
            }
            if (saved) Runtime.recordEvent("Service", "Minimal notification=$enabled")
            return saved
        }

        override fun setPreferHotword(enabled: Boolean) =
            RecordingStartPolicy.setPreferHotword(applicationContext, enabled)

        override fun setStealthMode(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setStealthModeInDePrefs(applicationContext, enabled)
            if (saved) Runtime.recordEvent("Stealth", "Mic indicator stealth=$enabled")
            return saved
        }

        override fun stopAndWipeForDuress(): Boolean {
            var ok = true
            ok = RecordingStartPolicy.setGuardianArmedInDePrefs(applicationContext, false) && ok
            stopService(Intent(applicationContext, EchoKeepAliveService::class.java))
            com.melonhu.echovault.service.EchoInCallService.stopForDuress()
            com.melonhu.echovault.audio.VoipCaptureReceiver.stopForDuress()
            ok = runCatching { runBlocking { CaptureControls.shredActive() } }.isSuccess && ok
            Sos.resetForDuress()
            com.melonhu.echovault.crypto.HotVaultKeyManager.clearCache()
            val storage = com.melonhu.echovault.storage.StorageTierManager.create(applicationContext)
            val wiped = runCatching {
                storage.withPublicationLock {
                    var innerOk = com.melonhu.echovault.crypto.DuressWipeManager.wipeDirectoryFilesAndEmptyDirs(
                        storage.stagingRoot(), removeRoot = false
                    )
                    for (name in listOf("sealing.pub", "call-peer-salt", "scenes", "pin.v1")) {
                        val f = java.io.File(storage.deConfigDir, name)
                        if (f.isFile) {
                            innerOk = runCatching {
                                com.melonhu.echovault.storage.RecentAudioShredder.wipe(f)
                            }.isSuccess && innerOk
                        }
                    }
                    innerOk
                }
            }.getOrDefault(false)
            val deCtx = applicationContext.createDeviceProtectedStorageContext()
            for (name in com.melonhu.echovault.crypto.DuressWipeManager.DE_PREFS) {
                deCtx.getSharedPreferences(name, 0).edit().clear().commit()
            }
            return ok && wiped
        }

        override fun setVoipHookPackages(packages: Array<String>): Boolean {
            val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val saved = EchoBridgeProvider.setEnabledVoipPackages(applicationContext, clean)
            if (saved) {
                com.melonhu.echovault.audio.VoipCaptureReceiver.stopPackagesNotIn(
                    clean.intersect(EchoBridgeProvider.SUPPORTED_VOIP_PACKAGES)
                )
            }
            return saved
        }

        override fun getVoipHookPackages(): Array<String> =
            EchoBridgeProvider.enabledVoipPackages(applicationContext).sorted().toTypedArray()

        override fun setLiveKwsPhrase(phrase: String): Boolean {
            val prefs = applicationContext.createDeviceProtectedStorageContext().getSharedPreferences("live_kws", 0)
            val saved = prefs.edit().putString("phrase", phrase.trim()).commit()
            if (saved) RecordingStartPolicy.bumpSourceRevision()
            return saved
        }

        private val classroomLock = Any()
        private var classroomToken: IBinder? = null
        private var classroomDeath: IBinder.DeathRecipient? = null

        override fun setClassroomMicActive(active: Boolean) {
            Runtime.arbitrator.updateSignals { it.copy(classroomMicActive = active) }
        }

        override fun acquireClassroomMic(owner: IBinder) {
            synchronized(classroomLock) {
                classroomToken?.let { prev ->
                    classroomDeath?.let { d -> runCatching { prev.unlinkToDeath(d, 0) } }
                }
                val recipient = IBinder.DeathRecipient { releaseClassroomMic(owner) }
                val linked = runCatching { owner.linkToDeath(recipient, 0) }.isSuccess
                if (!linked) return
                classroomToken = owner
                classroomDeath = recipient
                Runtime.arbitrator.updateSignals { it.copy(classroomMicActive = true) }
            }
        }

        override fun releaseClassroomMic(owner: IBinder) {
            synchronized(classroomLock) {
                if (classroomToken !== owner) return
                classroomDeath?.let { runCatching { owner.unlinkToDeath(it, 0) } }
                classroomToken = null
                classroomDeath = null
                Runtime.arbitrator.updateSignals { it.copy(classroomMicActive = false) }
            }
        }
    }

    override fun onBind(intent: Intent): IBinder = control
}
