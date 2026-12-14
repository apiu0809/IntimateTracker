package com.mysecret.intimatetracker

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.APP_DB_VERSION
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.media.FilesDirMediaFileStore
import com.mysecret.intimatetracker.data.media.MediaLedger
import com.mysecret.intimatetracker.data.media.RoomMediaRowSource
import com.mysecret.intimatetracker.data.sync.BACKUP_SCHEMA_VERSION
import com.mysecret.intimatetracker.data.sync.BackupArchive
import com.mysecret.intimatetracker.data.sync.BackupCrypto
import com.mysecret.intimatetracker.data.sync.BackupManager
import com.mysecret.intimatetracker.data.sync.BackupResult
import com.mysecret.intimatetracker.data.sync.BackupStateStore
import com.mysecret.intimatetracker.data.sync.RestoreOutcome
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import com.mysecret.intimatetracker.data.sync.SnapshotManifest
import com.mysecret.intimatetracker.data.sync.SyncException
import com.mysecret.intimatetracker.data.sync.WebDavClient
import com.mysecret.intimatetracker.data.sync.WebDavClientFactory
import com.mysecret.intimatetracker.data.sync.WebDavConfig
import com.mysecret.intimatetracker.domain.LocalTime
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * 单设备备份 / 恢复的端到端行为（当前基线：dictionary_item + record_dictionary_ref）：
 * - 备份只上传，不下载合并；照片按文件增量上传；
 * - 内容没变时零上传（只做状态目录探测）；
 * - 恢复是整包替换（包括设置与两张新字典表），不是 LWW 合并，恢复后不自动补默认项；
 * - 备份包不含 settings 行 / tombstone / 旧字典表；
 * - 恢复只接受当前基线；旧版本备份不再迁移、不再读取；
 * - 加密包必须用正确口令；恢复后缺图能补齐，云端孤儿媒体能清理。
 */
@RunWith(AndroidJUnit4::class)
class BackupFlowTest {

