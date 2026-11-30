package ua.kpi.tv32.reservecontrol.ui.nav

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import ua.kpi.tv32.reservecontrol.feature.alerts.AlertsScreen
import ua.kpi.tv32.reservecontrol.feature.alerts.ThresholdsScreen
import ua.kpi.tv32.reservecontrol.feature.analytics.AnalyticsScreen
import ua.kpi.tv32.reservecontrol.feature.autonomy.AutonomyScreen
import ua.kpi.tv32.reservecontrol.feature.documents.DocumentsScreen
import ua.kpi.tv32.reservecontrol.feature.home.HomeScreen
import ua.kpi.tv32.reservecontrol.feature.journal.EventEditScreen
import ua.kpi.tv32.reservecontrol.feature.journal.JournalScreen
import ua.kpi.tv32.reservecontrol.feature.monitor.MonitorScreen
import ua.kpi.tv32.reservecontrol.feature.planning.PlanningScreen
import ua.kpi.tv32.reservecontrol.feature.reports.ReportsScreen
import ua.kpi.tv32.reservecontrol.feature.sensors.SensorsScreen
import ua.kpi.tv32.reservecontrol.feature.settings.AboutScreen
import ua.kpi.tv32.reservecontrol.feature.settings.AdminScreen
import ua.kpi.tv32.reservecontrol.feature.settings.ProfileScreen
import ua.kpi.tv32.reservecontrol.feature.settings.ResourcesScreen
import ua.kpi.tv32.reservecontrol.feature.settings.SettingsScreen
import ua.kpi.tv32.reservecontrol.feature.sites.SiteDetailsScreen
import ua.kpi.tv32.reservecontrol.feature.sites.SiteEditScreen
import ua.kpi.tv32.reservecontrol.feature.sites.SitesScreen
import ua.kpi.tv32.reservecontrol.feature.sites.UnitEditScreen

/** Граф навігації: екрани отримують лише колбеки й не знають про NavController. */
@Composable
fun AppNavHost(nav: NavHostController, onLogout: () -> Unit, modifier: Modifier = Modifier) {
    val back: () -> Unit = { nav.popBackStack() }
    val openSite: (String) -> Unit = { nav.navigate(SiteRoute(it)) }
    NavHost(
        navController = nav,
        startDestination = HomeRoute,
        modifier = modifier,
        enterTransition = { fadeIn(tween(220)) + slideIntoContainer(SlideDirection.Start, tween(220), initialOffset = { it / 10 }) },
        exitTransition = { fadeOut(tween(160)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(160)) + slideOutOfContainer(SlideDirection.End, tween(220), targetOffset = { it / 10 }) },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onSite = openSite,
                onMonitor = { nav.navigate(MonitorRoute(it)) },
                onAlerts = { nav.openTopLevel(TopLevel.ALERTS) },
                onPlanning = { nav.openTopLevel(TopLevel.PLANNING) },
                onAutonomy = { nav.navigate(AutonomyRoute()) },
                onSensors = { nav.navigate(SensorsRoute) },
                onReports = { nav.navigate(ReportsRoute) },
                onProfile = { nav.navigate(ProfileRoute) },
            )
        }
        composable<SitesRoute> { SitesScreen(onOpen = openSite, onCreate = { nav.navigate(SiteEditRoute()) }) }
        composable<PlanningRoute> { PlanningScreen(onSite = openSite, onAutonomy = { nav.navigate(AutonomyRoute()) }) }
        composable<JournalRoute> {
            JournalScreen(
                onEvent = { nav.navigate(EventEditRoute(it)) },
                onAnalytics = { nav.navigate(AnalyticsRoute) },
                onReports = { nav.navigate(ReportsRoute) },
            )
        }
        composable<AlertsRoute> { AlertsScreen(onSite = openSite, onThresholds = { nav.navigate(ThresholdsRoute) }) }

        composable<SiteRoute> { entry ->
            val id = entry.toRoute<SiteRoute>().id
            SiteDetailsScreen(
                id = id,
                onBack = back,
                onEdit = { nav.navigate(SiteEditRoute(id)) },
                onMonitor = { nav.navigate(MonitorRoute(id)) },
                onUnit = { nav.navigate(UnitEditRoute(id, it)) },
                onDocuments = { nav.navigate(DocumentsRoute(id)) },
                onAutonomy = { nav.navigate(AutonomyRoute(id)) },
                onNewEvent = { nav.navigate(EventEditRoute(siteId = id)) },
            )
        }
        composable<SiteEditRoute> { SiteEditScreen(it.toRoute<SiteEditRoute>().id, back) }
        composable<UnitEditRoute> { entry -> entry.toRoute<UnitEditRoute>().let { UnitEditScreen(it.siteId, it.unitId, back) } }
        composable<MonitorRoute> { MonitorScreen(it.toRoute<MonitorRoute>().siteId, back) }
        composable<DocumentsRoute> { DocumentsScreen(it.toRoute<DocumentsRoute>().siteId, back) }
        composable<AutonomyRoute> { AutonomyScreen(it.toRoute<AutonomyRoute>().siteId, back) }
        composable<EventEditRoute> { entry -> entry.toRoute<EventEditRoute>().let { EventEditScreen(it.eventId, it.siteId, back) } }
        composable<AnalyticsRoute> { AnalyticsScreen(back) }
        composable<ReportsRoute> { ReportsScreen(back) }
        composable<ThresholdsRoute> { ThresholdsScreen(back) }
        composable<SensorsRoute> { SensorsScreen(back) }
        composable<ProfileRoute> {
            ProfileScreen(
                onBack = back,
                onSettings = { nav.navigate(SettingsRoute) },
                onThresholds = { nav.navigate(ThresholdsRoute) },
                onResources = { nav.navigate(ResourcesRoute) },
                onAdmin = { nav.navigate(AdminRoute) },
                onAbout = { nav.navigate(AboutRoute) },
                onLogout = onLogout,
            )
        }
        composable<SettingsRoute> { SettingsScreen(back) }
        composable<ResourcesRoute> { ResourcesScreen(back) }
        composable<AdminRoute> { AdminScreen(back) }
        composable<AboutRoute> { AboutScreen(back) }
    }
}
