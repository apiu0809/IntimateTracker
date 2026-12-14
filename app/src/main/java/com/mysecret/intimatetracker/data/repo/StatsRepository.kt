package com.mysecret.intimatetracker.data.repo

import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.CountItem
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.DictionaryRefRow
import com.mysecret.intimatetracker.data.db.KindIdLabel
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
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

        // 统计走「历史真相」：字典项即使软删/彻底删除也仍参与排行；
        // 彻底删除后名字来自关联快照。展示不标「（已删除）」；同名旧项与新项按归一化名字合并。
        val dictionary = db.dictionaryDao().all()
        val dictionaryByKind = dictionary.groupBy { it.kind }
        val historyLabels = db.recordDao().dictionaryHistoryLabels().groupBy { it.kind }
        val dictionaryRefs = dao.dictionaryRefs(from, to, partnerId, soloOnly).groupBy { it.kind }
        val typeStat = collectDictionary(
            rows = dictionaryRefs[DictionaryKind.SEX_TYPE.key].orEmpty(),
            current = dictionaryByKind[DictionaryKind.SEX_TYPE.key].orEmpty(),
            history = historyLabels[DictionaryKind.SEX_TYPE.key].orEmpty(),
        )
        val locationStat = collectDictionary(
            rows = dictionaryRefs[DictionaryKind.LOCATION.key].orEmpty(),
            current = dictionaryByKind[DictionaryKind.LOCATION.key].orEmpty(),
            history = historyLabels[DictionaryKind.LOCATION.key].orEmpty(),
        )
        val positionStat = collectDictionary(
            rows = dictionaryRefs[DictionaryKind.POSITION.key].orEmpty(),
            current = dictionaryByKind[DictionaryKind.POSITION.key].orEmpty(),
            history = historyLabels[DictionaryKind.POSITION.key].orEmpty(),
        )
        val toyStat = collectDictionary(
            rows = dictionaryRefs[DictionaryKind.TOY.key].orEmpty(),
            current = dictionaryByKind[DictionaryKind.TOY.key].orEmpty(),
            history = historyLabels[DictionaryKind.TOY.key].orEmpty(),
        )
        val filledLocations = locationStat.filled
        val filledPositions = positionStat.filled
        val filledToys = toyStat.filled

        val partnerNames = db.partnerDao().all().associate { it.id to it.name }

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
            types = namedDictionary(typeStat, total),
            locations = namedDictionary(locationStat, filledLocations),
            positions = namedDictionary(positionStat, filledPositions),
            toys = namedDictionary(toyStat, filledToys),
            initiators = named(
                dao.initiatorCounts(from, to, partnerId, soloOnly),
                INITIATOR_LABELS,
                dao.initiatorCounts(from, to, partnerId, soloOnly).sumOf { it.count },
            ),
            weekdays = weekdays,
            filledTypes = total,
            filledLocations = filledLocations,
            filledPositions = filledPositions,
            filledToys = filledToys,
            monthActivities = dao.monthCounts(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            monthDurations = dao.monthDurations(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            monthOrgasms = dao.monthOrgasms(from, to, partnerId, soloOnly).map { MonthPoint(it.month, it.count) },
            partnerActivities = named(dao.observePartnerActivity(from, to, partnerId, soloOnly).first(), partnerNames, total),
        )
    }

    private data class DictionaryStat(
        val names: Map<String, String>,
        val counts: Map<String, Int>,
        val filled: Int,
    )

    /**
     * 收集一个 kind 的字典统计：
     * - [DictionaryStat.filled]：填写了该类关联的记录数（地点/姿势/玩具分母）；
     * - 名称按归一化 key 合并；同一条记录同时关联“旧的已彻底删除同名项”和“新建同名项”时，
     *   合并后的这一项只计 1 条记录，避免 count 大于分母；
     * - 展示名优先取当前项名字（active > 软删），其次取关联快照里的最后已知名字。
     */
    private fun collectDictionary(
        rows: List<DictionaryRefRow>,
        current: List<DictionaryEntity>,
        history: List<KindIdLabel>,
    ): DictionaryStat {
        if (rows.isEmpty()) return DictionaryStat(emptyMap(), emptyMap(), 0)
        val currentById = current.associateBy { it.id }
        val historyById = history.associateBy { it.id }
        val names = HashMap<String, Pair<String, Int>>()
        val counts = HashMap<String, Int>()
        val seenRecords = HashSet<Pair<String, String>>()
        val filledRecords = HashSet<String>()

        rows.forEach { row ->
            filledRecords += row.recordId
            val currentItem = currentById[row.itemId]
            val name = currentItem?.name
                ?: historyById[row.itemId]?.label?.takeIf { it.isNotBlank() }
                ?: return@forEach
            val key = dictionaryNameKey(name)
            if (key.isEmpty()) return@forEach
            val priority = when {
                currentItem == null -> 1
                currentItem.deletedAt == null -> 3
                else -> 2
            }
            val existing = names[key]
            if (existing == null || priority > existing.second) names[key] = name to priority
            if (seenRecords.add(row.recordId to key)) {
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return DictionaryStat(
            names = names.mapValues { (_, value) -> value.first },
            counts = counts,
            filled = filledRecords.size,
        )
    }

    private fun namedDictionary(stat: DictionaryStat, denominator: Int): List<NamedCount> =
        stat.counts.map { (key, count) ->
            NamedCount(
                name = stat.names[key] ?: key,
                count = count,
                percent = if (denominator <= 0) 0.0 else count * 100.0 / denominator,
            )
        }.sortedWith(compareByDescending<NamedCount> { it.count }.thenBy { it.name })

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

    private fun Int?.orZero(): Int = this ?: 0

    private fun round1(value: Int, count: Int): Double {
        if (count <= 0) return 0.0
        return String.format(Locale.US, "%.1f", value.toDouble() / count).toDouble()
    }
}
