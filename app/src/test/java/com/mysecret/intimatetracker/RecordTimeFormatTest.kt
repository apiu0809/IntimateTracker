package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.ui.component.formatRecordClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 记录时刻的 UI 格式化：换算（按本地时区取时分）交给 [LocalTime]，格式固定 "HH:mm"。
 *
 * 记录行 / 详情副标题 / 编辑页副标题共用同一个格式，避免东八区与西半球出现
 * 「日期对了、时刻差 8 小时」或「跨午夜整体退一天」的分叉。
 */
class RecordTimeFormatTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun at(
        zone: ZoneId,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute, second)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun localTime(zone: ZoneId): LocalTime =
        LocalTime(zone = zone, clock = Clock.fixed(Instant.parse("2026-10-22T12:00:00Z"), zone))

    @Test
    fun `formats the local hour and minute`() {
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals("23:40", formatRecordClock(timestamp, localTime(shanghai)))
    }

    @Test
    fun `pads single digit hours and minutes`() {
        val time = localTime(shanghai)

        assertEquals("00:05", formatRecordClock(at(shanghai, 2026, 10, 22, 0, 5), time))
        assertEquals("07:09", formatRecordClock(at(shanghai, 2026, 10, 22, 7, 9), time))
    }

    @Test
    fun `clock is minute granularity and drops seconds`() {
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40, second = 59)

        assertEquals("23:40", formatRecordClock(timestamp, localTime(shanghai)))
    }

    @Test
    fun `converts with the injected zone instead of UTC`() {
        // 上海 23:40 对应 UTC 当天 15:40：不能把 UTC 的时 / 分直接当本地时刻。
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals("23:40", formatRecordClock(timestamp, localTime(shanghai)))
        assertEquals("15:40", formatRecordClock(timestamp, localTime(ZoneOffset.UTC)))
    }

    @Test
    fun `crosses midnight in a negative offset zone`() {
        // 纽约 23:40（UTC-4）在 UTC 已是次日 03:40：按本地时区取时刻才不会差一天。
        val timestamp = at(newYork, 2026, 10, 22, 23, 40)

        assertEquals("23:40", formatRecordClock(timestamp, localTime(newYork)))
        assertEquals("03:40", formatRecordClock(timestamp, localTime(ZoneOffset.UTC)))
    }

    @Test
    fun `picked moment formats back to what the wheels showed`() {
        val time = localTime(shanghai)
        val picked = time.atLocal(LocalDate.of(2026, 10, 25), 7, 15)

        assertEquals("07:15", formatRecordClock(picked, time))
    }
}
