package com.example.myapplication.pw26.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.myapplication.ui.theme.AppearanceSettings
import com.example.myapplication.ui.theme.ThemeMode
import com.example.myapplication.ui.theme.ThemePalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Налаштування моніторингу ресурсів (ПЗ 26). */
data class MonitorSettings(
    val periodMs: Long = 1_000,
    val adaptiveSaver: Boolean = true,
    val cpuWarnPercent: Int = 70,
    val memoryWarnPercent: Int = 85,
) {
    companion object {
        val PERIODS = listOf(500L, 1_000L, 2_000L)
    }
}

/**
 * Збереження вибору теми та налаштувань моніторингу в Preferences DataStore:
 * асинхронний запис на диск без блокування UI, читання як Flow — зміна одразу застосовується
 * до всього застосунку, а після перезапуску відновлюється.
 */
class SettingsStore(private val store: DataStore<Preferences>) {

    val appearance: Flow<AppearanceSettings> = store.data.map { p ->
        AppearanceSettings(
            mode = p[MODE]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM,
            palette = p[PALETTE]?.let { name -> ThemePalette.entries.firstOrNull { it.name == name } } ?: ThemePalette.ENERGY,
            fontScale = p[FONT_SCALE] ?: 1f,
        )
    }.distinctUntilChanged()

    val monitor: Flow<MonitorSettings> = store.data.map { p ->
        MonitorSettings(
            periodMs = p[PERIOD] ?: 1_000L,
            adaptiveSaver = p[SAVER] ?: true,
            cpuWarnPercent = p[CPU_WARN] ?: 70,
            memoryWarnPercent = p[MEM_WARN] ?: 85,
        )
    }.distinctUntilChanged()

    suspend fun setAppearance(value: AppearanceSettings) {
        store.edit {
            it[MODE] = value.mode.name
            it[PALETTE] = value.palette.name
            it[FONT_SCALE] = value.fontScale.coerceIn(0.85f, 1.3f)
        }
    }

    suspend fun setMonitor(value: MonitorSettings) {
        store.edit {
            it[PERIOD] = value.periodMs
            it[SAVER] = value.adaptiveSaver
            it[CPU_WARN] = value.cpuWarnPercent.coerceIn(10, 100)
            it[MEM_WARN] = value.memoryWarnPercent.coerceIn(10, 100)
        }
    }

    private companion object {
        val MODE = stringPreferencesKey("theme_mode")
        val PALETTE = stringPreferencesKey("theme_palette")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val PERIOD = longPreferencesKey("monitor_period_ms")
        val SAVER = booleanPreferencesKey("monitor_adaptive_saver")
        val CPU_WARN = intPreferencesKey("monitor_cpu_warn")
        val MEM_WARN = intPreferencesKey("monitor_memory_warn")
    }
}
