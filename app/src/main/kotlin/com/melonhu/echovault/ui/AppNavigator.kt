package com.melonhu.echovault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

internal enum class MainTab { ECHO, BRIEFING, SETTINGS }

internal sealed interface AppRoute {
    val key: String
    val depth: Int

    data object Root : AppRoute {
        override val key: String = "root"
        override val depth: Int = 0
    }

    data object ExobrainRag : AppRoute {
        override val key: String = "rag"
        override val depth: Int = 1
    }

    data class SoundMapFullScreen(
        val initialKey: String? = null,
        val initialDays: Int = 7,
        val initialStreetTiles: Boolean = true
    ) : AppRoute {
        override val key: String = "soundmap_full"
        override val depth: Int = 1
    }

    data class Settings(val section: SettingsRoute) : AppRoute {
        override val key: String = "settings:${section.name}"
        override val depth: Int = 1
    }

    data class BriefingDetail(val section: BriefingRoute) : AppRoute {
        override val key: String = "briefing:${section.name}"
        override val depth: Int = 1
    }

    data class SceneRules(val focusSoundMap: Boolean = false) : AppRoute {
        override val key: String = "scene:$focusSoundMap"
        override val depth: Int = 2
    }

    data object VoiceprintManager : AppRoute {
        override val key: String = "voiceprints"
        override val depth: Int = 2
    }

    data object DeveloperDiagnostics : AppRoute {
        override val key: String = "dev"
        override val depth: Int = 2
    }

    data class Conversation(val segmentId: Long) : AppRoute {
        override val key: String = "conv:$segmentId"
        override val depth: Int = 3
    }

    data class Evidence(val segmentId: Long) : AppRoute {
        override val key: String = "evidence:$segmentId"
        override val depth: Int = 4
    }
}

/**
 * Single source of truth for all in-app routes and back navigation.
 * Eliminates conflicting scattered BackHandlers and prevents accidental Activity finishes
 * that would re-trigger disguise mode on Stop.
 */
internal class AppNavigator(initialTab: MainTab = MainTab.ECHO) {
    private val stack = mutableStateListOf<AppRoute>(AppRoute.Root)

    var activeTab by mutableStateOf(initialTab)
        private set

    var lastTransitionForward by mutableStateOf(true)
        private set

    val current: AppRoute
        get() = stack.lastOrNull() ?: AppRoute.Root

    val depth: Int
        get() = stack.size - 1

    val canHandleBack: Boolean
        get() = stack.size > 1 || activeTab != MainTab.ECHO

    fun selectTab(tab: MainTab) {
        lastTransitionForward = tab.ordinal >= activeTab.ordinal
        activeTab = tab
        if (stack.size > 1) {
            stack.clear()
            stack.add(AppRoute.Root)
        }
    }

    fun push(route: AppRoute) {
        if (route == AppRoute.Root) {
            popToRoot()
            return
        }
        if (current == route) return
        lastTransitionForward = true
        stack.add(route)
    }

    fun replaceTop(route: AppRoute) {
        if (route == AppRoute.Root) {
            popToRoot()
            return
        }
        if (current == route) return
        lastTransitionForward = route.depth >= current.depth
        if (stack.size > 1) {
            stack[stack.lastIndex] = route
        } else {
            stack.add(route)
        }
    }

    fun pop(): AppRoute? {
        if (stack.size > 1) {
            lastTransitionForward = false
            return stack.removeAt(stack.lastIndex)
        }
        if (activeTab != MainTab.ECHO) {
            lastTransitionForward = false
            activeTab = MainTab.ECHO
            return AppRoute.Root
        }
        return null
    }

    fun popToRoot() {
        if (stack.size > 1) {
            lastTransitionForward = false
            stack.clear()
            stack.add(AppRoute.Root)
        }
    }

    fun removeAllConversationsAndEvidence() {
        val hadAny = stack.any { it is AppRoute.Conversation || it is AppRoute.Evidence }
        if (hadAny) {
            lastTransitionForward = false
            stack.removeAll { it is AppRoute.Conversation || it is AppRoute.Evidence }
            if (stack.isEmpty()) stack.add(AppRoute.Root)
        }
    }
}

@Composable
internal fun rememberAppNavigator(): AppNavigator = remember { AppNavigator() }
