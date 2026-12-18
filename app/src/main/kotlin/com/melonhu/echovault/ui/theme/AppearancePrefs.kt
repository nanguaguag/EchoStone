package com.melonhu.echovault.ui.theme

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class VaultThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色模式"),
    DARK("深色模式")
}

internal enum class VaultAccentColor(val label: String, val previewHex: Long) {
    SLATE_CYAN("深海青岩", 0xFF00647BL),
    FOREST_TEAL("松林青碧", 0xFF146C53L),
    INDIGO_INK("群青墨蓝", 0xFF395BA9L),
    AMBER_OCHRE("琥珀暖赭", 0xFF8C5000L),
    ROSE_QUARTZ("暮霞绛红", 0xFF984061L),
    VIOLET_MIST("暮霭紫韵", 0xFF6750A4L)
}

internal enum class BriefingModule(
    val id: String,
    val label: String,
    val subtitle: String
) {
    DAILY_DIGEST("digest", "每日简报", "每日摘要与待办清单"),
    STATS_30D("stats30d", "近 30 日数据统计", "每日分布与 24 小时统计图表"),
    CLASSROOM("classroom", "课堂实时笔记", "实时字幕与课后提纲"),
    HEALTH("health", "声学与沟通健康", "高噪声暴露与夜间声音趋势")
}

internal data class BriefingModuleConfig(
    val module: BriefingModule,
    val enabled: Boolean = true
)

internal data class AppearanceSettings(
    val themeMode: VaultThemeMode = VaultThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentColor: VaultAccentColor = VaultAccentColor.SLATE_CYAN,
    val briefingModules: List<BriefingModuleConfig> = defaultBriefingModules()
) {
    val enabledBriefingModules: List<BriefingModule>
        get() = briefingModules.filter { it.enabled }.map { it.module }

    fun effectiveDynamicColor(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        dynamicColor && sdkInt >= Build.VERSION_CODES.S

    fun withDynamicColor(enabled: Boolean): AppearanceSettings =
        copy(dynamicColor = enabled)

    fun withAccentColor(color: VaultAccentColor): AppearanceSettings =
        copy(dynamicColor = false, accentColor = color)

    fun withModuleEnabled(module: BriefingModule, enabled: Boolean): AppearanceSettings =
        copy(
            briefingModules = briefingModules.map {
                if (it.module == module) it.copy(enabled = enabled) else it
            }
        )

    fun moveModule(index: Int, delta: Int): AppearanceSettings {
        val target = index + delta
        if (index !in briefingModules.indices || target !in briefingModules.indices || index == target) {
            return this
        }
        val mutable = briefingModules.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        return copy(briefingModules = mutable)
    }

    fun resetModules(): AppearanceSettings = copy(briefingModules = defaultBriefingModules())

    companion object {
        fun defaultBriefingModules(): List<BriefingModuleConfig> =
            BriefingModule.entries.map { BriefingModuleConfig(it, enabled = true) }

        internal fun encodeModules(list: List<BriefingModuleConfig>): String =
            list.joinToString(",") { "${it.module.id}:${if (it.enabled) 1 else 0}" }

        internal fun decodeModules(raw: String?): List<BriefingModuleConfig> {
            if (raw.isNullOrBlank()) return defaultBriefingModules()
            val seen = LinkedHashSet<BriefingModule>()
            val parsed = ArrayList<BriefingModuleConfig>(BriefingModule.entries.size)
            for (token in raw.split(',')) {
                val id = token.substringBefore(':').trim()
                val mod = BriefingModule.entries.firstOrNull { it.id == id } ?: continue
                if (!seen.add(mod)) continue
                val enabled = token.substringAfter(':', "1").trim() != "0"
                parsed += BriefingModuleConfig(mod, enabled)
            }
            for (mod in BriefingModule.entries) {
                if (mod !in seen) {
                    parsed += BriefingModuleConfig(mod, enabled = true)
                }
            }
            return parsed
        }
    }
}

internal object AppearancePrefs {
    private const val PREF_NAME = "echo_appearance_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_ACCENT_COLOR = "accent_color"
    private const val KEY_BRIEFING_MODULES = "briefing_modules"

    @Volatile
    private var initialized = false
    private val mutableFlow = MutableStateFlow(AppearanceSettings())

    fun observe(context: Context): StateFlow<AppearanceSettings> {
        ensureLoaded(context.applicationContext)
        return mutableFlow.asStateFlow()
    }

    fun current(context: Context): AppearanceSettings {
        ensureLoaded(context.applicationContext)
        return mutableFlow.value
    }

    fun update(context: Context, transform: (AppearanceSettings) -> AppearanceSettings) {
        val appContext = context.applicationContext
        synchronized(this) {
            ensureLoadedLocked(appContext)
            val next = transform(mutableFlow.value)
            mutableFlow.value = next
            appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_THEME_MODE, next.themeMode.name)
                .putBoolean(KEY_DYNAMIC_COLOR, next.dynamicColor)
                .putString(KEY_ACCENT_COLOR, next.accentColor.name)
                .putString(KEY_BRIEFING_MODULES, AppearanceSettings.encodeModules(next.briefingModules))
                .apply()
        }
    }

    private fun ensureLoaded(appContext: Context) {
        if (initialized) return
        synchronized(this) {
            ensureLoadedLocked(appContext)
        }
    }

    private fun ensureLoadedLocked(appContext: Context) {
        if (initialized) return
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val themeMode = prefs.getString(KEY_THEME_MODE, null)
            ?.let { name -> VaultThemeMode.entries.firstOrNull { it.name == name } }
            ?: VaultThemeMode.SYSTEM
        val dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true)
        val accentColor = prefs.getString(KEY_ACCENT_COLOR, null)
            ?.let { name -> VaultAccentColor.entries.firstOrNull { it.name == name } }
            ?: VaultAccentColor.SLATE_CYAN
        val modules = AppearanceSettings.decodeModules(prefs.getString(KEY_BRIEFING_MODULES, null))
        mutableFlow.value = AppearanceSettings(
            themeMode = themeMode,
            dynamicColor = dynamicColor,
            accentColor = accentColor,
            briefingModules = modules
        )
        initialized = true
    }
}
