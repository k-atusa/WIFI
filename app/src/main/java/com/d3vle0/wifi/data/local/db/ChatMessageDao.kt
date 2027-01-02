package com.d3vle0.wifi.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.d3vle0.wifi.data.model.ChatMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE sessionId = :sessionId
        ORDER BY timestamp ASC, messageId ASC
        """
    )
    fun observeMessagesForSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIgnoreDuplicate(message: ChatMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessagesIgnoreDuplicates(messages: List<ChatMessageEntity>): List<Long>

    @Query(
        """
        UPDATE chat_messages
        SET deliveryStatus = :status
        WHERE messageId = :messageId
        """
    )
    suspend fun updateDeliveryStatus(messageId: String, status: String)

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE sessionId = :sessionId
          AND type = 'USER_TEXT'
          AND timestamp >= :sinceTimestamp
        ORDER BY timestamp ASC, messageId ASC
        LIMIT :limit
        """
    )
    suspend fun getMessagesForSync(
        sessionId: String,
        sinceTimestamp: Long,
        limit: Int = 150
    ): List<ChatMessageEntity>

    @Query(
        """
        SELECT COALESCE(MAX(timestamp), 0)
        FROM chat_messages
        WHERE sessionId = :sessionId AND type = 'USER_TEXT'
        """
    )
    suspend fun getLatestUserMessageTimestamp(sessionId: String): Long

    @Query(
        """
        DELETE FROM chat_messages
        WHERE sessionId = :sessionId
          AND messageId NOT IN (
              SELECT messageId FROM chat_messages
              WHERE sessionId = :sessionId
              ORDER BY timestamp DESC, messageId DESC
              LIMIT :keepCount
          )
        """
    )
    suspend fun pruneOldMessages(sessionId: String, keepCount: Int = 500)
}
