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
import com.mysecret.intimatetracker.data.db.RecordSexTypeCrossRef
import com.mysecret.intimatetracker.data.db.SexTypeEntity
import com.mysecret.intimatetracker.data.db.Seeder
import com.mysecret.intimatetracker.data.db.TombstoneEntity
import com.mysecret.intimatetracker.data.sync.BackupArchive
import com.mysecret.intimatetracker.data.sync.RestoreResult
import com.mysecret.intimatetracker.data.sync.SyncManager
import com.mysecret.intimatetracker.data.sync.SyncResult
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

@RunWith(AndroidJUnit4::class)
class SyncFlowTest {

    private lateinit var appContext: Context

    /**
     * 测试专用 filesDir。同步 / 恢复会清理没有数据库行引用的媒体文件，不能拿真机上的
     * 真实照片目录来做实验；用 ContextWrapper 换一个临时根目录，数据库仍走真实路径。
     */
    private lateinit var testContext: Context
    private lateinit var filesRoot: File
    private lateinit var db: AppDatabase
    private lateinit var dav: FakeDav
    private lateinit var sync: SyncManager
    private val config = WebDavConfig("https://example.com/dav", "u", "p")
    private val dbName = "sync-local-test.db"

    @Before
    fun setUp() = runBlocking {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.deleteDatabase(dbName)
        filesRoot = File(appContext.cacheDir, "sync-media-test").apply {
            deleteRecursively()
            mkdirs()
        }
        testContext = object : ContextWrapper(appContext) {
            override fun getFilesDir(): File = filesRoot
        }
        db = Room.databaseBuilder(testContext, AppDatabase::class.java, dbName).build()
        Seeder.seed(db)
        dav = FakeDav()
        sync = SyncManager(testContext, db, object : WebDavClientFactory {
            override fun create(config: WebDavConfig): WebDavClient = dav
        })
    }

    @After
    fun tearDown() {
        db.close()
        appContext.deleteDatabase(dbName)
        filesRoot.deleteRecursively()
    }

    private fun record(id: String, updatedAt: Long) = RecordEntity(
        id = id,
        timestamp = updatedAt,
        createdAt = updatedAt,
        updatedAt = updatedAt,
    )

    /** 造一个远端库 → 打成备份包，返回 zip 文件。 */
    private suspend fun archiveWith(
        imagesDir: File,
        avatarsDir: File? = null,
        seed: suspend (AppDatabase) -> Unit,
    ): File {
        val remoteName = "sync-remote-${System.nanoTime()}.db"
        appContext.deleteDatabase(remoteName)
        val remote = Room.databaseBuilder(appContext, AppDatabase::class.java, remoteName).build()
        try {
            seed(remote)
            // Room 是懒打开的：seed 为空时也要读一次，确保库文件真的落盘再打包
            remote.recordDao().countActive()
        } finally {
            remote.close()
        }
        val archive = File(appContext.cacheDir, "test-archive-${System.nanoTime()}.zip")
        BackupArchive.pack(appContext.getDatabasePath(remoteName), imagesDir, "{}", archive, avatarsDir)
        appContext.deleteDatabase(remoteName)
        return archive
    }

    @Test
    fun first_sync_uploads_archive(): Unit = runBlocking {
        db.recordDao().upsert(record("r1", 1_000))

        val result = sync.sync(config)

        assertTrue(result is SyncResult.Success)
        // v2 布局：根目录 current.zip + 每日历史备份
        assertTrue(dav.files.keys.contains("IntimateTracker/current.zip"))
        assertTrue(dav.files.keys.any { it.startsWith("IntimateTracker/history/backup-") && it.endsWith(".zip") })
        assertTrue((db.settingsDao().get(SyncManager.KEY_ETAG) ?: "").isNotEmpty())
    }

    @Test
    fun second_sync_with_same_etag_is_no_change(): Unit = runBlocking {
        db.recordDao().upsert(record("r1", 1_000))
        sync.sync(config)

        assertEquals(SyncResult.NoChange, sync.sync(config))
    }

