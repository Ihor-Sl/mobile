package ua.kpi.tv32.reservecontrol

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.di.AppContainer
import ua.kpi.tv32.reservecontrol.data.alert.AlertNotifier
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.feature.auth.AuthScreen
import ua.kpi.tv32.reservecontrol.feature.auth.AuthViewModel
import ua.kpi.tv32.reservecontrol.ui.common.LocalContainer
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.nav.MainShell
import ua.kpi.tv32.reservecontrol.ui.theme.ReserveTheme
import ua.kpi.tv32.reservecontrol.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as ReserveApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val appearance by container.settings.appearance.collectAsStateWithLifecycle(Appearance())
            val dark = appearance.isDark()
            // Колір значків системних панелей відповідає темі застосунку, а не системи
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    // До Android 8 кнопки навігації завжди білі, тому під ними потрібна темна підкладка
                    SystemBarStyle.auto(Color.TRANSPARENT, NAV_SCRIM) { dark },
                )
            }
            ReserveTheme(appearance) {
                CompositionLocalProvider(LocalContainer provides container) { AppRoot() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        container.appActive.value = true
    }

    override fun onStop() {
        container.appActive.value = false
        super.onStop()
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action == AlertNotifier.ACTION_OPEN) {
            container.focusedAlert.value = intent.getLongExtra(AlertNotifier.EXTRA_ID, -1).takeIf { it >= 0 }
        }
    }
}

private val NAV_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)

private enum class Stage { RESTORING, AUTH, MAIN }

/** Вхід або основна частина залежно від стану сесії; після завершення сесії застосунок повертається до входу. */
@Composable
fun AppRoot(viewModel: AuthViewModel = containerViewModel { AuthViewModel(it.auth) }) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val stage = if (session != null) Stage.MAIN else if (state.restoring) Stage.RESTORING else Stage.AUTH
    // testTag доступні uiautomator як resource-id
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Crossfade(stage, label = "root") { s ->
            when (s) {
                Stage.RESTORING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingBox() }
                Stage.AUTH -> AuthScreen(state, viewModel::onForm, viewModel::setRegisterMode, viewModel::submit)
                Stage.MAIN -> CompositionLocalProvider(LocalSession provides session) { MainShell(onLogout = viewModel::logout) }
            }
        }
    }
}
