package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BackupMedia
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupMediaTest {

    private lateinit var root: File
    private lateinit var images: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("backup-media").toFile()
        images = File(root, "images/2026-11").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(name: String, mtime: Long): File =
        File(images, name).apply {
            writeText(name)
            setLastModified(mtime)
        }

    @Test
    fun `sweep deletes unreferenced old files and keeps referenced ones`() {
        val old = System.currentTimeMillis() - 86_400_000L
        val keep = file("keep.jpg", old)
        val orphan = file("orphan.jpg", old)

        val removed = BackupMedia.sweep(File(root, "images"), setOf("2026-11/keep.jpg"), old + 1)

        assertEquals(1, removed)
        assertTrue("被引用的文件必须保留", keep.exists())
        assertFalse("没有行引用的旧文件要删掉", orphan.exists())
    }

    @Test
    fun `sweep keeps files newer than the cutoff`() {
        val now = System.currentTimeMillis()
        val fresh = file("fresh.jpg", now + 60_000L) // 恢复期间正在导入、行还没插入

        val removed = BackupMedia.sweep(File(root, "images"), emptySet(), now)

        assertEquals(0, removed)
        assertTrue("新落盘的文件交给下一轮，不能误删", fresh.exists())
    }

    @Test
    fun `sweep normalizes nested paths and ignores missing dir`() {
        val nestedDir = File(images, "deep/er").apply { mkdirs() }
        val old = System.currentTimeMillis() - 86_400_000L
        val nested = File(nestedDir, "n.jpg").apply {
            writeText("n")
            setLastModified(old)
        }

        assertEquals(1, BackupMedia.sweep(File(root, "images"), setOf("2026-11/other.jpg"), old + 1))
        assertFalse(nested.exists())
        assertEquals(0, BackupMedia.sweep(File(root, "missing"), emptySet(), old + 1))
    }
}
