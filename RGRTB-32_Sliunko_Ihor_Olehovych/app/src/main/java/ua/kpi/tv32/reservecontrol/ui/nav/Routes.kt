package ua.kpi.tv32.reservecontrol.ui.nav

import kotlinx.serialization.Serializable
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons
import androidx.compose.ui.graphics.vector.ImageVector

// Типобезпечні маршрути Navigation Compose: аргументи перевіряє компілятор

@Serializable data object HomeRoute
@Serializable data object SitesRoute
@Serializable data object PlanningRoute
@Serializable data object JournalRoute
@Serializable data object AlertsRoute

@Serializable data class SiteRoute(val id: String)
@Serializable data class SiteEditRoute(val id: String? = null)
@Serializable data class UnitEditRoute(val siteId: String, val unitId: Long = 0)
@Serializable data class MonitorRoute(val siteId: String)
@Serializable data class DocumentsRoute(val siteId: String)
@Serializable data class AutonomyRoute(val siteId: String? = null)
@Serializable data class EventEditRoute(val eventId: Long = 0, val siteId: String? = null)
@Serializable data object AnalyticsRoute
@Serializable data object ReportsRoute
@Serializable data object ThresholdsRoute
@Serializable data object SensorsRoute
@Serializable data object ProfileRoute
@Serializable data object SettingsRoute
@Serializable data object ResourcesRoute
@Serializable data object AdminRoute
@Serializable data object AboutRoute

/** Розділи нижньої (або бічної) панелі навігації. */
enum class TopLevel(val label: String, val icon: ImageVector, val route: Any) {
    HOME("Огляд", AppIcons.Home, HomeRoute),
    SITES("Об'єкти", AppIcons.Building, SitesRoute),
    PLANNING("Резерв", AppIcons.Bolt, PlanningRoute),
    JOURNAL("Журнал", AppIcons.Journal, JournalRoute),
    ALERTS("Тривоги", AppIcons.Bell, AlertsRoute),
}
