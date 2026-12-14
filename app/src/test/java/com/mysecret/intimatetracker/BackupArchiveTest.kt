package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BACKUP_SCHEMA_VERSION
import com.mysecret.intimatetracker.data.sync.BackupArchive
import com.mysecret.intimatetracker.data.sync.SettingsBackup
import com.mysecret.intimatetracker.data.sync.SnapshotManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class BackupArchiveTest {

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(file.readBytes())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun manifest(db: File) = SnapshotManifest(
        schemaVersion = BACKUP_SCHEMA_VERSION,
        appVersion = "test",
        createdAt = 1_700_000_000_000L,
        records = 2,
        photos = 1,
        mediaFiles = 1,
        dbBytes = db.length(),
        dbSha256 = sha256(db),
        encrypted = false,
    )

    @Test
    fun `pack keeps db settings avatars and photos, inspect verifies them`() {
        val root = Files.createTempDirectory("backup-test").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val images = File(root, "images/2026-10").apply { mkdirs() }
        File(images, "a.jpg").writeText("photo-a")
        val avatars = File(root, "avatars").apply { mkdirs() }
        File(avatars, "p1.jpg").writeText("avatar-p1")
        val settings = mapOf("theme.mode" to "DARK", "sync.etag" to "should-not-be-written")

        val zip = File(root, "backup.zip")
        BackupArchive.pack(
            dbFile = db,
            manifest = manifest(db),
            settings = settings,
            target = zip,
            avatarsDir = avatars,
            photoFiles = mapOf("2026-10/a.jpg" to File(images, "a.jpg")),
        )
        assertTrue(zip.length() > 0)

        val out = File(root, "restored.db")
        val inspection = BackupArchive.inspect(zip, out)
        assertNotNull(inspection)
        assertEquals("sqlite-bytes", out.readText())
        assertEquals(sha256(db), inspection!!.dbSha256)
        assertEquals(1, inspection.photoEntries)
        assertEquals("DARK", inspection.settings["theme.mode"])
        assertFalse("设备状态不能从备份文件恢复", "sync.etag" in inspection.settings)

        val imagesOut = File(root, "out-images")
        val avatarsOut = File(root, "out-avatars")
        val written = BackupArchive.extract(
            zip,
            mapOf(
                "photos/2026-10/a.jpg" to File(imagesOut, "2026-10/a.jpg"),
                "avatars/p1.jpg" to File(avatarsOut, "p1.jpg"),
            ),
        )
        assertEquals(2, written)
        assertEquals("photo-a", File(imagesOut, "2026-10/a.jpg").readText())
        assertEquals("avatar-p1", File(avatarsOut, "p1.jpg").readText())

        root.deleteRecursively()
    }

    @Test
    fun `inspect rejects a zip whose db hash does not match the manifest`() {
        val root = Files.createTempDirectory("backup-bad-hash").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val zip = File(root, "backup.zip")
        BackupArchive.pack(
            dbFile = db,
            manifest = manifest(db).copy(dbSha256 = "0".repeat(64)),
            settings = emptyMap(),
            target = zip,
        )

        assertNull(BackupArchive.inspect(zip, File(root, "out.db")))
        root.deleteRecursively()
    }

    @Test
    fun `inspect rejects a zip without manifest`() {
        val root = Files.createTempDirectory("backup-no-manifest").toFile()
        val zip = File(root, "other.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("tracker.db"))
            out.write("sqlite-bytes".toByteArray())
            out.closeEntry()
        }

        assertFalse(BackupArchive.containsDb(zip).not())
        assertNull(BackupArchive.inspect(zip, File(root, "out.db")))
        assertFalse("校验失败时不能留下半成品数据库", File(root, "out.db").exists())
        root.deleteRecursively()
    }

    @Test
    fun `extract only writes requested entries and skips same size files`() {
        val root = Files.createTempDirectory("backup-extract").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val images = File(root, "images").apply { mkdirs() }
        File(images, "a.jpg").writeText("photo-a")
        File(images, "b.jpg").writeText("photo-bb")
        val zip = File(root, "backup.zip")
        BackupArchive.pack(
            dbFile = db,
            manifest = manifest(db),
            settings = emptyMap(),
            target = zip,
            photoFiles = mapOf(
                "a.jpg" to File(images, "a.jpg"),
                "b.jpg" to File(images, "b.jpg"),
            ),
        )

        val out = File(root, "out").apply { mkdirs() }
        val a = File(out, "a.jpg").apply { writeText("photo-a") } // 同大小：视为已恢复，跳过
        val b = File(out, "b.jpg").apply { writeText("x") } // 大小不同：覆盖
        val written = BackupArchive.extract(zip, mapOf("photos/a.jpg" to a, "photos/b.jpg" to b))
        assertEquals(1, written)
        assertEquals("photo-a", a.readText())
        assertEquals("photo-bb", b.readText())

        val missing = File(out, "missing.jpg")
        assertEquals(0, BackupArchive.extract(zip, mapOf("photos/missing.jpg" to missing)))
        assertFalse(missing.exists())

        root.deleteRecursively()
    }

    @Test
    fun `pack writes only explicitly provided photo files`() {
        val root = Files.createTempDirectory("backup-pack-photos").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val images = File(root, "images/2026-11").apply { mkdirs() }
        File(images, "live.jpg").writeText("live-photo")
        File(images, "orphan.jpg").writeText("orphan-photo")
        val zip = File(root, "backup.zip")

        BackupArchive.pack(
            dbFile = db,
            manifest = manifest(db),
            settings = emptyMap(),
            target = zip,
            photoFiles = mapOf(
                "2026-11/live.jpg" to File(images, "live.jpg"),
                "2026-11/missing.jpg" to File(images, "missing.jpg"),
            ),
        )

        val inspection = BackupArchive.inspect(zip)
        assertNotNull(inspection)
        assertEquals("只打包给出的、真实存在的照片", 1, inspection!!.photoEntries)

        val out = File(root, "out")
        assertEquals(
            "孤儿 / 未给出的照片不会被写进包",
            0,
            BackupArchive.extract(
                zip,
                mapOf(
                    "photos/2026-11/orphan.jpg" to File(out, "orphan.jpg"),
                    "photos/2026-11/missing.jpg" to File(out, "missing.jpg"),
                ),
            ),
        )
        assertEquals(
            1,
            BackupArchive.extract(zip, mapOf("photos/2026-11/live.jpg" to File(out, "live.jpg"))),
        )
        assertEquals("live-photo", File(out, "live.jpg").readText())

        root.deleteRecursively()
    }

    @Test
    fun `containsDb accepts a real backup and rejects everything else`() {
        val root = Files.createTempDirectory("backup-check").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val zip = File(root, "backup.zip")
        BackupArchive.pack(
            dbFile = db,
            manifest = manifest(db),
            settings = emptyMap(),
            target = zip,
        )

        assertTrue("正常备份包应当被识别", BackupArchive.containsDb(zip))

        val otherZip = File(root, "other.zip")
        java.util.zip.ZipOutputStream(otherZip.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("readme.txt"))
            out.write("hi".toByteArray())
            out.closeEntry()
        }
        assertFalse(BackupArchive.containsDb(otherZip))

        val notZip = File(root, "photo.jpg").apply { writeText("\u0000\u0001not-a-zip") }
        assertFalse(BackupArchive.containsDb(notZip))

        val empty = File(root, "empty.zip").apply { createNewFile() }
        assertFalse(BackupArchive.containsDb(empty))

        root.deleteRecursively()
    }

    @Test
    fun `settings whitelist survives a properties round trip`() {
        val properties = SettingsBackup.toProperties(
            mapOf(
                "theme.mode" to "DARK",
                "form.field.notes.visible" to "false",
                "sync.etag" to "abc",
                "webdav.password" to "secret",
            ),
        )
        val restored = SettingsBackup.fromProperties(properties)
        assertEquals("DARK", restored["theme.mode"])
        assertEquals("false", restored["form.field.notes.visible"])
        assertFalse(restored.containsKey("sync.etag"))
        assertFalse(restored.containsKey("webdav.password"))
    }
}
