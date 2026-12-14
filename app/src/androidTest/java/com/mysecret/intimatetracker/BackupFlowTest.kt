package com.mysecret.intimatetracker

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.sync.BACKUP_SCHEMA_VERSION
import com.mysecret.intimatetracker.data.sync.BackupArchive
import com.mysecret.intimatetracker.data.sync.BackupCrypto
import com.mysecret.intimatetracker.data.sync.BackupManager
import com.mysecret.intimatetracker.data.sync.BackupResult
import com.mysecret.intimatetracker.data.sync.RestoreOutcome
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import com.mysecret.intimatetracker.data.sync.SnapshotManifest
import com.mysecret.intimatetracker.data.sync.WebDavClient
import com.mysecret.intimatetracker.data.sync.WebDavClientFactory
import com.mysecret.intimatetracker.data.sync.WebDavConfig
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * 单设备备份 / 恢复的端到端行为（v7：dictionary_item + record_dictionary_ref）：
 * - 备份只上传，不下载合并；照片按文件增量上传；
 * - 内容没变时零网络请求；
 * - 恢复是整包替换（包括设置与两张新字典表），不是 LWW 合并，恢复后不自动补默认项；
 * - 备份包不含 settings 行 / tombstone / 旧字典表；
 * - 旧 v6 备份在恢复时会跑 Room 迁移（6→7）后再整包替换；
 * - 加密包必须用正确口令；恢复后缺图能补齐，云端孤儿媒体能清理。
 */
