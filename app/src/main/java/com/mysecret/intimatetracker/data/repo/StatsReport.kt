package com.mysecret.intimatetracker.data.repo

import com.mysecret.intimatetracker.data.db.DictionaryRefRow
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PartnerRefRow
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Protection
import com.mysecret.intimatetracker.domain.partnerDisplayName
import java.time.YearMonth
import java.util.Locale

/**
 * 统计报告：从「一次范围加载」得到的记录 / 字典关联 / 伴侣关联 / 伴侣行，纯计算全部指标。
 *
 * 不访问 DB、不读系统时间；时间口径（星期、月度）只看传入的 [LocalTime]（本地日期换算也走它）。
 * 统计口径见 `docs/ARCHITECTURE.md` §5 与 `docs/adr/0003-unified-who-selection.md`。
 */
object StatsReport {

    fun build(
        records: List<RecordEntity>,
        dictionaryRefs: List<DictionaryRefRow>,
        partnerRefs: List<PartnerRefRow>,
        partners: List<PartnerEntity>,
        who: WhoSelection,
        time: LocalTime,
    ): StatsSnapshot {
        // DAO 已按 deleted_at IS NULL 过滤；纯函数再兜底一次，保证直接喂原始数据也不会把软删记录算进来。
        val liveRecords = records.filter { it.deletedAt == null }
        val refsByRecord = partnerRefs.groupBy { it.recordId }

        // 「和谁」筛选作用于记录：无选择命中全部；多选 OR；一个人 = 没有任何伴侣关联。
        // 关联行会保留已彻底删除的伴侣，所以这里用全部 partner refs 判定（与 matchesWho 口径一致）。
        //
        // 作用域内按「时间 → 记录 id」排序，不依赖调用方传入顺序：
        // 合并同名项 / 同一伴侣的 label 不一致时，展示名取最早一条记录上的 label（历史真相里旧名优先）。
        val scoped = liveRecords
            .filter { record ->
                who.matches(refsByRecord[record.id].orEmpty().map { it.partnerId })
            }
            .sortedWith(compareBy({ it.timestamp }, { it.id }))

        val scopedIds = scoped.mapTo(HashSet()) { it.id }
        // 按 scoped 记录顺序排列字典关联，确保同名合并的展示名取「最早记录上先出现的 label」，
        // 不依赖调用方传入 dictionaryRefs 的顺序（生产 DAO 已按时间排好，这里兜底）。
        val recordOrder = scoped.withIndex().associate { (index, record) -> record.id to index }
        val dictionaryRefsByKind = dictionaryRefs
            .filter { it.recordId in scopedIds }
            .sortedBy { recordOrder.getValue(it.recordId) }
            .groupBy { it.kind }

        val total = scoped.size
        val solo = scoped.count { refsByRecord[it.id].isNullOrEmpty() }
        val nonSolo = (total - solo).coerceAtLeast(0)

        val durations = scoped.mapNotNull { it.durationMinutes }
        val totalDuration = durations.sum()
        val avgDuration = (totalDuration.toDouble() / durations.size.coerceAtLeast(1)).toInt()

        val satisfactions = scoped.mapNotNull { it.satisfaction }
        val avgSatisfaction = round1(satisfactions.sum(), satisfactions.size)

        val myOrgasm = scoped.sumOf { it.myOrgasmCount }
        val partnerOrgasm = scoped.sumOf { it.partnerOrgasmCount }

        // 防护：只算「有伴侣关联 + 填了 YES / NO」的记录；UNKNOWN 与未填不进分母。
        val ratedProtection = scoped.filter { record ->
            refsByRecord[record.id].orEmpty().isNotEmpty() &&
                record.protectionUsed != null &&
                record.protectionUsed != Protection.UNKNOWN
        }
        val protectedCount = ratedProtection.count { it.protectionUsed == Protection.YES }
        val protectionRate = if (ratedProtection.isEmpty()) {
            0.0
        } else {
            protectedCount * 100.0 / ratedProtection.size
        }

        val typeStat = collectDictionary(dictionaryRefsByKind[DictionaryKind.SEX_TYPE.key].orEmpty())
        val locationStat = collectDictionary(dictionaryRefsByKind[DictionaryKind.LOCATION.key].orEmpty())
        val positionStat = collectDictionary(dictionaryRefsByKind[DictionaryKind.POSITION.key].orEmpty())
        val toyStat = collectDictionary(dictionaryRefsByKind[DictionaryKind.TOY.key].orEmpty())

        val initiatorCounts = scoped.mapNotNull { it.initiator }.groupingBy { it.name }.eachCount()
        val filledInitiators = scoped.count { it.initiator != null }

        // 星期与月度都按传入时区的本地日期算；月度序列只列「有记录」的月份（升序），
        // 时长 / 高潮为 0 的月份也给点（与旧 SQL 按月 GROUP BY 的结果一致）。
        val weekdays = IntArray(7)
        val activityByMonth = HashMap<YearMonth, Int>()
        val durationByMonth = HashMap<YearMonth, Int>()
        val orgasmByMonth = HashMap<YearMonth, Int>()
        scoped.forEach { record ->
            val localDate = time.localDate(record.timestamp)
            weekdays[localDate.dayOfWeek.value - 1] += 1 // 0=周一 … 6=周日
            val month = YearMonth.from(localDate)
            activityByMonth[month] = (activityByMonth[month] ?: 0) + 1
            durationByMonth[month] = (durationByMonth[month] ?: 0) + (record.durationMinutes ?: 0)
            orgasmByMonth[month] = (orgasmByMonth[month] ?: 0) + record.myOrgasmCount
        }
        val months = activityByMonth.keys.sorted()

        val partnerActivities = partnerActivities(
            scoped = scoped,
            refsByRecord = refsByRecord,
            partners = partners,
            total = total,
        )

        return StatsSnapshot(
            total = total,
            partnerCount = partnerActivities.size,
            solo = solo,
            avgSatisfaction = avgSatisfaction,
            avgDuration = avgDuration,
            totalDuration = totalDuration,
            protectionRate = protectionRate,
            myOrgasm = myOrgasm,
            partnerOrgasm = partnerOrgasm,
            avgMyOrgasm = round1(myOrgasm, total),
            avgPartnerOrgasm = round1(partnerOrgasm, nonSolo),
            types = namedDictionary(typeStat, denominator = total),
            locations = namedDictionary(locationStat, denominator = locationStat.filled),
            positions = namedDictionary(positionStat, denominator = positionStat.filled),
            toys = namedDictionary(toyStat, denominator = toyStat.filled),
            initiators = initiatorRanking(initiatorCounts, filledInitiators),
            weekdays = weekdays.toList(),
            // 页头「有 X 条填了这项」展示的是填了类型的记录数；类型百分比分母仍是 total。
            filledTypes = typeStat.filled,
            filledLocations = locationStat.filled,
            filledPositions = positionStat.filled,
            filledToys = toyStat.filled,
            monthActivities = months.map { MonthPoint(it.toString(), activityByMonth.getValue(it)) },
            monthDurations = months.map { MonthPoint(it.toString(), durationByMonth.getValue(it)) },
            monthOrgasms = months.map { MonthPoint(it.toString(), orgasmByMonth.getValue(it)) },
            partnerActivities = partnerActivities,
        )
    }

