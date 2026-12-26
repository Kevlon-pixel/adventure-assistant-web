package com.tripplanner.ui.base

import androidx.compose.runtime.Composable
import com.tripplanner.data.ApiException
import com.tripplanner.data.EditsRejectedException
import com.tripplanner.data.NetworkException
import com.tripplanner.data.PushUnavailableException
import com.tripplanner.res.Res
import com.tripplanner.res.area_error_limit
import com.tripplanner.res.error_category_exists
import com.tripplanner.res.error_category_in_use
import com.tripplanner.res.error_edits_rejected
import com.tripplanner.res.error_edits_rejected_in
import com.tripplanner.res.error_email_taken
import com.tripplanner.res.error_forbidden
import com.tripplanner.res.error_no_connection
import com.tripplanner.res.error_own_role
import com.tripplanner.res.error_push_unavailable
import com.tripplanner.res.error_server
import com.tripplanner.res.error_session_expired
import com.tripplanner.res.error_session_rejected
import com.tripplanner.res.error_too_many_attempts
import com.tripplanner.res.error_unknown
import com.tripplanner.res.error_wrong_credentials
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Текст для показа пользователю. Модели экранов сами строк не содержат: они называют
 * текст из ресурсов приложения либо передают готовый — тот, что прислал сервер.
 */
sealed interface UiText {
    data class Resource(val id: StringResource, val args: List<Any> = emptyList()) : UiText

    data class Plain(val value: String) : UiText
}

fun uiText(id: StringResource, vararg args: Any): UiText = UiText.Resource(id, args.toList())

@Composable
fun UiText.resolve(): String = when (this) {
    is UiText.Plain -> value
    is UiText.Resource -> stringResource(id, *args.toTypedArray())
}

/**
 * Сообщения сервера, которые приложение переводит. Сервер отвечает по-английски;
 * незнакомое сообщение показывается как есть — это лучше, чем скрыть причину отказа.
 */
private val SERVER_MESSAGES: Map<String, StringResource> = mapOf(
    "Invalid email or password" to Res.string.error_wrong_credentials,
    "Invalid or expired token" to Res.string.error_session_rejected,
    "Email is already registered" to Res.string.error_email_taken,
    "Too many attempts, try again in a minute" to Res.string.error_too_many_attempts,
    "Too many new cities requested, try again later" to Res.string.area_error_limit,
    "Insufficient permissions" to Res.string.error_forbidden,
    "Category still has places" to Res.string.error_category_in_use,
    "Category with this slug already exists" to Res.string.error_category_exists,
    "Administrators cannot demote themselves" to Res.string.error_own_role,
)

private const val STATUS_UNAUTHORIZED = 401

/** Объяснение сбоя для пользователя. */
fun Throwable.toUiText(): UiText = when (this) {
    is NetworkException -> uiText(Res.string.error_no_connection)
    is EditsRejectedException -> if (trips.isEmpty()) {
        uiText(Res.string.error_edits_rejected)
    } else {
        uiText(Res.string.error_edits_rejected_in, trips.joinToString { "«$it»" })
    }
    is PushUnavailableException -> uiText(Res.string.error_push_unavailable)
    is ApiException -> {
        val text = detail
        when {
            text == null && status == STATUS_UNAUTHORIZED -> uiText(Res.string.error_session_expired)
            text == null -> uiText(Res.string.error_server, status)
            else -> SERVER_MESSAGES[text]?.let { uiText(it) } ?: UiText.Plain(text)
        }
    }
    else -> uiText(Res.string.error_unknown)
}
