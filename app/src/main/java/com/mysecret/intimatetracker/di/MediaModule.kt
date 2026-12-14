package com.mysecret.intimatetracker.di

import android.content.Context
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.media.FilesDirMediaFileStore
import com.mysecret.intimatetracker.data.media.MediaFileStore
import com.mysecret.intimatetracker.data.media.MediaRowSource
import com.mysecret.intimatetracker.data.media.RoomMediaRowSource
import com.mysecret.intimatetracker.data.sync.BackupStateStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * 媒体清单 module 的生产装配。
 *
 * `BackupStateStore` 是 `MediaLedger` 与
 * `BackupManager` 共享的本地索引（`filesDir/backup/state.properties`）；
 * 所有写操作仍在 `BackupManager` 的互斥区内串行执行。
 */
@Module
@InstallIn(SingletonComponent::class)
object MediaModule {

    @Provides
    @Singleton
    fun provideBackupStateStore(@ApplicationContext context: Context): BackupStateStore =
        BackupStateStore(File(context.filesDir, "backup/state.properties"))

    @Provides
    fun provideMediaRowSource(db: AppDatabase): MediaRowSource = RoomMediaRowSource(db)

    @Provides
    fun provideMediaFileStore(@ApplicationContext context: Context): MediaFileStore =
        FilesDirMediaFileStore(context.filesDir)
}
