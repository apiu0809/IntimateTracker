package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.media.FilesDirMediaFileStore
import com.mysecret.intimatetracker.data.media.MediaLedger
import com.mysecret.intimatetracker.data.media.MediaRowSource
import com.mysecret.intimatetracker.data.media.SnapshotMediaReader
import com.mysecret.intimatetracker.data.sync.BackupStateStore
import com.mysecret.intimatetracker.domain.PhotoMediaRow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MediaLedgerTest {

    private lateinit var root: File
    private lateinit var imagesDir: File
    private lateinit var stateStore: BackupStateStore
    private lateinit var fileStore: FilesDirMediaFileStore

    @Before
    fun setUp() {
        root = Files.createTempDirectory("media-ledger").toFile()
        imagesDir = File(root, "files/images").apply { mkdirs() }
        stateStore = BackupStateStore(File(root, "files/backup/state.properties"))
        fileStore = FilesDirMediaFileStore(File(root, "files"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun writePhoto(inner: String, size: Int = 10) {
        File(imagesDir, inner).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(size) { it.toByte() })
        }
    }

    private fun ledger(rows: List<PhotoMediaRow>): MediaLedger =
        MediaLedger(
            rows = object : MediaRowSource {
                override suspend fun allPhotoRows(): List<PhotoMediaRow> = rows
            },
            files = fileStore,
            stateStore = stateStore,
        )

    private fun readerOf(paths: Set<String>): SnapshotMediaReader =
        object : SnapshotMediaReader {
            override suspend fun referencedMedia(): Set<String> = paths
        }

    @Test
    fun manifest_exposesLiveLocalMissingAndPending() = runBlocking {
        writePhoto("a.jpg", 10)
        writePhoto("b.jpg", 20)
        writePhoto("deleted.jpg", 30)
        stateStore.save(
            BackupStateStore.State(
                media = mapOf("a.jpg" to 10L, "b.jpg" to 19L, "deleted.jpg" to 30L),
            ),
        )
        val rows = listOf(
            PhotoMediaRow("images/a.jpg", null),
            PhotoMediaRow("images/b.jpg", null),
            PhotoMediaRow("images/c.jpg", null),
            PhotoMediaRow("images/deleted.jpg", 5L),
        )

        val manifest = ledger(rows).manifest()

        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg"), manifest.live)
        assertEquals(mapOf("a.jpg" to 10L, "b.jpg" to 20L), manifest.local)
        assertEquals(listOf("c.jpg"), manifest.missing)
        assertEquals(listOf("b.jpg"), manifest.pendingUpload)
        assertEquals(3, ledger(rows).liveCount())
        assertEquals(1, ledger(rows).missingCount())
        assertEquals(mapOf("a.jpg" to 10L, "b.jpg" to 20L), ledger(rows).localIndex())
    }

    @Test
    fun pendingUploads_returnsInnerFileAndSizeInLiveOrder() = runBlocking {
        writePhoto("b.jpg", 20)
        writePhoto("a.jpg", 10)
        val rows = listOf(
            PhotoMediaRow("images/b.jpg", null),
            PhotoMediaRow("images/a.jpg", null),
        )

        val pending = ledger(rows).pendingUploads()

        assertEquals(listOf("b.jpg", "a.jpg"), pending.map { it.inner })
        assertEquals(listOf(20L, 10L), pending.map { it.size })
        assertEquals(File(imagesDir, "b.jpg"), pending[0].file)
        assertEquals(File(imagesDir, "a.jpg"), pending[1].file)
    }

    @Test
    fun missingTargets_returnsOnlyLiveMissingFiles() = runBlocking {
        writePhoto("a.jpg", 10)
        val rows = listOf(
            PhotoMediaRow("images/a.jpg", null),
            PhotoMediaRow("images/b.jpg", null),
            PhotoMediaRow("images/deleted.jpg", 5L),
        )

        val targets = ledger(rows).missingTargets()

        assertEquals(listOf("b.jpg"), targets.map { it.inner })
        assertEquals(File(imagesDir, "b.jpg"), targets.single().file)
    }

    @Test
    fun recordUploaded_mergesIndexAndPreservesOtherState() = runBlocking {
        writePhoto("a.jpg", 10)
        writePhoto("b.jpg", 20)
        val initial = BackupStateStore.State(
            remoteKey = "key",
            stateHash = "hash",
            stateBytes = 123,
            lastBackupAt = 456,
            lastHistoryDay = "20261129",
            media = mapOf("old.jpg" to 1L),
        )
        stateStore.save(initial)
        val rows = listOf(PhotoMediaRow("images/a.jpg", null), PhotoMediaRow("images/b.jpg", null))
        val ledger = ledger(rows)

        ledger.recordUploaded(mapOf("a.jpg" to 10L))
        assertEquals(mapOf("old.jpg" to 1L, "a.jpg" to 10L), stateStore.load().media)
        assertEquals("key", stateStore.load().remoteKey)
        assertEquals("hash", stateStore.load().stateHash)
        assertEquals(123L, stateStore.load().stateBytes)
        assertEquals(456L, stateStore.load().lastBackupAt)
        assertEquals("20261129", stateStore.load().lastHistoryDay)

        ledger.recordUploaded(mapOf("b.jpg" to 20L))
        assertEquals(mapOf("old.jpg" to 1L, "a.jpg" to 10L, "b.jpg" to 20L), stateStore.load().media)

        ledger.recordUploaded(emptyMap())
        assertEquals(mapOf("old.jpg" to 1L, "a.jpg" to 10L, "b.jpg" to 20L), stateStore.load().media)
    }

    @Test
    fun uploadedIndex_survivesLedgerRestart() = runBlocking {
        writePhoto("a.jpg", 10)
        writePhoto("b.jpg", 20)
        val rows = listOf(PhotoMediaRow("images/a.jpg", null), PhotoMediaRow("images/b.jpg", null))

        ledger(rows).recordUploaded(mapOf("a.jpg" to 10L, "b.jpg" to 20L))

        assertTrue("新实例从同一状态文件恢复索引", ledger(rows).manifest().allUploaded)
        assertTrue(ledger(rows).pendingUploads().isEmpty())
    }

    @Test
    fun localIndex_onlyCountsLiveNonEmptyFiles() = runBlocking {
        writePhoto("a.jpg", 10)
        writePhoto("deleted.jpg", 30)
        writePhoto("empty.jpg", 0)
        val rows = listOf(
            PhotoMediaRow("images/a.jpg", null),
            PhotoMediaRow("images/b.jpg", null),
            PhotoMediaRow("images/empty.jpg", null),
            PhotoMediaRow("images/deleted.jpg", 5L),
        )

        val local = ledger(rows).localIndex()

        assertEquals(mapOf("a.jpg" to 10L), local)
    }

    @Test
    fun sweepPlan_allowsDeletingEverythingWhenNoSnapshotReferencesAnyPhoto() = runBlocking {
        // 所有快照都合法可读、但确实不引用任何照片：远端 media 全部是孤儿。
        val plan = ledger(emptyList()).sweepPlan(
            remoteMedia = listOf("orphan-a.jpg", "orphan-b.jpg"),
            readers = listOf(readerOf(emptySet())),
        )

        assertTrue(plan.referenced.isEmpty())
        assertEquals(listOf("orphan-a.jpg", "orphan-b.jpg"), plan.deletions)
    }

    @Test
    fun sweepPlan_unionsCurrentLiveWithAllSnapshotReferences() = runBlocking {
        val rows = listOf(
            PhotoMediaRow("images/a.jpg", null),
            PhotoMediaRow("images/b.jpg", null),
        )
        val ledger = ledger(rows)
        val remote = listOf("old.jpg", "a.jpg", "old2.jpg", "orphan2.jpg", "orphan1.jpg")

        val plan = ledger.sweepPlan(
            remoteMedia = remote,
            readers = listOf(
                readerOf(setOf("old.jpg", "a.jpg")),
                readerOf(setOf("old2.jpg")),
            ),
        )

        assertEquals(setOf("a.jpg", "b.jpg", "old.jpg", "old2.jpg"), plan.referenced)
        assertEquals(listOf("orphan1.jpg", "orphan2.jpg"), plan.deletions)
        assertEquals(2, plan.snapshots)
    }

    @Test
    fun sweepPlan_protectsPhotosReferencedOnlyByOldSnapshots() = runBlocking {
        // 当前在册只有 a；旧快照引用的 old 已不在当前库（照片被删），清理时必须保留。
        val rows = listOf(PhotoMediaRow("images/a.jpg", null))
        val remote = listOf("a.jpg", "old.jpg", "orphan.jpg")

        val plan = ledger(rows).sweepPlan(remote, listOf(readerOf(setOf("old.jpg"))))

        assertEquals(listOf("orphan.jpg"), plan.deletions)
        assertFalse("old.jpg" in plan.deletions)
        assertFalse("a.jpg" in plan.deletions)
    }

    @Test
    fun sweepPlan_abortsWhenAnyReaderFails() = runBlocking {
        val rows = listOf(PhotoMediaRow("images/a.jpg", null))
        val ledger = ledger(rows)
        val good = readerOf(setOf("old.jpg"))
        val bad = object : SnapshotMediaReader {
            override suspend fun referencedMedia(): Set<String> = throw IllegalStateException("bad snapshot")
        }

        val error = runCatching {
            ledger.sweepPlan(listOf("a.jpg", "old.jpg", "orphan.jpg"), listOf(good, bad))
        }.exceptionOrNull()

        assertTrue("任一快照读不出必须中止，不能返回删除计划", error is IllegalStateException)
        assertEquals("异常必须是 reader 抛出的那个，而不是别的校验失败", "bad snapshot", error?.message)
    }

    @Test
    fun sweepPlan_rejectsEmptySnapshotSet() {
        val ledger = ledger(listOf(PhotoMediaRow("images/a.jpg", null)))

        assertThrows(IllegalStateException::class.java) {
            runBlocking { ledger.sweepPlan(listOf("a.jpg", "orphan.jpg"), emptyList()) }
        }
    }
}
