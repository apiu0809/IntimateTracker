package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.ui.calendar.DayStyle
import com.mysecret.intimatetracker.ui.calendar.ringColorFor
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 命中日期的环色：按槽位（= 勾选顺序）取色。
 *
 * 颜色由勾选顺序决定，所以环色也只认「命中项里最早被选中的那个」，
 * 不能退回去看伴侣在选项列表里的位置——否则色块说紫、日历画红。
 * 环色只从共用色板 [PartnerColors] 的槽位取，日历不另算颜色。
 */
class CalendarRingColorTest {

    private fun day(solo: Boolean = false, ids: List<String> = emptyList()) =
        DayStyle(icons = emptyList(), solo = solo, partnerIds = ids)

    private val dark = PartnerColors.palette
    private val light = PartnerColors.lightPalette

    @Test
    fun `no filter means no ring`() {
        assertNull(WhoSelection().ringColorFor(day(ids = listOf("p1")), lightTheme = false))
    }

    @Test
    fun `ring uses the selected partner's slot colour`() {
        val selection = WhoSelection().togglePartner("p1")

        assertEquals(dark[0], selection.ringColorFor(day(ids = listOf("p1")), lightTheme = false))
    }

    @Test
    fun `ring ignores partners that are not selected`() {
        val selection = WhoSelection().togglePartner("p1")

        assertNull(selection.ringColorFor(day(ids = listOf("p2")), lightTheme = false))
    }

    @Test
    fun `ring takes the earliest selected hit, not the partner list order`() {
        // 先选 p3、后选 p1：p3 拿 slot 0，p1 拿 slot 1
        val selection = WhoSelection().togglePartner("p3").togglePartner("p1")

        assertEquals(
            "同一天命中两个已选伴侣时，先选的那个决定环色",
            dark[0],
            selection.ringColorFor(day(ids = listOf("p1", "p3")), lightTheme = false),
        )
        assertEquals(dark[1], selection.ringColorFor(day(ids = listOf("p1")), lightTheme = false))
    }

    @Test
    fun `solo ring uses the solo slot and follows selection order`() {
        val soloFirst = WhoSelection().toggleSolo().togglePartner("p1")
        assertEquals(
            "一个人先选，同一天两者都命中时环色取一个人的",
            dark[0],
            soloFirst.ringColorFor(day(solo = true, ids = listOf("p1")), lightTheme = false),
        )

        val partnerFirst = WhoSelection().togglePartner("p1").toggleSolo()
        assertEquals(
            "伴侣先选就先画伴侣色",
            dark[0],
            partnerFirst.ringColorFor(day(solo = true, ids = listOf("p1")), lightTheme = false),
        )
        assertEquals(dark[1], partnerFirst.ringColorFor(day(solo = true), lightTheme = false))
    }

    @Test
    fun `every slot maps to the same index in the shared palette`() {
        var selection = WhoSelection()
        dark.indices.forEach { slot ->
            val id = "p$slot"
            selection = selection.togglePartner(id)
            assertEquals(
                "深色主题槽位 $slot 取 palette 同一档",
                dark[slot],
                selection.ringColorFor(day(ids = listOf(id)), lightTheme = false),
            )
            assertEquals(
                "浅色主题槽位 $slot 取 lightPalette 同一档",
                light[slot],
                selection.ringColorFor(day(ids = listOf(id)), lightTheme = true),
            )
        }
    }

    @Test
    fun `light theme maps the same slot to the dimmed palette`() {
        val selection = WhoSelection().togglePartner("p1")

        assertEquals(light[0], selection.ringColorFor(day(ids = listOf("p1")), lightTheme = true))
    }
}
