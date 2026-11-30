package ua.kpi.tv32.reservecontrol.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely

/** Одноразове повідомлення для Snackbar. */
class UiMessage(val text: String, val actionLabel: String? = null, val onAction: () -> Unit = {})

/** Базова ViewModel: одноразові повідомлення та запуск операцій з єдиною обробкою помилок. */
abstract class MessageViewModel : ViewModel() {
    // Channel гарантує, що повідомлення не загубиться під час повороту екрана й не повториться
    private val channel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = channel.receiveAsFlow()

    protected fun notify(text: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
        channel.trySend(UiMessage(text, actionLabel, onAction))
    }

    protected fun launchSafely(onError: (AppError) -> Unit = { notify("${it.title}: ${it.message}") }, block: suspend () -> Unit): Job =
        viewModelScope.launch { runSafely(block).appError?.let(onError) }
}
