package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.serverTitle
import com.tripplanner.res.Res
import com.tripplanner.res.app_name
import com.tripplanner.res.auth_create_account
import com.tripplanner.res.auth_email
import com.tripplanner.res.auth_have_account
import com.tripplanner.res.auth_login
import com.tripplanner.res.auth_name
import com.tripplanner.res.auth_password
import com.tripplanner.res.auth_password_hint
import com.tripplanner.res.auth_register
import com.tripplanner.res.auth_server
import com.tripplanner.res.auth_server_address
import com.tripplanner.res.auth_server_hint
import com.tripplanner.res.auth_subtitle_login
import com.tripplanner.res.auth_subtitle_register
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import org.jetbrains.compose.resources.stringResource

data class AuthState(
    val registering: Boolean = false,
    val email: String = "",
    val password: String = "",
    val displayName: String = "",
    val serverUrl: String,
    /** Поле адреса сервера раскрыто для ручного ввода. */
    val editingServer: Boolean = false,
    val loading: Boolean = false,
    val error: UiText? = null,
) {
    val canSubmit: Boolean
        get() = !loading && email.isNotBlank() && password.length >= MIN_PASSWORD &&
            (!registering || displayName.isNotBlank())

    companion object {
        const val MIN_PASSWORD = 8
    }
}

class AuthViewModel(private val auth: AuthRepository, private val session: SessionStore) :
    StateViewModel<AuthState>(AuthState(serverUrl = session.serverUrl)) {

    /**
     * Экран входа показан заново — после выхода из аккаунта или смены сервера. Модель экрана
     * живёт дольше него самого, поэтому прежние почта, пароль и адрес сервера убираются:
     * адрес за это время мог смениться, а чужой пароль в полях оставаться не должен.
     */
    fun onShown() = update { AuthState(serverUrl = session.serverUrl) }

    fun edit(change: AuthState.() -> AuthState) = update { it.change() }

    fun submit() {
        val form = current
        if (!form.canSubmit) return
        update { it.copy(loading = true, error = null) }
        session.serverUrl = form.serverUrl
        launch(onError = { e -> update { it.copy(loading = false, error = e.toUiText()) } }) {
            if (form.registering) {
                auth.register(form.email, form.password, form.displayName)
            } else {
                auth.login(form.email, form.password)
            }
            update { it.copy(loading = false) }
        }
    }
}

@Composable
fun AuthScreen(
    model: AuthViewModel = viewModel { with(AppGraph.instance) { AuthViewModel(auth, session) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    // Признак переживает поворот экрана, но не уход с экрана входа: при повороте уже
    // введённое не сбрасывается, а после выхода из аккаунта форма начинается заново.
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!shown) {
            model.onShown()
            shown = true
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(
                if (state.registering) Res.string.auth_subtitle_register else Res.string.auth_subtitle_login,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.registering) {
            OutlinedTextField(
                value = state.displayName,
                onValueChange = { model.edit { copy(displayName = it) } },
                label = { Text(stringResource(Res.string.auth_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = state.email,
            onValueChange = { model.edit { copy(email = it) } },
            label = { Text(stringResource(Res.string.auth_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { model.edit { copy(password = it) } },
            label = { Text(stringResource(Res.string.auth_password)) },
            supportingText = if (state.registering) {
                { Text(stringResource(Res.string.auth_password_hint, AuthState.MIN_PASSWORD)) }
            } else {
                null
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        if (state.editingServer) {
            OutlinedTextField(
                value = state.serverUrl,
                onValueChange = { model.edit { copy(serverUrl = it) } },
                label = { Text(stringResource(Res.string.auth_server_address)) },
                supportingText = { Text(stringResource(Res.string.auth_server_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        state.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }

        Button(onClick = model::submit, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(if (state.registering) Res.string.auth_register else Res.string.auth_login))
            }
        }
        TextButton(
            onClick = { model.edit { copy(registering = !registering) } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (state.registering) Res.string.auth_have_account else Res.string.auth_create_account,
                ),
            )
        }
        if (!state.editingServer) {
            TextButton(onClick = { model.edit { copy(editingServer = true) } }, modifier = Modifier.fillMaxWidth()) {
                // Виден сервер, на который пойдёт вход: после смены окружения это важно.
                Text(stringResource(Res.string.auth_server, serverTitle(state.serverUrl)))
            }
        }
    }
}
