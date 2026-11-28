package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.BackupRetention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BackupRetentionTest {

    private fun name(date: LocalDate) = "backup-${date.toString().replace("-", "")}.zip"

    @Test
    fun `keeps a week of dailies then thins out`() {
        val today = LocalDate.of(2026, 11, 29)
        val snapshots = (0 until 60).map { offset ->
            val date = today.minusDays(offset.toLong())
            BackupRetention.Snapshot(name(date), date)
        }

        val deleted = BackupRetention.toDelete(snapshots, today)
        val kept = snapshots.filterNot { it.name in deleted }

        assertTrue("最近 7 天必须每天保留", (0 until 7).all { today.minusDays(it.toLong()).let { d -> name(d) in kept.map { k -> k.name } } })
        assertTrue("保留数量应远小于 60 份", kept.size <= 14)
        assertTrue("最老的快照必须清掉", name(today.minusDays(59)) in deleted)
        assertFalse("最新快照不能删", name(today) in deleted)
    }

    @Test
    fun `parse accepts history names and ignores current snapshot`() {
        assertNotNull(BackupRetention.parse("backup-20261128.zip"))
        assertEquals("20261128", BackupRetention.parse("backup-20261128.zip")!!.name.substringAfter("backup-").substringBefore('.'))
        assertEquals(null, BackupRetention.parse("current.zip"))
        assertEquals(null, BackupRetention.parse("backup-not-a-date.zip"))
    }
}
