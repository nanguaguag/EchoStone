package com.melonhu.echovault

import android.app.usage.UsageEvents
import com.melonhu.echovault.audio.ArbitrationSignals
import com.melonhu.echovault.audio.AudioArbitrator
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.ForegroundActivityState
import com.melonhu.echovault.audio.applyMicBackoff
import com.melonhu.echovault.audio.hasExternalRecording
import com.melonhu.echovault.audio.reduceForegroundActivity
import com.melonhu.echovault.audio.shouldSuppressForSpeakerMedia
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioArbitratorTest {

    @Test
    fun `cellular voice call overrides external mic and speaker suppression`() {
        val signals = ArbitrationSignals(
            guardianEnabled = true,
            cellularCallActive = true,
            externalMicBusy = true,
            speakerMediaPlaying = true
        )
        assertEquals(CaptureSourceMode.CELLULAR_VOICE_CALL, AudioArbitrator.resolveMode(signals))
    }

    @Test
    fun `external app mic contention yields ambient capture`() {
        val signals = ArbitrationSignals(
            guardianEnabled = true,
            externalMicBusy = true,
            speakerMediaPlaying = false
        )
        assertEquals(CaptureSourceMode.EXTERNAL_APP_BACKOFF, AudioArbitrator.resolveMode(signals))
    }

    @Test
    fun `speaker media playback pauses ambient capture when anti-pollution enabled`() {
        val suppressed = ArbitrationSignals(
            guardianEnabled = true,
            speakerAntiPollutionEnabled = true,
            speakerMediaPlaying = true
        )
        assertEquals(
            CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED,
            AudioArbitrator.resolveMode(suppressed)
        )

        val allowed = suppressed.copy(speakerAntiPollutionEnabled = false)
        assertEquals(CaptureSourceMode.AMBIENT_GUARDIAN, AudioArbitrator.resolveMode(allowed))
    }

    @Test
    fun `only external session ids latch mic backoff`() {
        val own = setOf(101, 105)
        assertFalse(hasExternalRecording(emptyList(), own::contains))
        assertFalse(hasExternalRecording(listOf(101, 105), own::contains))
        assertTrue(hasExternalRecording(listOf(101, 301, 105), own::contains))
    }

    @Test
    fun `resume is debounced by 120ms and a new external claim cancels it`() = runTest {
        val claims = MutableStateFlow(false)
        val arbiter = AudioArbitrator()
        arbiter.updateSignals { it.copy(guardianEnabled = true) }
        val events = mutableListOf<Pair<Long, Boolean>>()
        backgroundScope.launch {
            applyMicBackoff(claims) { busy ->
                events += currentTime to busy
                arbiter.updateSignals { it.copy(externalMicBusy = busy) }
            }
        }
        runCurrent()
        claims.value = true
        runCurrent()
        assertEquals(CaptureSourceMode.EXTERNAL_APP_BACKOFF, arbiter.activeMode.value)

        claims.value = false
        runCurrent()
        advanceTimeBy(80)
        claims.value = true
        runCurrent()
        advanceTimeBy(40)
        runCurrent()
        assertEquals(listOf(0L to true), events)

        claims.value = false
        runCurrent()
        advanceTimeBy(119)
        runCurrent()
        assertEquals(CaptureSourceMode.EXTERNAL_APP_BACKOFF, arbiter.activeMode.value)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(CaptureSourceMode.AMBIENT_GUARDIAN, arbiter.activeMode.value)
        assertEquals(listOf(0L to true, 240L to false), events)
    }

    @Test
    fun `headset and approved meeting apps bypass speaker suppression`() {
        assertFalse(shouldSuppressForSpeakerMedia(false, false, "com.ss.android.ugc.aweme"))
        assertFalse(shouldSuppressForSpeakerMedia(true, true, "com.ss.android.ugc.aweme"))
        assertFalse(shouldSuppressForSpeakerMedia(true, false, "com.tencent.wemeet.app"))
        assertTrue(shouldSuppressForSpeakerMedia(true, false, "com.ss.android.ugc.aweme"))
        assertTrue(shouldSuppressForSpeakerMedia(true, false, "tv.danmaku.bili"))
        assertTrue(shouldSuppressForSpeakerMedia(true, false, null))
    }

    @Test
    fun `intra-app activity transitions preserve foreground meeting package`() {
        var state = ForegroundActivityState()
        state = reduceForegroundActivity(state, UsageEvents.Event.ACTIVITY_RESUMED, "com.tencent.wemeet.app", "Main")
        state = reduceForegroundActivity(state, UsageEvents.Event.ACTIVITY_RESUMED, "com.tencent.wemeet.app", "Meeting")
        state = reduceForegroundActivity(state, UsageEvents.Event.ACTIVITY_PAUSED, "com.tencent.wemeet.app", "Main")
        assertEquals("com.tencent.wemeet.app", state.packageName)

        state = reduceForegroundActivity(state, UsageEvents.Event.ACTIVITY_PAUSED, "com.ss.android.ugc.aweme", "Feed")
        assertEquals("com.tencent.wemeet.app", state.packageName)

        state = reduceForegroundActivity(state, UsageEvents.Event.ACTIVITY_PAUSED, "com.tencent.wemeet.app", "Meeting")
        assertEquals(null, state.packageName)
    }
}
