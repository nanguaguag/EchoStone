package com.melonhu.echovault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
internal class AppNavigator(
    initialTab: MainTab = MainTab.ECHO,
    initialStack: List<AppRoute> = listOf(AppRoute.Root),
    initialForward: Boolean = true
) {
    private val stack = mutableStateListOf<AppRoute>().apply {
        if (initialStack.isEmpty()) add(AppRoute.Root) else addAll(initialStack)
    }

    var activeTab by mutableStateOf(initialTab)
        private set

    var lastTransitionForward by mutableStateOf(initialForward)
        private set

    val current: AppRoute
        get() = stack.lastOrNull() ?: AppRoute.Root

    val depth: Int
        get() = stack.size - 1

    val stackSnapshot: List<AppRoute>
        get() = stack.toList()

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

    companion object {
        val Saver: Saver<AppNavigator, Any> = listSaver(
            save = { it.saveState() },
            restore = { restoreState(it) }
        )

        internal fun saveState(nav: AppNavigator): List<Any> = buildList {
            add(nav.activeTab.name)
            add(nav.lastTransitionForward)
            for (route in nav.stackSnapshot) {
                add(encodeRoute(route))
            }
        }

        internal fun restoreState(saved: List<Any>): AppNavigator {
            val tab = (saved.getOrNull(0) as? String)
                ?.let { name -> MainTab.entries.firstOrNull { it.name == name } }
                ?: MainTab.ECHO
            val forward = (saved.getOrNull(1) as? Boolean) ?: true
            val routes = saved.drop(2)
                .mapNotNull { decodeRoute(it as? String) }
                .ifEmpty { listOf(AppRoute.Root) }
            return AppNavigator(initialTab = tab, initialStack = routes, initialForward = forward)
        }

        private fun AppNavigator.saveState(): List<Any> = Companion.saveState(this)

        private fun encodeRoute(route: AppRoute): String = when (route) {
            AppRoute.Root -> "root"
            AppRoute.ExobrainRag -> "rag"
            is AppRoute.SoundMapFullScreen ->
                "soundmap_full|${route.initialDays}|${route.initialStreetTiles}|${route.initialKey.orEmpty()}"
            is AppRoute.Settings -> "settings|${route.section.name}"
            is AppRoute.BriefingDetail -> "briefing|${route.section.name}"
            is AppRoute.SceneRules -> "scene|${route.focusSoundMap}"
            AppRoute.VoiceprintManager -> "voiceprints"
            AppRoute.DeveloperDiagnostics -> "dev"
            is AppRoute.Conversation -> "conv|${route.segmentId}"
            is AppRoute.Evidence -> "evidence|${route.segmentId}"
        }

        private fun decodeRoute(raw: String?): AppRoute? {
            if (raw.isNullOrEmpty()) return null
            val parts = raw.split('|', limit = 4)
            return when (parts[0]) {
                "root" -> AppRoute.Root
                "rag" -> AppRoute.ExobrainRag
                "soundmap_full" -> AppRoute.SoundMapFullScreen(
                    initialKey = parts.getOrNull(3)?.takeIf { it.isNotEmpty() },
                    initialDays = parts.getOrNull(1)?.toIntOrNull() ?: 7,
                    initialStreetTiles = parts.getOrNull(2)?.toBooleanStrictOrNull() ?: true
                )
                "settings" -> parts.getOrNull(1)
                    ?.let { name -> SettingsRoute.entries.firstOrNull { it.name == name } }
                    ?.let { AppRoute.Settings(it) }
                "briefing" -> parts.getOrNull(1)
                    ?.let { name -> BriefingRoute.entries.firstOrNull { it.name == name } }
                    ?.let { AppRoute.BriefingDetail(it) }
                "scene" -> AppRoute.SceneRules(
                    focusSoundMap = parts.getOrNull(1)?.toBooleanStrictOrNull() ?: false
                )
                "voiceprints" -> AppRoute.VoiceprintManager
                "dev" -> AppRoute.DeveloperDiagnostics
                "conv" -> parts.getOrNull(1)?.toLongOrNull()?.let { AppRoute.Conversation(it) }
                "evidence" -> parts.getOrNull(1)?.toLongOrNull()?.let { AppRoute.Evidence(it) }
                else -> null
            }
        }
    }
}

@Composable
internal fun rememberAppNavigator(): AppNavigator = rememberSaveable(saver = AppNavigator.Saver) {
    AppNavigator()
}
