package com.mysecret.intimatetracker.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 记录「时刻」的展示与选择器换算。
 *
 * 记录行标题只回答「和谁」（伴侣名 / 一个人），具体时分放在副标题第一项。
 * 记录的时间本质是「本地日期 + 时 + 分」，选择器两边都按本地时区处理，
 * 不再经过「UTC 零点」这种中间表示，避免东八区落到 08:00、西半球退回前一天。
 */
object RecordClock {

    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE)

    /** 记录时刻 → "23:40"（设备时区）。 */
    fun clock(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        clockFormat.format(Instant.ofEpochMilli(timestamp).atZone(zone))

    /** 记录所在的本地日期。 */
    fun localDate(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    /** 记录时刻的时 / 分（设备时区），给滚轮做初始值。 */
    fun timeParts(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Int, Int> {
        val time = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalTime()
        return time.hour to time.minute
    }

    /**
     * 月历选中的本地日期 + 滚轮选的时 / 分 → timestamp。
     * 秒与毫秒清零：用户既然手动选过时间，就不该再带着上一笔的秒数。
     */
    fun atLocal(
        date: LocalDate,
        hour: Int,
        minute: Int,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}
