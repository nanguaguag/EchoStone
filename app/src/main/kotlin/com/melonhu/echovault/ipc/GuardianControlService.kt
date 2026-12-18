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
    override fun onCreate() {
        super.onCreate()
        val persistedSpeaker = RecordingStartPolicy.isSpeakerAntiPollutionInDePrefs(applicationContext)
        Runtime.arbitrator.updateSignals { it.copy(speakerAntiPollutionEnabled = persistedSpeaker) }
    }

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
            putBoolean("hideNotification", RecordingStartPolicy.isHideNotificationInDePrefs(applicationContext))
            putBoolean("preferHotword", RecordingStartPolicy.preferHotword(applicationContext))
            putBoolean("stealthMode", RecordingStartPolicy.isStealthModeInDePrefs(applicationContext))
            putBoolean("liveKwsActive", Runtime.liveKwsActive.value)
            Runtime.liveKwsError.value?.let { putString("liveKwsError", it) }
        }

        override fun setArmed(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setGuardianArmedInDePrefs(applicationContext, enabled)
            if (!enabled) stopService(Intent(applicationContext, EchoKeepAliveService::class.java))
            return saved
        }

        override fun setSpeakerAntiPollution(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setSpeakerAntiPollutionInDePrefs(applicationContext, enabled)
            if (saved) {
                Runtime.arbitrator.updateSignals { it.copy(speakerAntiPollutionEnabled = enabled) }
                Runtime.recordEvent("Arbiter", "Speaker anti-pollution=$enabled")
            }
            return saved
        }

        override fun setRamMode(enabled: Boolean) = !Runtime.serviceRunning.value &&
            CaptureControls.preferences(applicationContext).edit().putBoolean("enabled", enabled).commit()

        override fun requestRamFreeze() = CaptureControls.requestFreeze()

        override fun freezeRamFlashback(): Long = runCatching {
            runBlocking { CaptureControls.freezeActive() }
        }.getOrDefault(-2L)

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
            if (saved) {
                com.melonhu.echovault.service.EchoInCallService.refreshNotification()
                Runtime.recordEvent("Service", "Minimal notification=$enabled")
                EchoKeepAliveService.interruptActiveCapture()
            }
            return saved
        }

        override fun setHideNotification(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setHideNotificationInDePrefs(applicationContext, enabled)
            if (saved && Runtime.serviceRunning.value) {
                runCatching {
                    startService(
                        Intent(applicationContext, EchoKeepAliveService::class.java)
                            .setAction(EchoKeepAliveService.ACTION_REFRESH_NOTIFICATION)
                    )
                }
            }
            if (saved) {
                com.melonhu.echovault.service.EchoInCallService.refreshNotification()
                Runtime.recordEvent("Service", "Hide notification=$enabled")
                EchoKeepAliveService.interruptActiveCapture()
            }
            return saved
        }

        override fun setPreferHotword(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setPreferHotword(applicationContext, enabled)
            if (saved) EchoKeepAliveService.interruptActiveCapture()
            return saved
        }

        override fun setStealthMode(enabled: Boolean): Boolean {
            val saved = RecordingStartPolicy.setStealthModeInDePrefs(applicationContext, enabled)
            if (saved) {
                Runtime.recordEvent("Stealth", "Mic indicator stealth=$enabled")
                EchoKeepAliveService.interruptActiveCapture()
            }
            return saved
        }

        override fun stopAndWipeForDuress(): Boolean {
            com.melonhu.echovault.crypto.DuressWipeManager.tripDuress()
            var ok = true
            ok = RecordingStartPolicy.setGuardianArmedInDePrefs(applicationContext, false) && ok
            val keepAliveStopped = runCatching {
                runBlocking { EchoKeepAliveService.stopAndAwaitForDuress(applicationContext) }
            }.getOrDefault(false)
            ok = keepAliveStopped && ok
            val inCallStopped = runCatching {
                com.melonhu.echovault.service.EchoInCallService.stopForDuress()
            }.getOrDefault(false)
            ok = inCallStopped && ok
            com.melonhu.echovault.audio.VoipCaptureReceiver.stopForDuress()
            ok = runCatching { runBlocking { CaptureControls.shredActive() } }.isSuccess && ok
            Sos.resetForDuress()
            com.melonhu.echovault.crypto.HotVaultKeyManager.clearCache()
            Runtime.resetForDuress()
            val storage = com.melonhu.echovault.storage.StorageTierManager.create(applicationContext)
            val wiped = runCatching {
                storage.withPublicationLock {
                    storage.withKeyLock {
                        var innerOk = com.melonhu.echovault.crypto.DuressWipeManager.wipeDirectoryFilesAndEmptyDirs(
                            storage.stagingRoot(), removeRoot = false
                        )
                        innerOk = com.melonhu.echovault.crypto.DuressWipeManager.wipeConfigDirectory(storage.deConfigDir) && innerOk
                        innerOk
                    }
                }
            }.getOrDefault(false)
            val deCtx = applicationContext.createDeviceProtectedStorageContext()
            for (name in com.melonhu.echovault.crypto.DuressWipeManager.DE_PREFS) {
                ok = com.melonhu.echovault.crypto.DuressWipeManager.wipeSharedPreferences(deCtx, name) && ok
            }
            return ok && wiped
        }

        override fun setVoipHookPackages(packages: Array<String>): Boolean {
            val clean = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val saved = EchoBridgeProvider.setEnabledVoipPackages(applicationContext, clean)
            if (saved) {
                com.melonhu.echovault.audio.VoipCaptureReceiver.stopPackagesNotIn(
                    EchoBridgeProvider.enabledVoipPackages(applicationContext)
                )
            }
            return saved
        }

        override fun getVoipHookPackages(): Array<String> =
            EchoBridgeProvider.enabledVoipPackages(applicationContext).sorted().toTypedArray()

        override fun setLiveKwsPhrase(phrase: String): Boolean {
            val clean = phrase.trim()
            val prefs = applicationContext.createDeviceProtectedStorageContext().getSharedPreferences("live_kws", 0)
            val saved = prefs.edit().putString("phrase", clean).commit()
            if (saved) {
                if (clean.isEmpty()) Runtime.setLiveKwsStatus(false, null)
                RecordingStartPolicy.bumpSourceRevision()
                EchoKeepAliveService.interruptActiveCapture()
            }
            return saved
        }

        override fun notifyScenesUpdated() {
            EchoKeepAliveService.notifyScenesUpdated()
        }

        private val classroomLock = Any()
        private var classroomToken: IBinder? = null
        private var classroomDeath: IBinder.DeathRecipient? = null

        override fun acquireClassroomMic(owner: IBinder): Boolean {
            synchronized(classroomLock) {
                if (classroomToken === owner) {
                    Runtime.arbitrator.updateSignals { it.copy(classroomMicActive = true) }
                    return true
                }
                val recipient = IBinder.DeathRecipient { releaseClassroomMic(owner) }
                val linked = runCatching { owner.linkToDeath(recipient, 0) }.isSuccess
                if (!linked) return false
                classroomToken?.let { prev ->
                    classroomDeath?.let { d -> runCatching { prev.unlinkToDeath(d, 0) } }
                }
                classroomToken = owner
                classroomDeath = recipient
                Runtime.arbitrator.updateSignals { it.copy(classroomMicActive = true) }
                EchoKeepAliveService.interruptActiveCapture()
                return true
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
