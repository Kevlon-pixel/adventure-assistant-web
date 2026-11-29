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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.serverTitle
import com.tripplanner.data.userMessage
import kotlinx.coroutines.launch

class AuthViewModel : ViewModel() {
    private val graph = AppGraph.instance

    var registering by mutableStateOf(false)
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var displayName by mutableStateOf("")
    var serverUrl by mutableStateOf(graph.session.serverUrl)
    var showServer by mutableStateOf(false)
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val canSubmit: Boolean
        get() = !loading && email.isNotBlank() && password.length >= MIN_PASSWORD &&
            (!registering || displayName.isNotBlank())

    /**
     * Экран входа показан заново — после выхода из аккаунта или смены сервера. Модель экрана
     * живёт дольше него самого, поэтому прежние почта, пароль и адрес сервера убираются:
     * адрес за это время мог смениться, а чужой пароль в полях оставаться не должен.
     */
    fun onShown() {
        registering = false
        email = ""
        password = ""
        displayName = ""
        error = null
        showServer = false
        serverUrl = graph.session.serverUrl
    }

    fun submit() {
        if (!canSubmit) return
        loading = true
        error = null
        graph.session.serverUrl = serverUrl
        viewModelScope.launch {
            try {
                if (registering) {
                    graph.auth.register(email, password, displayName)
                } else {
                    graph.auth.login(email, password)
                }
            } catch (e: Exception) {
                error = e.userMessage()
            } finally {
                loading = false
            }
        }
    }

    companion object {
        const val MIN_PASSWORD = 8
    }
}

@Composable
fun AuthScreen(model: AuthViewModel = viewModel { AuthViewModel() }) {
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
        Text("Планировщик поездок", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (model.registering) "Создайте аккаунт, чтобы планы хранились на сервере" else "Войдите в аккаунт",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (model.registering) {
            OutlinedTextField(
                value = model.displayName,
                onValueChange = { model.displayName = it },
                label = { Text("Имя") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = model.email,
            onValueChange = { model.email = it },
            label = { Text("Электронная почта") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = model.password,
            onValueChange = { model.password = it },
            label = { Text("Пароль") },
            supportingText = if (model.registering) {
                { Text("Не короче ${AuthViewModel.MIN_PASSWORD} символов") }
            } else {
                null
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        if (model.showServer) {
            OutlinedTextField(
                value = model.serverUrl,
                onValueChange = { model.serverUrl = it },
                label = { Text("Адрес сервера") },
                supportingText = { Text("Например, http://192.168.1.10:8000") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(onClick = model::submit, enabled = model.canSubmit, modifier = Modifier.fillMaxWidth()) {
            if (model.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text(if (model.registering) "Зарегистрироваться" else "Войти")
            }
        }
        TextButton(onClick = { model.registering = !model.registering }, modifier = Modifier.fillMaxWidth()) {
            Text(if (model.registering) "У меня уже есть аккаунт" else "Создать аккаунт")
        }
        if (!model.showServer) {
            TextButton(onClick = { model.showServer = true }, modifier = Modifier.fillMaxWidth()) {
                // Виден сервер, на который пойдёт вход: после смены окружения это важно.
                Text("Сервер: ${serverTitle(model.serverUrl)}")
            }
        }
    }
}
