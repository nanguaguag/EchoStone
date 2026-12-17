package com.melonhu.echovault

import androidx.compose.ui.text.TextStyle
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.SceneRules
import com.melonhu.echovault.audio.WeeklyClass
import com.melonhu.echovault.core.ai.AiBatchPolicy
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.SpeechChunker
import com.melonhu.echovault.ui.AboutLinks
import com.melonhu.echovault.ui.AppNavigator
import com.melonhu.echovault.ui.AppRoute
import com.melonhu.echovault.ui.DiagnosticsUiState
import com.melonhu.echovault.ui.MainTab
import com.melonhu.echovault.ui.SearchFilters
import com.melonhu.echovault.ui.SettingsRoute
import com.melonhu.echovault.ui.TimelineState
import com.melonhu.echovault.ui.guardianPillStatus
import com.melonhu.echovault.ui.modelCapabilityGroups
import com.melonhu.echovault.ui.sceneRulesSummary
import com.melonhu.echovault.ui.speakerAvatarGlyph
import com.melonhu.echovault.ui.speakerColorIndex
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
            "正在聆听 · 机身麦",
            guardianPillStatus(
                DiagnosticsUiState(
                    pid = 100, serviceRunning = true, activeMode = CaptureSourceMode.AMBIENT_GUARDIAN,
                    ambientSourceTag = "amb"
                )
            )
        )
        assertEquals(
            "正在聆听 · 蓝牙麦",
            guardianPillStatus(
                DiagnosticsUiState(
                    pid = 100, serviceRunning = true, activeMode = CaptureSourceMode.AMBIENT_GUARDIAN,
                    ambientSourceTag = "bt"
                )
            )
        )
        assertEquals(
            "仅内存回溯 · 运行中",
            guardianPillStatus(DiagnosticsUiState(pid = 100, serviceRunning = true, ramActive = true))
        )
        assertEquals(6, SettingsRoute.entries.size)
        assertTrue(AboutLinks.thirdPartyLicenses.size >= 12)
        assertTrue(AiBatchPolicy.manualBackgroundPermits(unlocked = true, thermal = 0, lowMemory = false))
        assertFalse(AiBatchPolicy.manualBackgroundPermits(unlocked = true, thermal = 4, lowMemory = false))
        assertFalse(AiBatchPolicy.manualBackgroundPermits(unlocked = true, thermal = 0, lowMemory = true))
    }

    @Test
    fun speakerAvatarUsesIdentifierGlyphAndDistinctColors() {
        assertEquals("A", speakerAvatarGlyph("说话人 A"))
        assertEquals("B", speakerAvatarGlyph("说话人 B"))
        assertEquals("12", speakerAvatarGlyph("说话人 12"))
        assertEquals("张", speakerAvatarGlyph("本人 · 张三"))
        assertEquals("李", speakerAvatarGlyph("已授权 · 李四"))
        assertEquals("?", speakerAvatarGlyph(null))
        assertEquals("?", speakerAvatarGlyph("未识别"))
        assertTrue(speakerColorIndex("说话人 A") != speakerColorIndex("说话人 B"))
        assertEquals(speakerColorIndex("说话人 A"), speakerColorIndex("说话人 A"))
    }

    @Test
    fun speechChunkerSplitsAtPauseAndPadsTail() {
        val sr = SpeechChunker.SAMPLE_RATE
        val maxSamples = 10 * sr
        val pcm = FloatArray(maxSamples) { 0.1f }
        // Insert a 300 ms quiet pause at 6.5s..6.8s.
        pcm.fill(0.0f, 6 * sr + 8000, 6 * sr + 12800)
        val split = SpeechChunker.findSplit(pcm, maxSamples, 4 * sr, maxSamples)
        assertTrue("Expected split inside pause, got $split", split in (6 * sr + 8000)..(6 * sr + 12800))
        val padded = SpeechChunker.padTail(FloatArray(1600) { 0.2f })
        assertEquals(1600 + SpeechChunker.TAIL_PAD_SAMPLES, padded.size)
        assertEquals(0.0f, padded.last(), 0.0f)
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

    @Test
    fun transcriptTextMetricsCountsWordsAndCjkExcludingPunctuation() {
        assertEquals(0, com.melonhu.echovault.storage.TranscriptTextMetrics.count(""))
        assertEquals(0, com.melonhu.echovault.storage.TranscriptTextMetrics.count("  ...，。！？— "))
        assertEquals(1, com.melonhu.echovault.storage.TranscriptTextMetrics.count("啊。"))
        assertEquals(1, com.melonhu.echovault.storage.TranscriptTextMetrics.count("Yeah."))
        assertEquals(2, com.melonhu.echovault.storage.TranscriptTextMetrics.count("好的！"))
        assertEquals(2, com.melonhu.echovault.storage.TranscriptTextMetrics.count("Hello, world!"))
        assertEquals(4, com.melonhu.echovault.storage.TranscriptTextMetrics.count("I'm OK 好的。"))
        assertEquals(2, SearchFilters().minTokens)
    }

    @Test
    fun appNavigatorUnwindsStepByStepWithoutDroppingToMemo() {
        val nav = AppNavigator()
        assertFalse(nav.canHandleBack)
        nav.selectTab(MainTab.SETTINGS)
        assertTrue(nav.canHandleBack)
        nav.push(AppRoute.Settings(SettingsRoute.CAPTURE))
        nav.push(AppRoute.SceneRules(focusSoundMap = false))
        nav.push(AppRoute.Conversation(42L))
        nav.push(AppRoute.Evidence(42L))
        assertEquals(AppRoute.Evidence(42L), nav.current)

        assertEquals(AppRoute.Evidence(42L), nav.pop())
        assertEquals(AppRoute.Conversation(42L), nav.current)
        assertEquals(AppRoute.Conversation(42L), nav.pop())
        assertEquals(AppRoute.SceneRules(focusSoundMap = false), nav.current)
        assertEquals(AppRoute.SceneRules(focusSoundMap = false), nav.pop())
        assertEquals(AppRoute.Settings(SettingsRoute.CAPTURE), nav.current)
        assertEquals(AppRoute.Settings(SettingsRoute.CAPTURE), nav.pop())
        assertEquals(AppRoute.Root, nav.current)
        assertEquals(MainTab.SETTINGS, nav.activeTab)
        // Pressing back on a non-home tab returns to ECHO instead of closing Activity.
        assertEquals(AppRoute.Root, nav.pop())
        assertEquals(MainTab.ECHO, nav.activeTab)
        assertFalse(nav.canHandleBack)
    }

    @Test
    fun lsposedSnapshotSeparatesSystemAndVoipScopes() {
        val snap = com.melonhu.echovault.ipc.LsposedServiceSnapshot(
            bound = true,
            frameworkName = "LSPosed",
            frameworkVersion = "1.10.2",
            apiVersion = 102,
            scopePackages = listOf("system", "com.android.systemui", "com.tencent.mm", "com.discord")
        )
        assertTrue(snap.hasSystemScope)
        assertTrue(snap.hasSystemUiScope)
        assertEquals(listOf("com.tencent.mm", "com.discord"), snap.voipScopedPackages)
    }

    @Test
    fun soundMapWebMercatorRoundTripsAccurately() {
        val (wx, wy) = com.melonhu.echovault.ui.latLonToWorldPx(31.2304, 121.4737, 14f)
        val (lat, lon) = com.melonhu.echovault.ui.worldPxToLatLon(wx, wy, 14f)
        assertEquals(31.2304, lat, 1e-4)
        assertEquals(121.4737, lon, 1e-4)
    }

    @Test
    fun soundMapDefaultsStreetTilesAnd74mScale() {
        assertTrue(com.melonhu.echovault.ui.DEFAULT_SOUND_MAP_STREET_TILES)
        assertEquals(17f, com.melonhu.echovault.ui.DEFAULT_SOUND_MAP_ZOOM, 0.001f)
        val scaleMeters = com.melonhu.echovault.ui.soundMapMetersPerPixel(
            31.2304,
            com.melonhu.echovault.ui.DEFAULT_SOUND_MAP_ZOOM
        ) * 72.0
        assertEquals("74 m", com.melonhu.echovault.ui.formatSoundMapScale(scaleMeters))
    }

    @Test
    fun appNavigatorHandlesFullscreenMapAndVoiceprintManager() {
        val nav = AppNavigator()
        nav.push(AppRoute.SoundMapFullScreen(initialKey = "c1", initialDays = 7, initialStreetTiles = true))
        nav.push(AppRoute.Conversation(99L))
        assertEquals(AppRoute.Conversation(99L), nav.pop())
        assertTrue(nav.current is AppRoute.SoundMapFullScreen)
        assertTrue(nav.pop() is AppRoute.SoundMapFullScreen)
        assertEquals(AppRoute.Root, nav.current)

        nav.selectTab(MainTab.SETTINGS)
        nav.push(AppRoute.Settings(SettingsRoute.SECURITY))
        nav.push(AppRoute.VoiceprintManager)
        nav.push(AppRoute.Conversation(77L))
        assertEquals(AppRoute.Conversation(77L), nav.pop())
        assertEquals(AppRoute.VoiceprintManager, nav.current)
        assertEquals(AppRoute.VoiceprintManager, nav.pop())
        assertEquals(AppRoute.Settings(SettingsRoute.SECURITY), nav.current)
    }

    @Test
    fun sceneSettingsDropsOutdatedNoGpsClaim() {
        val text = File("src/main/kotlin/com/melonhu/echovault/ui/SceneSettings.kt").readText()
        assertFalse("Outdated '不采集 GPS 坐标' claim must be removed", "不采集 GPS 坐标" in text)
    }

    @Test
    fun appNavigatorSavesAndRestoresStackAcrossConfigChange() {
        val nav = AppNavigator()
        nav.selectTab(MainTab.BRIEFING)
        nav.push(AppRoute.SoundMapFullScreen(initialKey = "c123", initialDays = 30, initialStreetTiles = false))
        nav.push(AppRoute.Conversation(88L))
        nav.push(AppRoute.Evidence(88L))

        val saved = AppNavigator.saveState(nav)
        val restored = AppNavigator.restoreState(saved)
        assertEquals(MainTab.BRIEFING, restored.activeTab)
        assertEquals(AppRoute.Evidence(88L), restored.current)
        assertEquals(AppRoute.Evidence(88L), restored.pop())
        assertEquals(AppRoute.Conversation(88L), restored.pop())
        assertEquals(
            AppRoute.SoundMapFullScreen(initialKey = "c123", initialDays = 30, initialStreetTiles = false),
            restored.pop()
        )
        assertEquals(AppRoute.Root, restored.current)
    }

    @Test
    fun timelineStatePaginationDefaultsAndModel() {
        val initial = TimelineState()
        assertFalse(initial.hasMore)
        assertFalse(initial.loadingMore)
        val page = com.melonhu.echovault.storage.SqlcipherSegmentStore.TimelinePage(
            items = emptyList(),
            nextRawOffset = 50,
            hasMore = true
        )
        assertEquals(50, page.nextRawOffset)
        assertTrue(page.hasMore)
    }
}
