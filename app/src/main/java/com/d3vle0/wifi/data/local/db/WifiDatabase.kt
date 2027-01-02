package com.d3vle0.wifi.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.d3vle0.wifi.data.model.ChatMessageEntity
import com.d3vle0.wifi.data.model.SharedFileEntity

@Database(
    entities = [
        ChatMessageEntity::class,
        SharedFileEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class WifiDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun sharedFileDao(): SharedFileDao
}
