package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.RecordClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 记录行副标题的「时刻」与日期时间选择器的换算是同一套口径：
 * 展示用设备时区，记录的时间就是「本地日期 + 时 + 分」，不再经过 UTC 零点。
 */
class RecordClockTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun at(zone: ZoneId, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0, nano: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute, second, nano).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `clock shows local hour and minute`() {
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals("23:40", RecordClock.clock(timestamp, shanghai))
        assertEquals("15:40", RecordClock.clock(timestamp, ZoneOffset.UTC))
    }

    @Test
    fun `time parts give the local hour and minute`() {
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)

        assertEquals(23 to 40, RecordClock.timeParts(timestamp, shanghai))
        assertEquals(15 to 40, RecordClock.timeParts(timestamp, ZoneOffset.UTC))
    }

    @Test
    fun `local date keeps the day the user saw`() {
        // 00:30（东八区）在 UTC 还是前一天 16:30：按 UTC 取日期会退回一天。
        val timestamp = at(shanghai, 2026, 10, 22, 0, 30)

        assertEquals(LocalDate.of(2026, 10, 22), RecordClock.localDate(timestamp, shanghai))
    }

    @Test
    fun `picking a moment combines the chosen date and wheels`() {
        val updated = RecordClock.atLocal(LocalDate.of(2026, 10, 25), 7, 15, shanghai)

        assertEquals(
            LocalDateTime.of(2026, 10, 25, 7, 15),
            Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime(),
        )
        assertEquals("07:15", RecordClock.clock(updated, shanghai))
    }

    @Test
    fun `picking a moment clears seconds and milliseconds`() {
        val updated = RecordClock.atLocal(LocalDate.of(2026, 10, 25), 0, 5, shanghai)

        val local = Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime()
        assertEquals(0, local.second)
        assertEquals(0, local.nano)
    }

    @Test
    fun `picking a late time keeps the same day`() {
        val updated = RecordClock.atLocal(LocalDate.of(2026, 10, 22), 23, 59, shanghai)

        assertEquals(
            LocalDateTime.of(2026, 10, 22, 23, 59),
            Instant.ofEpochMilli(updated).atZone(shanghai).toLocalDateTime(),
        )
    }

    @Test
    fun `picking a moment holds in a negative-offset zone`() {
        val updated = RecordClock.atLocal(LocalDate.of(2026, 10, 22), 5, 5, newYork)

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
        val timestamp = at(shanghai, 2026, 10, 22, 23, 40)
        val date = RecordClock.localDate(timestamp, shanghai)
        val (hour, minute) = RecordClock.timeParts(timestamp, shanghai)

        assertEquals(timestamp, RecordClock.atLocal(date, hour, minute, shanghai))
    }

    @Test
    fun `date round trip holds for a negative-offset zone`() {
        // 纽约 23:40（UTC-4）在 UTC 已是次日 03:40：不按本地日期取就会整体退一天。
        val timestamp = at(newYork, 2026, 10, 22, 23, 40)

        assertEquals(LocalDate.of(2026, 10, 22), RecordClock.localDate(timestamp, newYork))

        val updated = RecordClock.atLocal(LocalDate.of(2026, 10, 25), 23, 40, newYork)
        assertEquals(
            LocalDateTime.of(2026, 10, 25, 23, 40),
            Instant.ofEpochMilli(updated).atZone(newYork).toLocalDateTime(),
        )
    }
}