    private data class DictionaryStat(
        val names: Map<String, String>,
        val counts: Map<String, Int>,
        val filled: Int,
    )

    /**
     * 一个 kind 的字典统计：
     * - `filled`：填写了该类关联的记录数（同一记录关联多个同类项也只算 1）；
     * - 展示名直接取关联 label（历史真相）；按 `dictionaryNameKey` 归一化合并同名项，
     *   展示名取最早一条记录上先出现的 label（作用域按时间排序）；
     * - 按 `(recordId, nameKey)` 对记录去重：同一条记录同时关联旧 / 新同名项时只计 1 条；
     * - 空白 label 不计排行，但该记录仍算「有该类关联」（filled 计入）。
     */
    private fun collectDictionary(rows: List<DictionaryRefRow>): DictionaryStat {
        if (rows.isEmpty()) return DictionaryStat(emptyMap(), emptyMap(), 0)
        val names = HashMap<String, String>()
        val counts = HashMap<String, Int>()
        val seenRecords = HashSet<Pair<String, String>>()
        val filledRecords = HashSet<String>()

        rows.forEach { row ->
            filledRecords += row.recordId
            val name = row.label
            val key = dictionaryNameKey(name)
            if (key.isEmpty()) return@forEach
            names.putIfAbsent(key, name)
            if (seenRecords.add(row.recordId to key)) {
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return DictionaryStat(
            names = names,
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

    /**
     * 主动方排行：只有非空 initiator 进分母；顺序按 [INITIATOR_LABELS]（我 / 伴侣 / 双方 / 自然发生），
     * 排除 0 计数项；百分比分母 = 填了主动方的记录数。
     */
    private fun initiatorRanking(counts: Map<String, Int>, filled: Int): List<NamedCount> =
        INITIATOR_LABELS.mapNotNull { (key, label) ->
            val count = counts[key] ?: 0
            if (count == 0) {
                null
            } else {
                NamedCount(
                    name = label,
                    count = count,
                    percent = if (filled <= 0) 0.0 else count * 100.0 / filled,
                )
            }
        }

    /**
     * 伴侣人数 / 排行：作用域内每条记录关联的伴侣各计 1。
     *
     * 口径（用户确认）：
     * - 只要 `partners`（`partnerDao().allForSync()`，含已删 / 已归档）里还有这一行就计入；
     *   彻底删除（物理删行）的伴侣不计入；无筛选时同样计入。
     * - 排行名 = 关联 label + `partnerDisplayName(label, deleted)`：已删带「（已删除）」，
     *   已归档不带后缀；不回查父行当前名（label 即真相）。
     * - 同一条记录同时关联旧 / 同名项时按伴侣 id 只计一次；百分比分母 = total；
     *   按 count 降序、name 升序。`partnerCount` 与排行条目数一致。
     * - 同一伴侣在不同记录上的 label 若不一致（绕过 module 直改数据），取最早一条记录上的 label
     *   （作用域按时间排序），与字典同名合并的「先出现者作展示名」规则一致。
     */
    private fun partnerActivities(
        scoped: List<RecordEntity>,
        refsByRecord: Map<String, List<PartnerRefRow>>,
        partners: List<PartnerEntity>,
        total: Int,
    ): List<NamedCount> {
        val rowsById = partners.associateBy { it.id }
        val labelsById = HashMap<String, String>()
        val counts = LinkedHashMap<String, Int>()
        scoped.forEach { record ->
            refsByRecord[record.id].orEmpty()
                .distinctBy { it.partnerId }
                .forEach { ref ->
                    if (ref.partnerId !in rowsById) return@forEach
                    labelsById.putIfAbsent(ref.partnerId, ref.label)
                    counts[ref.partnerId] = (counts[ref.partnerId] ?: 0) + 1
                }
        }
        return counts.map { (partnerId, count) ->
            val row = rowsById.getValue(partnerId)
            NamedCount(
                name = partnerDisplayName(
                    label = labelsById.getValue(partnerId),
                    deleted = row.deletedAt != null,
                ),
                count = count,
                percent = if (total <= 0) 0.0 else count * 100.0 / total,
            )
        }.sortedWith(compareByDescending<NamedCount> { it.count }.thenBy { it.name })
    }

    private fun round1(value: Int, count: Int): Double {
        if (count <= 0) return 0.0
        return String.format(Locale.US, "%.1f", value.toDouble() / count).toDouble()
    }
}
