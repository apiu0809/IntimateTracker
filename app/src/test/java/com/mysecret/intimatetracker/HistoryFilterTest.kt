package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.CalendarEntry
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.ui.history.HistoryFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 历史筛选：日期范围 + 共用的 [WhoSelection]（一个人 + 多选伴侣，OR）。
 *
 * 「和谁」的槽位 / 上限 / OR 规则由 WhoSelectionTest 覆盖；这里只验证 HistoryFilter
 * 如何把日期范围与 who 组合起来，以及记录行 / 日历条目的「一个人」只由伴侣关联推导。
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

    private fun entry(
        partner: String? = null,
        types: List<String> = emptyList(),
    ) = CalendarEntry(
        recordId = "r1",
        timestamp = 0L,
        typeNames = types.joinToString("|"),
        partnerIds = partner,
    )

    @Test
    fun `empty filter matches every row`() {
        assertTrue(HistoryFilter().matches(row(), day))
        assertTrue(HistoryFilter().matches(row(partner = "p1"), day))
    }

    @Test
    fun `solo selection matches rows without partner links regardless of type`() {
        val filter = HistoryFilter(who = WhoSelection().toggleSolo())

        assertTrue("没选类型也是一个人", filter.matches(row(), day))
        assertTrue("类型是口交也是一个人", filter.matches(row(types = listOf("口交")), day))
        assertTrue("类型是自慰也是一个人", filter.matches(row(types = listOf("自慰")), day))
        assertTrue(
            "类型被删 / 改名不影响一个人筛选",
            filter.matches(row(types = listOf("自定义类型（已删除）")), day),
        )
    }

    @Test
    fun `solo selection rejects partnered rows even when the type says masturbation`() {
        val filter = HistoryFilter(who = WhoSelection().toggleSolo())

        assertFalse(
            "有伴侣就不是一个人，哪怕类型里勾了自慰",
            filter.matches(row(partner = "p1", types = listOf("自慰")), day),
        )
    }

    @Test
    fun `solo and partner selections are combined with or`() {
        val filter = HistoryFilter(who = WhoSelection().togglePartner("p1").toggleSolo())

        assertTrue(filter.matches(row(), day))
        assertTrue(filter.matches(row(partner = "p1"), day))
        assertFalse("有伴侣、但不是选中的那位", filter.matches(row(partner = "p2"), day))
        assertFalse(filter.matches(row(partner = "p2", types = listOf("自慰")), day))
    }

    @Test
    fun `multiple partner selections match as a union`() {
        val filter = HistoryFilter(who = WhoSelection().togglePartner("p1").togglePartner("p2"))

        assertTrue(filter.matches(row(partner = "p1"), day))
        assertTrue(filter.matches(row(partner = "p2"), day))
        assertTrue("同一条记录关联多个已选伴侣也命中", filter.matches(row(partner = "p1|p2"), day))
        assertFalse(filter.matches(row(partner = "p3"), day))
        assertFalse("没有伴侣关联的记录不命中伴侣筛选", filter.matches(row(), day))
    }

    @Test
    fun `date range still applies before who filter`() {
        val filter = HistoryFilter(who = WhoSelection().toggleSolo(), start = day.plusDays(1))

        assertFalse("一个人记录也不越过开始日", filter.matches(row(), day))
        assertFalse(filter.matches(row(partner = "p1"), day))
    }

    @Test
    fun `date range is inclusive on both ends`() {
        val filter = HistoryFilter(start = day, end = day.plusDays(3))

        assertTrue(filter.matches(row(), day))
        assertTrue(filter.matches(row(), day.plusDays(3)))
        assertFalse(filter.matches(row(), day.minusDays(1)))
        assertFalse(filter.matches(row(), day.plusDays(4)))
    }

    @Test
    fun `date range counts as one active condition`() {
        val filter = HistoryFilter(start = day, end = day.plusDays(3))

        // 起止是一段范围，不是两个独立条件
        assertEquals(1, filter.activeCount)
        assertTrue(filter.isActive)
    }

    @Test
    fun `active count adds who selections to the date range`() {
        val filter = HistoryFilter(
            who = WhoSelection().togglePartner("p1").togglePartner("p2").toggleSolo(),
            start = day,
        )

        assertEquals("日期范围算 1 项，和谁按选中项计数", 4, filter.activeCount)
        assertTrue(filter.isActive)
    }

    @Test
    fun `who selections count even without a date range`() {
        assertEquals(0, HistoryFilter().activeCount)
        assertFalse(HistoryFilter().isActive)
        assertEquals(1, HistoryFilter(who = WhoSelection().toggleSolo()).activeCount)
        assertEquals(2, HistoryFilter(who = WhoSelection().togglePartner("p1").toggleSolo()).activeCount)
        assertEquals("只选结束日也算 1 项日期范围", 1, HistoryFilter(end = day).activeCount)
    }

    @Test
    fun `setting start after end clears the end`() {
        val filter = HistoryFilter(end = day).withStart(day.plusDays(2))

        assertEquals(day.plusDays(2), filter.start)
        assertNull("开始日晚于结束日时自动清掉结束日", filter.end)
    }

    @Test
    fun `setting start after end keeps the who selection`() {
        val filter = HistoryFilter(
            who = WhoSelection().togglePartner("p1"),
            end = day,
        ).withStart(day.plusDays(2))

        assertEquals(day.plusDays(2), filter.start)
        assertNull(filter.end)
        assertEquals(setOf("p1"), filter.who.partnerIds)
    }

    @Test
    fun `setting end before start clears the start`() {
        val filter = HistoryFilter(start = day.plusDays(2)).withEnd(day)

        assertEquals(day, filter.end)
        assertNull("结束日早于开始日时自动清掉开始日", filter.start)
    }

    @Test
    fun `row and calendar entry derive solo from partner links only`() {
        assertTrue("记录行没有伴侣关联就是一个人，与类型无关", row(types = listOf("自慰")).solo)
        assertTrue(row(types = listOf("口交")).solo)
        assertFalse("记录行有伴侣关联就不是一个人", row(partner = "p1", types = listOf("自慰")).solo)

        assertTrue("日历条目没有伴侣关联就是一个人，与类型无关", entry(types = listOf("自慰")).solo)
        assertTrue(entry(types = listOf("口交")).solo)
        assertFalse("日历条目有伴侣关联就不是一个人", entry(partner = "p1", types = listOf("自慰")).solo)
    }
}
