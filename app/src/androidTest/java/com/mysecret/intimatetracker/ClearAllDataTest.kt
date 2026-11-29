package com.mysecret.intimatetracker

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.db.Seeder
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.repo.ClearOutcome
import com.mysecret.intimatetracker.data.repo.ExportManager
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 「清空所有数据」的回归测试。
 *
 * 背景：v1.15.2 用 `Room.clearAllTables()` 时，Room 2.8 的 `performClear` 会先往失效追踪表
 * 插记录，而那张表默认是「每个连接各一份」的 TEMP 表；系统 SQLite 驱动下可能落到没有该表的
 * 连接上，真机上抛 `no such table: room_table_modification_log`，清空直接崩。
 * 现在改成自己删表，这里锁住三件事：能清干净、能重复清、不抛异常。
 */
@RunWith(AndroidJUnit4::class)
class ClearAllDataTest {

    private lateinit var appContext: Context
    private lateinit var testContext: Context
    private lateinit var db: AppDatabase
    private lateinit var manager: ExportManager

    private val dbName = "clear-all-test.db"

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.deleteDatabase(dbName)
        val filesRoot = File(appContext.cacheDir, "clear-all-files").apply {
            deleteRecursively()
            mkdirs()
        }
        val cacheRoot = File(appContext.cacheDir, "clear-all-cache").apply {
            deleteRecursively()
            mkdirs()
        }
        testContext = object : ContextWrapper(appContext) {
            override fun getFilesDir(): File = filesRoot
            override fun getCacheDir(): File = cacheRoot
        }
        db = Room.databaseBuilder(testContext, AppDatabase::class.java, dbName).build()
        manager = ExportManager(
            context = testContext,
            db = db,
            snapshotBuilder = SnapshotBuilder(testContext, db),
            secureStore = SecureStore(testContext),
        )
    }

    @After
    fun tearDown() {
        db.close()
        appContext.deleteDatabase(dbName)
    }

    @Test
    fun clear_wipes_every_table_and_can_run_twice() = runBlocking {
        val now = System.currentTimeMillis()
        Seeder.seed(db)
        db.partnerDao().upsert(PartnerEntity(id = "p1", name = "伴侣", createdAt = now, updatedAt = now))
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now))
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r1", partnerId = "p1", label = "伴侣"))
        db.photoDao().insert(
            PhotoEntity(id = "ph1", recordId = "r1", relPath = "images/2026-11/a.jpg", createdAt = now),
        )
        db.settingsDao().put(SettingEntity("theme.mode", "dark"))
        assertTrue(db.sexTypeDao().count() > 0)
        assertEquals(1, db.recordDao().countActive())

        assertEquals(ClearOutcome.Cleared, manager.clearAll())

        // 动态列所有业务表逐个断言，以后加实体漏删会在这里失败。
        val tables = businessTables()
        assertTrue("业务表不应该为空", tables.isNotEmpty())
        tables.forEach { table ->
            assertEquals("表 $table 没清干净", 0, countRows(table))
        }
        assertEquals(0, db.settingsDao().all().size)

        // 旧实现第一次就抛 no such table；这里必须能重复执行。
        assertEquals(ClearOutcome.Cleared, manager.clearAll())
    }

    private fun businessTables(): List<String> =
        db.openHelper.writableDatabase.query(
            """
            SELECT name FROM sqlite_master
            WHERE type = 'table'
              AND name NOT LIKE 'sqlite_%'
              AND name NOT LIKE 'room_%'
              AND name != 'android_metadata'
            """.trimIndent(),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun countRows(table: String): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM \"$table\"").use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
}