    private lateinit var appContext: Context
    private lateinit var testContext: Context
    private lateinit var filesRoot: File
    private lateinit var cacheRoot: File
    private lateinit var db: AppDatabase
    private lateinit var dav: FakeDav
    private lateinit var manager: BackupManager
    private lateinit var secureStore: SecureStore
    private lateinit var stateStore: BackupStateStore
    private lateinit var mediaLedger: MediaLedger
    private lateinit var snapshotBuilder: SnapshotBuilder
    private lateinit var time: LocalTime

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
        stateStore = BackupStateStore(File(filesRoot, "backup/state.properties"))
        mediaLedger = MediaLedger(
            rows = RoomMediaRowSource(db),
            files = FilesDirMediaFileStore(filesRoot),
            stateStore = stateStore,
        )
        time = LocalTime.system()
        manager = managerAt(time)
    }

    /** 用指定时钟 / 共享状态与媒体清单组装一套 BackupManager，供固定时间用例使用。 */
    private fun managerAt(clock: LocalTime): BackupManager {
        snapshotBuilder = SnapshotBuilder(
            context = testContext,
            db = db,
            mediaLedger = mediaLedger,
            time = clock,
        )
        manager = BackupManager(
            context = testContext,
            db = db,
            clientFactory = object : WebDavClientFactory {
                override fun create(config: WebDavConfig): WebDavClient = dav
            },
            snapshotBuilder = snapshotBuilder,
            secureStore = secureStore,
            mediaLedger = mediaLedger,
            stateStore = stateStore,
            time = clock,
        )
        return manager
    }

    @After
    fun tearDown() {
        secureStore.setBackupPassphrase("")
        if (db.isOpen) db.close()
        appContext.deleteDatabase(dbName)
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

    /** 往本机写一张指定路径的照片并插入 photo 行。 */
    private suspend fun addPhoto(recordId: String, id: String, relPath: String, size: Int = 32) {
        File(filesRoot, relPath).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(size) { it.toByte() })
        }
        db.photoDao().insert(
            PhotoEntity(
                id = id,
                recordId = recordId,
                relPath = relPath,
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
    fun backup_with_photos_and_no_changes_is_up_to_date() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        addPhoto("r1", "photo-2", "images/2026-11/y.jpg", size = 40)
        assertTrue(backup() is BackupResult.Success)
        val putsAfterFirst = dav.putCount

        assertEquals("有照片且内容未变也应零上传", BackupResult.UpToDate, backup())
        assertEquals(putsAfterFirst, dav.putCount)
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
     * 快照内容本身：包含当前基线表与数据；不含 settings 行、tombstone 与旧字典表。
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
                "快照应包含当前基线表：$tables",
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
                assertEquals("快照数据库是当前基线", APP_DB_VERSION, cursor.getInt(0))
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

        // 当前基线：两张字典表参与整包替换，恢复到备份时的精确状态（不自动补默认项、不保留备份后改动）。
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
    fun restore_rejects_backup_from_old_database_baseline() = runBlocking {
        record("r1", 1_000)
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()

        // 把备份里的库改成旧基线（v7）：manifest 格式仍合法，但数据库版本不再是当前基线。
        val oldDb = File(cacheRoot, "old-baseline.db")
        val inspection = BackupArchive.inspect(zip, oldDb)!!
        SQLiteDatabase.openDatabase(oldDb.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
            sqlite.execSQL("PRAGMA user_version = 7")
        }
        val oldZip = File(cacheRoot, "old-baseline.zip")
        BackupArchive.pack(
            dbFile = oldDb,
            manifest = inspection.manifest.copy(
                schemaVersion = BACKUP_SCHEMA_VERSION,
                dbBytes = oldDb.length(),
                dbSha256 = sha256(oldDb),
            ),
            settings = inspection.settings,
            target = oldZip,
        )

        assertEquals(RestoreOutcome.TooOld(7), manager.restoreFromLocalFile(oldZip))
        assertNotNull("旧基线备份被拒绝后本机记录仍在", db.recordDao().find("r1"))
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

    @Test
    fun sweep_aborts_when_any_snapshot_is_unreadable() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        assertTrue(backup() is BackupResult.Success)
        val orphan = "IntimateTracker/media/2026-11/orphan.jpg"
        dav.files[orphan] = ByteArray(8)
        // 历史目录里的快照读不出来（损坏）：清理必须整体中止，不能删任何文件。
        dav.files["IntimateTracker/state/history/backup-20261128.zip"] = ByteArray(16) { 1 }

        val error = runCatching { manager.sweepRemoteMedia(config) }.exceptionOrNull()

        assertTrue("损坏快照应中止清理: $error", error is SyncException)
        assertTrue("孤儿不能被删", dav.files.containsKey(orphan))
        assertTrue("在册媒体也不能被删", dav.files.containsKey("IntimateTracker/media/2026-11/x.jpg"))
    }

    @Test
    fun sweep_aborts_when_no_remote_snapshots_exist() = runBlocking {
        val orphan = "IntimateTracker/media/2026-11/orphan.jpg"
        dav.files[orphan] = ByteArray(8)

        val error = runCatching { manager.sweepRemoteMedia(config) }.exceptionOrNull()

        assertTrue(error is SyncException)
        assertEquals("E_NOT_FOUND", (error as SyncException).code)
        assertTrue(dav.files.containsKey(orphan))
    }

    @Test
    fun sweep_aborts_when_encrypted_snapshot_has_no_passphrase() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        secureStore.setBackupPassphrase("123456")
        db.settingsDao().put(SettingEntity(BackupManager.KEY_BACKUP_ENCRYPT, "true"))
        assertTrue(backup() is BackupResult.Success)
        val orphan = "IntimateTracker/media/2026-11/orphan.jpg"
        dav.files[orphan] = ByteArray(8)
        // 本机口令丢失：加密快照读不出，清理必须中止。
        secureStore.setBackupPassphrase("")

        val error = runCatching { manager.sweepRemoteMedia(config) }.exceptionOrNull()

        assertTrue("缺口令应中止清理: $error", error is SyncException)
        assertEquals("E_PASS", (error as SyncException).code)
        assertTrue(dav.files.containsKey(orphan))
    }

    @Test
    fun sweep_keeps_photos_referenced_only_by_old_snapshots() = runBlocking {
        val zone = ZoneId.of("Asia/Shanghai")
        val fixed = LocalTime(zone, Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), zone))
        manager = managerAt(fixed)
        record("r1", 1_000)
        photo("r1")
        assertTrue(backup() is BackupResult.Success) // 当天历史快照引用 x.jpg
        val orphan = "IntimateTracker/media/2026-11/orphan.jpg"
        dav.files[orphan] = ByteArray(8)

        // 备份后删除照片再备份：current.zip 不再引用 x.jpg，但旧历史快照仍引用。
        db.photoDao().softDelete("photo-1", 3_000)
        File(filesRoot, photoRel).delete()
        assertTrue(backup() is BackupResult.Success)

        val outcome = manager.sweepRemoteMedia(config)

        assertTrue("旧快照仍引用的照片必须保留", dav.files.containsKey("IntimateTracker/media/2026-11/x.jpg"))
        assertFalse("孤儿应被删除", dav.files.containsKey(orphan))
        assertEquals(1, outcome.deleted)
    }

    @Test
    fun backup_repairs_media_when_local_upload_index_is_lost() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        assertTrue(backup() is BackupResult.Success)
        val indexBefore = stateStore.load().media
        assertTrue("首次备份应记录已上传索引", "2026-11/x.jpg" in indexBefore)

        // 模拟索引丢失：状态包哈希与远端都还在，只把 media 索引清空。
        stateStore.save(stateStore.load().copy(media = emptyMap()))

        val result = backup()

        assertTrue("索引丢失时应补传照片而不是 UpToDate: $result", result is BackupResult.Success)
        assertEquals(1, (result as BackupResult.Success).mediaUploaded)
        assertEquals(32L, stateStore.load().media["2026-11/x.jpg"])
    }

    @Test
    fun fill_partial_missing_reports_failed_and_retries() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        addPhoto("r1", "photo-2", "images/2026-11/y.jpg", size = 40)
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()

        File(filesRoot, photoRel).delete()
        File(filesRoot, "images/2026-11/y.jpg").delete()
        dav.files.remove("IntimateTracker/media/2026-11/y.jpg")

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue(outcome is RestoreOutcome.Replaced)
        assertEquals(2, (outcome as RestoreOutcome.Replaced).missingMedia)

        val fill = manager.fillMissingMedia(config)
        assertEquals(1, fill.filled)
        assertEquals(1, fill.failed)
        assertEquals(1, fill.missing)
        assertTrue(File(filesRoot, photoRel).isFile)
        assertFalse(File(filesRoot, "images/2026-11/y.jpg").exists())

        // 远端恢复 y 后再补：只剩 y，补齐后无失败。
        dav.files["IntimateTracker/media/2026-11/y.jpg"] = ByteArray(40) { it.toByte() }
        val retry = manager.fillMissingMedia(config)
        assertEquals(1, retry.filled)
        assertEquals(0, retry.failed)
        assertEquals(0, retry.missing)
        assertTrue(File(filesRoot, "images/2026-11/y.jpg").isFile)
    }

    @Test
    fun fill_missing_media_decrypts_encrypted_remote_files() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        secureStore.setBackupPassphrase("123456")
        db.settingsDao().put(SettingEntity(BackupManager.KEY_BACKUP_ENCRYPT, "true"))
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()
        File(filesRoot, photoRel).delete()

        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue(outcome is RestoreOutcome.Replaced)
        assertEquals(1, (outcome as RestoreOutcome.Replaced).missingMedia)

        val fill = manager.fillMissingMedia(config)
        assertEquals(1, fill.filled)
        assertEquals(0, fill.failed)
        assertEquals(0, fill.missing)
        assertEquals(32, File(filesRoot, photoRel).readBytes().size)
    }

    @Test
    fun fill_does_not_mark_unbacked_photos_as_uploaded() = runBlocking {
        record("r1", 1_000)
        photo("r1") // 已备份的 x.jpg
        assertTrue(backup() is BackupResult.Success)
        addPhoto("r1", "photo-2", "images/2026-11/y.jpg", size = 40) // 新照片，还没备份

        // 没有缺图时点「补齐照片」：不能把新照片 B 误标成已上传。
        val fill = manager.fillMissingMedia(config)
        assertEquals(0, fill.filled)
        assertEquals(0, fill.failed)
        assertFalse("补齐不应把未上传的 B 记入索引", "2026-11/y.jpg" in stateStore.load().media)

        val result = backup()
        assertTrue("备份应上传尚未上传的 B: $result", result is BackupResult.Success)
        assertEquals(1, (result as BackupResult.Success).mediaUploaded)
        assertTrue(dav.files.containsKey("IntimateTracker/media/2026-11/y.jpg"))
    }

    @Test
    fun export_contains_only_live_local_photos_and_can_restore_them() = runBlocking {
        record("r1", 1_000)
        photo("r1")
        // 孤儿文件、已删照片残留、路径越界的行都不应该进入导出包 / 清单。
        File(filesRoot, "images/2026-11/orphan.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(8))
        }
        addPhoto("r1", "photo-deleted", "images/2026-11/deleted.jpg", size = 8)
        db.photoDao().softDelete("photo-deleted", 2_000)
        db.photoDao().insert(
            PhotoEntity(
                id = "photo-evil",
                recordId = "r1",
                relPath = "images/../evil.jpg",
                createdAt = 1_000,
                updatedAt = 1_000,
            ),
        )

        val built = snapshotBuilder.build(includePhotos = true)
        val exportZip = File(cacheRoot, "export.zip")
        try {
            built.zip.copyTo(exportZip, overwrite = true)
        } finally {
            built.zip.delete()
        }
        try {
            java.util.zip.ZipFile(exportZip).use { zipFile ->
                val names = zipFile.entries().asSequence().map { it.name }.toList()
                assertTrue("在册且本地存在的照片应进包: $names", "photos/2026-11/x.jpg" in names)
                assertFalse("孤儿文件不进包", "photos/2026-11/orphan.jpg" in names)
                assertFalse("已删照片不进包", "photos/2026-11/deleted.jpg" in names)
                assertFalse("非法路径不进包", "photos/../evil.jpg" in names)
                assertFalse("任何照片都不应写到 photos/ 之外", names.any { it.contains("..") })
            }
            val inspection = BackupArchive.inspect(exportZip)
            assertNotNull(inspection)
            assertEquals("只打包在册且本地存在的照片", 1, inspection!!.photoEntries)
            assertEquals("manifest.photos 只算校验通过的在册行", 1, inspection.manifest.photos)

            // 删除本地照片后从导出包恢复：文件直接从 photos/ 解出，缺图 0。
            File(filesRoot, photoRel).delete()
            val outcome = manager.restoreFromLocalFile(exportZip)
            assertTrue("恢复结果: $outcome", outcome is RestoreOutcome.Replaced)
            assertEquals(0, (outcome as RestoreOutcome.Replaced).missingMedia)
            assertEquals(
                "恢复结果的照片数按校验后的在册行算（非法 / 已删行不计）",
                1,
                outcome.photos,
            )
            assertTrue(File(filesRoot, photoRel).isFile)
        } finally {
            exportZip.delete()
        }
    }

    @Test
    fun backup_and_restore_safety_snapshot_use_injected_local_time() = runBlocking {
        val zone = ZoneId.of("Asia/Shanghai")
        val instant = Instant.parse("2026-11-29T16:30:00Z") // 本地 2026-11-30 00:30
        val fixed = LocalTime(zone, Clock.fixed(instant, zone))
        manager = managerAt(fixed)
        record("r1", 1_000)
        photo("r1")

        assertTrue(backup() is BackupResult.Success)

        assertTrue(
            "历史快照名按本地日期：2026-11-30",
            dav.files.containsKey("IntimateTracker/state/history/backup-20261130.zip"),
        )
        assertEquals(instant.toEpochMilli(), stateStore.load().lastBackupAt)
        assertEquals(
            instant.toEpochMilli(),
            db.settingsDao().get(BackupManager.KEY_LAST_SYNC)?.toLongOrNull(),
        )

        val zip = currentZip()
        val outcome = manager.restoreFromLocalFile(zip)
        assertTrue(outcome is RestoreOutcome.Replaced)
        assertEquals(
            "恢复前快照名按本地时间：2026-11-30 00:30:00",
            "pre-restore-20261130-003000.zip",
            (outcome as RestoreOutcome.Replaced).safetySnapshot,
        )
        assertEquals(
            "本地文件恢复：保留本机可用媒体索引",
            mapOf("2026-11/x.jpg" to 32L),
            stateStore.load().media,
        )
        assertEquals("", stateStore.load().remoteKey)
    }

    // ---------------------------------------------------------------------
    // 整包替换顺序
    // ---------------------------------------------------------------------

    /**
     * `BackupManager.DELETE_ORDER / INSERT_ORDER` 必须恰好覆盖当前所有业务表（settings 除外），
     * 且满足外键顺序：插入先父后子，删除先子后父。
     */
    @Test
    fun table_replace_orders_cover_current_tables_and_respect_foreign_keys() {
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
        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
    }
}
