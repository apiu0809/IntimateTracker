package com.mysecret.intimatetracker

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.Seeder
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.sync.BackupArchive
import com.mysecret.intimatetracker.data.sync.BackupCrypto
import com.mysecret.intimatetracker.data.sync.BackupManager
import com.mysecret.intimatetracker.data.sync.BackupResult
import com.mysecret.intimatetracker.data.sync.RestoreOutcome
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import com.mysecret.intimatetracker.data.sync.WebDavClient
import com.mysecret.intimatetracker.data.sync.WebDavClientFactory
import com.mysecret.intimatetracker.data.sync.WebDavConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 单设备备份 / 恢复的端到端行为：
 * - 备份只上传，不下载合并；照片按文件增量上传；
 * - 内容没变时零网络请求；
 * - 恢复是整包替换（包括设置），不是 LWW 合并；
 * - 加密包必须用正确口令；
 * - 恢复后缺图能补齐，云端孤儿媒体能清理。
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
        db = Room.databaseBuilder(testContext, AppDatabase::class.java, dbName).build()
        Seeder.seed(db)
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
        db.close()
        appContext.deleteDatabase(dbName)
        filesRoot.deleteRecursively()
        cacheRoot.deleteRecursively()
    }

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

    private fun currentZip(): File {
        val bytes = dav.files["IntimateTracker/state/current.zip"]
            ?: error("current.zip 不存在")
        return File(cacheRoot, "current-${System.nanoTime()}.zip").apply { writeBytes(bytes) }
    }

    private suspend fun backup(): BackupResult = manager.backup(config)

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

    @Test
    fun restore_replaces_records_and_settings() = runBlocking {
        record("r1", 1_000)
        db.settingsDao().put(SettingEntity("theme.mode", "DARK"))
        assertTrue(backup() is BackupResult.Success)
        val zip = currentZip()

        // 备份之后本地又改了：删 r1、加 r2、换主题。
        db.recordDao().softDelete("r1", 2_000)
        record("r2", 3_000)
        db.settingsDao().put(SettingEntity("theme.mode", "LIGHT"))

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
}
