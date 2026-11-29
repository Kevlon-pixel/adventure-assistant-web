package com.tripplanner.ui.base

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Основа модели экрана. Всё, что экран показывает, — один неизменяемый объект состояния [S];
 * экран читает [state] и вызывает методы модели, а менять состояние может только модель.
 *
 * То, что должно случиться один раз (закрыть экран, показать сообщение), тоже лежит в
 * состоянии: экран выполняет действие и сообщает модели, что оно выполнено.
 */
abstract class StateViewModel<S>(initial: S) : ViewModel() {
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<S> = _state.asStateFlow()

    protected val current: S get() = _state.value

    protected fun update(change: (S) -> S) = _state.update(change)

    /**
     * Запускает действие в области модели. Сбой уходит в [onError]; отмена сбоем не
     * считается — она означает, что экран закрыли или действие заменили следующим.
     */
    protected fun launch(onError: (Throwable) -> Unit, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launchCatching(onError, block)
}

/** То же для действий, которые должны пережить экран: области задаёт вызывающий. */
fun CoroutineScope.launchCatching(onError: (Throwable) -> Unit, block: suspend CoroutineScope.() -> Unit): Job =
    launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }
