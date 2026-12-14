package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.StatsPeriod
import com.mysecret.intimatetracker.domain.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 本地时间 module 的纯 JVM 规则：
 * - epoch ↔ 本地日期/时刻的换算按传入时区，不经过 UTC 零点；
 * - 日/月/自订范围是闭区间，日终按「次日 00:00 - 1ms」，不假设每天 24 小时；
 * - 统计 6 种期间与上一区间全部由 module 计算，系统时钟通过 `Clock` seam 注入；
 * - Material3 DatePicker 的 UTC 毫秒桥接固定为 UTC 零点，不随设备时区漂移。
 */
class LocalTimeTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun at(
        zone: ZoneId,
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
        second: Int = 0,
        nano: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute, second, nano)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun localTime(
        zone: ZoneId = shanghai,
        now: Long = at(zone, 2026, 10, 22, 12, 0),
    ): LocalTime = LocalTime(zone = zone, clock = Clock.fixed(Instant.ofEpochMilli(now), zone))

    private fun localDate(zone: ZoneId, timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    // ---------------------------------------------------------------------
    // epoch ↔ 本地日期 / 时刻
    // ---------------------------------------------------------------------

    @Test
    fun `local date keeps the day the user saw`() {
        // 00:30（东八区）在 UTC 还是前一天 16:30：按 UTC 取日期会退回一天。
        val timestamp = at(shanghai, 2026, 10, 22, 0, 30)

        assertEquals(LocalDate.of(2026, 10, 22), localTime(shanghai).localDate(timestamp))
        assertEquals(LocalDate.of(2026, 10, 21), localTime(ZoneOffset.UTC).localDate(timestamp))
    }

    @Test
    fun `local date round trip holds in a negative-offset zone`() {
        // 纽约 23:40（UTC-4）在 UTC 已是次日 03:40：不按本地日期取就会整体退一天。
        val timestamp = at(newYork, 2026, 10, 22, 23, 40)

        assertEquals(LocalDate.of(2026, 10, 22), localTime(newYork).localDate(timestamp))
        assertEquals(LocalDate.of(2026, 10, 23), localTime(ZoneOffset.UTC).localDate(timestamp))
    }

    @Test
    fun `time parts give the local hour and minute`() {
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals(23 to 40, localTime(shanghai).timeParts(timestamp))
        assertEquals(15 to 40, localTime(ZoneOffset.UTC).timeParts(timestamp))
    }

    @Test
    fun `local month follows the local zone`() {
        // 上海 2026-01-01 00:30 对应 UTC 2025-12-31 16:30
        val timestamp = at(shanghai, 2026, 1, 1, 0, 30)

        assertEquals(YearMonth.of(2026, 1), localTime(shanghai).localMonth(timestamp))
        assertEquals(YearMonth.of(2025, 12), localTime(ZoneOffset.UTC).localMonth(timestamp))
    }

    @Test
    fun `picking a moment combines the chosen local date and wheels`() {
        val time = localTime(shanghai)
        val updated = time.atLocal(LocalDate.of(2026, 10, 25), 7, 15)

        assertEquals(
            LocalDateTime.of(2026, 10, 25, 7, 15),
            Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime(),
        )
    }

    @Test
    fun `picking a moment clears seconds and milliseconds`() {
        val updated = localTime(shanghai).atLocal(LocalDate.of(2026, 10, 25), 0, 5)
        val local = Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime()

        assertEquals(0, local.second)
        assertEquals(0, local.nano)
    }

    @Test
    fun `picking a late time keeps the same day`() {
        val updated = localTime(shanghai).atLocal(LocalDate.of(2026, 10, 22), 23, 59)

        assertEquals(
            LocalDateTime.of(2026, 10, 22, 23, 59),
            Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime(),
        )
    }

    @Test
    fun `picking a moment holds in a negative-offset zone`() {
        val updated = localTime(newYork).atLocal(LocalDate.of(2026, 10, 22), 5, 5)

        assertEquals(
            LocalDateTime.of(2026, 10, 22, 5, 5),
            Instant.ofEpochMilli(updated).atZone(newYork).toLocalDateTime(),
        )
        // 同一天的 05:05（UTC-4）对应 09:05Z，日期没有跨到 10/23。
        assertEquals(
            LocalDateTime.of(2026, 10, 22, 9, 5),
            Instant.ofEpochMilli(updated).atZone(ZoneOffset.UTC).toLocalDateTime(),
        )
    }

    @Test
    fun `opening and confirming the same moment keeps the record`() {
        val time = localTime(shanghai)
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals(
            timestamp,
            time.atLocal(time.localDate(timestamp), time.timeParts(timestamp).first, time.timeParts(timestamp).second),
        )
    }

    // ---------------------------------------------------------------------
    // 日 / 月 / 自订范围与 DST
    // ---------------------------------------------------------------------

    @Test
    fun `day window is an inclusive local day`() {
        val time = localTime(shanghai)
        val day = LocalDate.of(2026, 10, 22)
        val window = time.dayWindow(day)

        assertEquals(at(shanghai, 2026, 10, 22, 0, 0), window.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.to)
        assertEquals(86_400_000L, window.to - window.from + 1)
    }

    @Test
    fun `day window follows DST instead of a fixed 24 hours`() {
        val time = localTime(newYork)
        val springForward = time.dayWindow(LocalDate.of(2026, 3, 8))
        val fallBack = time.dayWindow(LocalDate.of(2026, 11, 1))

        assertEquals(LocalDate.of(2026, 3, 8), localDate(newYork, springForward.from))
        assertEquals(LocalDate.of(2026, 3, 8), localDate(newYork, springForward.to))
        assertEquals(LocalDate.of(2026, 3, 9), localDate(newYork, springForward.to + 1))
        assertEquals("春季拨快当天只有 23 小时", 23 * 3_600_000L, springForward.to - springForward.from + 1)

        assertEquals(LocalDate.of(2026, 11, 1), localDate(newYork, fallBack.from))
        assertEquals(LocalDate.of(2026, 11, 1), localDate(newYork, fallBack.to))
        assertEquals(LocalDate.of(2026, 11, 2), localDate(newYork, fallBack.to + 1))
        assertEquals("秋季拨慢当天有 25 小时", 25 * 3_600_000L, fallBack.to - fallBack.from + 1)
    }

    @Test
    fun `month window covers the whole local month including DST`() {
        val time = localTime(newYork)
        val window = time.monthWindow(YearMonth.of(2026, 3))

        assertEquals(LocalDate.of(2026, 3, 1), localDate(newYork, window.from))
        assertEquals(LocalDate.of(2026, 3, 31), localDate(newYork, window.to))
        assertEquals(LocalDate.of(2026, 4, 1), localDate(newYork, window.to + 1))
        assertEquals("31 天里拨快 1 小时", 31 * 86_400_000L - 3_600_000L, window.to - window.from + 1)
    }

    @Test
    fun `month window handles leap february and a year boundary`() {
        val time = localTime(shanghai)

        val leapFeb = time.monthWindow(YearMonth.of(2028, 2))
        assertEquals(at(shanghai, 2028, 2, 1, 0, 0), leapFeb.from)
        assertEquals(at(shanghai, 2028, 2, 29, 23, 59, 59, 999_000_000), leapFeb.to)
        assertEquals(29 * 86_400_000L, leapFeb.to - leapFeb.from + 1)

        val dec = time.monthWindow(YearMonth.of(2026, 12))
        assertEquals(at(shanghai, 2026, 12, 1, 0, 0), dec.from)
        assertEquals(at(shanghai, 2026, 12, 31, 23, 59, 59, 999_000_000), dec.to)
        assertEquals(at(shanghai, 2027, 1, 1, 0, 0), dec.to + 1)
    }

    @Test
    fun `custom window is inclusive on both ends`() {
        val time = localTime(shanghai)
        val window = time.customWindow(LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 12))

        assertEquals(at(shanghai, 2026, 10, 10, 0, 0), window.from)
        assertEquals(at(shanghai, 2026, 10, 12, 23, 59, 59, 999_000_000), window.to)
        assertEquals(3 * 86_400_000L, window.to - window.from + 1)
    }

    @Test
    fun `custom window normalizes a reversed date pair`() {
        val time = localTime(shanghai)

        assertEquals(
            time.customWindow(LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 12)),
            time.customWindow(LocalDate.of(2026, 10, 12), LocalDate.of(2026, 10, 10)),
        )
    }

    // ---------------------------------------------------------------------
    // 统计 6 种期间与上一时间窗（固定时钟）
    // ---------------------------------------------------------------------

    @Test
    fun `all time period ends at the end of the local today`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.ALL)

        assertEquals(TimeWindow(0L, at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000)), window.current)
        assertNull(window.previous)
    }

    @Test
    fun `last seven days starts six local days ago`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.LAST_7)

        assertEquals(at(shanghai, 2026, 10, 16, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.current.to)
        assertNull(window.previous)
    }

    @Test
    fun `last thirty days starts twenty-nine local days ago`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.LAST_30)

        assertEquals(at(shanghai, 2026, 9, 23, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.current.to)
        assertNull(window.previous)
    }

    @Test
    fun `month compare compares the current month with the previous whole month`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.MONTH_COMPARE)

        assertEquals(at(shanghai, 2026, 10, 1, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.current.to)
        assertEquals(at(shanghai, 2026, 9, 1, 0, 0), window.previous!!.from)
        assertEquals(at(shanghai, 2026, 9, 30, 23, 59, 59, 999_000_000), window.previous!!.to)
    }

    @Test
    fun `year compare compares the current year with the previous whole year`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.YEAR_COMPARE)

        assertEquals(at(shanghai, 2026, 1, 1, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.current.to)
        assertEquals(at(shanghai, 2025, 1, 1, 0, 0), window.previous!!.from)
        assertEquals(at(shanghai, 2025, 12, 31, 23, 59, 59, 999_000_000), window.previous!!.to)
    }

    @Test
    fun `custom compare uses an equal-length immediately preceding window`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(
            StatsPeriod.CUSTOM,
            customStart = LocalDate.of(2026, 10, 10),
            customEnd = LocalDate.of(2026, 10, 12),
        )

        assertEquals(at(shanghai, 2026, 10, 10, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 12, 23, 59, 59, 999_000_000), window.current.to)
        assertEquals(at(shanghai, 2026, 10, 7, 0, 0), window.previous!!.from)
        assertEquals(at(shanghai, 2026, 10, 9, 23, 59, 59, 999_000_000), window.previous!!.to)
        assertEquals(
            "上一区间与当前区间等长",
            window.current.to - window.current.from,
            window.previous!!.to - window.previous!!.from,
        )
        assertEquals("上一区间紧邻当前区间", window.current.from - 1, window.previous!!.to)
    }

    @Test
    fun `custom compare defaults to the last thirty local days`() {
        val time = localTime(shanghai)
        val window = time.statsWindow(StatsPeriod.CUSTOM)

        assertEquals(at(shanghai, 2026, 9, 23, 0, 0), window.current.from)
        assertEquals(at(shanghai, 2026, 10, 22, 23, 59, 59, 999_000_000), window.current.to)
        assertEquals(window.current.from - 30 * 86_400_000L, window.previous!!.from)
        assertEquals(window.current.from - 1, window.previous!!.to)
    }

    @Test
    fun `custom compare anchors a thirty day window when only one side is passed`() {
        val time = localTime(shanghai)

        val startOnly = time.statsWindow(StatsPeriod.CUSTOM, customStart = LocalDate.of(2026, 10, 10))
        assertEquals(LocalDate.of(2026, 10, 10), startOnly.current.let { localDate(shanghai, it.from) })
        assertEquals(LocalDate.of(2026, 11, 8), startOnly.current.let { localDate(shanghai, it.to) })
        assertEquals(LocalDate.of(2026, 9, 10), startOnly.previous!!.let { localDate(shanghai, it.from) })
        assertEquals(LocalDate.of(2026, 10, 9), startOnly.previous!!.let { localDate(shanghai, it.to) })

        val endOnly = time.statsWindow(StatsPeriod.CUSTOM, customEnd = LocalDate.of(2026, 10, 12))
        assertEquals(LocalDate.of(2026, 9, 13), endOnly.current.let { localDate(shanghai, it.from) })
        assertEquals(LocalDate.of(2026, 10, 12), endOnly.current.let { localDate(shanghai, it.to) })
        assertEquals(LocalDate.of(2026, 8, 14), endOnly.previous!!.let { localDate(shanghai, it.from) })
        assertEquals(LocalDate.of(2026, 9, 12), endOnly.previous!!.let { localDate(shanghai, it.to) })
    }

    @Test
    fun `last seven days stays aligned to local days across DST`() {
        val time = localTime(newYork, now = at(newYork, 2026, 11, 5, 12, 0))
        val window = time.statsWindow(StatsPeriod.LAST_7)

        assertEquals(LocalDate.of(2026, 10, 30), localDate(newYork, window.current.from))
        assertEquals(LocalDate.of(2026, 11, 5), localDate(newYork, window.current.to))
        assertEquals("7 个本地日里有一个 25 小时的日子", 7 * 86_400_000L + 3_600_000L, window.current.to - window.current.from + 1)
        assertNull(window.previous)
    }

    @Test
    fun `custom compare keeps equal local days aligned to day boundaries across DST`() {
        val time = localTime(newYork, now = at(newYork, 2026, 11, 5, 12, 0))
        val window = time.statsWindow(
            StatsPeriod.CUSTOM,
            customStart = LocalDate.of(2026, 10, 30),
            customEnd = LocalDate.of(2026, 11, 2),
        )

        // 10/30..11/2 跨过 11/1 秋季拨慢：当前区间按本地日界，含一个 25 小时的日子。
        assertEquals(LocalDate.of(2026, 10, 30), localDate(newYork, window.current.from))
        assertEquals(LocalDate.of(2026, 11, 2), localDate(newYork, window.current.to))
        assertEquals(4 * 86_400_000L + 3_600_000L, window.current.to - window.current.from + 1)

        // 上一区间紧邻当前区间，且同样是 4 个本地日（10/26..10/29，均 24 小时）。
        assertEquals(LocalDate.of(2026, 10, 26), localDate(newYork, window.previous!!.from))
        assertEquals(LocalDate.of(2026, 10, 29), localDate(newYork, window.previous!!.to))
        assertEquals(window.current.from - 1, window.previous!!.to)
        assertEquals(
            "自订对比按本地日数等长，不按毫秒等长",
            4L,
            ChronoUnit.DAYS.between(
                localDate(newYork, window.previous!!.from),
                localDate(newYork, window.previous!!.to),
            ) + 1,
        )
        assertEquals("上一区间 4 个本地日都是 24 小时", 4 * 86_400_000L, window.previous!!.to - window.previous!!.from + 1)
    }

    @Test
    fun `month and year compare use local calendar boundaries across DST`() {
        val time = localTime(newYork, now = at(newYork, 2026, 3, 15, 12, 0))

        val month = time.statsWindow(StatsPeriod.MONTH_COMPARE)
        assertEquals(LocalDate.of(2026, 3, 1), localDate(newYork, month.current.from))
        assertEquals(LocalDate.of(2026, 3, 15), localDate(newYork, month.current.to))
        assertEquals(LocalDate.of(2026, 2, 1), localDate(newYork, month.previous!!.from))
        assertEquals(LocalDate.of(2026, 2, 28), localDate(newYork, month.previous!!.to))

        val year = time.statsWindow(StatsPeriod.YEAR_COMPARE)
        assertEquals(LocalDate.of(2026, 1, 1), localDate(newYork, year.current.from))
        assertEquals(LocalDate.of(2026, 3, 15), localDate(newYork, year.current.to))
        assertEquals(LocalDate.of(2025, 1, 1), localDate(newYork, year.previous!!.from))
        assertEquals(LocalDate.of(2025, 12, 31), localDate(newYork, year.previous!!.to))
    }

    @Test
    fun `period windows read today from the injected clock`() {
        // 2026-01-01 00:30（上海）；真实系统时间无关。
        val newYear = at(shanghai, 2026, 1, 1, 0, 30)
        val time = localTime(shanghai, now = newYear)

        assertEquals(LocalDate.of(2026, 1, 1), time.today())
        assertEquals(newYear, time.now())

        val year = time.statsWindow(StatsPeriod.YEAR_COMPARE)
        assertEquals(at(shanghai, 2026, 1, 1, 0, 0), year.current.from)
        assertEquals(at(shanghai, 2026, 1, 1, 23, 59, 59, 999_000_000), year.current.to)
        assertEquals(at(shanghai, 2025, 1, 1, 0, 0), year.previous!!.from)
        assertEquals(at(shanghai, 2025, 12, 31, 23, 59, 59, 999_000_000), year.previous!!.to)

        val lastWeek = time.statsWindow(StatsPeriod.LAST_7)
        assertEquals(at(shanghai, 2025, 12, 26, 0, 0), lastWeek.current.from)
        assertEquals(at(shanghai, 2026, 1, 1, 23, 59, 59, 999_000_000), lastWeek.current.to)
    }

    // ---------------------------------------------------------------------
    // Material3 DatePicker 的 UTC 桥接
    // ---------------------------------------------------------------------

    @Test
    fun `date picker bridge always uses UTC midnight regardless of device zone`() {
        val date = LocalDate.of(2026, 10, 22)
        val expected = Instant.parse("2026-10-22T00:00:00Z").toEpochMilli()

        assertEquals(expected, localTime(shanghai).dateToPickerMillis(date))
        assertEquals(expected, localTime(newYork).dateToPickerMillis(date))
        assertEquals(date, localTime(shanghai).pickerMillisToDate(expected))
        assertEquals(date, localTime(newYork).pickerMillisToDate(expected))
    }

    @Test
    fun `date picker bridge round trips dates near a UTC day edge`() {
        val time = localTime(newYork)

        listOf(
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 3, 8),
            LocalDate.of(2026, 11, 1),
            LocalDate.of(2026, 12, 31),
        ).forEach { date ->
            assertEquals(date, time.pickerMillisToDate(time.dateToPickerMillis(date)))
        }
    }
}
