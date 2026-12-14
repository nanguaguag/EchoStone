package com.melonhu.echovault

import com.melonhu.echovault.ui.*
import com.melonhu.echovault.core.ai.ModelManager
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class V4UiStateTest {
    @Test fun readinessNeedsSeparateEvidence() {
        val state = DiagnosticsUiState(bridgeApiVersion = 102, privileges = PrivilegeSnapshot(
            systemInstall = true, modelFiles = ModelManager.assets.size, bluetooth = true
        ))
        val rows = state.readiness()
        assertEquals(listOf(true, null), rows.filter { it.target == SetupTarget.SCOPE }.map { it.ready })
        assertEquals(false, rows.first().ready)
        assertEquals(true, rows.single { it.target == SetupTarget.MODELS }.ready)
        assertNull(rows.single { it.target == SetupTarget.VAULT }.ready)
        assertFalse(state.copy(backgroundRestricted = true).readiness().last { it.target == SetupTarget.APP }.ready!!)

        val fullScope = state.copy(systemUiHookConnected = true, voipHookConnected = true)
        assertEquals(listOf(true, true), fullScope.readiness().filter { it.target == SetupTarget.SCOPE }.map { it.ready })
        assertEquals(true, fullScope.readiness().single { it.target == SetupTarget.VAULT }.ready)
    }

    @Test fun mapRetainsQuestionAndFilters() {
        val base = SearchFilters("问答", source = "amb", speaker = "甲")
        val place = base.atPlace("w123")
        assertEquals("w123", place.cell)
        assertFalse(place.related)
        assertEquals(base, place.atPlace(null))
    }

    @Test fun fallbackAndReset() {
        val bins = waveformBars(null)
        assertEquals(64, bins.size)
        assertEquals(1, bins.distinct().size)
        val real = FloatArray(64) { .08f + it / 100f }
        assertSame(real, waveformBars(real))
        assertNull(TimelineState(bins = real).clearedSelection().bins)
    }

    @Test fun consoleUsesStateOnly() {
        val ui = File("src/main/kotlin/com/melonhu/echovault/ui")
        for (name in listOf("DebugConsoleScreen", "DeveloperDiagnosticsSheet", "ReadinessChecklist")) {
            val code = File(ui, "$name.kt").readText()
            for (operation in listOf("runBlocking", "Thread.sleep", "File(", "getSystemService(", "NativeAudioEngine.")) {
                assertFalse("$name contains $operation", operation in code)
            }
        }
        val console = File(ui, "DebugConsoleScreen.kt").readText()
        assertFalse("NativeStats(" in console || "state.events" in console || "state.vault" in console)
        assertTrue("viewModelScope.launch(Dispatchers.IO)" in
            File(ui, "DiagnosticsViewModel.kt").readText().substringAfter("fun refreshDiagnostics()").take(120))
    }
}
