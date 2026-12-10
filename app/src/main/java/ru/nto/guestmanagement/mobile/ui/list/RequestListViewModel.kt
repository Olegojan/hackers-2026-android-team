package ru.nto.guestmanagement.mobile.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.RequestStatus
import ru.nto.guestmanagement.mobile.data.RequestSummary
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.SessionStorage
import ru.nto.guestmanagement.mobile.ui.refresh.RefreshGate

enum class LogoutReason { EXPIRED, MANUAL }

data class RequestListUiState(
    val items: List<RequestSummary> = emptyList(),
    val selectedFilter: RequestStatus? = null, // null == «Все»
    val loading: Boolean = false,
    val initialError: Boolean = false,
    val offline: Boolean = false,
    val logoutReason: LogoutReason? = null,
)

class RequestListViewModel(
    private val api: RequestsApi,
    private val session: SessionStorage,
) : ViewModel() {

    private val gate = RefreshGate()
    private val _state = MutableStateFlow(RequestListUiState())
    val state: StateFlow<RequestListUiState> = _state.asStateFlow()

    fun refresh() {
        gate.launch(viewModelScope) { doLoad() }
    }

    fun selectFilter(status: RequestStatus?) {
        if (_state.value.selectedFilter == status) return
        gate.cancel()
        _state.update {
            it.copy(
                selectedFilter = status,
                items = emptyList(),
                initialError = false,
                offline = false,
            )
        }
        gate.launch(viewModelScope) { doLoad() }
    }

    fun logout() {
        gate.cancel()
        viewModelScope.launch {
            session.clear()
            _state.update { it.copy(logoutReason = LogoutReason.MANUAL) }
        }
    }

    private suspend fun doLoad() {
        _state.update { it.copy(loading = true, initialError = false, offline = false) }

        val code = session.current()
        if (code == null) {
            _state.update { it.copy(loading = false, logoutReason = LogoutReason.EXPIRED) }
            return
        }

        when (val result = api.list(code, _state.value.selectedFilter)) {
            is ApiResult.Success -> {
                _state.update { it.copy(items = result.value, loading = false) }
            }

            ApiResult.Unauthorized -> {
                session.clear()
                _state.update { it.copy(loading = false, logoutReason = LogoutReason.EXPIRED) }
            }

            ApiResult.Network, is ApiResult.Failure -> {
                _state.update {
                    if (it.items.isNotEmpty()) it.copy(loading = false, offline = true)
                    else it.copy(loading = false, initialError = true)
                }
            }

            else -> {
                // NotFound / Conflict / FieldErrors на GET /requests не приходят,
                // но обрабатываем как сетевую ошибку для надёжности.
                _state.update {
                    if (it.items.isNotEmpty()) it.copy(loading = false, offline = true)
                    else it.copy(loading = false, initialError = true)
                }
            }
        }
    }
}