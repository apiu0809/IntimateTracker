package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.ChineseDayLabels
import com.mysecret.intimatetracker.domain.LunarDate
import com.mysecret.intimatetracker.domain.SolarTerms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * 节气用「寿星公式 + 个别年份修正」，农历交给 ICU。
 * 这里只测纯函数：节气日期、农历日 / 月的文案、节日优先级；ICU 的农历换算靠真机验证。
 */
class ChineseCalendarTest {

    private fun term(year: Int, month: Int, day: Int): String? =
        SolarTerms.of(LocalDate.of(year, month, day))

    @Test
    fun `2026 solar terms match the published calendar`() {
        val expected = mapOf(
            1 to listOf(5 to "小寒", 20 to "大寒"),
            2 to listOf(4 to "立春", 18 to "雨水"),
            3 to listOf(5 to "惊蛰", 20 to "春分"),
            4 to listOf(5 to "清明", 20 to "谷雨"),
            5 to listOf(5 to "立夏", 21 to "小满"),
            6 to listOf(5 to "芒种", 21 to "夏至"),
            7 to listOf(7 to "小暑", 23 to "大暑"),
            8 to listOf(7 to "立秋", 23 to "处暑"),
            9 to listOf(7 to "白露", 23 to "秋分"),
            10 to listOf(8 to "寒露", 23 to "霜降"),
            11 to listOf(7 to "立冬", 22 to "小雪"),
            12 to listOf(7 to "大雪", 22 to "冬至"),
        )
        expected.forEach { (month, days) ->
            days.forEach { (day, name) ->
                assertEquals("${month}月${day}日", name, term(2026, month, day))
            }
        }
    }

    @Test
    fun `rain water 2026 uses the published correction`() {
        // 裸公式会算成 2 月 19 日，实际是 18 日——修正表里的 2026 雨水 -1。
        assertEquals("雨水", term(2026, 2, 18))
        assertNull(term(2026, 2, 19))
    }

    @Test
    fun `corrections hold for other years`() {
        // 2019 小寒同样带 -1 修正。
        assertEquals("小寒", term(2019, 1, 5))
        assertEquals("立春", term(2025, 2, 3))
        assertEquals("清明", term(2025, 4, 4))
        assertEquals("冬至", term(2025, 12, 21))
    }

    @Test
    fun `non-term days return null`() {
        assertNull(term(2026, 2, 17))
        assertNull(term(2026, 2, 20))
        assertNull(term(2026, 1, 1))
    }

    @Test
    fun `lunar day names`() {
        assertEquals("初一", ChineseDayLabels.dayText(1))
        assertEquals("初十", ChineseDayLabels.dayText(10))
        assertEquals("十五", ChineseDayLabels.dayText(15))
        assertEquals("二十", ChineseDayLabels.dayText(20))
        assertEquals("廿一", ChineseDayLabels.dayText(21))
        assertEquals("三十", ChineseDayLabels.dayText(30))
    }

    @Test
    fun `lunar month names including leap month`() {
        assertEquals("正月", ChineseDayLabels.monthText(LunarDate(1, 1, false)))
        assertEquals("八月", ChineseDayLabels.monthText(LunarDate(8, 1, false)))
        assertEquals("冬月", ChineseDayLabels.monthText(LunarDate(11, 1, false)))
        assertEquals("腊月", ChineseDayLabels.monthText(LunarDate(12, 1, false)))
        assertEquals("闰四月", ChineseDayLabels.monthText(LunarDate(4, 1, true)))
    }

    @Test
    fun `solar festivals win and 清明 doubles as term`() {
        val anyLunar = LunarDate(4, 15, false)
        assertEquals("元旦", ChineseDayLabels.festivalOf(LocalDate.of(2026, 1, 1), anyLunar, null))
        assertEquals("国庆节", ChineseDayLabels.festivalOf(LocalDate.of(2026, 10, 1), anyLunar, null))
        assertEquals("平安夜", ChineseDayLabels.festivalOf(LocalDate.of(2026, 12, 24), anyLunar, null))
        assertEquals("圣诞节", ChineseDayLabels.festivalOf(LocalDate.of(2026, 12, 25), anyLunar, null))
        assertEquals("清明", ChineseDayLabels.festivalOf(LocalDate.of(2026, 4, 5), anyLunar, "清明"))
    }

    @Test
    fun `lunar festivals map to the right days`() {
        val date = LocalDate.of(2026, 9, 25)
        assertEquals("春节", ChineseDayLabels.festivalOf(date, LunarDate(1, 1, false), null))
        assertEquals("元宵节", ChineseDayLabels.festivalOf(date, LunarDate(1, 15, false), null))
        assertEquals("端午节", ChineseDayLabels.festivalOf(date, LunarDate(5, 5, false), null))
        assertEquals("中秋节", ChineseDayLabels.festivalOf(date, LunarDate(8, 15, false), null))
        assertEquals("重阳节", ChineseDayLabels.festivalOf(date, LunarDate(9, 9, false), null))
        assertEquals("腊八节", ChineseDayLabels.festivalOf(date, LunarDate(12, 8, false), null))
    }

    @Test
    fun `leap months never take a festival`() {
        assertNull(ChineseDayLabels.festivalOf(LocalDate.of(2026, 5, 15), LunarDate(4, 15, true), null))
    }

    @Test
    fun `lunar festival beats the solar term on the same day`() {
        val date = LocalDate.of(2026, 4, 5)
        assertEquals("端午节", ChineseDayLabels.festivalOf(date, LunarDate(5, 5, false), "清明"))
    }
}
