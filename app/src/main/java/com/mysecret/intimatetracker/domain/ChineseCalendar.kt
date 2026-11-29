package com.mysecret.intimatetracker.domain

import android.icu.util.ChineseCalendar
import android.icu.util.TimeZone
import android.icu.util.ULocale
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import kotlin.math.floor

/** 农历日期：月 1..12、日 1..30、是否闰月。 */
data class LunarDate(val month: Int, val day: Int, val isLeap: Boolean)

/**
 * 二十四节气：通用「寿星公式」`floor(Y × 0.2422 + C) - L`。
 *
 * C 值与个别年份的一日修正取自 MIT 许可的 chinese-days（github.com/vsme/chinese-days），
 * 其中 `2026 雨水 -1`、`2019 小寒 -1` 这类反例正是公式本身算不准的年份。
 * 公式只在 1901–2100 内有效，超出范围不显示节气。
 */
object SolarTerms {

    private val names = listOf(
        "小寒", "大寒", // 1 月
        "立春", "雨水", // 2 月
        "惊蛰", "春分",
        "清明", "谷雨",
        "立夏", "小满",
        "芒种", "夏至",
        "小暑", "大暑",
        "立秋", "处暑",
        "白露", "秋分",
        "寒露", "霜降",
        "立冬", "小雪",
        "大雪", "冬至",
    )

    private val c20 = doubleArrayOf(
        6.11, 20.84, 4.6295, 19.4599, 6.3926, 21.4155, 5.59, 20.888,
        6.318, 21.86, 6.5, 22.2, 7.928, 23.65, 28.35, 23.95,
        8.44, 23.822, 9.098, 24.218, 8.218, 23.08, 7.9, 22.6,
    )

    private val c21 = doubleArrayOf(
        5.4055, 20.12, 3.87, 18.73, 5.63, 20.646, 4.81, 20.1,
        5.52, 21.04, 5.678, 21.37, 7.108, 22.83, 7.5, 23.13,
        7.646, 23.042, 8.318, 23.438, 7.438, 22.36, 7.18, 21.94,
    )

    /** 个别年份的一日修正，键是「年_节气序号」（序号按 1..12 月每月两个节气的顺序）。 */
    private val corrections: Map<String, Int> = mapOf(
        "2026_3" to -1, // 雨水
        "2084_5" to 1, // 春分
        "1911_8" to 1, // 立夏
        "2008_9" to 1, // 小满
        "1902_10" to 1, // 芒种
        "1928_11" to 1, // 夏至
        "1925_12" to 1, // 小暑
        "2016_12" to 1,
        "1922_13" to 1, // 大暑
        "2002_14" to 1, // 立秋
        "1927_16" to 1, // 白露
        "1942_17" to 1, // 秋分
        "2089_19" to 1, // 霜降
        "2089_20" to 1, // 立冬
        "1978_21" to 1, // 小雪
        "1954_22" to 1, // 大雪
        "1918_23" to -1, // 冬至
        "2021_23" to -1,
        "1982_0" to 1, // 小寒
        "2019_0" to -1,
        "2000_1" to 1, // 大寒
        "2082_1" to 1,
    )

    /** 当天是节气就返回名字，否则 null。 */
    fun of(date: LocalDate): String? {
        if (date.year !in 1901..2100) return null
        val first = (date.monthValue - 1) * 2
        for (index in first until first + 2) {
            if (dayOfMonth(date.year, index) == date.dayOfMonth) return names[index]
        }
        return null
    }

    private fun dayOfMonth(year: Int, index: Int): Int {
        val y = year % 100
        val c = if (year >= 2000) c21[index] else c20[index]
        // 小寒 / 大寒 / 立春 / 雨水按上一年算闰年数，其余按当年。
        val leapYears = if (index < 4) (y - 1) / 4 else y / 4
        var day = floor(y * 0.2422 + c).toInt() - leapYears
        corrections["${year}_$index"]?.let { day += it }
        return day
    }
}

