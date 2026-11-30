package ua.kpi.tv32.reservecontrol.feature.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ua.kpi.tv32.reservecontrol.data.remote.server.MockDispatchServer
import ua.kpi.tv32.reservecontrol.domain.validation.AuthField
import ua.kpi.tv32.reservecontrol.domain.validation.AuthForm
import ua.kpi.tv32.reservecontrol.domain.validation.AuthValidator
import ua.kpi.tv32.reservecontrol.ui.components.FormField
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.PasswordField
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

/** Вхід і реєстрація; демонстраційні облікові записи заповнюють форму одним натисканням. */
@Composable
fun AuthScreen(state: AuthUiState, onForm: (AuthForm) -> Unit, onMode: (Boolean) -> Unit, onSubmit: () -> Unit) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        onSubmit()
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding().imePadding().fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Shield, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                Text("РезервКонтроль", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Моніторинг систем аварійного електропостачання",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                AnimatedContent(state.registerMode, label = "mode") { register ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (register) RegisterFields(state, onForm) else LoginFields(state, onForm)
                    }
                }
                AnimatedVisibility(state.serverError != null) {
                    MessageBanner(state.serverError.orEmpty(), Tone.BAD, Modifier.testTag("auth_error"))
                }
                Button(onClick = submit, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("auth_submit")) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(if (state.registerMode) "Зареєструватися" else "Увійти")
                }
                TextButton(onClick = { onMode(!state.registerMode) }, enabled = !state.busy) {
                    Text(if (state.registerMode) "Уже є обліковий запис? Увійти" else "Створити обліковий запис")
                }
                if (!state.registerMode) DemoAccounts(onForm)
            }
        }
    }
}

@Composable
private fun LoginFields(state: AuthUiState, onForm: (AuthForm) -> Unit) {
    val f = state.form
    FormField(
        "Логін",
        f.username,
        { onForm(f.copy(username = it)) },
        error = state.errors[AuthField.USERNAME],
        keyboard = KeyboardType.Ascii,
        tag = "login_username",
    )
    PasswordField(
        "Пароль",
        f.password,
        { onForm(f.copy(password = it)) },
        error = state.errors[AuthField.PASSWORD],
        ime = ImeAction.Done,
        tag = "login_password",
    )
}

@Composable
private fun RegisterFields(state: AuthUiState, onForm: (AuthForm) -> Unit) {
    val f = state.form
    FormField(
        "Логін",
        f.username,
        { onForm(f.copy(username = it)) },
        error = state.errors[AuthField.USERNAME],
        hint = "Латиниця, цифри та «_»",
        keyboard = KeyboardType.Ascii,
    )
    FormField("Ім'я та прізвище", f.name, { onForm(f.copy(name = it)) }, error = state.errors[AuthField.NAME])
    FormField(
        "Електронна пошта",
        f.email,
        { onForm(f.copy(email = it)) },
        error = state.errors[AuthField.EMAIL],
        keyboard = KeyboardType.Email,
    )
    PasswordField(
        "Пароль",
        f.password,
        { onForm(f.copy(password = it)) },
        error = state.errors[AuthField.PASSWORD],
        hint = "Щонайменше ${AuthValidator.MIN_PASSWORD} символів, літера й цифра",
    )
    if (f.password.isNotEmpty()) {
        val strength = AuthValidator.strength(f.password)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(progress = { strength / 4f }, modifier = Modifier.weight(1f))
            Text(
                listOf("дуже слабкий", "слабкий", "середній", "добрий", "надійний")[strength],
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    PasswordField(
        "Повторіть пароль",
        f.confirm,
        { onForm(f.copy(confirm = it)) },
        error = state.errors[AuthField.CONFIRM],
        ime = ImeAction.Done,
    )
    Text(
        "Новий користувач отримує роль «Інспектор». Права розширює головний енергетик.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DemoAccounts(onForm: (AuthForm) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Демонстраційні облікові записи",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Енергетик", "Диспетчер", "Інспектор").forEachIndexed { i, label ->
                val account = MockDispatchServer.DEMO_ACCOUNTS[i]
                OutlinedButton(
                    onClick = { onForm(AuthForm(username = account.username, password = account.password)) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.testTag("demo_${account.username}"),
                ) { Text(label, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}
