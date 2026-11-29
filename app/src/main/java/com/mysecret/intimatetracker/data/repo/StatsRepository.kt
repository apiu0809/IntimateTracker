package com.mysecret.intimatetracker.data.repo

import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.CountItem
import com.mysecret.intimatetracker.data.db.IdLabel
import com.mysecret.intimatetracker.domain.withDeletedMarker
import kotlinx.coroutines.flow.first
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class NamedCount(val name: String, val count: Int, val percent: Double)

data class MonthPoint(val label: String, val value: Int)

/**
 * 主动方枚举 → 统计页中文名。
 *
 * 必须覆盖主动方的全部取值：`named()` 遇到没有名字的 key 会直接丢掉，
 * 新增枚举值忘了同步就会让它从「主动方」统计里静默消失（`InitiatorLabelsTest` 兜底）。
 */
internal val INITIATOR_LABELS = mapOf(
    "ME" to "我",
    "PARTNER" to "伴侣",
    "BOTH" to "双方",
    "NATURAL" to "自然发生",
)

data class StatsSnapshot(
    val total: Int = 0,
    val partnerCount: Int = 0,
    val solo: Int = 0,
    val avgSatisfaction: Double = 0.0,
    val avgDuration: Int = 0,
    val totalDuration: Int = 0,
    val protectionRate: Double = 0.0,
    val myOrgasm: Int = 0,
    val partnerOrgasm: Int = 0,
    val avgMyOrgasm: Double = 0.0,
    val avgPartnerOrgasm: Double = 0.0,
    val types: List<NamedCount> = emptyList(),
    val locations: List<NamedCount> = emptyList(),
    val positions: List<NamedCount> = emptyList(),
    val toys: List<NamedCount> = emptyList(),
    val initiators: List<NamedCount> = emptyList(),
    /** 周一..周日 的计数（7 项） */
    val weekdays: List<Int> = List(7) { 0 },
    val filledTypes: Int = 0,
    val filledLocations: Int = 0,
    val filledPositions: Int = 0,
    val filledToys: Int = 0,
    val monthActivities: List<MonthPoint> = emptyList(),
    val monthDurations: List<MonthPoint> = emptyList(),
    val monthOrgasms: List<MonthPoint> = emptyList(),
    val partnerActivities: List<NamedCount> = emptyList(),
)