/** 农历：交给系统 ICU（Android 24+），按设备时区的正午取值避开日界。 */
object LunarDates {

    private val cache = object : LinkedHashMap<LocalDate, LunarDate>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, LunarDate>?): Boolean =
            size > 256
    }

    @Synchronized
    fun of(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): LunarDate {
        cache[date]?.let { return it }
        val calendar = ChineseCalendar(TimeZone.getTimeZone(zone.id), ULocale.SIMPLIFIED_CHINESE)
        calendar.timeInMillis = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val lunar = LunarDate(
            month = calendar.get(ChineseCalendar.MONTH) + 1,
            day = calendar.get(ChineseCalendar.DAY_OF_MONTH),
            isLeap = calendar.get(ChineseCalendar.IS_LEAP_MONTH) == 1,
        )
        cache[date] = lunar
        return lunar
    }
}

/** 日历格子里的第二行：农历日 / 节气 / 节日。 */
data class DayLabel(val text: String, val special: Boolean)

object ChineseDayLabels {

    private val monthNames = listOf(
        "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "冬月", "腊月",
    )

    private val dayNames = listOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )

    private val solarFestivals: Map<MonthDay, String> = mapOf(
        MonthDay.of(1, 1) to "元旦",
        MonthDay.of(2, 14) to "情人节",
        MonthDay.of(3, 8) to "妇女节",
        MonthDay.of(3, 12) to "植树节",
        MonthDay.of(5, 1) to "劳动节",
        MonthDay.of(5, 4) to "青年节",
        MonthDay.of(6, 1) to "儿童节",
        MonthDay.of(7, 1) to "建党节",
        MonthDay.of(8, 1) to "建军节",
        MonthDay.of(9, 10) to "教师节",
        MonthDay.of(10, 1) to "国庆节",
        MonthDay.of(12, 24) to "平安夜",
        MonthDay.of(12, 25) to "圣诞节",
    )

    private val lunarFestivals: Map<Pair<Int, Int>, String> = mapOf(
        (1 to 1) to "春节",
        (1 to 15) to "元宵节",
        (2 to 2) to "龙抬头",
        (5 to 5) to "端午节",
        (7 to 7) to "七夕",
        (7 to 15) to "中元节",
        (8 to 15) to "中秋节",
        (9 to 9) to "重阳节",
        (12 to 8) to "腊八节",
        (12 to 23) to "小年",
    )

    /** 日历格子第二行：节日 > 除夕 > 节气 > 农历日 / 月。 */
    fun of(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DayLabel {
        val lunar = LunarDates.of(date, zone)
        val term = SolarTerms.of(date)
        festivalOf(date, lunar, term)?.let { return DayLabel(it, true) }
        if (isLunarNewYearEve(date, lunar, zone)) return DayLabel("除夕", true)
        term?.let { return DayLabel(it, true) }
        return DayLabel(if (lunar.day == 1) monthText(lunar) else dayText(lunar.day), false)
    }

    /** 节日（含清明）；给定农历与节气，纯函数，便于单测。 */
    fun festivalOf(date: LocalDate, lunar: LunarDate, term: String?): String? {
        solarFestivals[MonthDay.from(date)]?.let { return it }
        if (!lunar.isLeap) lunarFestivals[lunar.month to lunar.day]?.let { return it }
        if (term == "清明") return "清明"
        return null
    }

    fun monthText(lunar: LunarDate): String {
        val name = monthNames.getOrElse(lunar.month - 1) { "" }
        return if (lunar.isLeap) "闰$name" else name
    }

    fun dayText(day: Int): String = dayNames.getOrElse(day - 1) { "" }

    private fun isLunarNewYearEve(date: LocalDate, lunar: LunarDate, zone: ZoneId): Boolean {
        if (lunar.month != 12 || lunar.day < 29) return false
        val next = LunarDates.of(date.plusDays(1), zone)
        return next.month == 1 && next.day == 1
    }
}
