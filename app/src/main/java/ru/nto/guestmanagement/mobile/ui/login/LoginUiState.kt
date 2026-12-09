package ru.nto.guestmanagement.mobile.ui.login

data class LoginUiState(
    val code: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val sessionExpired: Boolean = false
) {
    val isCodeValid: Boolean
        get() = code.matches(Regex("[A-Za-z0-9]{4}"))
    val canSubmit: Boolean
        get() = isCodeValid && !loading
}