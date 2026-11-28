package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BackupArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupArchiveTest {

    @Test
    fun `pack keeps db photos and avatars, unpackDb and extract restore them`() {
        val root = Files.createTempDirectory("backup-test").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val images = File(root, "images/2026/10").apply { mkdirs() }
        File(images, "a.jpg").writeText("photo-a")
        val avatars = File(root, "avatars").apply { mkdirs() }
        File(avatars, "p1.jpg").writeText("avatar-p1")

        val zip = File(root, "backup.zip")
        BackupArchive.pack(db, File(root, "images"), """{"schemaVersion":1}""", zip, avatars)
        assertTrue(zip.length() > 0)

        val out = File(root, "out").apply { mkdirs() }
        val dbOut = File(out, "restored.db")
        val imagesOut = File(out, "images")
        val avatarsOut = File(out, "avatars")

        assertTrue(BackupArchive.unpackDb(zip, dbOut))
        assertEquals("sqlite-bytes", dbOut.readText())

        val written = BackupArchive.extract(
            zip,
            mapOf(
                "photos/2026/10/a.jpg" to File(imagesOut, "2026/10/a.jpg"),
                "avatars/p1.jpg" to File(avatarsOut, "p1.jpg"),
            ),
        )
        assertEquals(2, written)
        assertEquals("photo-a", File(imagesOut, "2026/10/a.jpg").readText())
        assertEquals("avatar-p1", File(avatarsOut, "p1.jpg").readText())

        root.deleteRecursively()
    }

    @Test
    fun `unpackDb returns false for a zip without the app database`() {
        val root = Files.createTempDirectory("backup-no-db").toFile()
        val zip = File(root, "other.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            out.write("{}".toByteArray())
            out.closeEntry()
        }

        val dbOut = File(root, "out.db")
        assertFalse(BackupArchive.unpackDb(zip, dbOut))
        assertFalse("没有数据库时不应该留下半成品文件", dbOut.exists())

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
        BackupArchive.pack(db, images, "{}", zip)

        val out = File(root, "out").apply { mkdirs() }
        val a = File(out, "a.jpg").apply { writeText("photo-a") } // 同大小：视为已恢复，跳过
        val b = File(out, "b.jpg").apply { writeText("x") } // 大小不同：覆盖
        val written = BackupArchive.extract(zip, mapOf("photos/a.jpg" to a, "photos/b.jpg" to b))
        assertEquals(1, written)
        assertEquals("photo-a", a.readText())
        assertEquals("photo-bb", b.readText())

        // 不存在的条目直接跳过，不创建空文件。
        val missing = File(out, "missing.jpg")
        assertEquals(0, BackupArchive.extract(zip, mapOf("photos/missing.jpg" to missing)))
        assertFalse(missing.exists())

        root.deleteRecursively()
    }

    @Test
    fun `containsDb accepts a real backup and rejects everything else`() {
        val root = Files.createTempDirectory("backup-check").toFile()
        val db = File(root, "tracker.db").apply { writeText("sqlite-bytes") }
        val images = File(root, "images").apply { mkdirs() }
        val zip = File(root, "backup.zip")
        BackupArchive.pack(db, images, """{"schemaVersion":1}""", zip, null)

        assertTrue("正常备份包应当被识别", BackupArchive.containsDb(zip))

        // 有 zip 结构但没有 tracker.db：多半是别的 zip，不能当成备份。
        val otherZip = File(root, "other.zip")
        java.util.zip.ZipOutputStream(otherZip.outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("readme.txt"))
            out.write("hi".toByteArray())
            out.closeEntry()
        }
        assertEquals(false, BackupArchive.containsDb(otherZip))

        // 根本不是 zip（比如用户选了一张照片）。
        val notZip = File(root, "photo.jpg").apply { writeText("\u0000\u0001not-a-zip") }
        assertEquals(false, BackupArchive.containsDb(notZip))

        // 空文件。
        val empty = File(root, "empty.zip").apply { createNewFile() }
        assertEquals(false, BackupArchive.containsDb(empty))

        root.deleteRecursively()
    }
}
