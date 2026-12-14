package com.mysecret.intimatetracker.data.sync

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * 历史快照的保留策略：只保留「有用的还原点」，而不是无限堆叠。
 *
 * 状态包很小（数据库 + 设置 + 头像，通常 1–3MB），所以可以留得比照片慷慨：
 * 最近 7 天每天一份，再往前每周一份（最多 4 份），再往前每月一份（最多 3 份）。
 * 超过这个范围的快照在每次成功备份后删除。
 */
object BackupRetention {

    data class Snapshot(val name: String, val date: LocalDate)

    private val NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val NAME_REGEX = Regex("""backup-(\d{8})\.zip""")

    /** 从 `backup-20261128.zip` 解析日期；不是历史快照返回 null。 */
    fun parse(name: String): Snapshot? {
        val day = NAME_REGEX.find(name)?.groupValues?.get(1) ?: return null
        return runCatching {
            Snapshot(name = name, date = LocalDate.parse(day, NAME_FORMAT))
        }.getOrNull()
    }

    /**
     * @param today 由调用方从本地时钟传入（不在内部读系统时钟），用于确定保留窗口
     * @return 需要删除的快照文件名
     */
    fun toDelete(snapshots: List<Snapshot>, today: LocalDate): List<String> {
        if (snapshots.isEmpty()) return emptyList()
        val sorted = snapshots.sortedWith(compareByDescending<Snapshot> { it.date }.thenByDescending { it.name })
        val keep = sorted.take(DAILY_KEEP).mapTo(mutableSetOf()) { it.name }
        val older = sorted.drop(DAILY_KEEP)

        // 再往前：每个自然周保留最新的一份，最多 WEEKLY_KEEP 周。
        older.groupBy { it.date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
            .entries
            .sortedByDescending { it.key }
            .take(WEEKLY_KEEP)
            .forEach { (_, group) -> group.maxByOrNull { it.date }?.let { keep += it.name } }

        // 更早的：每个自然月保留最新的一份，最多 MONTHLY_KEEP 月。
        older.filter { it.name !in keep }
            .groupBy { YearMonth.from(it.date) }
            .entries
            .sortedByDescending { it.key }
            .take(MONTHLY_KEEP)
            .forEach { (_, group) -> group.maxByOrNull { it.date }?.let { keep += it.name } }

        return snapshots.filterNot { it.name in keep }.map { it.name }
    }

    private const val DAILY_KEEP = 7
    private const val WEEKLY_KEEP = 4
    private const val MONTHLY_KEEP = 3
}
