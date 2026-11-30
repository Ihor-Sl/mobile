package ua.kpi.tv32.reservecontrol.ui.nav

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import ua.kpi.tv32.reservecontrol.ui.common.LocalContainer
import ua.kpi.tv32.reservecontrol.ui.common.LocalSnackbar

/** Каркас після входу: нижня панель на телефоні, бічна — у ландшафті та на планшеті. */
@Composable
fun MainShell(onLogout: () -> Unit) {
    val container = LocalContainer.current
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val activeAlerts by container.alerts.activeCount.collectAsStateWithLifecycle(0)
    val focused by container.focusedAlert.collectAsStateWithLifecycle()
    val current = TopLevel.entries.firstOrNull { item -> entry?.destination?.hierarchy?.any { it.hasRoute(item.route::class) } == true }

    // Натискання сповіщення відкриває список тривог
    LaunchedEffect(focused) { if (focused != null) nav.openTopLevel(TopLevel.ALERTS) }

    CompositionLocalProvider(LocalSnackbar provides snackbar) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 640.dp
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    // На вкладених екранах панель прихована: повернення — стрілкою «Назад»
                    if (!wide && current != null) {
                        NavigationBar {
                            TopLevel.entries.forEach { item ->
                                NavigationBarItem(
                                    selected = item == current,
                                    onClick = { nav.openTopLevel(item) },
                                    icon = { TabIcon(item, activeAlerts) },
                                    label = { Text(item.label) },
                                    modifier = Modifier.testTag("tab_${item.name}"),
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                Row(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
                    if (wide) {
                        NavigationRail(Modifier.verticalScroll(rememberScrollState())) {
                            TopLevel.entries.forEach { item ->
                                NavigationRailItem(
                                    selected = item == current,
                                    onClick = { nav.openTopLevel(item) },
                                    icon = { TabIcon(item, activeAlerts) },
                                    label = { Text(item.label) },
                                    modifier = Modifier.testTag("tab_${item.name}"),
                                )
                            }
                        }
                    }
                    AppNavHost(nav, onLogout, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TabIcon(item: TopLevel, activeAlerts: Int) {
    if (item == TopLevel.ALERTS && activeAlerts > 0) {
        BadgedBox(badge = { Badge { Text(if (activeAlerts > 99) "99+" else "$activeAlerts") } }) { Icon(item.icon, null) }
    } else {
        Icon(item.icon, null)
    }
}

/** Перемикання розділу зберігає стан попереднього й не накопичує копій у стеку. */
fun NavController.openTopLevel(item: TopLevel) = navigate(item.route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}
