package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.ui.calendar.CalendarFilter
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 筛选色的槽位分配规则。
 *
 * 颜色按勾选顺序分配：勾选时占一个色板槽位，取消只释放自己那一格，
 * 其它已选条件的槽位永远不动；重新勾选拿当前空闲的槽（不恢复旧颜色）。
 * 色板 5 色 ⇒ 最多同时选 5 项，伴侣与「一个人」都占格子。
 */
class CalendarFilterSlotsTest {

    @Test
    fun `selections take slots in click order`() {
        val filter = CalendarFilter()
            .togglePartner("p1")
            .togglePartner("p2")
            .toggleSolo()

        assertEquals(mapOf("p1" to 0, "p2" to 1), filter.partnerSlots)
        assertEquals(2, filter.soloSlot)
        assertEquals(3, filter.activeCount)
    }

    @Test
    fun `deselecting frees only its own slot`() {
        val filter = CalendarFilter()
            .togglePartner("p1")
            .togglePartner("p2")
            .togglePartner("p3")
            .togglePartner("p2")

        assertEquals("取消中间一个，前后两个的颜色不能变", mapOf("p1" to 0, "p3" to 2), filter.partnerSlots)
        assertEquals(2, filter.activeCount)
    }

    @Test
    fun `reselecting takes a free slot instead of restoring the old colour`() {
        val filter = CalendarFilter()
            .togglePartner("p1") // slot 0
            .togglePartner("p2") // slot 1
            .togglePartner("p1") // 取消，释放 slot 0
            .togglePartner("p3") // 拿到刚空出来的 slot 0
            .togglePartner("p1") // 再选回来：拿当前最小的空闲槽 slot 2

        assertEquals(0, filter.partnerSlots.getValue("p3"))
        assertEquals(2, filter.partnerSlots.getValue("p1"))
        assertEquals(1, filter.partnerSlots.getValue("p2"))
    }

    @Test
    fun `the palette size is the selection cap`() {
        var filter = CalendarFilter()
        (1..PartnerColors.palette.size).forEach { filter = filter.togglePartner("p$it") }

        assertTrue("色板用满", filter.isFull)
        assertEquals(PartnerColors.palette.size, filter.activeCount)

        val overflow = filter.togglePartner("p${PartnerColors.palette.size + 1}")
        assertEquals("选满后再点未选项不应改变筛选", filter, overflow)
        assertFalse("未选项进不来", "p${PartnerColors.palette.size + 1}" in overflow.partnerIds)
    }

    @Test
    fun `solo occupies a slot like a partner`() {
        var filter = CalendarFilter().toggleSolo() // slot 0
        repeat(PartnerColors.palette.size - 1) { filter = filter.togglePartner("p${it + 1}") }

        assertEquals(PartnerColors.palette.size, filter.activeCount)
        assertTrue(filter.isFull)
        assertEquals("一个人占第一格", 0, filter.soloSlot)

        // 再多一个伴侣也进不来，直到取消一个人
        val blocked = filter.togglePartner("px")
        assertEquals(filter, blocked)

        val freed = blocked.toggleSolo()
        assertFalse(freed.isFull)
        assertEquals("一个人那格空出来后可以被伴侣接走", 0, freed.togglePartner("px").partnerSlots["px"])
    }

    @Test
    fun `deselecting everything makes the filter inactive again`() {
        val filter = CalendarFilter()
            .togglePartner("p1")
            .toggleSolo()
            .togglePartner("p1")
            .toggleSolo()

        assertFalse(filter.isActive)
        assertTrue(filter.partnerSlots.isEmpty())
        assertEquals(null, filter.soloSlot)
    }
}
