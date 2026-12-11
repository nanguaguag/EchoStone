package com.melonhu.echovault.audio.nativeengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class NativeAudioEngineContractTest {
    @Test
    fun completedSegmentMatchesJniConstructorDescriptor() {
        val constructor = NativeCompletedSegment::class.java.getConstructor(
            String::class.java,
            String::class.java,
            Long::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        val event = constructor.newInstance("segment.opus", "amb", 1000L, 200L, 500L, 16000, 1, 8)
        assertEquals(1000L, event.startEpochMs)
        assertEquals(200L, event.durationMs)
        assertEquals(500L, event.sizeBytes)
        assertEquals(8, event.flags)
    }

    @Test
    fun nativePollingAndStatsExposeTypedJvmReturns() {
        val binding = NativeAudioEngine::class.java
        val handleType = Long::class.javaPrimitiveType
        val poll = binding.getDeclaredMethod("nativePollCompletedSegment", handleType)
        val stats = binding.getDeclaredMethod("nativeGetStats", handleType)
        assertEquals(NativeCompletedSegment::class.java, poll.returnType)
        assertEquals(LongArray::class.java, stats.returnType)
        assertTrue(Modifier.isNative(poll.modifiers) && Modifier.isNative(stats.modifiers))
    }
}