    @Test
    fun new_local_record_forces_upload_even_without_etag(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        db.recordDao().upsert(record("r1", now - 5_000))
        sync.sync(config)

        // 模拟坚果云：服务端不返回 ETag
        dav.etags.clear()
        assertEquals(SyncResult.NoChange, sync.sync(config))

        // 新增一条记录后必须重新上传
        db.recordDao().upsert(record("r2", now + 5_000))
        val result = sync.sync(config)

        assertTrue(result is SyncResult.Success)
    }

    @Test
    fun purged_dictionary_item_is_not_resurrected_by_remote_archive(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val type = SexTypeEntity(id = "st_tomb", name = "口交", createdAt = now - 10_000, updatedAt = now - 10_000)

        // 本地：类型 + 记录关联，然后彻底删除（物理删 + 墓碑）
        db.sexTypeDao().upsert(type)
        db.recordDao().upsert(record("r1", now - 9_000))
        db.recordDao().linkSexType(RecordSexTypeCrossRef("r1", "st_tomb"))
        db.sexTypeDao().hardDelete("st_tomb")
        db.tombstoneDao().put(TombstoneEntity("sex_type", "st_tomb", now))

        // 远端包：删除前的状态，仍含该类型与关联
        val archive = archiveWith(imagesDir = File(filesRoot, "images")) { remote ->
            remote.sexTypeDao().upsert(type)
            remote.recordDao().upsert(record("r1", now - 9_000))
            remote.recordDao().linkSexType(RecordSexTypeCrossRef("r1", "st_tomb"))
        }
        dav.dirs += "IntimateTracker"
        dav.files["IntimateTracker/backup-20260101-000000.zip"] = archive.readBytes()
        dav.etags["IntimateTracker/backup-20260101-000000.zip"] = "\"remote-etag\""

        sync.sync(config)

        assertNull("本地彻底删除的项不应被远端旧包带回来", db.sexTypeDao().byIdIncludingDeleted("st_tomb"))
        assertTrue(db.tombstoneDao().all().any { it.tableName == "sex_type" && it.rowId == "st_tomb" })
        archive.delete()
    }

    @Test
    fun remote_newer_record_wins_after_merge(): Unit = runBlocking {
        db.recordDao().upsert(record("r1", 1_000))

        val archive = archiveWith(imagesDir = File(filesRoot, "images")) { remote ->
            remote.recordDao().upsert(record("r1", 5_000))
        }
        dav.dirs += "IntimateTracker"
        dav.files["IntimateTracker/backup-20260101-000000.zip"] = archive.readBytes()
        dav.etags["IntimateTracker/backup-20260101-000000.zip"] = "\"remote-etag\""

        val result = sync.sync(config)

        assertTrue(result is SyncResult.Success)
        assertEquals(5_000L, db.recordDao().find("r1")?.updatedAt)
        archive.delete()
    }

    // ---------------------------------------------------------------------
    // 恢复旧备份时媒体文件与数据库行的对账（孤儿文件回归测试）
    // ---------------------------------------------------------------------

    @Test
    fun restore_does_not_resurrect_deleted_photo_file(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        db.recordDao().upsert(record("r1", now - 10_000))
        db.photoDao().insert(
            PhotoEntity(
                id = "p1",
                recordId = "r1",
                relPath = "images/2026-01/p1.jpg",
                createdAt = now - 9_000,
                updatedAt = now - 9_000,
            ),
        )
        // 本地删除：行软删、文件已删
        db.photoDao().softDelete("p1", now)
        assertFalse(File(filesRoot, "images/2026-01/p1.jpg").exists())

        val fixture = File(filesRoot, "fixture-old").apply { mkdirs() }
        val fixtureImages = File(fixture, "images/2026-01").apply { mkdirs() }
        File(fixtureImages, "p1.jpg").writeText("old-photo")
        val archive = archiveWith(imagesDir = File(fixture, "images")) { remote ->
            remote.recordDao().upsert(record("r1", now - 10_000))
            remote.photoDao().insert(
                PhotoEntity(
                    id = "p1",
                    recordId = "r1",
                    relPath = "images/2026-01/p1.jpg",
                    createdAt = now - 9_000,
                    updatedAt = now - 9_000,
                ),
            )
        }

        val result = sync.restoreFromArchive(archive)

        assertTrue(result is RestoreResult.Merged)
        assertFalse("旧备份不能把已删照片的文件复活", File(filesRoot, "images/2026-01/p1.jpg").exists())
        assertNotNull("本地软删行应保持删除态", db.photoDao().byId("p1")?.deletedAt)
        archive.delete()
    }

