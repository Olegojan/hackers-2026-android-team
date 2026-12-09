package ru.nto.guestmanagement.mobile.ui.login

import android.se.omapi.Session
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.SessionStorage

class LoginViewModel(private val session: SessionStorage, private val api: RequestsApi) :
    ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()
    private var submitJob: Job? = null
    fun checkSavedSession(onLoggedIn: () -> Unit) {
        viewModelScope.launch {
            val saved = session.current()
            if (saved != null) onLoggedIn()
        }


    }

    fun OnCodeChange(newCode: String) {
        _state.update { it.copy(code = newCode, error = null) }
    }

    fun setSessionExpired() {
        _state.update { it.copy(sessionExpired = true) }
    }

    fun submit(onLoggedIn: () -> Unit) {
        val current = _state.value
        if (!current.canSubmit) return
        submitJob?.cancel()
        submitJob = viewModelScope.launch {
            _state.update {
                it.copy(loading = true, error = null, sessionExpired = false)
            }
            when (val result = api.auth(current.code)) {
                is ApiResult.Success -> {
                    session.save(current.code)
                    _state.update { it.copy(loading = false) }
                    onLoggedIn()
                }

                is ApiResult.Unauthorized -> {
                    _state.update { it.copy(loading = false, error = "Неверный код") }

                }

                is ApiResult.Network, is ApiResult.Failure -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            error = "Ошибка сети. Попробуйте ещё раз"
                        )
                    }

                }

                else -> {
                    _state.update { it.copy(loading = false, error = "Не удалось войти") }
                }
            }
        }
    }

}