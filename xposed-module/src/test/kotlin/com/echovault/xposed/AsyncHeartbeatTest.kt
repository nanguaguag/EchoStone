package com.echovault.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun retryScheduleBacksOffAcrossBootAndTerminatesCleanly() {
        val schedule = longArrayOf(1L, 2L, 4L, 8L, 15L, 30L)
        assertEquals(1L, nextRetryDelaySeconds(0, schedule))
        assertEquals(30L, nextRetryDelaySeconds(5, schedule))
        assertNull(nextRetryDelaySeconds(6, schedule))
    }

    @Test
    fun policyCacheClearsImmediatelyOnDeathOrRepeatedFailure() {
        assertFalse(shouldClearPolicyCache(consecutiveFailures = 1, deadObject = false))
        assertTrue(shouldClearPolicyCache(consecutiveFailures = 2, deadObject = false))
        assertTrue(shouldClearPolicyCache(consecutiveFailures = 0, deadObject = true))
    }
}
