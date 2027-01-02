package com.d3vle0.wifi.domain.usecase

import com.d3vle0.wifi.domain.model.ChatMessage
import com.d3vle0.wifi.domain.repository.ChatRepository
import javax.inject.Inject

class SendGroupMessageUseCase @Inject constructor(
    private val chatRepository: ChatRepository
) {
    companion object {
        const val MAX_MESSAGE_LENGTH = 4000
    }

    suspend operator fun invoke(rawText: String): Result<ChatMessage> {
        val normalized = rawText.trimEnd()
        if (normalized.isBlank()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }
        if (normalized.length > MAX_MESSAGE_LENGTH) {
            return Result.failure(
                IllegalArgumentException("Message exceeds maximum length of $MAX_MESSAGE_LENGTH characters.")
            )
        }
        return chatRepository.sendGroupMessage(normalized)
    }
}
