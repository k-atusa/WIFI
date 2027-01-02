package com.d3vle0.wifi.data.repository

import com.d3vle0.wifi.data.local.db.ChatMessageDao
import com.d3vle0.wifi.domain.model.ChatMessage
import com.d3vle0.wifi.domain.repository.ChatRepository
import com.d3vle0.wifi.network.connection.SessionCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val chatMessageDao: ChatMessageDao,
    private val sessionCoordinator: SessionCoordinator
) : ChatRepository {

    override fun observeMessages(sessionId: String): Flow<List<ChatMessage>> {
        return chatMessageDao.observeMessagesForSession(sessionId).map { list ->
            list.map { it.toDomain() }
        }
    }

    override suspend fun sendGroupMessage(content: String): Result<ChatMessage> {
        return sessionCoordinator.sendGroupChatMessage(content)
    }

    override suspend fun recordSystemEvent(sessionId: String, text: String) {
        sessionCoordinator.recordSystemEvent(sessionId, text)
    }
}
