package ua.kpi.tv32.reservecontrol.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import ua.kpi.tv32.reservecontrol.core.di.AppContainer
import ua.kpi.tv32.reservecontrol.domain.model.Session

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer не надано") }
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }
val LocalSession = staticCompositionLocalOf<Session?> { null }

/** Створює ViewModel, передаючи залежності з контейнера через конструктор. */
@Composable
inline fun <reified VM : ViewModel> containerViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = LocalContainer.current
    return viewModel(key = key) { create(container) }
}

/** Показує одноразові повідомлення ViewModel у Snackbar. */
@Composable
fun CollectMessages(viewModel: MessageViewModel) {
    val snackbar = LocalSnackbar.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { m ->
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                m.text,
                m.actionLabel,
                duration = if (m.actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) m.onAction()
        }
    }
}
