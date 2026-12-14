package com.mysecret.intimatetracker

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.repo.ClearOutcome
import com.mysecret.intimatetracker.data.repo.ExportManager
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 「清空所有数据」的回归测试（v7 字典/关联表 + 默认项）。
 *
 * 背景：v1.15.2 用 `Room.clearAllTables()` 时，Room 2.8 的 `performClear` 会先往失效追踪表
 * 插记录，而那张表默认是「每个连接各一份」的 TEMP 表；系统 SQLite 驱动下可能落到没有该表的
 * 连接上，真机上抛 `no such table: room_table_modification_log`，清空直接崩。
 * 现在改成自己删表，这里锁住：
 * - 能清干净（含 v7 新增的 `dictionary_item` / `record_dictionary_ref`）、能重复清、不抛异常；
 * - 默认项只在首次建库由 `DefaultDictionaryCallback` 写入：清空后默认项也没有了，
 *   重新打开同一库不会再补种。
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
        db = openDb()
        manager = ExportManager(
            context = testContext,
            db = db,
            snapshotBuilder = SnapshotBuilder(testContext, db),
            secureStore = SecureStore(testContext),
        )
    }

    @After
    fun tearDown() {
        if (this::db.isInitialized && db.isOpen) db.close()
        appContext.deleteDatabase(dbName)
    }

    /** 与生产 `DatabaseModule` 一致：文件库 + `DefaultDictionaryCallback`（仅 onCreate 触发）。 */
    private fun openDb(): AppDatabase =
        Room.databaseBuilder(testContext, AppDatabase::class.java, dbName)
            .addCallback(DefaultDictionaryCallback)
            .allowMainThreadQueries()
            .build()

    private suspend fun seedBusinessData() {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(PartnerEntity(id = "p1", name = "伴侣", createdAt = now, updatedAt = now))
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now))
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r1", partnerId = "p1", label = "伴侣"))

        // v7：字典项来自 onCreate 写入的默认项，关联写进合并后的 record_dictionary_ref。
        val sexType = db.dictionaryDao().allActive(DictionaryKind.SEX_TYPE.key).first()
        val location = db.dictionaryDao().allActive(DictionaryKind.LOCATION.key).first()
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.SEX_TYPE.key, sexType.id, sexType.name),
        )
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.LOCATION.key, location.id, location.name),
        )

        db.photoDao().insert(
            PhotoEntity(id = "ph1", recordId = "r1", relPath = "images/2026-11/a.jpg", createdAt = now),
        )
        db.settingsDao().put(SettingEntity("theme.mode", "dark"))
    }

    @Test
    fun clear_wipes_every_business_table_including_v7_dictionary_tables_and_can_run_twice() = runBlocking {
        assertEquals("默认项应由首次建库回调写入", 38, db.dictionaryDao().all().size)
        seedBusinessData()
        assertEquals(1, db.recordDao().countActive())
        assertEquals(2, db.recordDao().dictionaryLinkRows("r1").size)
        assertEquals(1, db.recordDao().partnerLinkCount("p1"))

        assertEquals(ClearOutcome.Cleared, manager.clearAll())

        // 动态列所有业务表逐个断言，以后加实体漏删会在这里失败。
        val tables = businessTables()
        assertTrue("业务表不应该为空", tables.isNotEmpty())
        assertTrue(
            "v7 新表必须参与清空：$tables",
            tables.containsAll(setOf("dictionary_item", "record_dictionary_ref")),
        )
        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
        legacyTables.forEach { assertFalse("v7 不应存在旧表/墓碑表：$it", tables.contains(it)) }
        tables.forEach { table ->
            assertEquals("表 $table 没清干净", 0, countRows(table))
        }
        assertEquals(0, db.settingsDao().all().size)
        assertTrue("默认项也属于字典表数据，清空后不能残留", db.dictionaryDao().all().isEmpty())
        assertEquals(0, db.recordDao().countActive())
        assertTrue(db.recordDao().dictionaryLinkRows("r1").isEmpty())
        assertTrue(db.recordDao().partnerLinkRows("r1").isEmpty())

        // 旧实现第一次就抛 no such table；这里必须能重复执行。
        assertEquals(ClearOutcome.Cleared, manager.clearAll())
        tables.forEach { table ->
            assertEquals("重复清空后表 $table 仍应为空", 0, countRows(table))
        }
    }

    @Test
    fun cleared_database_stays_empty_and_does_not_reseed_defaults_after_reopen() = runBlocking {
        seedBusinessData()
        assertEquals("清空前默认项存在，测试才有意义", 38, db.dictionaryDao().all().size)

        assertEquals(ClearOutcome.Cleared, manager.clearAll())
        assertTrue(db.dictionaryDao().all().isEmpty())
        db.close()

        // 模拟「清空后重启」：同一个数据库文件 + 同一个 onCreate 回调重新打开。
        db = openDb()

        val tables = businessTables()
        tables.forEach { table ->
            assertEquals("重启后表 $table 仍应为空", 0, countRows(table))
        }
        assertTrue("清空后重启不应补默认项", db.dictionaryDao().all().isEmpty())
        DictionaryKind.entries.forEach { kind ->
            assertEquals("${kind.key} 不应被自动补种", 0, db.dictionaryDao().countActive(kind.key))
        }
        assertEquals(0, db.recordDao().countActive())
        assertEquals(0, db.partnerDao().countActive())
        assertTrue(db.settingsDao().all().isEmpty())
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
