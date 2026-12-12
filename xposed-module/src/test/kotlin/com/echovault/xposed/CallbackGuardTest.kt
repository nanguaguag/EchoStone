package com.echovault.xposed

import org.junit.Assert.assertEquals
import org.junit.Test

class CallbackGuardTest {
    @Test fun incompatibleCallbacksLeaveOtherDispatchesAvailable() {
        var completed = 0
        guardCallback { throw NoSuchMethodError() }
        guardCallback { throw IllegalArgumentException() }
        guardCallback { completed++ }
        assertEquals(1, completed)
    }
}
