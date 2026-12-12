package com.melonhu.echovault

import com.melonhu.echovault.audio.SileroVadVerifier
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SileroVadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun lockedMissingAndWrongDigestKeepEnergyGate() {
        assertNull(SileroVadVerifier.load(false) { error("Touched CE while locked") })
        assertNull(SileroVadVerifier.load(true) { temp.root })
        val file = temp.newFile("silero_vad.onnx")
        assertNull(SileroVadVerifier.load(true) { temp.root })
        file.writeBytes(ByteArray(2204103))
        assertNull(SileroVadVerifier.load(true) { temp.root })
    }

    @Test
    fun nativeThresholdHysteresisAndReset() {
        // Exercise the actual DSP implementation, with a zero-weight graph (sigmoid(0) = 0.5).
        val binary = temp.root.resolve("probe")
        val compile = ProcessBuilder(
            "c++", "-std=c++20", "-I../native-audio-engine/include",
            "../native-audio-engine/src/silero_vad.cpp", "-x", "c++", "-", "-o", binary.path
        ).redirectErrorStream(true).start()
        compile.outputStream.bufferedWriter().use {
            it.write("""
                #include "echovault/silero_vad.hpp"
                #include <cassert>
                int main() {
                    using V = echovault::SileroVadDetector;
                    assert(!V::threshold(.49f, false));
                    assert(V::threshold(.5f, false));
                    assert(V::threshold(.35f, true));
                    assert(!V::threshold(.34f, true));
                    std::vector<uint8_t> model(V::model_size);
                    V v(model);
                    int16_t frame[320]{};
                    assert(!v.is_speech(frame, 16000));
                    assert(v.is_speech(frame, 16000));
                    v.reset();
                    assert(v.probability() == 0 && !v.is_speech(frame, 16000));
                }
            """.trimIndent())
        }
        assertEquals(compile.inputStream.bufferedReader().readText(), 0, compile.waitFor())
        assertEquals(0, ProcessBuilder(binary.path).start().waitFor())
    }
}
