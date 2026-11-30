package ua.kpi.tv32.reservecontrol.feature.auth

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository
import ua.kpi.tv32.reservecontrol.domain.validation.AuthField
import ua.kpi.tv32.reservecontrol.domain.validation.AuthForm
import ua.kpi.tv32.reservecontrol.domain.validation.AuthValidator
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class AuthUiState(
    /** Збережена сесія ще перевіряється. */
    val restoring: Boolean = true,
    val registerMode: Boolean = false,
    val form: AuthForm = AuthForm(),
    val errors: Map<AuthField, String> = emptyMap(),
    val serverError: String? = null,
    val busy: Boolean = false,
    /** Помилки полів показуються після першої спроби надсилання, далі оновлюються під час введення. */
    val submitted: Boolean = false,
)

class AuthViewModel(private val auth: AuthRepository) : MessageViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()
    val session = auth.session

    init {
        viewModelScope.launch {
            runSafely { auth.restore() }
            _state.update { it.copy(restoring = false) }
        }
    }

    fun onForm(form: AuthForm) = _state.update {
        it.copy(form = form, serverError = null, errors = if (it.submitted) validate(form, it.registerMode) else emptyMap())
    }

    fun setRegisterMode(value: Boolean) = _state.update {
        it.copy(registerMode = value, errors = emptyMap(), serverError = null, submitted = false)
    }

    fun submit() {
        val s = _state.value
        if (s.busy) return
        val errors = validate(s.form, s.registerMode)
        if (errors.isNotEmpty()) {
            _state.update { it.copy(errors = errors, submitted = true) }
            return
        }
        _state.update { it.copy(busy = true, serverError = null, errors = emptyMap(), submitted = true) }
        viewModelScope.launch {
            val f = s.form
            val result = runSafely {
                if (s.registerMode) auth.register(f.username, f.name, f.email, f.password) else auth.login(f.username, f.password)
            }
            val error = result.appError
            _state.update {
                if (error == null) AuthUiState(restoring = false)
                else it.copy(
                    busy = false,
                    serverError = if (isTaken(error)) null else error.message,
                    errors = if (isTaken(error)) mapOf(AuthField.USERNAME to error.message) else emptyMap(),
                )
            }
        }
    }

    fun logout() {
        viewModelScope.launch { auth.logout() }
    }

    private fun isTaken(error: AppError) = error is AppError.Http && error.reason == "username_taken"

    private fun validate(form: AuthForm, register: Boolean) = if (register) AuthValidator.register(form) else AuthValidator.login(form)
}
