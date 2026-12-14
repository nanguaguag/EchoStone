package com.melonhu.echovault

import androidx.compose.ui.text.TextStyle
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.SceneRules
import com.melonhu.echovault.audio.WeeklyClass
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.ui.DiagnosticsUiState
import com.melonhu.echovault.ui.SettingsRoute
import com.melonhu.echovault.ui.TimelineState
import com.melonhu.echovault.ui.guardianPillStatus
import com.melonhu.echovault.ui.modelCapabilityGroups
import com.melonhu.echovault.ui.sceneRulesSummary
import com.melonhu.echovault.ui.theme.tabular
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiDesignSystemTest {
    @Test
    fun tabularAddsTnumFeatureSetting() {
        val style = TextStyle().tabular()
        assertEquals("tnum", style.fontFeatureSettings)
    }

    @Test
    fun guardianPillStatusAndSettingsRoutesArePlainChinese() {
        assertEquals("正在连接录音服务…", guardianPillStatus(DiagnosticsUiState(pid = 0)))
        assertEquals("录音未开启", guardianPillStatus(DiagnosticsUiState(pid = 100)))
        assertEquals(
            "正在聆听 · 环境音",
            guardianPillStatus(
                DiagnosticsUiState(pid = 100, serviceRunning = true, activeMode = CaptureSourceMode.AMBIENT_GUARDIAN)
            )
        )
        assertEquals(
            "仅内存回溯 · 运行中",
            guardianPillStatus(DiagnosticsUiState(pid = 100, serviceRunning = true, ramActive = true))
        )
        assertEquals(5, SettingsRoute.entries.size)
    }

    @Test
    fun modelCapabilityGroupsCoverAllAssetsWithoutDuplicates() {
        assertEquals(7, modelCapabilityGroups.size)
        val grouped = modelCapabilityGroups.flatMap { it.assets }
        assertEquals(ModelManager.assets.size, grouped.size)
        assertEquals(ModelManager.assets.toSet(), grouped.toSet())
        val state = TimelineState()
        assertEquals("", state.kwsPhrase)
        assertTrue(state.wifiOnlyDownload)
    }

    @Test
    fun sceneRulesSummaryFormatsActiveRules() {
        val rules = SceneRules(
            bluetooth = true,
            automatic = false,
            economy = true,
            mapEnabled = true,
            zones = setOf("c01", "c02"),
            classes = listOf(WeeklyClass.parse("1 08:00-09:30")),
            privateWifi = ByteArray(32)
        )
        val summary = sceneRulesSummary(rules)
        assertTrue("蓝牙优先" in summary)
        assertTrue("省电" in summary)
        assertTrue("声音地图" in summary)
        assertTrue("2 隐私区" in summary)
        assertTrue("1 课程" in summary)
        assertTrue("1 摘要规则" in summary)
        assertEquals("", sceneRulesSummary(null))
    }

    @Test
    fun uiSourcesContainNoRawEmojiBadges() {
        val forbidden = listOf("🔥", "💡", "●")
        val roots = listOf(
            File("src/main/kotlin/com/melonhu/echovault/ui"),
            File("src/main/kotlin/com/melonhu/echovault/sos")
        )
        for (root in roots) {
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                val text = file.readText()
                for (emoji in forbidden) {
                    assertFalse("${file.name} must not use raw emoji $emoji", emoji in text)
                }
            }
        }
    }
}
