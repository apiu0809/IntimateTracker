package com.mysecret.intimatetracker.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** 统计的 6 种期间；窗计算与比较规则由 [LocalTime.statsWindow] 统一拥有。 */
enum class StatsPeriod {
    LAST_7,
    LAST_30,
    MONTH_COMPARE,
    YEAR_COMPARE,
    CUSTOM,
    ALL,
}

/** 闭区间时间窗 `[from, to]`（毫秒时间戳，含端点）。 */
data class TimeWindow(val from: Long, val to: Long)

/** 统计当前区间 + 用于对比的上一区间（仅比较期间有）。 */
data class StatsWindow(
    val current: TimeWindow,
    val previous: TimeWindow?,
)

/**
 * 本地时间 module。
 *
 * 记录的时刻本质是「本地日期 + 时 + 分」；本 module 统一拥有：
 * - epoch ↔ 本地日期 / 月份 / 时分 / 本地时间戳的换算（按 [zone]，不经过 UTC 零点）；
 * - 本地日 / 月 / 自订范围的闭区间边界：日终 = 次日 00:00 - 1ms，因此夏令时 23 / 25 小时的日子也正确；
 * - 统计 6 种期间与上一对比区间（`ALL` / 最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较）；
 * - Material3 `DatePicker` 的 UTC 毫秒桥接（`dateToPickerMillis` / `pickerMillisToDate`）。
 *
 * 系统时钟藏在 [clock] seam 之后：生产用 [system]（`Clock.system`），测试可传 `Clock.fixed`；
 * 格式化（"HH:mm" / 中文日期等）留在 UI，不进入本 module。
 */
