package com.echovault.xposed

import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.InvocationTargetException

class CallbackGuardTest {
    private class SimulatedXposedError : Error("missing")

    @Test fun incompatibleCallbacksLeaveOtherDispatchesAvailable() {
        var completed = 0
        guardCallback { throw NoSuchMethodError() }
        guardCallback { throw IllegalArgumentException() }
        guardCallback { throw IllegalAccessException("hidden field") }
        guardCallback { throw InvocationTargetException(IllegalStateException("boom")) }
        guardCallback { throw SimulatedXposedError() }
        guardCallback { completed++ }
        assertEquals(1, completed)
    }

    @Test(expected = OutOfMemoryError::class)
    fun virtualMachineErrorsStillPropagate() {
        guardCallback { throw OutOfMemoryError("fatal") }
    }
}
