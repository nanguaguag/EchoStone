package com.echovault.xposed

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

class PowerSosDetectorTest {
    @Test
    fun windowAndRepeats() {
        val detector = PowerSosDetector()
        repeat(4) {
            assertFalse(detector.observe(true, 0, it * 500L))
            assertFalse(detector.observe(true, 1, it * 500L + 20))
            assertFalse(detector.observe(false, 0, it * 500L + 60))
        }
        assertTrue(detector.observe(true, 0, 2500))
        assertFalse(detector.observe(true, 0, 2600))
        repeat(8) { assertFalse(detector.observe(true, 0, 6000 + it * 1000L)) }
    }

    @Test
    fun dispatchDoesNotWaitForWorker() {
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val worker = Thread {
            LockSupport.park()
            started.countDown()
            release.await(2, TimeUnit.SECONDS)
        }
        worker.start()
        try {
            val detector = PowerSosDetector()
            repeat(5) { if (detector.observe(true, 0, it * 100L)) LockSupport.unpark(worker) }
            assertTrue(started.await(1, TimeUnit.SECONDS))
            assertTrue(worker.isAlive)
        } finally {
            release.countDown()
            worker.join()
        }
    }
}
