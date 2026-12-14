package com.mysecret.intimatetracker.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/** 当前全新安装基线；不再保留旧版本迁移链。 */
const val APP_DB_VERSION = 8

@Database(
    entities = [
        PartnerEntity::class,
        DictionaryEntity::class,
        RecordEntity::class,
        PhotoEntity::class,
        SettingEntity::class,
        RecordPartnerCrossRef::class,
        RecordDictionaryRef::class,
    ],
    version = APP_DB_VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun partnerDao(): PartnerDao
    abstract fun dictionaryDao(): DictionaryDao
    abstract fun recordDao(): RecordDao
    abstract fun settingsDao(): SettingsDao
    abstract fun photoDao(): PhotoDao
    abstract fun statsDao(): StatsDao

    companion object {
        const val NAME = "tracker.db"
    }
}