@RunWith(AndroidJUnit4::class)
class BackupFlowTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    private lateinit var appContext: Context
    private lateinit var testContext: Context
    private lateinit var filesRoot: File
    private lateinit var cacheRoot: File
    private lateinit var db: AppDatabase
    private lateinit var dav: FakeDav
    private lateinit var manager: BackupManager
    private lateinit var secureStore: SecureStore

    private val config = WebDavConfig("https://example.com/dav", "u", "p")
    private val dbName = "backup-flow-test.db"
    private val photoRel = "images/2026-11/x.jpg"

    @Before
    fun setUp() = runBlocking {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.deleteDatabase(dbName)
        filesRoot = File(appContext.cacheDir, "backup-flow-files").apply {
            deleteRecursively()
            mkdirs()
        }
        cacheRoot = File(appContext.cacheDir, "backup-flow-cache").apply {
            deleteRecursively()
            mkdirs()
        }
        testContext = object : ContextWrapper(appContext) {
            override fun getFilesDir(): File = filesRoot
            override fun getCacheDir(): File = cacheRoot
        }
        db = openDb()
        dav = FakeDav()
        secureStore = SecureStore(testContext)
        secureStore.setBackupPassphrase("")
        manager = BackupManager(
            context = testContext,
            db = db,
            clientFactory = object : WebDavClientFactory {
                override fun create(config: WebDavConfig): WebDavClient = dav
            },
            snapshotBuilder = SnapshotBuilder(testContext, db),
            secureStore = secureStore,
        )
    }

    @After
    fun tearDown() {
        secureStore.setBackupPassphrase("")
        if (db.isOpen) db.close()
        appContext.deleteDatabase(dbName)
        runCatching { InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(V6_DB_NAME) }
        appContext.deleteDatabase(V6_DB_NAME)
        filesRoot.deleteRecursively()
        cacheRoot.deleteRecursively()
    }

    // ---------------------------------------------------------------------
    // 测试辅助
    // ---------------------------------------------------------------------

    /** 与生产 `DatabaseModule` 一致：文件库 + 首次建库写默认项的回调。 */
    private fun openDb(): AppDatabase =
        Room.databaseBuilder(testContext, AppDatabase::class.java, dbName)
            .addCallback(DefaultDictionaryCallback)
            .allowMainThreadQueries()
            .build()

    private suspend fun record(id: String, at: Long) {
        db.recordDao().upsert(
            RecordEntity(id = id, timestamp = at, createdAt = at, updatedAt = at),
        )
    }

    private suspend fun photo(recordId: String) {
        File(filesRoot, photoRel).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(32) { it.toByte() })
        }
        db.photoDao().insert(
            PhotoEntity(
                id = "photo-1",
                recordId = recordId,
                relPath = photoRel,
                createdAt = 1_000,
                updatedAt = 1_000,
            ),
        )
    }

    private suspend fun addDictionary(
        kind: DictionaryKind,
        name: String,
        note: String? = null,
        deletedAt: Long? = null,
    ): String {
        val now = 2_000L
        val id = UUID.randomUUID().toString()
        db.dictionaryDao().upsert(
            DictionaryEntity(
                kind = kind.key,
                id = id,
                name = name,
                nameKey = dictionaryNameKey(name),
                notes = note,
                sortOrder = db.dictionaryDao().maxSortOrder(kind.key) + 1,
                createdAt = now,
                updatedAt = now,
                deletedAt = deletedAt,
            ),
        )
        return id
    }

    private fun currentZip(): File {
        val bytes = dav.files["IntimateTracker/state/current.zip"]
            ?: error("current.zip 不存在")
        return File(cacheRoot, "current-${System.nanoTime()}.zip").apply { writeBytes(bytes) }
    }

    private suspend fun backup(): BackupResult = manager.backup(config)

    private fun checkpointAndCopy(source: File, target: File) {
        val sqlite = SQLiteDatabase.openDatabase(source.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            // helper 建的是 WAL 库：先把 -wal 内容落回主文件再复制，避免包里的库缺最新数据。
            sqlite.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } finally {
            sqlite.close()
        }
        source.copyTo(target, overwrite = true)
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun tableNames(): Set<String> =
        db.openHelper.writableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' " +
                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'",
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /** 精确快照：dictionary_item 的所有列，用来证明恢复是「整包替换」而非合并。 */
    private fun dictionarySnapshot(): List<List<String?>> {
        val rows = mutableListOf<List<String?>>()
        db.openHelper.writableDatabase.query(
            "SELECT kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at " +
                "FROM dictionary_item ORDER BY kind, sort_order, id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += listOf(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getInt(5).toString(),
                    cursor.getLong(6).toString(),
                    cursor.getLong(7).toString(),
                    if (cursor.isNull(8)) null else cursor.getLong(8).toString(),
                )
            }
        }
        return rows
    }

    private fun linkSnapshot(recordId: String): List<List<String?>> {
        val rows = mutableListOf<List<String?>>()
        db.openHelper.writableDatabase.query(
            "SELECT record_id, kind, item_id, label FROM record_dictionary_ref WHERE record_id = ? ORDER BY kind, item_id",
            arrayOf(recordId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3))
            }
        }
        return rows
    }

    private fun recordSnapshot(): List<List<String?>> {
        val rows = mutableListOf<List<String?>>()
        db.openHelper.writableDatabase.query(
            "SELECT id, timestamp, deleted_at FROM record ORDER BY id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += listOf(
                    cursor.getString(0),
                    cursor.getLong(1).toString(),
                    if (cursor.isNull(2)) null else cursor.getLong(2).toString(),
                )
            }
        }
        return rows
    }

    private fun foreignKeyParents(table: String): List<String> =
        db.openHelper.writableDatabase.query("PRAGMA foreign_key_list(\"$table\")").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("table"))) }
        }

    private fun countRowsIn(sqlite: SQLiteDatabase, table: String): Int =
        sqlite.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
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

    // ---------------------------------------------------------------------
    // 备份
    // ---------------------------------------------------------------------

    @Test
    fun backup_uploads_state_and_photos_separately() = runBlocking {
        record("r1", 1_000)
        photo("r1")

        val result = backup()
        assertTrue("备份成功: $result", result is BackupResult.Success)
        assertEquals(1, (result as BackupResult.Success).mediaUploaded)
        assertTrue(dav.files.containsKey("IntimateTracker/state/current.zip"))
        assertTrue(dav.files.containsKey("IntimateTracker/media/2026-11/x.jpg"))

        val zip = currentZip()
        val inspection = BackupArchive.inspect(zip)
        assertNotNull(inspection)
        assertEquals("状态包不应再内嵌照片", 0, inspection!!.photoEntries)
        assertEquals(1, inspection.manifest.photos)
    }

    @Test
    fun second_backup_without_changes_makes_no_requests() = runBlocking {
        record("r1", 1_000)
        assertTrue(backup() is BackupResult.Success)
        val putsAfterFirst = dav.putCount

        assertEquals(BackupResult.UpToDate, backup())
        assertEquals("内容没变不应该再发 PUT", putsAfterFirst, dav.putCount)
    }

    @Test
    fun settings_change_forces_a_new_backup() = runBlocking {
        record("r1", 1_000)
        assertTrue(backup() is BackupResult.Success)
        db.settingsDao().put(SettingEntity("theme.mode", "DARK"))

        val result = backup()
        assertTrue("只改设置也要备份: $result", result is BackupResult.Success)
    }

    /**
     * 快照内容本身：包含 v7 新表与数据；不含 settings 行、tombstone 与旧字典表。
     */
    @Test
    fun backup_snapshot_contains_new_dictionary_tables_and_no_tombstone_or_settings() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        db.partnerDao().upsert(PartnerEntity(id = "p1", name = "伴侣", createdAt = 1_000, updatedAt = 1_000))
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r1", partnerId = "p1", label = "伴侣"))

        val sexType = db.dictionaryDao().allActive(DictionaryKind.SEX_TYPE.key).first { it.name == "口交" }
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.SEX_TYPE.key, sexType.id, "口交"),
        )
        val customId = addDictionary(DictionaryKind.LOCATION, "我的地点", "自建")
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.LOCATION.key, customId, "我的地点"),
        )
        db.settingsDao().put(SettingEntity("theme.mode", "DARK"))
        db.settingsDao().put(SettingEntity("sync.last_result", "ok"))

        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()
        val extracted = File(cacheRoot, "snapshot-inspect.db")
        val inspection = BackupArchive.inspect(zip, extracted)
        assertNotNull("备份包应能通过校验并解出数据库", inspection)
        assertEquals("settings.properties 只带用户偏好", mapOf("theme.mode" to "DARK"), inspection!!.settings)
        assertEquals(1, inspection.manifest.records)
        assertEquals(1, inspection.manifest.photos)
        assertEquals("状态包不带照片条目", 0, inspection.photoEntries)

        val sqlite = SQLiteDatabase.openDatabase(extracted.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val tables = sqlite.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            assertTrue(
                "快照应包含 v7 新表：$tables",
                tables.containsAll(setOf("dictionary_item", "record_dictionary_ref", "record_partner_cross_ref")),
            )
            legacyTables.forEach { table ->
                assertFalse("快照不应包含旧表/墓碑表：$table", tables.contains(table))
            }
            assertEquals("快照里 settings 行必须清空（设置走白名单文件）", 0, countRowsIn(sqlite, "settings"))
            assertEquals("默认 38 项 + 1 自建", 39, countRowsIn(sqlite, "dictionary_item"))
            assertEquals(2, countRowsIn(sqlite, "record_dictionary_ref"))
            assertEquals(1, countRowsIn(sqlite, "partner"))
            assertEquals(1, countRowsIn(sqlite, "record"))
            assertEquals(1, countRowsIn(sqlite, "photo"))

            sqlite.rawQuery("SELECT name_key FROM dictionary_item WHERE id = ?", arrayOf(customId)).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("快照里 name_key 已写好", "我的地点", cursor.getString(0))
            }
            sqlite.rawQuery("SELECT label FROM record_dictionary_ref WHERE kind = 'location'", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("我的地点", cursor.getString(0))
            }
            sqlite.rawQuery("PRAGMA user_version", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("快照数据库是 v7", 7, cursor.getInt(0))
            }
        } finally {
            sqlite.close()
        }
    }

    // ---------------------------------------------------------------------
    // 恢复（整包替换）
    // ---------------------------------------------------------------------

    @Test
    fun restore_replaces_records_settings_dictionary_and_links() = runBlocking {
        record("r1", 1_000)
        db.settingsDao().put(SettingEntity("theme.mode", "DARK"))
        val sexType = db.dictionaryDao().allActive(DictionaryKind.SEX_TYPE.key).first { it.name == "口交" }
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.SEX_TYPE.key, sexType.id, "口交"),
        )
        val customId = addDictionary(DictionaryKind.LOCATION, "我的地点", "自建")
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.LOCATION.key, customId, "我的地点"),
        )
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()
        val dictionaryBefore = dictionarySnapshot()
        val linksBefore = linkSnapshot("r1")

        // 备份之后本地又改了：删 r1、加 r2、换主题，并彻底删除一个默认项和一个自建项、再加一个新项。
        db.recordDao().softDelete("r1", 2_000)
        record("r2", 3_000)
        db.settingsDao().put(SettingEntity("theme.mode", "LIGHT"))
        db.dictionaryDao().hardDelete(DictionaryKind.SEX_TYPE.key, sexType.id)
        db.dictionaryDao().hardDelete(DictionaryKind.LOCATION.key, customId)
        addDictionary(DictionaryKind.LOCATION, "备份后新增", null)

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue("恢复结果: $outcome", outcome is RestoreOutcome.Replaced)
        val replaced = outcome as RestoreOutcome.Replaced
        assertEquals(1, replaced.records)
        assertNotNull(replaced.safetySnapshot)

        val r1 = db.recordDao().findIncludingDeleted("r1")
        assertNotNull(r1)
        assertNull("替换恢复必须把软删的行恢复成有效行", r1!!.deletedAt)
        assertNull("备份之后新增的记录应被清掉", db.recordDao().findIncludingDeleted("r2"))
        assertEquals("设置必须随备份恢复", "DARK", db.settingsDao().get("theme.mode"))

        // v7：两张字典表参与整包替换，恢复到备份时的精确状态（不自动补默认项、不保留备份后改动）。
        assertEquals("dictionary_item 应精确恢复成备份时状态", dictionaryBefore, dictionarySnapshot())
        assertEquals("record_dictionary_ref 应精确恢复（含 label 快照）", linksBefore, linkSnapshot("r1"))
        assertEquals("默认 38 + 自建 1 = 39 行，不额外补种", 39, db.dictionaryDao().all().size)
        assertEquals("我的地点", db.dictionaryDao().byId(DictionaryKind.LOCATION.key, customId)?.name)
        assertNotNull("备份时在用的默认项恢复", db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, sexType.id))
        assertNull(
            "备份后新增项被清掉",
            db.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("备份后新增")),
        )
    }

    @Test
    fun restore_replaces_dictionary_state_without_reseeding_deleted_defaults() = runBlocking {
        // 默认项已由首次建库回调写入（38 项）。
        val locations = db.dictionaryDao().allActive(DictionaryKind.LOCATION.key)
        assertEquals(16, locations.size)
        val bed = locations.first { it.name == "卧室" }
        val living = locations.first { it.name == "客厅" }
        val balcony = locations.first { it.name == "阳台" }
        val now = 2_000L

        // 备份前：改名一个默认项、软删一个、彻底删一个、加一个自建项。
        db.dictionaryDao().upsert(bed.copy(name = "主卧", nameKey = dictionaryNameKey("主卧"), updatedAt = now))
        db.dictionaryDao().softDelete(DictionaryKind.LOCATION.key, living.id, now)
        db.dictionaryDao().hardDelete(DictionaryKind.LOCATION.key, balcony.id)
        val customId = addDictionary(DictionaryKind.LOCATION, "我的地点", "自建")

        // 记录引用了「已彻底删除的阳台」（只剩 label 快照）与自建地点。
        record("r1", 1_000)
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.LOCATION.key, balcony.id, "阳台"),
        )
        db.recordDao().linkDictionary(
            RecordDictionaryRef("r1", DictionaryKind.LOCATION.key, customId, "我的地点"),
        )
        val dictionaryBefore = dictionarySnapshot()
        val linksBefore = linkSnapshot("r1")
        val recordsBefore = recordSnapshot()

        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()

        // 备份之后本地又改：复活客厅、彻底删主卧、加新字典项、加新记录。
        assertEquals(1, db.dictionaryDao().restore(DictionaryKind.LOCATION.key, living.id, 99, now))
        db.dictionaryDao().hardDelete(DictionaryKind.LOCATION.key, bed.id)
        addDictionary(DictionaryKind.LOCATION, "备份后新增", null)
        record("r2", 5_000)

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue("恢复结果: $outcome", outcome is RestoreOutcome.Replaced)

        // 精确等于备份时：不是合并，也没有任何自动 seed / 复活。
        assertEquals("字典状态必须与备份时完全一致", dictionaryBefore, dictionarySnapshot())
        assertEquals("关联与 label 快照必须与备份时一致", linksBefore, linkSnapshot("r1"))
        assertEquals("记录表整包替换", recordsBefore, recordSnapshot())

        assertEquals(
            "恢复后表内 38 行（38 默认 - 1 彻底删 + 1 自建），不会自动补种",
            38,
            db.dictionaryDao().all().size,
        )
        assertEquals("主卧恢复为在用", "主卧", db.dictionaryDao().byId(DictionaryKind.LOCATION.key, bed.id)?.name)
        assertNotNull(
            "客厅恢复为软删状态，不会被复活",
            db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.LOCATION.key, living.id)?.deletedAt,
        )
        assertNull(
            "阳台（备份前已彻底删除）不会因恢复/补种复活",
            db.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("阳台")),
        )
        assertNotNull("自建地点随备份恢复", db.dictionaryDao().byId(DictionaryKind.LOCATION.key, customId))
        assertNull(
            "备份后新增项被替换掉",
            db.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("备份后新增")),
        )
        assertNull("备份后新增记录被替换掉", db.recordDao().findIncludingDeleted("r2"))

        val linkedNames = db.recordDao().dictionaryLinkNames("r1").mapNotNull { it.name }.sorted()
        assertEquals("已删字典项的历史关联仍显示 label 快照", listOf("我的地点", "阳台"), linkedNames)
        assertTrue(
            "历史关联仍指向旧 id",
            db.recordDao().dictionaryIds("r1", DictionaryKind.LOCATION.key)
                .containsAll(listOf(balcony.id, customId)),
        )
    }

    @Test
    fun encrypted_backup_requires_the_right_passphrase() = runBlocking {
        record("r1", 1_000)
        secureStore.setBackupPassphrase("123456")
        db.settingsDao().put(SettingEntity(BackupManager.KEY_BACKUP_ENCRYPT, "true"))

        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()
        assertTrue(BackupCrypto.isEncrypted(zip))

        assertEquals(
            RestoreOutcome.WrongPassphrase,
            manager.restoreFromLocalFile(zip, "654321"),
        )
        assertTrue(
            "本机保存的口令应当能直接恢复",
            manager.restoreFromLocalFile(zip) is RestoreOutcome.Replaced,
        )
        assertEquals(
            "恢复加密备份后本机也要保持加密，否则补图和下次备份会退回明文",
            "true",
            db.settingsDao().get(BackupManager.KEY_BACKUP_ENCRYPT),
        )
    }

    @Test
    fun restore_reports_missing_photos_and_fill_downloads_them() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()

        File(filesRoot, photoRel).delete()

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue(outcome is RestoreOutcome.Replaced)
        assertEquals(1, (outcome as RestoreOutcome.Replaced).missingMedia)

        val fill = manager.fillMissingMedia(config)
        assertEquals(1, fill.filled)
        assertTrue(File(filesRoot, photoRel).isFile)
    }

    @Test
    fun sweep_deletes_only_media_not_referenced_by_any_snapshot() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        assertTrue(backup() is BackupResult.Success)

        val orphan = "IntimateTracker/media/2026-11/orphan.jpg"
        dav.files[orphan] = ByteArray(8)

        val outcome = manager.sweepRemoteMedia(config)
        assertEquals("只删孤儿", 1, outcome.deleted)
        assertTrue(dav.files.containsKey("IntimateTracker/media/2026-11/x.jpg"))
        assertFalse(dav.files.containsKey(orphan))
    }

    // ---------------------------------------------------------------------
    // 旧 v6 备份经迁移恢复
    // ---------------------------------------------------------------------

    /**
     * 旧 v6 包（旧四表 / 四关联 / tombstone / 旧列）恢复时必须先经 Room 迁移到 v7 再整表替换：
     * 数据原样搬进新表、旧表与墓碑消失、恢复后不补 38 个默认项。
     */
    @Test
    fun restore_migrates_v6_backup_into_v7_tables_without_reseeding_defaults() = runBlocking {
        // 1) 用 v6 schema 造一份旧备份。
        helper.createDatabase(V6_DB_NAME, 6).use { v6 ->
            v6.execSQL(
                "INSERT INTO sex_type (id, name, emoji, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('st_old', '旧类型', '❤️', '旧备注', 1, 1, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO position (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('pos_old', '旧姿势', '旧姿势备注', 1, 2, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO toy (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('toy_old', '旧玩具', NULL, 1, 3, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO location (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('loc_old', '旧地点', NULL, 1, 4, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO partner (id, name, gender, relationship_type, avatar_path, notes, is_archived, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('p_old', '旧伴侣', 'FEMALE', 'LOVER', NULL, NULL, 0, 1, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO record (id, timestamp, icon, duration_minutes, satisfaction, initiator, protection_used, " +
                    "my_orgasm_count, partner_orgasm_count, is_solo, notes, created_at, updated_at, deleted_at) " +
                    "VALUES ('r_old', 1000, NULL, NULL, NULL, NULL, NULL, 1, 0, 0, NULL, 1000, 1000, NULL)",
            )
            v6.execSQL(
                "INSERT INTO photo (id, record_id, rel_path, width, height, size_bytes, created_at, updated_at, deleted_at) " +
                    "VALUES ('ph_old', 'r_old', 'images/2026/01/old.jpg', NULL, NULL, NULL, 1000, 1000, NULL)",
            )
            v6.execSQL("INSERT INTO record_partner_cross_ref (record_id, partner_id, label) VALUES ('r_old', 'p_old', '旧伴侣')")
            v6.execSQL("INSERT INTO record_sex_type_cross_ref (record_id, sex_type_id, label) VALUES ('r_old', 'st_old', '旧类型')")
            v6.execSQL("INSERT INTO record_position_cross_ref (record_id, position_id, label) VALUES ('r_old', 'pos_old', '旧姿势')")
            v6.execSQL("INSERT INTO record_toy_cross_ref (record_id, toy_id, label) VALUES ('r_old', 'toy_old', '旧玩具')")
            v6.execSQL("INSERT INTO record_location_cross_ref (record_id, location_id, label) VALUES ('r_old', 'loc_old', '旧地点')")
            v6.execSQL("INSERT INTO tombstone (table_name, row_id, deleted_at) VALUES ('sex_type', 'st_legacy', 1200)")
        }
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val sourcePath = targetContext.getDatabasePath(V6_DB_NAME)
        assertTrue("v6 源库应已创建：$sourcePath", sourcePath.isFile)
        val v6File = File(cacheRoot, "v6-source.db")
        checkpointAndCopy(sourcePath, v6File)
        runCatching { targetContext.deleteDatabase(V6_DB_NAME) }
        assertTrue("复制出的 v6 库应非空", v6File.length() > 0)

        val manifest = SnapshotManifest(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            appVersion = "1.14.0",
            createdAt = 1_000,
            records = 1,
            photos = 1,
            mediaFiles = 1,
            dbBytes = v6File.length(),
            dbSha256 = sha256(v6File),
            encrypted = false,
        )
        val zip = File(cacheRoot, "v6-backup.zip")
        BackupArchive.pack(
            dbFile = v6File,
            manifest = manifest,
            settings = mapOf("theme.mode" to "DARK"),
            target = zip,
        )

        // 2) 当前 v7 库有 38 个默认项 + 本地新数据；恢复后应被旧包整包替换。
        assertEquals("当前库默认项由回调写入", 38, db.dictionaryDao().all().size)
        addDictionary(DictionaryKind.LOCATION, "本地项", null)
        record("r_local", 9_000)
        db.settingsDao().put(SettingEntity("theme.mode", "LIGHT"))

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue("旧 v6 备份应能迁移到 v7 并恢复：$outcome", outcome is RestoreOutcome.Replaced)
        val replaced = outcome as RestoreOutcome.Replaced
        assertEquals(1, replaced.records)
        assertEquals(1, replaced.photos)
        assertEquals("旧包照片文件不存在，应报告缺图", 1, replaced.missingMedia)

        // 3) 新表数据来自 v6 迁移，而不是默认项 seed。
        val dict = db.dictionaryDao().all()
        assertEquals("迁移后只有旧库 4 个字典项，不能补 38 个默认项", 4, dict.size)
        assertEquals(
            mapOf("location" to "旧地点", "position" to "旧姿势", "sex_type" to "旧类型", "toy" to "旧玩具"),
            dict.associate { it.kind to it.name },
        )
        assertEquals(
            "旧 id 原样保留（不是重新生成的默认项）",
            setOf("loc_old", "pos_old", "st_old", "toy_old"),
            dict.map { it.id }.toSet(),
        )
        assertEquals(
            "name_key 在恢复迁移时按应用规则重算",
            setOf("旧地点", "旧姿势", "旧类型", "旧玩具"),
            dict.map { it.nameKey }.toSet(),
        )
        dict.forEach { assertNull("旧库四项都没有软删", it.deletedAt) }

        val linkRows = db.recordDao().dictionaryLinkRows("r_old")
        assertEquals(4, linkRows.size)
        assertEquals(
            setOf(
                Triple(DictionaryKind.LOCATION.key, "loc_old", "旧地点"),
                Triple(DictionaryKind.POSITION.key, "pos_old", "旧姿势"),
                Triple(DictionaryKind.SEX_TYPE.key, "st_old", "旧类型"),
                Triple(DictionaryKind.TOY.key, "toy_old", "旧玩具"),
            ),
            linkRows.map { Triple(it.kind, it.itemId, it.label) }.toSet(),
        )
        assertEquals(listOf("toy_old"), db.recordDao().dictionaryIds("r_old", DictionaryKind.TOY.key))

        // 旧记录 / 伴侣 / 照片 / 设置保留；本地数据被替换掉。
        assertNotNull("恢复的旧记录存在", db.recordDao().find("r_old"))
        assertNotNull("恢复的伴侣存在", db.partnerDao().findIncludingDeleted("p_old"))
        assertEquals("旧伴侣关联保留", 1, db.recordDao().partnerLinkCount("p_old"))
        assertEquals("旧伴侣", db.recordDao().partnerLinkNames("r_old").single().name)
        assertEquals("恢复的照片行存在", listOf("ph_old"), db.photoDao().byRecord("r_old").map { it.id })
        assertEquals("设置随旧包恢复", "DARK", db.settingsDao().get("theme.mode"))
        assertNull("本地记录被整包替换", db.recordDao().findIncludingDeleted("r_local"))
        assertNull(
            "本地自建字典项被整包替换",
            db.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("本地项")),
        )
        assertNull(
            "默认项不会在恢复后补种",
            db.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("卧室")),
        )
        assertEquals("本地默认项被旧包 4 项替换，且未补种", 4, db.dictionaryDao().all().size)

        // 4) 旧 schema 的表/墓碑不会出现在当前库；当前库仍是 v7。
        val tables = tableNames()
        assertTrue(tables.containsAll(setOf("dictionary_item", "record_dictionary_ref")))
        legacyTables.forEach { table ->
            assertFalse("恢复后主库不应出现旧表/墓碑：$table", tables.contains(table))
        }
        db.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("恢复后当前库仍是 v7", 7, cursor.getInt(0))
        }
        assertNotEquals("未恢复的设置值不应来自旧库", "LIGHT", db.settingsDao().get("theme.mode"))
    }

    // ---------------------------------------------------------------------
    // 整包替换顺序
    // ---------------------------------------------------------------------

    /**
     * `BackupManager.DELETE_ORDER / INSERT_ORDER` 必须恰好覆盖当前所有业务表（settings 除外），
     * 且满足外键顺序：插入先父后子，删除先子后父。v7 换表后这条测试防止顺序表漏改。
     */
    @Test
    fun table_replace_orders_cover_v7_tables_and_respect_foreign_keys() {
        val tables = businessTables().toSet()
        assertEquals(
            "替换的表 = 所有业务表 - settings（settings 走白名单单独恢复）",
            tables - "settings",
            BackupManager.DELETE_ORDER.toSet(),
        )
        assertEquals(
            "删/插顺序必须覆盖同一批表",
            BackupManager.DELETE_ORDER.toSet(),
            BackupManager.INSERT_ORDER.toSet(),
        )
        assertEquals("DELETE_ORDER 不应有重复项", BackupManager.DELETE_ORDER.size, BackupManager.DELETE_ORDER.distinct().size)
        assertEquals("INSERT_ORDER 不应有重复项", BackupManager.INSERT_ORDER.size, BackupManager.INSERT_ORDER.distinct().size)
        (BackupManager.DELETE_ORDER + BackupManager.INSERT_ORDER).forEach { table ->
            assertFalse("备份顺序不应引用旧表/墓碑：$table", table in legacyTables)
        }

        tables.forEach { table ->
            foreignKeyParents(table).forEach { parent ->
                val insertChild = BackupManager.INSERT_ORDER.indexOf(table)
                val insertParent = BackupManager.INSERT_ORDER.indexOf(parent)
                val deleteChild = BackupManager.DELETE_ORDER.indexOf(table)
                val deleteParent = BackupManager.DELETE_ORDER.indexOf(parent)
                assertTrue("$table 应在父表 $parent 之后插入", insertParent in 0 until insertChild)
                assertTrue("$table 应在父表 $parent 之前删除", deleteChild in 0 until deleteParent)
            }
        }
    }

    private companion object {
        const val V6_DB_NAME = "backup-v6-source.db"

        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
    }
}
