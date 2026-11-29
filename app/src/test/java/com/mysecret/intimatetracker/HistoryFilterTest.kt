package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.ui.history.HistoryFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 历史筛选与日历共用 [com.mysecret.intimatetracker.domain.matchesWho]：
 * 一个人 = 没有伴侣关联，与类型名无关；一个人与伴侣之间是 OR。
 */
class HistoryFilterTest {

    private val day = LocalDate.of(2026, 10, 22)

    private fun row(
        partner: String? = null,
        types: List<String> = emptyList(),
        timestamp: Long = 1_700_000_000_000L,
    ) = RecordListRow(
        record = RecordEntity(id = "r1", timestamp = timestamp, createdAt = timestamp, updatedAt = timestamp),
        typeNames = types.joinToString("|"),
        partnerIds = partner,
    )

    @Test
    fun `empty filter matches every row`() {
        assertTrue(HistoryFilter().matches(row(), day))
        assertTrue(HistoryFilter().matches(row(partner = "p1"), day))
    }

    @Test
    fun `solo filter matches a row without a partner even when no type is set`() {
        assertTrue(HistoryFilter(onlySolo = true).matches(row(), day))
        assertTrue(HistoryFilter(onlySolo = true).matches(row(types = listOf("口交")), day))
    }

    @Test
    fun `solo filter rejects a partnered row even when the type says masturbation`() {
        assertFalse(
            HistoryFilter(onlySolo = true).matches(row(partner = "p1", types = listOf("自慰")), day),
        )
    }

    @Test
    fun `solo and partner filters are combined with or`() {
        val filter = HistoryFilter(partnerIds = setOf("p1"), onlySolo = true)

        assertTrue(filter.matches(row(), day))
        assertTrue(filter.matches(row(partner = "p1"), day))
        assertFalse(filter.matches(row(partner = "p2"), day))
    }

    @Test
    fun `date range still applies before who filter`() {
        val filter = HistoryFilter(start = day.plusDays(1), onlySolo = true)

        assertFalse(filter.matches(row(), day))
    }

    @Test
    fun `date range counts as one active condition`() {
        val filter = HistoryFilter(start = day, end = day.plusDays(3))

        // 起止是一段范围，不是两个独立条件
        assertEquals(1, filter.activeCount)
    }

    @Test
    fun `setting start after end clears the end`() {
        val filter = HistoryFilter(end = day).withStart(day.plusDays(2))

        assertEquals(day.plusDays(2), filter.start)
        assertNull("开始日晚于结束日时自动清掉结束日", filter.end)
    }

    @Test
    fun `setting end before start clears the start`() {
        val filter = HistoryFilter(start = day.plusDays(2)).withEnd(day)

        assertEquals(day, filter.end)
        assertNull("结束日早于开始日时自动清掉开始日", filter.start)
    }
}