@Singleton
class StatsRepository @Inject constructor(
    private val db: AppDatabase,
) {

    /**
     * 一次统计查询。
     *
     * - [partnerId] 非空：只统计与该伴侣关联的记录
     * - [soloOnly]：只统计一个人（`is_solo = 1`）的记录
     *
     * 两者互斥；都为默认值时统计全部记录（含一个人）。
     */
    suspend fun load(
        from: Long,
        to: Long,
        partnerId: String?,
        soloOnly: Boolean = false,
    ): StatsSnapshot {
        val dao = db.statsDao()
        val total = dao.total(from, to, partnerId, soloOnly)
        val solo = dao.soloCount(from, to, partnerId, soloOnly)
        val nonSolo = (total - solo).coerceAtLeast(0)

        val duration = dao.durationStats(from, to, partnerId, soloOnly)
        val satisfaction = dao.satisfactionStats(from, to, partnerId, soloOnly)
        val orgasm = dao.orgasmStats(from, to, partnerId, soloOnly)
        val ratedCount = dao.protectionRisked(from, to, partnerId, soloOnly)
        val protectedCount = dao.protectionUsed(from, to, partnerId, soloOnly)

        // 统计走「历史真相」：已删除的字典项仍参与排行，名字后加「（已删除）」；
        // 已彻底删除（物理删行）的项用关联快照补名，排行与分母都不缩水。
        val typeNames = historyNames(
            db.sexTypeDao().all().associate { it.id to it.name.withDeletedMarker(it.deletedAt != null) },
            db.recordDao().sexTypeHistoryLabels(),
        )
        val locationNames = historyNames(
            db.locationDao().all().associate { it.id to it.name.withDeletedMarker(it.deletedAt != null) },
            db.recordDao().locationHistoryLabels(),
        )
        val positionNames = historyNames(
            db.positionDao().all().associate { it.id to it.name.withDeletedMarker(it.deletedAt != null) },
            db.recordDao().positionHistoryLabels(),
        )
        val toyNames = historyNames(
            db.toyDao().all().associate { it.id to it.name.withDeletedMarker(it.deletedAt != null) },
            db.recordDao().toyHistoryLabels(),
        )
        val partnerNames = db.partnerDao().all().associate { it.id to it.name }

        val withLocation = dao.recordsWithLocation(from, to, partnerId, soloOnly)
        val withPosition = dao.recordsWithPosition(from, to, partnerId, soloOnly)
        val withToy = dao.recordsWithToy(from, to, partnerId, soloOnly)

        val weekdayRows = dao.weekdayCounts(from, to, partnerId, soloOnly).associate { it.weekday to it.count }
        val weekdays = (0..6).map { index ->
            // UI 顺序：周一..周日；SQL weekday: 0=周日
            val sqlDay = if (index == 6) 0 else index + 1
            weekdayRows[sqlDay] ?: 0
        }

        return StatsSnapshot(
            total = total,
            partnerCount = dao.partnerCount(from, to, partnerId, soloOnly),
            solo = solo,
            avgSatisfaction = round1(satisfaction.total.orZero(), satisfaction.count.orZero()),
            avgDuration = (duration.total.orZero().toDouble() / duration.count.orZero().coerceAtLeast(1)).toInt(),
            totalDuration = duration.total.orZero(),
            protectionRate = if (ratedCount == 0) 0.0 else protectedCount * 100.0 / ratedCount,
            myOrgasm = orgasm.total.orZero(),
            partnerOrgasm = orgasm.count.orZero(),
            avgMyOrgasm = round1(orgasm.total.orZero(), total),
            avgPartnerOrgasm = round1(orgasm.count.orZero(), nonSolo),
            types = named(dao.typeCounts(from, to, partnerId, soloOnly), typeNames, total),
            locations = named(dao.locationCounts(from, to, partnerId, soloOnly), locationNames, withLocation),
            positions = named(dao.positionCounts(from, to, partnerId, soloOnly), positionNames, withPosition),
            toys = named(dao.toyCounts(from, to, partnerId, soloOnly), toyNames, withToy),
            initiators = named(
                dao.initiatorCounts(from, to, partnerId, soloOnly),
                INITIATOR_LABELS,
                dao.initiatorCounts(from, to, partnerId, soloOnly).sumOf { it.count },
            ),
            weekdays = weekdays,
            filledTypes = total,
            filledLocations = withLocation,
            filledPositions = withPosition,
            filledToys = withToy,
            monthActivities = dao.monthCounts(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            monthDurations = dao.monthDurations(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            monthOrgasms = dao.monthOrgasms(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            partnerActivities = named(dao.observePartnerActivity(from, to, partnerId, soloOnly).first(), partnerNames, total),
        )
    }

    private fun named(rows: List<CountItem>, names: Map<String, String>, denominator: Int): List<NamedCount> =
        rows.mapNotNull { row ->
            val id = row.itemKey ?: return@mapNotNull null
            val name = names[id] ?: return@mapNotNull null
            NamedCount(
                name = name,
                count = row.count,
                percent = if (denominator <= 0) 0.0 else row.count * 100.0 / denominator,
            )
        }

    /**
     * 已彻底删除（物理删行）的字典项不在字典表里，用关联快照补名字并标「（已删除）」，
     * 保证统计排行不因「彻底删除」少一项、占比分母也不变。
     */
    private fun historyNames(current: Map<String, String>, history: List<IdLabel>): Map<String, String> {
        if (history.isEmpty()) return current
        val missing = history.mapNotNull { row ->
            if (row.id in current) return@mapNotNull null
            val name = row.label?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            row.id to name.withDeletedMarker(true)
        }
        return if (missing.isEmpty()) current else current + missing.toMap()
    }

    private fun Int?.orZero(): Int = this ?: 0

    private fun round1(value: Int, count: Int): Double {
        if (count <= 0) return 0.0
        return String.format(Locale.US, "%.1f", value.toDouble() / count).toDouble()
    }
}
