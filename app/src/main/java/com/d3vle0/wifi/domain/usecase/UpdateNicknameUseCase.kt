package com.d3vle0.wifi.domain.usecase

import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.util.NicknameValidationResult
import com.d3vle0.wifi.util.NicknameValidator
import javax.inject.Inject

class UpdateNicknameUseCase @Inject constructor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val sessionRepository: SessionRepository
) {
    suspend operator fun invoke(rawNickname: String): Result<String> {
        return when (val result = NicknameValidator.validate(rawNickname)) {
            is NicknameValidationResult.Invalid ->
                Result.failure(IllegalArgumentException(result.reason))
            is NicknameValidationResult.Valid -> {
                userPreferencesRepository.updateNickname(result.sanitized)
                sessionRepository.broadcastNicknameChange(result.sanitized)
                Result.success(result.sanitized)
            }
        }
    }
}
