package com.echovault.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Executor

class AsyncHeartbeatTest {
    @Test
    fun bridgeAcquisitionIsQueuedBeforeAnyIpcCodeRuns() {
        val work = ArrayDeque<Runnable>()
        var sent = false

        sendHeartbeatAsync(Executor { work.add(it) }) { sent = true }

        assertFalse(sent)
        assertEquals(1, work.size)
        work.removeFirst().run()
        assertTrue(sent)
    }
}
