package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.DictionaryRefRow
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PartnerRefRow
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.repo.MonthPoint
import com.mysecret.intimatetracker.data.repo.NamedCount
import com.mysecret.intimatetracker.data.repo.StatsReport
import com.mysecret.intimatetracker.data.repo.StatsSnapshot
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 统计报告纯计算（JVM）：不碰 Room，直接给 [StatsReport.build] 喂记录 / 关联 / 伴侣行。
 *
 * 测试固定的 `Asia/Shanghai` 时区，覆盖 who 多选、已删 / 已归档 / 彻底删除伴侣口径、
 * 字典同名合并与记录去重、分母、主动方、星期与月度序列。
 */
class StatsReportTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val time = LocalTime(zone)

    private fun local(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun record(
        id: String,
        timestamp: Long,
        duration: Int? = null,
        satisfaction: Int? = null,
        initiator: Initiator? = null,
        protection: Protection? = null,
        myOrgasm: Int = 0,
        partnerOrgasm: Int = 0,
        deleted: Boolean = false,
    ) = RecordEntity(
        id = id,
        timestamp = timestamp,
        durationMinutes = duration,
        satisfaction = satisfaction,
        initiator = initiator,
        protectionUsed = protection,
        myOrgasmCount = myOrgasm,
        partnerOrgasmCount = partnerOrgasm,
        createdAt = timestamp,
        updatedAt = timestamp,
        deletedAt = if (deleted) timestamp else null,
    )

    private fun dictRef(recordId: String, kind: DictionaryKind, label: String) =
        DictionaryRefRow(kind = kind.key, recordId = recordId, label = label)

    private fun partnerRef(recordId: String, partnerId: String, label: String) =
        PartnerRefRow(recordId = recordId, partnerId = partnerId, label = label)

    private fun partner(
        id: String,
        name: String = id,
        archived: Boolean = false,
        deleted: Boolean = false,
    ) = PartnerEntity(
        id = id,
        name = name,
        isArchived = archived,
        createdAt = 0L,
        updatedAt = 0L,
        deletedAt = if (deleted) 1L else null,
    )

    private fun report(
        records: List<RecordEntity>,
        dictionaryRefs: List<DictionaryRefRow> = emptyList(),
        partnerRefs: List<PartnerRefRow> = emptyList(),
        partners: List<PartnerEntity> = emptyList(),
        who: WhoSelection = WhoSelection(),
        time: LocalTime = this.time,
    ): StatsSnapshot = StatsReport.build(records, dictionaryRefs, partnerRefs, partners, who, time)

    // ---------------------------------------------------------------------
    // 第一片：空输入 + 无筛选的总览与伴侣排行
    // ---------------------------------------------------------------------

    @Test
    fun `empty input yields a zero snapshot`() {
        val s = report(emptyList())

        assertEquals(0, s.total)
        assertEquals(0, s.solo)
        assertEquals(0, s.partnerCount)
        assertEquals(0.0, s.avgSatisfaction, 0.0)
        assertEquals(0, s.avgDuration)
        assertEquals(0, s.totalDuration)
        assertEquals(0.0, s.protectionRate, 0.0)
        assertEquals(0, s.myOrgasm)
        assertEquals(0, s.partnerOrgasm)
        assertEquals(0.0, s.avgMyOrgasm, 0.0)
        assertEquals(0.0, s.avgPartnerOrgasm, 0.0)
        assertEquals(emptyList<NamedCount>(), s.types)
        assertEquals(emptyList<NamedCount>(), s.locations)
        assertEquals(emptyList<NamedCount>(), s.positions)
        assertEquals(emptyList<NamedCount>(), s.toys)
        assertEquals(emptyList<NamedCount>(), s.initiators)
        assertEquals(List(7) { 0 }, s.weekdays)
        assertEquals(0, s.filledTypes)
        assertEquals(0, s.filledLocations)
        assertEquals(0, s.filledPositions)
        assertEquals(0, s.filledToys)
        assertEquals(emptyList<MonthPoint>(), s.monthActivities)
        assertEquals(emptyList<MonthPoint>(), s.monthDurations)
        assertEquals(emptyList<MonthPoint>(), s.monthOrgasms)
        assertEquals(emptyList<NamedCount>(), s.partnerActivities)
    }

    /**
     * 无筛选：时间范围内所有记录（含一个人）都计入。
     * 基准：6 条记录（2 条一个人 + 4 条有伴侣，p1×2 / p2×2）。
     */
    @Test
    fun `no filter aggregates every record including solo`() {
        val records = listOf(
            // 一个人：protection 填了 YES 也不进防护分母
            record("s1", local(2025, 1, 6), duration = 10, satisfaction = 4, myOrgasm = 1, protection = Protection.YES, initiator = Initiator.ME),
            record("s2", local(2025, 1, 7), myOrgasm = 0),
            // p1 × 2
            record("r1", local(2025, 1, 8), duration = 15, satisfaction = 5, myOrgasm = 2, partnerOrgasm = 1, protection = Protection.YES, initiator = Initiator.ME),
            record("r2", local(2025, 1, 9), duration = 25, satisfaction = 4, myOrgasm = 3, partnerOrgasm = 2, protection = Protection.NO, initiator = Initiator.PARTNER),
            // p2 × 2
            record("r3", local(2025, 1, 10), myOrgasm = 1, protection = Protection.UNKNOWN),
            record("r4", local(2025, 1, 11), duration = 40, satisfaction = 5, myOrgasm = 4, partnerOrgasm = 3, initiator = Initiator.BOTH),
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p1", "馨儿"),
            partnerRef("r2", "p1", "馨儿"),
            partnerRef("r3", "p2", "丁丁"),
            partnerRef("r4", "p2", "丁丁"),
        )
        val partners = listOf(partner("p1", "馨儿"), partner("p2", "丁丁"))

        val s = report(records, partnerRefs = partnerRefs, partners = partners)

        assertEquals(6, s.total)
        assertEquals("没有伴侣关联的记录算一个人", 2, s.solo)
        assertEquals("有伴侣关联的记录数 = total - solo", 4, s.total - s.solo)

        // 时长：10 + 15 + 25 + 40 = 90，非空 4 条 → 90 / 4 = 22.5，取整沿用旧口径 22
        assertEquals(90, s.totalDuration)
        assertEquals(22, s.avgDuration)

        // 满意度：4 + 5 + 4 + 5 = 18，非空 4 条 → 4.5
        assertEquals(4.5, s.avgSatisfaction, 0.0001)

        // 高潮：自己 11 / 全部 6 条 → 1.8；伴侣 6 / 有伴侣 4 条 → 1.5
        assertEquals(11, s.myOrgasm)
        assertEquals(6, s.partnerOrgasm)
        assertEquals(1.8, s.avgMyOrgasm, 0.0001)
        assertEquals(1.5, s.avgPartnerOrgasm, 0.0001)

        // 防护：只算有伴侣且填了 YES / NO 的记录：r1 YES、r2 NO → 1 / 2 = 50%
        // （s1 是一个人不进分母；r3 UNKNOWN、r4 未填都不进分母）
        assertEquals(50.0, s.protectionRate, 0.0001)

        // 伴侣人数 / 排行：p1、p2 各 2 条；计数相同按名字升序（丁 < 馨）
        assertEquals(2, s.partnerCount)
        assertEquals(
            listOf("丁丁" to 2, "馨儿" to 2),
            s.partnerActivities.map { it.name to it.count },
        )
        assertEquals(100.0 / 3, s.partnerActivities.first().percent, 0.01)
    }

    // ---------------------------------------------------------------------
    // 第二片：who 多选 + 伴侣生命周期（已删 / 已归档计入，彻底删除不计入）
    // ---------------------------------------------------------------------

    @Test
    fun `multiple partner selections match records by or and rank every existing partner in scope`() {
        val records = listOf(
            record("r1", local(2025, 2, 3), duration = 10, satisfaction = 5, myOrgasm = 2, partnerOrgasm = 1, protection = Protection.YES, initiator = Initiator.ME),
            record("r2", local(2025, 2, 4), duration = 20, satisfaction = 4, myOrgasm = 1, partnerOrgasm = 2, protection = Protection.NO, initiator = Initiator.BOTH),
            record("r3", local(2025, 2, 5), duration = 30, satisfaction = 3, myOrgasm = 3, partnerOrgasm = 0, protection = Protection.UNKNOWN, initiator = Initiator.PARTNER),
            record("r4", local(2025, 2, 6), duration = 40, satisfaction = 2, myOrgasm = 4, partnerOrgasm = 4),
            record("r5", local(2025, 2, 7), duration = 50, satisfaction = 1, myOrgasm = 5),
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p1", "馨儿"),
            partnerRef("r2", "p1", "馨儿"),
            partnerRef("r2", "p2", "丁丁"),
            partnerRef("r3", "p2", "丁丁"),
            partnerRef("r4", "p3", "幼辞"),
        )
        val partners = listOf(partner("p1", "馨儿"), partner("p2", "丁丁"), partner("p3", "幼辞"))
        val who = WhoSelection().togglePartner("p1").togglePartner("p2")

        val s = report(records, partnerRefs = partnerRefs, partners = partners, who = who)

        assertEquals("p1 ∪ p2：r1、r2、r3 命中；r4(p3) 与 r5(一个人) 不命中", 3, s.total)
        assertEquals("命中记录都有关联", 0, s.solo)
        assertEquals(10 + 20 + 30, s.totalDuration)
        assertEquals("防护：r1 YES、r2 NO、r3 UNKNOWN → 1/2", 50.0, s.protectionRate, 0.0001)
        assertEquals("自己高潮 2+1+3=6 / 3", 2.0, s.avgMyOrgasm, 0.0001)
        assertEquals("伴侣高潮 1+2+0=3 / 有伴侣 3 条", 1.0, s.avgPartnerOrgasm, 0.0001)

        // 排行按作用域里的记录算：r2 同时关联 p1 + p2；p3 只在未命中的 r4 上 → 不计；p1/p2 各 2 条同分按名字升序。
        assertEquals(2, s.partnerCount)
        assertEquals(
            listOf("丁丁" to 2, "馨儿" to 2),
            s.partnerActivities.map { it.name to it.count },
        )
        assertEquals(2 * 100.0 / 3, s.partnerActivities.first().percent, 0.01)
    }

    @Test
    fun `solo and partner selections combine as a union`() {
        val records = listOf(
            record("s1", local(2025, 2, 10)),
            record("s2", local(2025, 2, 11)),
            record("r1", local(2025, 2, 12)),
            record("r2", local(2025, 2, 13)),
            record("r3", local(2025, 2, 14)),
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p1", "馨儿"),
            partnerRef("r2", "p1", "馨儿"),
            partnerRef("r2", "p2", "丁丁"),
            partnerRef("r3", "p2", "丁丁"),
        )
        val partners = listOf(partner("p1", "馨儿"), partner("p2", "丁丁"))
        val who = WhoSelection().togglePartner("p1").toggleSolo()

        val s = report(records, partnerRefs = partnerRefs, partners = partners, who = who)

        assertEquals("一个人 ∪ p1：s1、s2、r1、r2 命中；r3 只有 p2", 4, s.total)
        assertEquals("命中的一个人记录数", 2, s.solo)
        assertEquals("r2 同时关联的 p2 也计入排行", 2, s.partnerCount)
        assertEquals(
            listOf("馨儿" to 2, "丁丁" to 1),
            s.partnerActivities.map { it.name to it.count },
        )
        assertEquals("伴侣排行百分比分母 = total", 50.0, s.partnerActivities[0].percent, 0.01)
        assertEquals(25.0, s.partnerActivities[1].percent, 0.01)

        val soloOnly = report(
            records,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().toggleSolo(),
        )
        assertEquals(2, soloOnly.total)
        assertEquals(2, soloOnly.solo)
        assertEquals(0, soloOnly.partnerCount)
        assertTrue(soloOnly.partnerActivities.isEmpty())
        assertEquals("没有有伴侣的记录，防护分母为 0", 0.0, soloOnly.protectionRate, 0.0001)
        assertEquals("平均伴侣高潮分母为 0 时返回 0", 0.0, soloOnly.avgPartnerOrgasm, 0.0001)
    }

    @Test
    fun `deleted and archived partners count with record-row markers and purged partners do not`() {
        val records = listOf(
            record("r1", local(2025, 3, 1)),
            record("r2", local(2025, 3, 2)),
            record("r3", local(2025, 3, 3)),
            record("r4", local(2025, 3, 4)),
            record("r5", local(2025, 3, 5)),
            record("r6", local(2025, 3, 6)),
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p1", "馨儿"),
            partnerRef("r2", "p2", "丁丁"),
            partnerRef("r3", "p3", "幼辞"),
            partnerRef("r4", "p4", "旧人"),
            partnerRef("r5", "p5", "幽灵"),
        )
        val partners = listOf(
            // 排行名用关联 label，不回查父行当前名
            partner("p1", name = "当前名"),
            partner("p2", name = "丁丁", archived = true),
            partner("p3", name = "幼辞", deleted = true),
            partner("p4", name = "旧人", archived = true, deleted = true),
            // p5 已被彻底删除（partner 表无行）
        )

        val s = report(records, partnerRefs = partnerRefs, partners = partners)

        assertEquals(6, s.total)
        assertEquals("r5 关联了已彻底删除的伴侣，仍不算一个人", 1, s.solo)
        assertEquals("已删 / 已归档仍计入；彻底删除不计入", 4, s.partnerCount)
        assertEquals(
            listOf("丁丁", "幼辞（已删除）", "旧人（已删除）", "馨儿"),
            s.partnerActivities.map { it.name },
        )
        assertTrue("已归档不加「（已归档）」后缀", s.partnerActivities.none { it.name.contains("（已归档）") })
        assertTrue("彻底删除的伴侣不进入排行", s.partnerActivities.none { it.name.contains("幽灵") })
        assertTrue("排行名用关联 label，不是父行当前名", s.partnerActivities.none { it.name == "当前名" })

        // 选已归档 / 已删伴侣：筛选作用于记录，排行名沿用记录行口径。
        val archived = report(
            records,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().togglePartner("p2"),
        )
        assertEquals(1, archived.total)
        assertEquals(listOf("丁丁"), archived.partnerActivities.map { it.name })

        val deleted = report(
            records,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().togglePartner("p3"),
        )
        assertEquals(1, deleted.total)
        assertEquals(listOf("幼辞（已删除）"), deleted.partnerActivities.map { it.name })
    }

    @Test
    fun `a record linked to a purged partner is not solo and keeps partner denominators`() {
        val records = listOf(
            record("r1", local(2025, 3, 10), duration = 10, myOrgasm = 1, partnerOrgasm = 2, protection = Protection.YES),
            record("r2", local(2025, 3, 11), duration = 20, myOrgasm = 2, protection = Protection.YES), // 一个人
            record("r3", local(2025, 3, 12), duration = 30, myOrgasm = 3, partnerOrgasm = 0, protection = Protection.NO),
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p9", "幽灵"),
            partnerRef("r3", "p1", "馨儿"),
        )
        val partners = listOf(partner("p1", "馨儿"))

        val s = report(records, partnerRefs = partnerRefs, partners = partners)

        assertEquals(3, s.total)
        assertEquals("只有无任何伴侣关联的 r2 是一个个人", 1, s.solo)
        assertEquals("r1 关联的伴侣已彻底删除 → 不进入伴侣人数", 1, s.partnerCount)
        assertEquals(listOf("馨儿" to 1), s.partnerActivities.map { it.name to it.count })
        // 平均伴侣高潮分母 = 有伴侣关联的记录数 = total - solo = 2（r1 即使伴侣行已删也仍算有伴侣关联）
        assertEquals(2, s.partnerOrgasm)
        assertEquals(1.0, s.avgPartnerOrgasm, 0.0001)
        // 防护分母：r1（关联已删伴侣）YES + r3 NO = 2；r2 是一个个人不进分母 → 50%
        assertEquals(50.0, s.protectionRate, 0.0001)

        // 关联已彻底删除的伴侣仍是这条记录的 partner ref：选它可命中记录，但排行仍不计。
        val purgedSelected = report(
            records,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().togglePartner("p9"),
        )
        assertEquals(1, purgedSelected.total)
        assertEquals(0, purgedSelected.solo)
        assertEquals(0, purgedSelected.partnerCount)
        assertTrue(purgedSelected.partnerActivities.isEmpty())
    }

    @Test
    fun `soft deleted records are ignored`() {
        val records = listOf(
            record("live", local(2025, 3, 20)),
            record("deleted", local(2025, 3, 21), deleted = true),
        )

        val s = report(records, partnerRefs = listOf(partnerRef("deleted", "p1", "馨儿")), partners = listOf(partner("p1", "馨儿")))

        assertEquals("软删记录不计入任何指标", 1, s.total)
        assertEquals(0, s.partnerCount)
        assertTrue(s.partnerActivities.isEmpty())
    }

    // ---------------------------------------------------------------------
    // 第三片：字典排行（label 即名称、按 nameKey 合并、同记录去重、分母）+ 主动方
    // ---------------------------------------------------------------------

    @Test
    fun `dictionary rankings merge by normalized name and count each record once`() {
        val records = listOf(
            record("r1", local(2025, 4, 1)),
            record("r2", local(2025, 4, 2)),
            record("r3", local(2025, 4, 3)),
            record("r4", local(2025, 4, 4)),
        )
        val dictionaryRefs = listOf(
            // r1：旧名 BDSM + 新名 bdsm 归一化后同名，r1 只计一次
            dictRef("r1", DictionaryKind.SEX_TYPE, "BDSM"),
            dictRef("r1", DictionaryKind.SEX_TYPE, "bdsm"),
            dictRef("r1", DictionaryKind.SEX_TYPE, "口交"),
            // r2：与 r1 的同名项合并（含首尾空格）
            dictRef("r2", DictionaryKind.SEX_TYPE, "bdsm"),
            dictRef("r2", DictionaryKind.SEX_TYPE, " 口交 "),
            dictRef("r2", DictionaryKind.SEX_TYPE, "手交"),
            dictRef("r3", DictionaryKind.SEX_TYPE, "手交"),
            // 地点：r1 两个地点；r2 同地点（带空格）；r3 只有空白 label
            dictRef("r1", DictionaryKind.LOCATION, "卧室"),
            dictRef("r1", DictionaryKind.LOCATION, "客厅"),
            dictRef("r2", DictionaryKind.LOCATION, " 卧室 "),
            dictRef("r3", DictionaryKind.LOCATION, "   "),
            // 姿势：r1 同时关联两个同名项 → 只计一次；r2 同一项；r3 空白
            dictRef("r1", DictionaryKind.POSITION, "传教士"),
            dictRef("r1", DictionaryKind.POSITION, "传教士"),
            dictRef("r2", DictionaryKind.POSITION, "传教士"),
            dictRef("r3", DictionaryKind.POSITION, "  "),
            // 玩具：3 条记录都有
            dictRef("r1", DictionaryKind.TOY, "跳蛋"),
            dictRef("r2", DictionaryKind.TOY, "跳蛋"),
            dictRef("r3", DictionaryKind.TOY, "跳蛋"),
        )

        val s = report(records, dictionaryRefs = dictionaryRefs)

        assertEquals(4, s.total)
        // 类型：百分比分母 = 全部记录 4；页头填充数 = 有类型关联的记录 3（r4 没填类型）；
        // 三项各 2 条；同分按 name 升序（BDSM < 口交 < 手交）
        assertEquals(3, s.filledTypes)
        assertEquals(
            listOf("BDSM" to 2, "口交" to 2, "手交" to 2),
            s.types.map { it.name to it.count },
        )
        assertTrue("类型百分比分母 = total（2/4）", s.types.all { kotlin.math.abs(it.percent - 50.0) < 0.0001 })
        assertEquals("合并后的展示名取最早记录上先出现的 label", "BDSM", s.types.first().name)

        // 地点：分母 = 有地点关联的记录数 3（含空白 label 的 r3）；排序 count 降序
        assertEquals("空白 label 计入 filled，但不进排行", 3, s.filledLocations)
        assertEquals(
            listOf("卧室" to 2, "客厅" to 1),
            s.locations.map { it.name to it.count },
        )
        assertEquals(2 * 100.0 / 3, s.locations[0].percent, 0.01)
        assertEquals(1 * 100.0 / 3, s.locations[1].percent, 0.01)
        assertTrue("空白 label 不产生排行行", s.locations.none { it.name.isBlank() })

        // 姿势：分母 = 3（r3 空白 label 仍算有姿势关联）；同记录两个同名项只计 1 次
        assertEquals(3, s.filledPositions)
        assertEquals(listOf("传教士" to 2), s.positions.map { it.name to it.count })
        assertEquals(2 * 100.0 / 3, s.positions.single().percent, 0.01)

        // 玩具：分母 = 有玩具关联的记录数 3
        assertEquals(3, s.filledToys)
        assertEquals(listOf("跳蛋" to 3), s.toys.map { it.name to it.count })
        assertEquals(100.0, s.toys.single().percent, 0.0001)

        assertTrue(
            "字典统计不出现已删除后缀",
            (s.types + s.locations + s.positions + s.toys).none { it.name.contains("（已删除）") },
        )
    }

    @Test
    fun `dictionary rankings are scoped by who and ignore unknown kinds and orphan refs`() {
        val records = listOf(
            record("r1", local(2025, 4, 10)),
            record("r2", local(2025, 4, 11)),
            record("r3", local(2025, 4, 12)),
        )
        val dictionaryRefs = listOf(
            dictRef("r1", DictionaryKind.SEX_TYPE, "口交"),
            dictRef("r2", DictionaryKind.SEX_TYPE, "手交"),
            dictRef("r3", DictionaryKind.SEX_TYPE, "自慰"),
            dictRef("r1", DictionaryKind.LOCATION, "卧室"),
            // 未知 kind 与已不存在的记录关联都不该出现在统计里
            DictionaryRefRow(kind = "unknown_kind", recordId = "r1", label = "未知"),
            dictRef("ghost", DictionaryKind.SEX_TYPE, "口交"),
        )
        val partnerRefs = listOf(partnerRef("r1", "p1", "馨儿"))
        val partners = listOf(partner("p1", "馨儿"))

        val all = report(records, dictionaryRefs = dictionaryRefs, partnerRefs = partnerRefs, partners = partners)
        assertEquals(3, all.total)
        assertEquals(3, all.filledTypes)
        assertEquals(
            listOf("口交" to 1, "手交" to 1, "自慰" to 1),
            all.types.map { it.name to it.count },
        )
        assertEquals(listOf("卧室" to 1), all.locations.map { it.name to it.count })
        assertEquals(1, all.filledLocations)
        assertTrue("未知 kind 不产生排行", all.types.none { it.name == "未知" })

        // 只看 p1：字典关联同样只算作用域内的记录
        val p1 = report(
            records,
            dictionaryRefs = dictionaryRefs,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().togglePartner("p1"),
        )
        assertEquals(1, p1.total)
        assertEquals(1, p1.filledTypes)
        assertEquals(listOf("口交" to 1), p1.types.map { it.name to it.count })
        assertEquals(100.0, p1.types.single().percent, 0.0001)
        assertEquals(listOf("卧室" to 1), p1.locations.map { it.name to it.count })
        assertEquals(1, p1.filledLocations)
    }

    @Test
    fun `initiator ranking uses filled records as denominator in label order`() {
        val records = listOf(
            record("r1", local(2025, 5, 1), initiator = Initiator.ME),
            record("r2", local(2025, 5, 2), initiator = Initiator.ME),
            record("r3", local(2025, 5, 3), initiator = Initiator.PARTNER),
            record("r4", local(2025, 5, 4), initiator = Initiator.NATURAL),
            record("r5", local(2025, 5, 5), initiator = null),
            record("r6", local(2025, 5, 6), initiator = null),
        )

        val s = report(records)

        assertEquals("分母 = 填了主动方的记录数 4（不是 total 6）", 4, s.initiators.sumOf { it.count })
        assertEquals(
            listOf("我" to 2, "伴侣" to 1, "自然发生" to 1),
            s.initiators.map { it.name to it.count },
        )
        assertEquals("顺序按 INITIATOR_LABELS；0 计数的「双方」不出现", listOf("我", "伴侣", "自然发生"), s.initiators.map { it.name })
        assertEquals(50.0, s.initiators[0].percent, 0.01)
        assertEquals(25.0, s.initiators[1].percent, 0.01)
        assertEquals(25.0, s.initiators[2].percent, 0.01)

        // 只有 BOTH / NATURAL 时顺序仍按标签顺序（双方 → 自然发生），而不是输入 / 频次顺序。
        val bothAndNatural = report(
            listOf(
                record("a", local(2025, 5, 10), initiator = Initiator.NATURAL),
                record("b", local(2025, 5, 11), initiator = Initiator.BOTH),
            ),
        )
        assertEquals(listOf("双方", "自然发生"), bothAndNatural.initiators.map { it.name })
        assertTrue(bothAndNatural.initiators.all { it.count == 1 && it.percent == 50.0 })
    }

    // ---------------------------------------------------------------------
    // 第四片：星期（周一..周日）与月度序列（按传入时区的本地月份）
    // ---------------------------------------------------------------------

    @Test
    fun `weekdays run from monday to sunday in the given zone`() {
        val records = listOf(
            record("mon-early", local(2025, 1, 6, 0, 30)), // 周一 00:30
            record("mon-noon", local(2025, 1, 6, 12, 0)), // 周一
            record("tue", local(2025, 1, 7, 12, 0)),
            record("wed", local(2025, 1, 8, 12, 0)),
            record("thu", local(2025, 1, 9, 12, 0)),
            record("fri", local(2025, 1, 10, 12, 0)),
            record("sat", local(2025, 1, 11, 12, 0)),
            record("sun-late", local(2025, 1, 12, 23, 30)), // 周日 23:30
            record("mon-after-midnight", local(2025, 1, 13, 0, 30)), // 上海周一 00:30，UTC 仍是周日
        )

        val shanghai = report(records)
        assertEquals("数组顺序是周一..周日", listOf(3, 1, 1, 1, 1, 1, 1), shanghai.weekdays)
        assertEquals("星期分布总和 = total", 9, shanghai.weekdays.sum())

        // 同一个时间戳换 UTC：周一 00:30 的上海记录落到 UTC 周日，周一 00:30 那条也回到周日。
        val utc = report(records, time = LocalTime(ZoneId.of("UTC")))
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 3), utc.weekdays)
        assertEquals(9, utc.weekdays.sum())
    }

    @Test
    fun `monthly series cover every month with records in local zone`() {
        val records = listOf(
            // 上海 2024-12-31 23:30（UTC 仍是 12 月）
            record("dec", local(2024, 12, 31, 23, 30), duration = null, myOrgasm = 0),
            // 上海 2025-01
            record("jan-a", local(2025, 1, 15, 12, 0), duration = 10, myOrgasm = 1),
            record("jan-b", local(2025, 1, 31, 23, 30), duration = null, myOrgasm = 0),
            // 上海 2025-02-01 00:30（UTC 还是 1 月）
            record("feb", local(2025, 2, 1, 0, 30), duration = 20, myOrgasm = 2),
            // 上海 2025-03-01 00:00（UTC 还是 2 月）
            record("mar", local(2025, 3, 1, 0, 0), duration = 5, myOrgasm = 0),
        )

        val shanghai = report(records)
        assertEquals(
            listOf(
                MonthPoint("2024-12", 1),
                MonthPoint("2025-01", 2),
                MonthPoint("2025-02", 1),
                MonthPoint("2025-03", 1),
            ),
            shanghai.monthActivities,
        )
        assertEquals(
            "有记录但时长为 0 的月份也要给点",
            listOf(
                MonthPoint("2024-12", 0),
                MonthPoint("2025-01", 10),
                MonthPoint("2025-02", 20),
                MonthPoint("2025-03", 5),
            ),
            shanghai.monthDurations,
        )
        assertEquals(
            "月高潮 = 自己高潮次数之和；有记录但为 0 的月份也要给点",
            listOf(
                MonthPoint("2024-12", 0),
                MonthPoint("2025-01", 1),
                MonthPoint("2025-02", 2),
                MonthPoint("2025-03", 0),
            ),
            shanghai.monthOrgasms,
        )

        // 换 UTC：月边界随传入时区变化（上海 2/1 00:30 与 3/1 00:00 都落回前一个月）。
        val utc = report(records, time = LocalTime(ZoneId.of("UTC")))
        assertEquals(
            listOf(
                MonthPoint("2024-12", 1),
                MonthPoint("2025-01", 3),
                MonthPoint("2025-02", 1),
            ),
            utc.monthActivities,
        )
        assertEquals(
            "UTC 下 2025-01 收进 jan-a(10) + feb(20)；jan-b 时长为空不计",
            listOf(
                MonthPoint("2024-12", 0),
                MonthPoint("2025-01", 30),
                MonthPoint("2025-02", 5),
            ),
            utc.monthDurations,
        )
        assertEquals(
            listOf(
                MonthPoint("2024-12", 0),
                MonthPoint("2025-01", 3),
                MonthPoint("2025-02", 0),
            ),
            utc.monthOrgasms,
        )
    }

    @Test
    fun `weekday and monthly series follow the who scope`() {
        val records = listOf(
            record("r1", local(2025, 6, 2), duration = 10), // 周一
            record("r2", local(2025, 6, 3), duration = 20), // 周二
        )
        val partnerRefs = listOf(
            partnerRef("r1", "p1", "馨儿"),
            partnerRef("r2", "p2", "丁丁"),
        )
        val partners = listOf(partner("p1", "馨儿"), partner("p2", "丁丁"))

        val s = report(
            records,
            partnerRefs = partnerRefs,
            partners = partners,
            who = WhoSelection().togglePartner("p1"),
        )

        assertEquals(1, s.total)
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), s.weekdays)
        assertEquals(listOf(MonthPoint("2025-06", 1)), s.monthActivities)
        assertEquals(listOf(MonthPoint("2025-06", 10)), s.monthDurations)
        assertEquals(listOf(MonthPoint("2025-06", 0)), s.monthOrgasms)
    }
}
