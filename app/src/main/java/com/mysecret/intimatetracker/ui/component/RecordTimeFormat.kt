package com.mysecret.intimatetracker.ui.component

import com.mysecret.intimatetracker.domain.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val recordClockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE)

/**
 * 记录时刻 → "HH:mm"（按 [time] 的本地时区）。
 *
 * 换算交给本地时间 module（[LocalTime.localDateTime]），格式化留在 UI：
 * 记录行、详情页副标题、编辑页副标题都走这一处，不再各自拼时间格式。
 */
fun formatRecordClock(timestamp: Long, time: LocalTime = LocalTime.system()): String =
    recordClockFormat.format(time.localDateTime(timestamp))