class LocalTime(
    val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: Clock = Clock.system(zone),
) {

    /** 当前时刻（毫秒时间戳），来自注入的时钟。 */
    fun now(): Long = clock.millis()

    /** 当前本地日期，来自注入的时钟。 */
    fun today(): LocalDate = localDate(now())

    /** 记录时刻 → 本地日期。 */
    fun localDate(timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    /** 记录时刻 → 本地月份（相册分组等用）。 */
    fun localMonth(timestamp: Long): YearMonth = YearMonth.from(localDate(timestamp))

    /** 记录时刻 → 本地日期时间（UI 格式化 "HH:mm" 等用）。 */
    fun localDateTime(timestamp: Long): LocalDateTime =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDateTime()

    /** 记录时刻的本地时 / 分，给选择器滚轮做初始值。 */
    fun timeParts(timestamp: Long): Pair<Int, Int> {
        val time = localDateTime(timestamp)
        return time.hour to time.minute
    }

    /**
     * 本地日期 + 时 / 分 → 时间戳。
     * 秒与毫秒清零：用户既然手动选过时间，就不该再带着上一笔的秒数。
     */
    fun atLocal(date: LocalDate, hour: Int = 0, minute: Int = 0): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** 本地日范围：当天 00:00 到次日 00:00 - 1ms（含端点）。 */
    fun dayWindow(date: LocalDate): TimeWindow = TimeWindow(
        from = atLocal(date),
        to = atLocal(date.plusDays(1)) - 1,
    )

    /** 本地月范围：当月 1 日 00:00 到次月 1 日 00:00 - 1ms。 */
    fun monthWindow(month: YearMonth): TimeWindow = TimeWindow(
        from = atLocal(month.atDay(1)),
        to = atLocal(month.plusMonths(1).atDay(1)) - 1,
    )

    /**
     * 自订日期范围（含首尾两天）；起止写反时自动归正。
     * 日终同样按「次日 00:00 - 1ms」，跨 DST 的日期也能正确覆盖。
     */
    fun customWindow(start: LocalDate, end: LocalDate): TimeWindow {
        val from = minOf(start, end)
        val to = maxOf(start, end)
        return TimeWindow(
            from = atLocal(from),
            to = atLocal(to.plusDays(1)) - 1,
        )
    }

    /**
     * 统计期间时间窗。
     *
     * - `ALL`：0 到本地今天结束；
     * - `LAST_7` / `LAST_30`：含今天在内的最近 7 / 30 个本地日；
     * - `MONTH_COMPARE`：本月 1 日到今天结束；上一区间 = 上一个完整自然月；
     * - `YEAR_COMPARE`：本年 1 月 1 日到今天结束；上一区间 = 上一个完整自然年；
     * - `CUSTOM`：传入的本地日期区间；两端都缺省 = 最近 30 个本地日（含今天）；
     *   只给一端时以该端为锚点取 30 个本地日；两端都传且写反时自动归正；
     *   上一区间 = 紧邻其前、**相同本地日数**的区间（按本地日界对齐，跨 DST 也成立）。
     *
     * 所有「今天」都来自构造时注入的 [clock]，不在调用时读系统时钟。
     */
    fun statsWindow(
        period: StatsPeriod,
        customStart: LocalDate? = null,
        customEnd: LocalDate? = null,
    ): StatsWindow {
        val today = today()
        val endOfToday = dayWindow(today).to

        if (period == StatsPeriod.CUSTOM) {
            val customFrom: LocalDate
            val customTo: LocalDate
            when {
                customStart != null && customEnd != null -> {
                    customFrom = minOf(customStart, customEnd)
                    customTo = maxOf(customStart, customEnd)
                }
                customStart != null -> {
                    customFrom = customStart
                    customTo = customStart.plusDays(29)
                }
                customEnd != null -> {
                    customFrom = customEnd.minusDays(29)
                    customTo = customEnd
                }
                else -> {
                    customFrom = today.minusDays(29)
                    customTo = today
                }
            }
            val dayCount = ChronoUnit.DAYS.between(customFrom, customTo) + 1
            val previousEnd = customFrom.minusDays(1)
            val previousStart = previousEnd.minusDays(dayCount - 1)
            return StatsWindow(
                current = customWindow(customFrom, customTo),
                previous = customWindow(previousStart, previousEnd),
            )
        }

        val current = when (period) {
            StatsPeriod.ALL -> TimeWindow(from = 0L, to = endOfToday)
            StatsPeriod.LAST_7 -> TimeWindow(from = atLocal(today.minusDays(6)), to = endOfToday)
            StatsPeriod.LAST_30 -> TimeWindow(from = atLocal(today.minusDays(29)), to = endOfToday)
            StatsPeriod.MONTH_COMPARE -> TimeWindow(from = atLocal(today.withDayOfMonth(1)), to = endOfToday)
            StatsPeriod.YEAR_COMPARE -> TimeWindow(from = atLocal(today.withDayOfYear(1)), to = endOfToday)
            StatsPeriod.CUSTOM -> error("CUSTOM handled above")
        }
        val previous = when (period) {
            StatsPeriod.MONTH_COMPARE -> {
                val previousMonthEnd = today.withDayOfMonth(1).minusDays(1)
                customWindow(previousMonthEnd.withDayOfMonth(1), previousMonthEnd)
            }
            StatsPeriod.YEAR_COMPARE -> {
                val previousYearEnd = today.withDayOfYear(1).minusDays(1)
                customWindow(previousYearEnd.withDayOfYear(1), previousYearEnd)
            }
            else -> null
        }
        return StatsWindow(current = current, previous = previous)
    }

    /**
     * 本地日期 → Material3 `DatePicker` 使用的 UTC 毫秒（该库约定选中日为 UTC 零点）。
     * 与设备时区无关，避免东八区 / 西半球日期整体偏移。
     */
    fun dateToPickerMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Material3 `DatePicker` 的 UTC 毫秒 → 本地日期；与 [dateToPickerMillis] 互逆。 */
    fun pickerMillisToDate(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    companion object {
        /** 生产 adapter：系统时钟 + 当前系统时区。 */
        fun system(zone: ZoneId = ZoneId.systemDefault()): LocalTime =
            LocalTime(zone = zone, clock = Clock.system(zone))
    }
}
