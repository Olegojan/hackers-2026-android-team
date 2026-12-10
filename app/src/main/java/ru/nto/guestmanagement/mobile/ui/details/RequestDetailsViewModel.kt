package ru.nto.guestmanagement.mobile.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.RequestDetails
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.SessionStorage
import ru.nto.guestmanagement.mobile.ui.refresh.RefreshGate

data class RequestDetailsUiState(
    val details: RequestDetails? = null,
    val loading: Boolean = false,
    val initialError: Boolean = false,
    val offline: Boolean = false,
    val cancelMessage: String? = null,
    val showCancelDialog: Boolean = false,
    val cancelLoading: Boolean = false,
    val sessionExpired: Boolean = false,
)

class RequestDetailsViewModel(
    private val api: RequestsApi,
    private val session: SessionStorage,
    private val requestId: Long,
) : ViewModel() {

    private val gate = RefreshGate()
    private val _state = MutableStateFlow(RequestDetailsUiState())
    val state: StateFlow<RequestDetailsUiState> = _state.asStateFlow()

    fun refresh() {
        gate.launch(viewModelScope) { doLoad() }
    }

    fun openCancelDialog() {
        _state.update { it.copy(showCancelDialog = true) }
    }

    fun dismissCancelDialog() {
        _state.update { it.copy(showCancelDialog = false) }
    }

    fun confirmCancel() {
        if (_state.value.cancelLoading) return

        gate.cancel()
        _state.update { it.copy(showCancelDialog = false, cancelLoading = true) }

        viewModelScope.launch {
            val code = session.current()
            if (code == null) {
                _state.update { it.copy(cancelLoading = false, sessionExpired = true) }
                return@launch
            }
            when (val result = api.cancel(code, requestId)) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            details = result.value,
                            cancelLoading = false,
                            cancelMessage = null,
                        )
                    }
                }
                ApiResult.Unauthorized -> {
                    session.clear()
                    _state.update { it.copy(cancelLoading = false, sessionExpired = true) }
                }
                is ApiResult.Conflict -> {
                    _state.update {
                        it.copy(cancelLoading = false, cancelMessage = "Заявка уже рассмотрена")
                    }
                    gate.launch(viewModelScope) { doLoad() }
                }
                else -> {
                    _state.update {
                        it.copy(cancelLoading = false, cancelMessage = "Не удалось отменить заявку")
                    }
                }
            }
        }
    }

    private suspend fun doLoad() {
        _state.update { it.copy(loading = true, initialError = false, offline = false) }

        val code = session.current()
        if (code == null) {
            _state.update { it.copy(loading = false, sessionExpired = true) }
            return
        }

        when (val result = api.get(code, requestId)) {
            is ApiResult.Success -> {
                _state.update { it.copy(details = result.value, loading = false) }
            }
            ApiResult.Unauthorized -> {
                session.clear()
                _state.update { it.copy(loading = false, sessionExpired = true) }
            }
            else -> {
                _state.update {
                    if (it.details != null) it.copy(loading = false, offline = true)
                    else it.copy(loading = false, initialError = true)
                }
            }
        }
    }
}