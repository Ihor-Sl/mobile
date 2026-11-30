package ua.kpi.tv32.reservecontrol.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import ua.kpi.tv32.reservecontrol.core.text.enumOr
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario
import ua.kpi.tv32.reservecontrol.domain.model.ResourceSettings
import ua.kpi.tv32.reservecontrol.domain.model.ThemeMode
import ua.kpi.tv32.reservecontrol.domain.model.ThemePalette
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel

/** Налаштування в Preferences DataStore: асинхронний запис, читання як Flow. */
class SettingsStore(private val store: DataStore<Preferences>) : SettingsRepository {

    override val appearance: Flow<Appearance> = read { p ->
        Appearance(enumOr(p[MODE], ThemeMode.SYSTEM), enumOr(p[PALETTE], ThemePalette.ENERGY), p[FONT] ?: 1f)
    }

    override val thresholds: Flow<Thresholds> = read { p ->
        val d = Thresholds()
        Thresholds(
            p[VOLTAGE] ?: d.voltageDeviationPercent, p[BATTERY_WARN] ?: d.batteryWarnPercent, p[BATTERY_CRIT] ?: d.batteryCriticalPercent,
            p[FUEL] ?: d.fuelWarnHours, p[UNBALANCE] ?: d.unbalancePercent, p[BATTERY_TEMP] ?: d.batteryTempC,
        )
    }

    override val sensorThresholds: Flow<Map<SensorChannel, Double>> = read { p ->
        SensorChannel.entries.associateWith { p[sensorKey(it)] ?: it.defaultThreshold }
    }

    override val enabledCategories: Flow<Set<AlertCategory>> = read { p ->
        val disabled = p[DISABLED].orEmpty()
        AlertCategory.entries.filter { it.name !in disabled }.toSet()
    }

    override val resources: Flow<ResourceSettings> = read { p ->
        val d = ResourceSettings()
        ResourceSettings(p[PERIOD] ?: d.periodMs, p[SAVER] ?: d.saver, p[CPU] ?: d.cpuWarnPercent, p[MEMORY] ?: d.memoryWarnPercent)
    }

    override val fault: Flow<FaultScenario> = read { p -> enumOr(p[FAULT], FaultScenario.NORMAL) }

    override suspend fun setAppearance(value: Appearance) = write {
        it[MODE] = value.mode.name
        it[PALETTE] = value.palette.name
        it[FONT] = value.fontScale.coerceIn(0.85f, 1.3f)
    }

    override suspend fun setThresholds(value: Thresholds) = write {
        it[VOLTAGE] = value.voltageDeviationPercent
        it[BATTERY_WARN] = value.batteryWarnPercent
        it[BATTERY_CRIT] = value.batteryCriticalPercent
        it[FUEL] = value.fuelWarnHours
        it[UNBALANCE] = value.unbalancePercent
        it[BATTERY_TEMP] = value.batteryTempC
    }

    override suspend fun setSensorThreshold(channel: SensorChannel, value: Double) = write {
        it[sensorKey(channel)] = value.coerceIn(channel.thresholdRange)
    }

    override suspend fun setCategoryEnabled(category: AlertCategory, enabled: Boolean) = write {
        val disabled = it[DISABLED].orEmpty()
        it[DISABLED] = if (enabled) disabled - category.name else disabled + category.name
    }

    override suspend fun setResources(value: ResourceSettings) = write {
        it[PERIOD] = value.periodMs
        it[SAVER] = value.saver
        it[CPU] = value.cpuWarnPercent.coerceIn(10, 100)
        it[MEMORY] = value.memoryWarnPercent.coerceIn(10, 100)
    }

    override suspend fun setFault(value: FaultScenario) = write { it[FAULT] = value.name }

    private fun <T> read(transform: (Preferences) -> T): Flow<T> = store.data.map(transform).distinctUntilChanged()

    private suspend fun write(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit(block)
    }

    private fun sensorKey(channel: SensorChannel) = doublePreferencesKey("sensor_${channel.name}")

    private companion object {
        val MODE = stringPreferencesKey("theme_mode")
        val PALETTE = stringPreferencesKey("theme_palette")
        val FONT = floatPreferencesKey("font_scale")
        val VOLTAGE = doublePreferencesKey("th_voltage")
        val BATTERY_WARN = doublePreferencesKey("th_battery_warn")
        val BATTERY_CRIT = doublePreferencesKey("th_battery_crit")
        val FUEL = doublePreferencesKey("th_fuel_hours")
        val UNBALANCE = doublePreferencesKey("th_unbalance")
        val BATTERY_TEMP = doublePreferencesKey("th_battery_temp")
        val DISABLED = stringSetPreferencesKey("disabled_categories")
        val PERIOD = longPreferencesKey("res_period")
        val SAVER = booleanPreferencesKey("res_saver")
        val CPU = intPreferencesKey("res_cpu")
        val MEMORY = intPreferencesKey("res_memory")
        val FAULT = stringPreferencesKey("server_fault")
    }
}
