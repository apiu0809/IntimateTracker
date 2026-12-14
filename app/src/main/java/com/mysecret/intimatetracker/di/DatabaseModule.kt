package com.mysecret.intimatetracker.di

import android.content.Context
import androidx.room.ExperimentalRoomApi
import androidx.room.Room
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.DictionaryDao
import com.mysecret.intimatetracker.data.db.Migrations
import com.mysecret.intimatetracker.data.db.PartnerDao
import com.mysecret.intimatetracker.data.db.PhotoDao
import com.mysecret.intimatetracker.data.db.RecordDao
import com.mysecret.intimatetracker.data.db.SettingsDao
import com.mysecret.intimatetracker.data.db.StatsDao
import dagger.Module
import com.mysecret.intimatetracker.data.sync.OkHttpWebDavFactory
import com.mysecret.intimatetracker.data.sync.SyncScheduler
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.data.sync.WebDavClientFactory
import dagger.Binds
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    @OptIn(ExperimentalRoomApi::class)
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(*Migrations.ALL)
            // 默认字典项只在数据库文件首次创建时写入一次；升级/重启/恢复备份不再 seed。
            .addCallback(DefaultDictionaryCallback)
            // Room 2.8 默认把失效追踪表 room_table_modification_log 建成每条 SQLite 连接
            // 一份的 TEMP 表（TEMP 触发器也一样）。本项目用系统 SQLite 驱动 + WAL，框架的
            // SQLiteDatabase 会在线程间复用/切换底层连接：恢复流程走 openHelper.writableDatabase
            // 后，syncTriggers 里第一条 INSERT 可能落到没有该 TEMP 表的连接上，抛
            // no such table: room_table_modification_log。改成落盘的普通表，所有连接都能看到。
            .setInMemoryTrackingMode(false)
            .build()

    @Provides
    fun providePartnerDao(db: AppDatabase): PartnerDao = db.partnerDao()

    @Provides
    fun provideDictionaryDao(db: AppDatabase): DictionaryDao = db.dictionaryDao()

    @Provides
    fun provideRecordDao(db: AppDatabase): RecordDao = db.recordDao()

    @Provides
    fun provideSettingsDao(db: AppDatabase): SettingsDao = db.settingsDao()

    @Provides
    fun providePhotoDao(db: AppDatabase): PhotoDao = db.photoDao()

    @Provides
    fun provideStatsDao(db: AppDatabase): StatsDao = db.statsDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {
    @Binds
    abstract fun bindWebDavFactory(impl: OkHttpWebDavFactory): WebDavClientFactory

    @Binds
    abstract fun bindSyncTrigger(impl: SyncScheduler): SyncTrigger
}
