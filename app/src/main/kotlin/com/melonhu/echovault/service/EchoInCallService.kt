package com.melonhu.echovault.service

import android.os.Build
import android.telecom.Call
import android.telecom.InCallService
import com.melonhu.echovault.audio.EchoRuntimeCoordinator

/**
 * BCR-style Direct-Boot-aware InCallService for cellular VOICE_CALL recording.
 * Red line: never log unredacted phone numbers or handles.
 */
class EchoInCallService : InCallService() {

    private val activeCallbacks = mutableMapOf<Call, Call.Callback>()

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) {
                syncCallArbitrationState()
                EchoRuntimeCoordinator.recordEvent("InCall", "Call state changed -> ${stateLabel(state)}")
            }
        }
        activeCallbacks[call] = callback
        call.registerCallback(callback)
        syncCallArbitrationState()
        EchoRuntimeCoordinator.recordEvent("InCall", "Call added (activeCount=${activeCallbacks.size})")
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        activeCallbacks.remove(call)?.let { call.unregisterCallback(it) }
        syncCallArbitrationState()
        EchoRuntimeCoordinator.recordEvent("InCall", "Call removed (activeCount=${activeCallbacks.size})")
    }

    private fun syncCallArbitrationState() {
        val hasActiveCall = activeCallbacks.keys.any { call ->
            resolveCallState(call) == Call.STATE_ACTIVE
        }
        EchoRuntimeCoordinator.arbitrator.updateSignals {
            it.copy(cellularCallActive = hasActiveCall)
        }
    }

    private fun resolveCallState(call: Call): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }
    }

    private fun stateLabel(state: Int): String = when (state) {
        Call.STATE_DIALING -> "DIALING"
        Call.STATE_RINGING -> "RINGING"
        Call.STATE_ACTIVE -> "ACTIVE"
        Call.STATE_HOLDING -> "HOLDING"
        Call.STATE_DISCONNECTED -> "DISCONNECTED"
        else -> "STATE_$state"
    }
}