    @Test
    fun restore_imports_new_photo_and_avatar_files(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        db.recordDao().upsert(record("r1", now - 10_000))

        val fixture = File(filesRoot, "fixture-new").apply { mkdirs() }
        val fixtureImages = File(fixture, "images/2026-02").apply { mkdirs() }
        File(fixtureImages, "p2.jpg").writeText("new-photo")
        val fixtureAvatars = File(fixture, "avatars").apply { mkdirs() }
        File(fixtureAvatars, "a1.jpg").writeText("new-avatar")
        val archive = archiveWith(
            imagesDir = File(fixture, "images"),
            avatarsDir = fixtureAvatars,
        ) { remote ->
            remote.recordDao().upsert(record("r1", now - 10_000))
            remote.photoDao().insert(
                PhotoEntity(
                    id = "p2",
                    recordId = "r1",
                    relPath = "images/2026-02/p2.jpg",
                    createdAt = now - 9_000,
                    updatedAt = now - 9_000,
                ),
            )
            remote.partnerDao().upsert(
                PartnerEntity(
                    id = "pt1",
                    name = "测试伴侣",
                    avatarPath = "avatars/a1.jpg",
                    createdAt = now - 9_000,
                    updatedAt = now - 9_000,
                ),
            )
        }

        val result = sync.restoreFromArchive(archive)

        assertTrue(result is RestoreResult.Merged)
        assertNotNull("新的照片行要合并进来", db.photoDao().byId("p2"))
        assertEquals("new-photo", File(filesRoot, "images/2026-02/p2.jpg").readText())
        assertEquals("avatars/a1.jpg", db.partnerDao().findIncludingDeleted("pt1")?.avatarPath)
        assertEquals("new-avatar", File(filesRoot, "avatars/a1.jpg").readText())
        archive.delete()
    }

    @Test
    fun restore_heals_missing_photo_file_without_data_change(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        db.recordDao().upsert(record("r1", now - 10_000))
        db.photoDao().insert(
            PhotoEntity(
                id = "p3",
                recordId = "r1",
                relPath = "images/2026-03/p3.jpg",
                createdAt = now - 9_000,
                updatedAt = now - 9_000,
            ),
        )
        // 行还在、文件丢了（例如上次恢复中途被系统杀掉）
        assertFalse(File(filesRoot, "images/2026-03/p3.jpg").exists())

        val fixture = File(filesRoot, "fixture-heal").apply { mkdirs() }
        val fixtureImages = File(fixture, "images/2026-03").apply { mkdirs() }
        File(fixtureImages, "p3.jpg").writeText("healed")
        val archive = archiveWith(imagesDir = File(fixture, "images")) { remote ->
            remote.recordDao().upsert(record("r1", now - 10_000))
            remote.photoDao().insert(
                PhotoEntity(
                    id = "p3",
                    recordId = "r1",
                    relPath = "images/2026-03/p3.jpg",
                    createdAt = now - 9_000,
                    updatedAt = now - 9_000,
                ),
            )
        }

        val result = sync.restoreFromArchive(archive)

        assertTrue(result is RestoreResult.Merged)
        assertEquals("行没有变化，只补文件", 0, (result as RestoreResult.Merged).changed)
        assertEquals("healed", File(filesRoot, "images/2026-03/p3.jpg").readText())
        archive.delete()
    }

