package com.mysecret.intimatetracker.data.repo

import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.WhoSelection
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
     * 一次统计：按时间范围加载原始数据，再交给纯函数 [StatsReport.build] 计算。
     *
     * - [who]：日历 / 历史 / 统计统一的多选「和谁」；无选择 = 全部，多选 = OR，
     *   「一个人」可与伴侣同选。筛选作用于**记录**。
     * - [time]：星期、月度序列与本地日期换算统一走本地时间 module（时钟 seam 在它里面）。
     */
    suspend fun load(
        from: Long,
        to: Long,
        who: WhoSelection,
        time: LocalTime = LocalTime.system(),
    ): StatsSnapshot {
        val dao = db.statsDao()
        return StatsReport.build(
            records = dao.recordsBetween(from, to),
            dictionaryRefs = dao.dictionaryRefsBetween(from, to),
            partnerRefs = dao.partnerRefsBetween(from, to),
            partners = db.partnerDao().allForSync(),
            who = who,
            time = time,
        )
    }
}
