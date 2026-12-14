package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.WHO_SELECTION_LIMIT
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「和谁」选择的纯规则：色板槽位、5 项上限、失效裁剪与 OR 匹配。
 *
 * 颜色按勾选顺序分配：勾选时占一个色板槽位，取消只释放自己那一格，
 * 其它已选条件的槽位永远不动；重新勾选拿当前空闲的槽（不恢复旧颜色）。
 * 色板 5 色 ⇒ 最多同时选 5 项，伴侣与「一个人」都占格子。
 */
class WhoSelectionTest {

    @Test
    fun `the selection limit is the palette size`() {
        assertEquals("5 色色板就是筛选上限", PartnerColors.palette.size, WHO_SELECTION_LIMIT)
        assertEquals("深浅两套色板槽位一一对应", PartnerColors.palette.size, PartnerColors.lightPalette.size)
    }

    @Test
    fun `selections take slots in click order`() {
        val selection = WhoSelection()
            .togglePartner("p1")
            .togglePartner("p2")
            .toggleSolo()

        assertEquals(mapOf("p1" to 0, "p2" to 1), selection.partnerSlots)
        assertEquals(2, selection.soloSlot)
        assertEquals(3, selection.activeCount)
        assertTrue(selection.isActive)
        assertFalse(selection.isFull)
    }

    @Test
    fun `deselecting frees only its own slot`() {
        val selection = WhoSelection()
            .togglePartner("p1")
            .togglePartner("p2")
            .togglePartner("p3")
            .togglePartner("p2")

        assertEquals(
            "取消中间一个，前后两个的颜色不能变",
            mapOf("p1" to 0, "p3" to 2),
            selection.partnerSlots,
        )
        assertEquals(2, selection.activeCount)
    }

    @Test
    fun `reselecting takes a free slot instead of restoring the old colour`() {
        val selection = WhoSelection()
            .togglePartner("p1") // slot 0
            .togglePartner("p2") // slot 1
            .togglePartner("p1") // 取消，释放 slot 0
            .togglePartner("p3") // 拿到刚空出来的 slot 0
            .togglePartner("p1") // 再选回来：拿当前最小的空闲槽 slot 2

        assertEquals(0, selection.partnerSlots.getValue("p3"))
        assertEquals(2, selection.partnerSlots.getValue("p1"))
        assertEquals(1, selection.partnerSlots.getValue("p2"))
    }

    @Test
    fun `the palette size is the selection cap`() {
        var selection = WhoSelection()
        (1..PartnerColors.palette.size).forEach { selection = selection.togglePartner("p$it") }

        assertTrue("色板用满", selection.isFull)
        assertEquals(PartnerColors.palette.size, selection.activeCount)

        val overflow = selection.togglePartner("p${PartnerColors.palette.size + 1}")
        assertEquals("选满后再点未选项不应改变筛选", selection, overflow)
        assertFalse("未选项进不来", "p${PartnerColors.palette.size + 1}" in overflow.partnerIds)

        val soloBlocked = selection.toggleSolo()
        assertEquals("选满后「一个人」也进不来", selection, soloBlocked)
    }

    @Test
    fun `solo occupies a slot like a partner`() {
        var selection = WhoSelection().toggleSolo() // slot 0
        repeat(PartnerColors.palette.size - 1) { selection = selection.togglePartner("p${it + 1}") }

        assertEquals(PartnerColors.palette.size, selection.activeCount)
        assertTrue(selection.isFull)
        assertEquals("一个人占第一格", 0, selection.soloSlot)

        // 再多一个伴侣也进不来，直到取消一个人
        val blocked = selection.togglePartner("px")
        assertEquals(selection, blocked)

        val freed = blocked.toggleSolo()
        assertFalse(freed.isFull)
        assertEquals("一个人那格空出来后可以被伴侣接走", 0, freed.togglePartner("px").partnerSlots["px"])
    }

    @Test
    fun `deselecting everything makes the selection inactive again`() {
        val selection = WhoSelection()
            .togglePartner("p1")
            .toggleSolo()
            .togglePartner("p1")
            .toggleSolo()

        assertFalse(selection.isActive)
        assertTrue(selection.partnerSlots.isEmpty())
        assertEquals(null, selection.soloSlot)
        assertEquals(0, selection.activeCount)
    }

    @Test
    fun `retainAvailable drops vanished partners and keeps other slots and solo`() {
        val selection = WhoSelection()
            .togglePartner("p1") // slot 0
            .togglePartner("p2") // slot 1
            .toggleSolo() // slot 2

        val retained = selection.retainAvailable(setOf("p1", "p3"))

        assertEquals(
            "彻底删除的伴侣被剔除；留下的人槽位不变",
            mapOf("p1" to 0),
            retained.partnerSlots,
        )
        assertEquals("一个人不依赖伴侣行，保留原槽位", 2, retained.soloSlot)
        assertEquals(2, retained.activeCount)

        val soloOnly = retained.retainAvailable(emptySet())
        assertTrue(soloOnly.partnerSlots.isEmpty())
        assertEquals(2, soloOnly.soloSlot)
        assertEquals(1, soloOnly.activeCount)
    }

    @Test
    fun `empty selection matches every record`() {
        val selection = WhoSelection()

        assertTrue(selection.matches(emptyList()))
        assertTrue(selection.matches(listOf("p1")))
        assertTrue(selection.matches(listOf("p1", "p2")))
    }

    @Test
    fun `partner selection matches records linked to any selected partner`() {
        val selection = WhoSelection().togglePartner("p1")

        assertTrue(selection.matches(listOf("p1")))
        assertTrue(selection.matches(listOf("p1", "p2")))
        assertFalse(selection.matches(listOf("p2")))
        assertFalse("没有伴侣关联的记录不命中伴侣筛选", selection.matches(emptyList()))
    }

    @Test
    fun `solo selection matches only records without partner links`() {
        val selection = WhoSelection().toggleSolo()

        assertTrue("没选任何伴侣就是一个人", selection.matches(emptyList()))
        assertFalse("有伴侣关联就不是一个人", selection.matches(listOf("p1")))
    }

    @Test
    fun `solo and partner selections are combined with or`() {
        val selection = WhoSelection().togglePartner("p1").toggleSolo()

        assertEquals(2, selection.activeCount)
        assertTrue(selection.matches(emptyList()))
        assertTrue(selection.matches(listOf("p1")))
        assertTrue(selection.matches(listOf("p1", "p2")))
        assertFalse("有伴侣、但不是选中的那位", selection.matches(listOf("p2")))
        assertFalse(selection.matches(listOf("p2", "p3")))
    }

    @Test
    fun `multiple partner selections are combined with or`() {
        val selection = WhoSelection().togglePartner("p1").togglePartner("p2")

        assertTrue(selection.matches(listOf("p1")))
        assertTrue(selection.matches(listOf("p3", "p2")))
        assertFalse(selection.matches(listOf("p3")))
        assertFalse(selection.matches(emptyList()))
    }
}