    @Test
    fun restore_cleans_orphan_media_files_but_keeps_fresh_imports(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val old = now - 86_400_000L
        db.recordDao().upsert(record("r1", now - 10_000))
        db.photoDao().insert(
            PhotoEntity(
                id = "keep",
                recordId = "r1",
                relPath = "images/2026-04/keep.jpg",
                createdAt = now - 9_000,
                updatedAt = now - 9_000,
            ),
        )
        val dir = File(filesRoot, "images/2026-04").apply { mkdirs() }
        val keep = File(dir, "keep.jpg").apply { writeText("keep"); setLastModified(old) }
        val orphan = File(dir, "orphan.jpg").apply { writeText("orphan"); setLastModified(old) }
        val recent = File(dir, "recent.jpg").apply { writeText("recent"); setLastModified(now - 60_000L) }
        val fresh = File(dir, "fresh.jpg").apply { writeText("fresh"); setLastModified(now + 60_000L) }

        val fixture = File(filesRoot, "fixture-empty").apply { mkdirs() }
        val archive = archiveWith(imagesDir = File(fixture, "images")) { /* 远端没有照片 */ }

        val result = sync.restoreFromArchive(archive)

        assertTrue(result is RestoreResult.Merged)
        assertTrue("被引用的文件要保留", keep.exists())
        assertFalse("没有行引用的旧文件要清掉", orphan.exists())
        assertTrue("10 分钟内新出现的文件留给下一轮，避免误删正在导入的照片", recent.exists())
        assertTrue("恢复期间新落盘的文件不能误删", fresh.exists())
        archive.delete()
    }

    @Test
    fun every_sync_sweeps_orphans_even_without_changes(): Unit = runBlocking {
        db.recordDao().upsert(record("r1", 1_000))
        sync.sync(config)
        assertEquals(SyncResult.NoChange, sync.sync(config))

        val dir = File(filesRoot, "images/2026-05").apply { mkdirs() }
        val orphan = File(dir, "orphan.jpg").apply {
            writeText("orphan")
            setLastModified(System.currentTimeMillis() - 86_400_000L)
        }

        assertEquals(SyncResult.NoChange, sync.sync(config))

        assertFalse("没有合并、直接 NoChange 的同步也要回收孤儿文件", orphan.exists())
    }

    @Test
    fun restore_does_not_resurrect_purged_partner_avatar(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(
            PartnerEntity(
                id = "pt2",
                name = "已彻底删除",
                avatarPath = "avatars/a2.jpg",
                createdAt = now - 20_000,
                updatedAt = now - 20_000,
            ),
        )
        db.partnerDao().hardDelete("pt2")
        db.tombstoneDao().put(TombstoneEntity("partner", "pt2", now))
        // 旧版本彻底删除伴侣时不会删头像文件，模拟磁盘上留下的旧头像
        val avatarsDir = File(filesRoot, "avatars").apply { mkdirs() }
        File(avatarsDir, "a2.jpg").apply { writeText("old-avatar"); setLastModified(now - 86_400_000L) }

        val fixture = File(filesRoot, "fixture-purged").apply { mkdirs() }
        val fixtureAvatars = File(fixture, "avatars").apply { mkdirs() }
        File(fixtureAvatars, "a2.jpg").writeText("old-avatar")
        val archive = archiveWith(
            imagesDir = File(fixture, "images"),
            avatarsDir = fixtureAvatars,
        ) { remote ->
            remote.partnerDao().upsert(
                PartnerEntity(
                    id = "pt2",
                    name = "已彻底删除",
                    avatarPath = "avatars/a2.jpg",
                    createdAt = now - 20_000,
                    updatedAt = now - 20_000,
                ),
            )
        }

        val result = sync.restoreFromArchive(archive)

        assertTrue(result is RestoreResult.Merged)
        assertNull("彻底删除的伴侣不能被旧备份带回来", db.partnerDao().findIncludingDeleted("pt2"))
        assertFalse("它的头像文件也不该留在磁盘上", File(avatarsDir, "a2.jpg").exists())
        archive.delete()
    }
}
