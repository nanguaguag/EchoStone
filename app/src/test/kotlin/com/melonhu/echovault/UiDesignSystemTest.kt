package com.melonhu.echovault

import androidx.compose.ui.text.TextStyle
import com.melonhu.echovault.ui.theme.tabular
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class UiDesignSystemTest {
    @Test
    fun tabularAddsTnumFeatureSetting() {
        val style = TextStyle().tabular()
        assertEquals("tnum", style.fontFeatureSettings)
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
