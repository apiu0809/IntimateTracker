package com.mysecret.intimatetracker.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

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
    version = 7,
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
