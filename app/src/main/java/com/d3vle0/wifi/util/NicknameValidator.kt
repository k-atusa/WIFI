package com.d3vle0.wifi.util

sealed interface NicknameValidationResult {
    data class Valid(val sanitized: String) : NicknameValidationResult
    data class Invalid(val reason: String) : NicknameValidationResult
}

object NicknameValidator {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 24

    fun validate(rawInput: String): NicknameValidationResult {
        val trimmed = rawInput.trim()
        return when {
            trimmed.isEmpty() ->
                NicknameValidationResult.Invalid("Please enter a nickname to continue.")
            trimmed.length < MIN_LENGTH ->
                NicknameValidationResult.Invalid("Nickname must be at least $MIN_LENGTH characters.")
            trimmed.length > MAX_LENGTH ->
                NicknameValidationResult.Invalid("Nickname must be $MAX_LENGTH characters or fewer.")
            trimmed.any { it.isISOControl() } ->
                NicknameValidationResult.Invalid("Nickname cannot contain line breaks or control characters.")
            trimmed.contains('|') ->
                NicknameValidationResult.Invalid("Nickname cannot contain the '|' character.")
            else ->
                NicknameValidationResult.Valid(trimmed)
        }
    }
}
