package ru.nto.guestmanagement.mobile.ui.form

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.nto.guestmanagement.mobile.data.ApiResult
import ru.nto.guestmanagement.mobile.data.CreateRequestBody
import ru.nto.guestmanagement.mobile.data.RequestsApi
import ru.nto.guestmanagement.mobile.data.SessionStorage
import ru.nto.guestmanagement.mobile.data.TimeProvider
import ru.nto.guestmanagement.mobile.data.toApi
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
private val TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
private val PHONE_REGEX = Regex("^\\+7\\d{10}$")

data class FormErrors(
    val fullName: String? = null,
    val phone: String? = null,
    val organization: String? = null,
    val purpose: String? = null,
    val date: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
) {
    fun hasAny(): Boolean =
        fullName != null || phone != null || organization != null ||
                purpose != null || date != null || validFrom != null || validTo != null
}

data class RequestFormUiState(
    val fullName: String = "",
    val phone: String = "",
    val organization: String = "",
    val purpose: String = "",
    val dateText: String = "",
    val timeFromText: String = "",
    val timeToText: String = "",
    val errors: FormErrors = FormErrors(),
    val commonError: String? = null,
    val loading: Boolean = false,
    val sessionExpired: Boolean = false,
    val created: Boolean = false,
)

class RequestFormViewModel(
    private val api: RequestsApi,
    private val session: SessionStorage,
    private val timeProvider: TimeProvider,
) : ViewModel() {

    private val _state = MutableStateFlow(RequestFormUiState())
    val state: StateFlow<RequestFormUiState> = _state.asStateFlow()

    private var serverErrors: Map<String, String> = emptyMap()
    private var validationAttempted = false

    fun onFullNameChange(value: String) { _state.update { it.copy(fullName = value) }; onEdited("fullName") }
    fun onPhoneChange(value: String) { _state.update { it.copy(phone = value) }; onEdited("phone") }
    fun onOrganizationChange(value: String) { _state.update { it.copy(organization = value) }; onEdited("organization") }
    fun onPurposeChange(value: String) { _state.update { it.copy(purpose = value) }; onEdited("purpose") }
    fun onDateChange(value: String) { _state.update { it.copy(dateText = value) }; onEdited(null) }
    fun onTimeFromChange(value: String) { _state.update { it.copy(timeFromText = value) }; onEdited("validFrom") }
    fun onTimeToChange(value: String) { _state.update { it.copy(timeToText = value) }; onEdited("validTo") }

    /** [serverKey] — ключ ошибки поля на сервере, которую нужно сбросить. `null` — правка ничего не сбрасывает. */
    private fun onEdited(serverKey: String?) {
        if (serverKey != null) {
            serverErrors = serverErrors - serverKey
        }
        if (validationAttempted) {
            recomputeErrors()
        }
    }

    private fun recomputeErrors() {
        val client = validateClient(_state.value, timeProvider.now())
        val merged = FormErrors(
            fullName = serverErrors["fullName"] ?: client.fullName,
            phone = serverErrors["phone"] ?: client.phone,
            organization = serverErrors["organization"] ?: client.organization,
            purpose = serverErrors["purpose"] ?: client.purpose,
            date = client.date,
            validFrom = serverErrors["validFrom"] ?: client.validFrom,
            validTo = serverErrors["validTo"] ?: client.validTo,
        )
        _state.update { it.copy(errors = merged) }
    }

    fun submit() {
        if (_state.value.loading) return
        validationAttempted = true

        val client = validateClient(_state.value, timeProvider.now())
        if (client.hasAny()) {
            // Показываем все клиентские ошибки; серверные сбрасываем — пользователь сначала
            // должен пройти локальную валидацию, после чего сервер перепроверит сам.
            serverErrors = emptyMap()
            _state.update { it.copy(errors = client, commonError = null) }
            return
        }

        serverErrors = emptyMap()
        _state.update { it.copy(loading = true, errors = FormErrors(), commonError = null) }

        viewModelScope.launch {
            val code = session.current()
            if (code == null) {
                _state.update { it.copy(loading = false, sessionExpired = true) }
                return@launch
            }

            val body = buildBody()
            when (val result = api.create(code, body)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(loading = false, created = true) }
                }
                ApiResult.Unauthorized -> {
                    session.clear()
                    _state.update { it.copy(loading = false, sessionExpired = true) }
                }
                is ApiResult.FieldErrors -> {
                    serverErrors = result.errors
                    recomputeErrors()
                    _state.update { it.copy(loading = false) }
                }
                is ApiResult.Conflict -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            commonError = "На это время уже есть заявка для указанного телефона",
                        )
                    }
                }
                else -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            commonError = "Не удалось отправить заявку. Попробуйте ещё раз.",
                        )
                    }
                }
            }
        }
    }

    private fun buildBody(): CreateRequestBody {
        val s = _state.value
        val date = requireNotNull(parseDate(s.dateText))
        val from = requireNotNull(parseTime(s.timeFromText))
        val to = requireNotNull(parseTime(s.timeToText))
        val org = s.organization.trim().takeIf { it.isNotEmpty() }
        return CreateRequestBody(
            fullName = s.fullName.trim(),
            phone = s.phone.trim(),
            organization = org,
            purpose = s.purpose.trim(),
            validFrom = LocalDateTime.of(date, from).toApi(),
            validTo = LocalDateTime.of(date, to).toApi(),
        )
    }
}

private fun parseDate(text: String): LocalDate? = try {
    if (text.isBlank()) null else LocalDate.parse(text.trim(), DATE_FORMATTER)
} catch (e: Exception) {
    null
}

private fun parseTime(text: String): LocalTime? = try {
    if (text.isBlank()) null else LocalTime.parse(text.trim(), TIME_FORMATTER)
} catch (e: Exception) {
    null
}

private fun validateClient(state: RequestFormUiState, now: LocalDateTime): FormErrors {
    var e = FormErrors()

    val fullName = state.fullName.trim()
    if (fullName.length !in 5..150) {
        e = e.copy(fullName = "Введите ФИО (5–150 символов)")
    }

    val phone = state.phone.trim()
    if (!PHONE_REGEX.matches(phone)) {
        e = e.copy(phone = "Формат: +7 и 10 цифр")
    }

    val org = state.organization.trim()
    if (org.length > 150) {
        e = e.copy(organization = "До 150 символов")
    }

    val purpose = state.purpose.trim()
    if (purpose.length !in 5..200) {
        e = e.copy(purpose = "Введите цель (5–200 символов)")
    }

    val date = parseDate(state.dateText)
    val timeFrom = parseTime(state.timeFromText)
    val timeTo = parseTime(state.timeToText)

    if (date == null) {
        e = e.copy(date = "Формат: ДД.ММ.ГГГГ")
    }

    if (timeFrom == null) {
        e = e.copy(validFrom = "Формат: ЧЧ:ММ")
    } else if (date != null) {
        val dtFrom = LocalDateTime.of(date, timeFrom)
        if (dtFrom.isBefore(now)) {
            e = e.copy(validFrom = "Начало раньше текущего времени")
        }
    }

    if (timeTo == null) {
        e = e.copy(validTo = "Формат: ЧЧ:ММ")
    } else if (date != null && timeFrom != null) {
        val dtFrom = LocalDateTime.of(date, timeFrom)
        val dtTo = LocalDateTime.of(date, timeTo)
        if (!dtTo.isAfter(dtFrom)) {
            e = e.copy(validTo = "Окончание должно быть позже начала")
        }
    }

    return e
}