package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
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
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_save
import com.tripplanner.res.auth_adopts_guest_data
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
import com.tripplanner.res.auth_server_warning
import com.tripplanner.res.auth_subtitle_login
import com.tripplanner.res.auth_subtitle_register
import com.tripplanner.res.auth_title_register
import com.tripplanner.res.switch_account_discard
import com.tripplanner.res.switch_account_text
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.withHardSpaces
import org.jetbrains.compose.resources.stringResource

/**
 * @property serverUrl сервер, на который пойдёт вход
 * @property serverDraft адрес, который вводят вручную; null — окно ввода закрыто
 * @property adoptsGuestData на устройстве лежат поездки гостя: вход перенесёт их в аккаунт
 * @property confirmingDiscard на устройстве есть неотправленные правки другого аккаунта: войти можно,
 *   только согласившись их потерять
 * @property done вход выполнен — экрану пора закрыться
 */
data class AuthState(
    val registering: Boolean = false,
    val email: String = "",
    val password: String = "",
    val displayName: String = "",
    val serverUrl: String,
    val serverDraft: String? = null,
    val adoptsGuestData: Boolean = false,
    val loading: Boolean = false,
    val confirmingDiscard: Boolean = false,
    val done: Boolean = false,
    val error: UiText? = null,
) {
    val canSubmit: Boolean
        get() = !loading && email.isNotBlank() && password.length >= MIN_PASSWORD &&
            (!registering || displayName.isNotBlank())

    val canSaveServer: Boolean
        get() = !loading && serverDraft?.trim().orEmpty().let { it.startsWith("http://") || it.startsWith("https://") }

    companion object {
        const val MIN_PASSWORD = 8
    }
}

class AuthViewModel(private val auth: AuthRepository, private val session: SessionStore) :
    StateViewModel<AuthState>(
        AuthState(serverUrl = session.serverUrl, adoptsGuestData = session.dataOwnerId == null),
    ) {

    fun edit(change: AuthState.() -> AuthState) = update { it.change() }

    /** @param discardUnsent пользователь согласился потерять правки прежнего аккаунта */
    fun submit(discardUnsent: Boolean = false) {
        val form = current
        if (!form.canSubmit) return
        update { it.copy(loading = true, confirmingDiscard = false, error = null) }
        launch(onError = { e -> update { it.copy(loading = false, error = e.toUiText()) } }) {
            val done = if (form.registering) {
                auth.register(form.email, form.password, form.displayName, discardUnsent)
            } else {
                auth.login(form.email, form.password, discardUnsent)
            }
            update { it.copy(loading = false, done = done, confirmingDiscard = !done) }
        }
    }

    /**
     * Переводит приложение на сервер с введённым адресом — сразу, не дожидаясь входа:
     * гостю каталог и маршруты нужны с того же сервера.
     */
    fun saveServer() {
        val url = current.serverDraft?.trim()?.trimEnd('/') ?: return
        if (!current.canSaveServer) return
        if (url == current.serverUrl) {
            update { it.copy(serverDraft = null) }
            return
        }
        update { it.copy(loading = true, error = null) }
        launch(onError = { e -> update { it.copy(loading = false, error = e.toUiText()) } }) {
            auth.switchServer(url)
            update { it.copy(loading = false, serverUrl = session.serverUrl, serverDraft = null, adoptsGuestData = true) }
        }
    }
}

/**
 * Вход и регистрация. Экран необязательный: приложением можно пользоваться и гостем,
 * сюда приходят из профиля.
 *
 * @param onDone вход выполнен
 */
@Composable
fun AuthScreen(
    onBack: () -> Unit,
    onDone: () -> Unit,
    model: AuthViewModel = viewModel { with(AppGraph.instance) { AuthViewModel(auth, session) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) {
        if (state.done) onDone()
    }
    Scaffold(
        topBar = {
            RouteHeader(
                stringResource(if (state.registering) Res.string.auth_title_register else Res.string.auth_login),
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(
                    if (state.registering) Res.string.auth_subtitle_register else Res.string.auth_subtitle_login,
                ).withHardSpaces(),
                style = RouteText.t4,
            )
            if (state.adoptsGuestData) Hint(stringResource(Res.string.auth_adopts_guest_data))

            if (state.registering) {
                RouteField(
                    value = state.displayName,
                    onValueChange = { model.edit { copy(displayName = it) } },
                    label = stringResource(Res.string.auth_name),
                    contentType = ContentType.PersonFullName,
                )
            }
            RouteField(
                value = state.email,
                onValueChange = { model.edit { copy(email = it) } },
                label = stringResource(Res.string.auth_email),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                contentType = ContentType.EmailAddress,
            )
            RouteField(
                value = state.password,
                onValueChange = { model.edit { copy(password = it) } },
                label = stringResource(Res.string.auth_password),
                hint = if (state.registering) {
                    stringResource(Res.string.auth_password_hint, AuthState.MIN_PASSWORD)
                } else {
                    null
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                contentType = if (state.registering) ContentType.NewPassword else ContentType.Password,
            )

            // Не под одним полем: причиной бывает и сеть, а не только почта с паролем.
            state.error?.let { FieldError(it.resolve()) }

            RouteButton(
                text = stringResource(if (state.registering) Res.string.auth_register else Res.string.auth_login),
                onClick = { model.submit() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = state.canSubmit || state.loading,
                busy = state.loading,
            )
            RouteTextButton(
                text = stringResource(
                    if (state.registering) Res.string.auth_have_account else Res.string.auth_create_account,
                ),
                onClick = { model.edit { copy(registering = !registering) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            RouteTextButton(
                // Виден сервер, на который пойдёт вход: после смены окружения это важно.
                text = stringResource(Res.string.auth_server, serverTitle(state.serverUrl)),
                onClick = { model.edit { copy(serverDraft = serverUrl) } },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enabled = !state.loading,
            )
        }
    }

    if (state.confirmingDiscard) {
        UnsentEditsDialog(
            onStay = { model.edit { copy(confirmingDiscard = false) } },
            onDiscard = { model.submit(discardUnsent = true) },
            text = stringResource(Res.string.switch_account_text),
            stay = stringResource(Res.string.action_cancel),
            discard = stringResource(Res.string.switch_account_discard),
        )
    }

    state.serverDraft?.let { draft ->
        val close = { model.edit { copy(serverDraft = null) } }
        RouteDialog(
            title = stringResource(Res.string.auth_server_address),
            onDismiss = close,
            confirm = DialogAction(
                text = stringResource(Res.string.action_save),
                enabled = state.canSaveServer || state.loading,
                busy = state.loading,
                onClick = model::saveServer,
            ),
            dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = close),
        ) {
            RouteField(
                value = draft,
                onValueChange = { model.edit { copy(serverDraft = it) } },
                label = stringResource(Res.string.auth_server_address),
                hint = stringResource(Res.string.auth_server_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Hint(stringResource(Res.string.auth_server_warning))
        }
    }
}
