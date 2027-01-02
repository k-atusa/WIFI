package com.d3vle0.wifi.di

import android.content.Context
import androidx.room.Room
import com.d3vle0.wifi.data.local.db.ChatMessageDao
import com.d3vle0.wifi.data.local.db.SharedFileDao
import com.d3vle0.wifi.data.local.db.WifiDatabase
import com.d3vle0.wifi.data.repository.ChatRepositoryImpl
import com.d3vle0.wifi.data.repository.FileTransferRepositoryImpl
import com.d3vle0.wifi.data.repository.SessionRepositoryImpl
import com.d3vle0.wifi.data.repository.UserPreferencesRepositoryImpl
import com.d3vle0.wifi.domain.repository.ChatRepository
import com.d3vle0.wifi.domain.repository.FileTransferRepository
import com.d3vle0.wifi.domain.repository.SessionRepository
import com.d3vle0.wifi.domain.repository.UserPreferencesRepository
import com.d3vle0.wifi.network.nearby.NearbyConnectionsTransport
import com.d3vle0.wifi.network.nearby.NearbyTransport
import com.d3vle0.wifi.service.AndroidSessionServiceController
import com.d3vle0.wifi.service.SessionServiceController
import com.d3vle0.wifi.util.RadioStateMonitor
import com.d3vle0.wifi.util.RadioStatusProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Module
@InstallIn(SingletonComponent::class)
object DatabaseAndDispatcherModule {

    @Provides
    @Singleton
    fun provideWifiDatabase(
        @ApplicationContext context: Context
    ): WifiDatabase {
        return Room.databaseBuilder(
            context,
            WifiDatabase::class.java,
            "wifi_offline.db"
        ).fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    @Provides
    fun provideChatMessageDao(database: WifiDatabase): ChatMessageDao = database.chatMessageDao()

    @Provides
    fun provideSharedFileDao(database: WifiDatabase): SharedFileDao = database.sharedFileDao()

    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryAndTransportModule {

    @Binds
    @Singleton
    abstract fun bindNearbyTransport(
        impl: NearbyConnectionsTransport
    ): NearbyTransport

    @Binds
    @Singleton
    abstract fun bindSessionServiceController(
        impl: AndroidSessionServiceController
    ): SessionServiceController

    @Binds
    @Singleton
    abstract fun bindRadioStatusProvider(
        impl: RadioStateMonitor
    ): RadioStatusProvider

    @Binds
    @Singleton
    abstract fun bindUserPreferencesRepository(
        impl: UserPreferencesRepositoryImpl
    ): UserPreferencesRepository

    @Binds
    @Singleton
    abstract fun bindSessionRepository(
        impl: SessionRepositoryImpl
    ): SessionRepository

    @Binds
    @Singleton
    abstract fun bindChatRepository(
        impl: ChatRepositoryImpl
    ): ChatRepository

    @Binds
    @Singleton
    abstract fun bindFileTransferRepository(
        impl: FileTransferRepositoryImpl
    ): FileTransferRepository
}
