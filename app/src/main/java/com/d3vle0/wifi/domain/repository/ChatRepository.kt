package com.d3vle0.wifi.domain.repository

import com.d3vle0.wifi.domain.model.ChatMessage
import kotlinx.coroutines.flow.Flow

interface ChatRepository {
    fun observeMessages(sessionId: String): Flow<List<ChatMessage>>
    suspend fun sendGroupMessage(content: String): Result<ChatMessage>
    suspend fun recordSystemEvent(sessionId: String, text: String)
}
