package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BackupStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupStateStoreTest {

    @Test
    fun `state and media index survive a round trip`() {
        val root = Files.createTempDirectory("backup-state").toFile()
        val file = File(root, "sub/state.properties")
        val store = BackupStateStore(file)

        val state = BackupStateStore.State(
            remoteKey = "abc",
            stateHash = "hash",
            stateBytes = 1234,
            lastBackupAt = 99,
            lastHistoryDay = "20261129",
            media = mapOf("2026-11/a.jpg" to 10L, "2026-11/b.jpg" to 20L),
        )
        store.save(state)

        val loaded = store.load()
        assertEquals(state, loaded)
        assertTrue("文件应写在子目录里", file.isFile)

        root.deleteRecursively()
    }

    @Test
    fun `missing or broken file yields empty state`() {
        val root = Files.createTempDirectory("backup-state-broken").toFile()
        val missing = BackupStateStore(File(root, "nope.properties"))
        assertEquals(BackupStateStore.State(), missing.load())

        val broken = File(root, "broken.properties").apply { writeText("not-a-properties-\u0000") }
        assertEquals(BackupStateStore.State(), BackupStateStore(broken).load())

        root.deleteRecursively()
    }
}
