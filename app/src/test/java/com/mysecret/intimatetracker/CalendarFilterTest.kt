package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.CalendarEntry
import com.mysecret.intimatetracker.ui.calendar.CalendarFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarFilterTest {

    /** 按「先选一个人、再按顺序选伴侣」构造筛选，和界面上的勾选顺序一致。 */
    private fun filterOf(vararg partnerIds: String, solo: Boolean = false): CalendarFilter {
        var filter = CalendarFilter()
        if (solo) filter = filter.toggleSolo()
        partnerIds.forEach { filter = filter.togglePartner(it) }
        return filter
    }

    private fun entry(
        id: String = "r1",
        partner: String? = null,
        types: List<String> = emptyList(),
    ) = CalendarEntry(
        recordId = id,
        timestamp = 0L,
        typeNames = types.joinToString("|"),
        partnerIds = partner,
    )

    @Test
    fun `empty filter matches everything`() {
        assertTrue(CalendarFilter().matches(entry(partner = "p1", types = listOf("自慰"))))
        assertEquals(0, CalendarFilter().activeCount)
    }

    @Test
    fun `partner filter matches selected partner only`() {
        val filter = filterOf("p1")

        assertTrue(filter.matches(entry(partner = "p1")))
        assertFalse(filter.matches(entry(partner = "p2")))
        assertFalse(filter.matches(entry(partner = null)))
        assertEquals(1, filter.activeCount)
    }

    @Test
    fun `solo filter matches any record without a partner`() {
        val filter = filterOf(solo = true)

        assertTrue("没选类型也是一个人", filter.matches(entry()))
        assertTrue("类型是口交也是一个人", filter.matches(entry(types = listOf("口交"))))
        assertTrue(filter.matches(entry(types = listOf("自慰"))))
    }

    @Test
    fun `solo filter ignores the masturbation type when a partner is linked`() {
        val filter = filterOf(solo = true)

        assertFalse(
            "有伴侣就不是一个人，哪怕类型里勾了自慰",
            filter.matches(entry(partner = "p1", types = listOf("自慰"))),
        )
    }

    @Test
    fun `solo filter is independent of deleted type names`() {
        val filter = filterOf(solo = true)

        assertTrue("类型被删/改名不影响一个人筛选", filter.matches(entry(types = listOf("自定义类型（已删除）"))))
    }

    @Test
    fun `partner and solo filters are combined with or`() {
        val filter = filterOf("p1", solo = true)

        assertEquals(2, filter.activeCount)
        assertTrue(filter.matches(entry(partner = "p1")))
        assertTrue(filter.matches(entry(types = listOf("口交"))))
        assertFalse(filter.matches(entry(partner = "p2", types = listOf("口交"))))
        assertFalse("有伴侣、但不是选中的那位", filter.matches(entry(partner = "p2", types = listOf("自慰"))))
    }

    @Test
    fun `entry knows whether it is solo from partner links only`() {
        assertTrue(entry(types = listOf("自慰")).solo)
        assertFalse(entry(partner = "p1").solo)
    }
}
