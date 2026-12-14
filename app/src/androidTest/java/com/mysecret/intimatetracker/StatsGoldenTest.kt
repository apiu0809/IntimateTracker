package com.mysecret.intimatetracker

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.DictionaryWriteResult
import com.mysecret.intimatetracker.data.repo.MonthPoint
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.repo.StatsSnapshot
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * 黄金用例：用 17 条固定记录构造数据，逐项断言统计口径。
 * 基准数值：活动17 / 伴侣4 / 一个人10 / 平均满意度4.3 / 平均时长15 / 总时长215 /
 * 防护100% / 高潮20 / 伴侣高潮10 / 平均1.2 / 伴侣平均1.4（本 fixture 为 7 条伴侣记录）。
 *
 * 候选 02 起：
 * - 「和谁」统一为 [WhoSelection] 多选：无选择 = 全部，多选 = OR，一个人可与伴侣同选；
 *   一个人 = 没有任何 partner 关联（`record.is_solo` 已删除）。
 * - 已删 / 已归档伴侣仍计入伴侣人数与排行（无筛选时也计入），排行名按记录行口径：
 *   已删带「（已删除）」、已归档不带后缀；彻底删除（物理删行）不计入。
 * - 统计由 `StatsRepository` 三条范围查询 + 纯函数 `StatsReport.build` 计算。
 *
 * 四类字典共用 `dictionary_item`、关联共用 `record_dictionary_ref`（label 即历史展示名）。
 * fixture 直接写入固定 id 的字典项，保持与旧基准完全相同的数据与展示名。
 */
@RunWith(AndroidJUnit4::class)
class StatsGoldenTest {

    private lateinit var db: AppDatabase
    private lateinit var stats: StatsRepository
    private lateinit var records: RecordRepository
    private lateinit var dictionary: DictionaryRepository

    private val day = 86_400_000L
    private val base = 1_760_000_000_000L // 2025-10 左右，只用于范围查询
    private val now = base + 100 * day

    private val partnerNames = mapOf(
        "p1" to "馨儿",
        "p2" to "丁丁",
        "p3" to "幼辞",
        "p4" to "于晚晚",
    )

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stats = StatsRepository(db)
        records = RecordRepository(db, SyncTrigger { })
        dictionary = DictionaryRepository(db, SyncTrigger { })
        seedDictionaries()
        seedPartners()
        seedRecords()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun dict(kind: DictionaryKind, id: String, name: String, sort: Int) = DictionaryEntity(
        kind = kind.key,
        id = id,
        name = name,
        nameKey = dictionaryNameKey(name),
        sortOrder = sort,
        createdAt = base,
        updatedAt = base,
    )

    /**
     * 固定 fixture：只写这 17 条记录实际用到的字典项，id 与旧种子 / 旧自建项保持一致。
     * 名称在同类内唯一（唯一索引），所以这里不再像旧 schema 那样重复写同名默认项。
     */
    private fun seedDictionaries() = runBlocking {
        listOf(
            dict(DictionaryKind.SEX_TYPE, "st_001", "阴道性交", 1),
            dict(DictionaryKind.SEX_TYPE, "st_002", "口交", 2),
            dict(DictionaryKind.SEX_TYPE, "st_003", "手交", 3),
            dict(DictionaryKind.SEX_TYPE, "st_004", "自慰", 4),
            dict(DictionaryKind.SEX_TYPE, "st_005", "指交", 5),
            dict(DictionaryKind.SEX_TYPE, "st_010", "被动", 10),
            dict(DictionaryKind.SEX_TYPE, "st_milk", "乳交", 12),
            dict(DictionaryKind.LOCATION, "loc_001", "卧室", 1),
            dict(DictionaryKind.LOCATION, "loc_004", "厕所", 6),
            dict(DictionaryKind.LOCATION, "loc_005", "客厅", 2),
            dict(DictionaryKind.LOCATION, "loc_015", "电影院", 12),
            dict(DictionaryKind.LOCATION, "loc_sofa", "沙发", 3),
            dict(DictionaryKind.LOCATION, "loc_window", "窗前", 17),
            dict(DictionaryKind.POSITION, "pos_001", "正面女上位", 2),
            dict(DictionaryKind.POSITION, "pos_002", "背身女上位", 3),
            dict(DictionaryKind.POSITION, "pos_003", "传教士", 1),
            dict(DictionaryKind.POSITION, "pos_004", "跪姿后入", 4),
        ).forEach { db.dictionaryDao().upsert(it) }
    }

    private fun seedPartners() = runBlocking {
        partnerNames.forEach { (id, name) ->
            db.partnerDao().upsert(PartnerEntity(id = id, name = name, createdAt = base, updatedAt = base))
        }
    }

    private fun seedRecords() = runBlocking {
        // ---- 10 条无伴侣关联（一个人）记录：自慰；厕所 7 / 卧室 5 ----
        repeat(10) { index ->
            val id = "solo-$index"
            val locations = when {
                index < 5 -> listOf("loc_004") // 厕所 5
                index < 7 -> listOf("loc_004", "loc_001") // 厕所+卧室 2
                else -> listOf("loc_001") // 卧室 3
            }
            insertRecord(
                id = id,
                timestamp = base + index * day,
                duration = 10,
                satisfaction = 4,
                myOrgasm = 0,
                sexTypes = listOf("st_004"), // 自慰
                locations = locations,
            )
        }

        // ---- 7 条伴侣记录 ----
        // 地点：卧室 5（p-0..p-4 各 1）；另加沙发 / 窗前 / 客厅 / 电影院各 1（p-5 / p-6 无地点）
        val partnerLocations = listOf(
            listOf("loc_001", "loc_005"), // 卧室 + 客厅
            listOf("loc_001", "loc_sofa"), // 卧室 + 沙发
            listOf("loc_001", "loc_window"), // 卧室 + 窗前
            listOf("loc_001", "loc_015"), // 卧室 + 电影院
            listOf("loc_001"),
            emptyList(),
            emptyList(),
        )
        val durations = listOf(15, 25, 35, 40, null, null, null)
        val satisfactions = listOf(5, 5, 5, 5, null, null, null)
        val partnerOrgasms = listOf(2, 2, 2, 2, 1, 1, 0)
        val initiators = listOf(Initiator.ME, Initiator.ME, Initiator.ME, Initiator.ME, Initiator.ME, Initiator.ME, Initiator.PARTNER)
        // 类型：阴道性交7 / 口交6 / 乳交2 / 手交1 / 指交1 / 被动1
        val sexTypes = listOf(
            listOf("st_001", "st_002", "st_003"), // 阴道性交 口交 手交
            listOf("st_001", "st_002", "st_005"), // 指交
            listOf("st_001", "st_002", "st_milk"), // 乳交
            listOf("st_001", "st_002", "st_milk"),
            listOf("st_001", "st_002", "st_010"), // 被动
            listOf("st_001", "st_002"),
            listOf("st_001"),
        )
        val positions = listOf(
            listOf("pos_001", "pos_003"),
            listOf("pos_001", "pos_003"),
            listOf("pos_001", "pos_004"),
            listOf("pos_001", "pos_004"),
            listOf("pos_001", "pos_002"),
            listOf("pos_003"),
            emptyList(),
        )

        repeat(7) { index ->
            insertRecord(
                id = "p-$index",
                timestamp = base + (10 + index) * day,
                duration = durations[index],
                satisfaction = satisfactions[index],
                myOrgasm = listOf(4, 3, 3, 3, 3, 2, 2)[index], // 合计 20
                partnerOrgasm = partnerOrgasms[index],
                initiator = initiators[index],
                protection = Protection.YES,
                partnerId = listOf("p1", "p1", "p1", "p1", "p2", "p3", "p4")[index],
                sexTypes = sexTypes[index],
                locations = partnerLocations[index],
                positions = positions[index],
            )
        }
    }

    private suspend fun linkDictionary(recordId: String, kind: DictionaryKind, ids: List<String>) {
        ids.forEach { itemId ->
            val label = db.dictionaryDao().byIdIncludingDeleted(kind.key, itemId)?.name
            assertNotNull("fixture 引用了不存在的字典项：${kind.key}/$itemId", label)
            db.recordDao().linkDictionary(
                RecordDictionaryRef(recordId = recordId, kind = kind.key, itemId = itemId, label = label!!),
            )
        }
    }

    /** 一个人 = 不传 partnerId（没有任何伴侣关联）；不再有 `isSolo` 字段。 */
    private fun insertRecord(
        id: String,
        timestamp: Long,
        duration: Int?,
        satisfaction: Int?,
        myOrgasm: Int,
        partnerOrgasm: Int = 0,
        initiator: Initiator? = null,
        protection: Protection? = null,
        partnerId: String? = null,
        sexTypes: List<String> = emptyList(),
        locations: List<String> = emptyList(),
        positions: List<String> = emptyList(),
    ) = runBlocking {
        db.recordDao().upsert(
            RecordEntity(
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
            ),
        )
        partnerId?.let {
            db.recordDao().linkPartner(
                RecordPartnerCrossRef(recordId = id, partnerId = it, label = partnerNames.getValue(it)),
            )
        }
        linkDictionary(id, DictionaryKind.SEX_TYPE, sexTypes)
        linkDictionary(id, DictionaryKind.LOCATION, locations)
        linkDictionary(id, DictionaryKind.POSITION, positions)
    }

    private fun snapshot(who: WhoSelection = WhoSelection()): StatsSnapshot =
        runBlocking { stats.load(0L, Long.MAX_VALUE, who) }

    private fun rowOf(recordId: String) = runBlocking {
        records.observeBetween(0L, Long.MAX_VALUE).first().single { it.record.id == recordId }
    }

    // ---------------------------------------------------------------------
    // 基准口径（无筛选）
    // ---------------------------------------------------------------------

    @Test
    fun solo_filter_keeps_only_records_without_partner() {
        val s = snapshot(WhoSelection().toggleSolo())

        assertEquals(10, s.total)
        assertEquals(10, s.solo)
        assertEquals("一个人筛选下伴侣人数必须是 0", 0, s.partnerCount)
        assertEquals(10, s.types.associateBy { it.name }.getValue("自慰").count)
        assertEquals("一个人筛选下类型填充数与百分比分母都是 10", 10, s.filledTypes)
        assertEquals(100.0, s.types.single().percent, 0.0001)
        assertTrue("一个人筛选下没有伴侣排行", s.partnerActivities.isEmpty())
        assertEquals(0.0, s.protectionRate, 0.01)
    }

    @Test
    fun overview_numbers_match_reference_screenshot() {
        val s = snapshot()

        assertEquals(17, s.total)
        assertEquals(4, s.partnerCount)
        assertEquals(10, s.solo)
        assertEquals(4.3, s.avgSatisfaction, 0.05)
        assertEquals(15, s.avgDuration)
        assertEquals(215, s.totalDuration)
        assertEquals(100.0, s.protectionRate, 0.01)
        assertEquals(20, s.myOrgasm)
        assertEquals(10, s.partnerOrgasm)
        assertEquals(1.2, s.avgMyOrgasm, 0.05)
        assertEquals(1.4, s.avgPartnerOrgasm, 0.05)

        // 伴侣排行：count 降序、name 升序（馨儿 4；丁丁 / 于晚晚 / 幼辞各 1 按 Unicode 升序）
        assertEquals(
            listOf("馨儿" to 4, "丁丁" to 1, "于晚晚" to 1, "幼辞" to 1),
            s.partnerActivities.map { it.name to it.count },
        )
        assertEquals(4 * 100.0 / 17, s.partnerActivities.first().percent, 0.01)

        // 活动 17 条全在 2025-10；月度三序列都给出这个月
        assertEquals(listOf(MonthPoint("2025-10", 17)), s.monthActivities)
        assertEquals(listOf(MonthPoint("2025-10", 215)), s.monthDurations)
        assertEquals(listOf(MonthPoint("2025-10", 20)), s.monthOrgasms)
    }

    @Test
    fun type_percentages_use_all_records_as_denominator() {
        val types = snapshot().types.associateBy { it.name }

        assertEquals(10, types.getValue("自慰").count)
        assertEquals(59, types.getValue("自慰").percent.roundToInt())
        assertEquals(7, types.getValue("阴道性交").count)
        assertEquals(41, types.getValue("阴道性交").percent.roundToInt())
        assertEquals(6, types.getValue("口交").count)
        assertEquals(35, types.getValue("口交").percent.roundToInt())
    }

    @Test
    fun location_percentages_use_filled_records_as_denominator() {
        val s = snapshot()
        val locations = s.locations.associateBy { it.name }

        // 分母 = 有地点关联的记录数：10 条一个人（全部有地点） + 5 条有地点的伴侣记录（p-5/p-6 无地点）
        assertEquals(15, s.filledLocations)
        assertEquals(10, locations.getValue("卧室").count)
        assertEquals(67, locations.getValue("卧室").percent.roundToInt()) // 10 / 15
        assertEquals(7, locations.getValue("厕所").count)
        assertEquals(47, locations.getValue("厕所").percent.roundToInt()) // 7 / 15
    }

    @Test
    fun position_percentages_use_filled_records_as_denominator() {
        val s = snapshot()
        val positions = s.positions.associateBy { it.name }

        assertEquals(6, s.filledPositions)
        assertEquals(5, positions.getValue("正面女上位").count)
        assertEquals(83, positions.getValue("正面女上位").percent.roundToInt())
        assertEquals(3, positions.getValue("传教士").count)
        assertEquals(50, positions.getValue("传教士").percent.roundToInt())
    }

    @Test
    fun initiator_split_matches_screenshot() {
        val initiators = snapshot().initiators.associateBy { it.name }

        assertEquals(6, initiators.getValue("我").count)
        assertEquals(86, initiators.getValue("我").percent.roundToInt())
        assertEquals(1, initiators.getValue("伴侣").count)
        assertEquals(14, initiators.getValue("伴侣").percent.roundToInt())
        assertEquals("0 计数的主动方不出现", 2, snapshot().initiators.size)
    }

    @Test
    fun weekday_distribution_sums_to_total() {
        val s = snapshot()

        assertEquals(17, s.weekdays.sum())
        assertEquals(7, s.weekdays.size)
    }

    // ---------------------------------------------------------------------
    // 候选 02：WhoSelection 多选筛选（作用于记录）
    // ---------------------------------------------------------------------

    @Test
    fun p1_filter_scopes_every_metric_to_p1_records() = runBlocking {
        val s = snapshot(WhoSelection().togglePartner("p1"))

        assertEquals("p1 名下 4 条记录", 4, s.total)
        assertEquals(0, s.solo)
        assertEquals("命中记录里只关联 p1", 1, s.partnerCount)
        assertEquals(listOf("馨儿" to 4), s.partnerActivities.map { it.name to it.count })
        assertEquals(100.0, s.partnerActivities.single().percent, 0.0001)

        assertEquals(115, s.totalDuration) // 15+25+35+40
        assertEquals(28, s.avgDuration) // 115 / 4 = 28.75 → 28
        assertEquals(5.0, s.avgSatisfaction, 0.0001)
        assertEquals(13, s.myOrgasm) // 4+3+3+3
        assertEquals(8, s.partnerOrgasm) // 2+2+2+2
        assertEquals(3.3, s.avgMyOrgasm, 0.0001) // 13 / 4 = 3.25 → 3.3
        assertEquals(2.0, s.avgPartnerOrgasm, 0.0001)
        assertEquals(100.0, s.protectionRate, 0.0001)

        // 类型分母 = total 4：阴道性交 / 口交 4（100%），乳交 2（50%），手交 / 指交 1（25%）
        assertEquals(
            listOf("口交" to 4, "阴道性交" to 4, "乳交" to 2, "手交" to 1, "指交" to 1),
            s.types.map { it.name to it.count },
        )
        assertEquals(4, s.filledTypes)
        assertEquals(listOf("卧室" to 4), s.locations.take(1).map { it.name to it.count })
        assertEquals("地点分母 = 有地点关联的命中记录 4", 4, s.filledLocations)
        assertEquals(1, s.locations.associateBy { it.name }.getValue("客厅").count)
        assertEquals(
            listOf("正面女上位" to 4, "传教士" to 2, "跪姿后入" to 2),
            s.positions.map { it.name to it.count },
        )
        assertEquals(4, s.filledPositions)
        assertEquals(0, s.filledToys)
        assertEquals(listOf("我" to 4), s.initiators.map { it.name to it.count })
        assertEquals(100.0, s.initiators.single().percent, 0.0001)
        assertEquals(4, s.weekdays.sum())
        assertEquals(listOf(MonthPoint("2025-10", 4)), s.monthActivities)
        assertEquals(listOf(MonthPoint("2025-10", 115)), s.monthDurations)
        assertEquals(listOf(MonthPoint("2025-10", 13)), s.monthOrgasms)
    }

    @Test
    fun multi_partner_selection_is_or_and_ranks_every_partner_in_matched_records() {
        val s = snapshot(WhoSelection().togglePartner("p1").togglePartner("p2"))

        assertEquals("p1 的 4 条 + p2 的 1 条（p-4）", 5, s.total)
        assertEquals(0, s.solo)
        assertEquals("命中记录里出现 p1 与 p2，两者都计入人数", 2, s.partnerCount)
        assertEquals(listOf("馨儿" to 4, "丁丁" to 1), s.partnerActivities.map { it.name to it.count })
        assertEquals(80.0, s.partnerActivities[0].percent, 0.0001) // 4/5
        assertEquals(20.0, s.partnerActivities[1].percent, 0.0001) // 1/5

        assertEquals(115, s.totalDuration) // 15+25+35+40+null
        assertEquals(16, s.myOrgasm) // 4+3+3+3+3
        assertEquals(9, s.partnerOrgasm) // 2+2+2+2+1
        assertEquals(3.2, s.avgMyOrgasm, 0.0001) // 16 / 5
        assertEquals(1.8, s.avgPartnerOrgasm, 0.0001) // 9 / 5
        assertEquals(100.0, s.protectionRate, 0.0001)

        assertEquals(
            listOf("口交" to 5, "阴道性交" to 5, "乳交" to 2, "手交" to 1, "指交" to 1, "被动" to 1),
            s.types.map { it.name to it.count },
        )
        assertEquals(listOf("我" to 5), s.initiators.map { it.name to it.count })
        assertEquals(listOf(MonthPoint("2025-10", 5)), s.monthActivities)
        assertEquals(5, s.weekdays.sum())
    }

    @Test
    fun solo_and_p1_selection_is_a_union_without_double_counting() {
        val s = snapshot(WhoSelection().togglePartner("p1").toggleSolo())

        assertEquals("10 条一个人 + 4 条 p1", 14, s.total)
        assertEquals(10, s.solo)
        assertEquals("命中记录里出现 p1", 1, s.partnerCount)
        assertEquals(listOf("馨儿" to 4), s.partnerActivities.map { it.name to it.count })
        assertEquals(4 * 100.0 / 14, s.partnerActivities.single().percent, 0.01)

        assertEquals("防护只算有伴侣且填了 YES / NO 的记录", 100.0, s.protectionRate, 0.0001)
        assertEquals(8, s.partnerOrgasm)
        assertEquals("平均伴侣高潮分母 = total - solo = 4", 2.0, s.avgPartnerOrgasm, 0.0001)

        // 类型分母 = total 14：自慰 10（一个人） + p1 的 4 条
        val types = s.types.associateBy { it.name }
        assertEquals(10, types.getValue("自慰").count)
        assertEquals(10 * 100.0 / 14, types.getValue("自慰").percent, 0.01)
        assertEquals(4, types.getValue("阴道性交").count)
        assertEquals(4, types.getValue("口交").count)
        assertEquals(14, s.filledTypes)

        // 地点：10 条一个人都有地点 + p1 的 4 条都有地点 → 卧室 9 / 厕所 7
        assertEquals(14, s.filledLocations)
        val locations = s.locations.associateBy { it.name }
        assertEquals(9, locations.getValue("卧室").count)
        assertEquals(7, locations.getValue("厕所").count)

        // 姿势 / 主动方只来自 p1 的 4 条
        assertEquals(4, s.filledPositions)
        assertEquals(listOf("我" to 4), s.initiators.map { it.name to it.count })
        assertEquals(listOf(MonthPoint("2025-10", 14)), s.monthActivities)
        assertEquals(listOf(MonthPoint("2025-10", 215)), s.monthDurations)
        assertEquals(listOf(MonthPoint("2025-10", 13)), s.monthOrgasms)
        assertEquals(14, s.weekdays.sum())
    }

    // ---------------------------------------------------------------------
    // 候选 02：已删 / 已归档计入，彻底删除不计入
    // ---------------------------------------------------------------------

    @Test
    fun deleted_and_archived_partners_stay_in_partner_count_with_record_row_names() {
        runBlocking {
            db.partnerDao().softDelete("p2", now)
            db.partnerDao().setArchived("p3", true, now)
        }

        val s = snapshot()
        assertEquals("记录本身不受影响", 17, s.total)
        assertEquals(10, s.solo)
        assertEquals("已删 / 已归档伴侣仍计入伴侣人数", 4, s.partnerCount)
        assertEquals(
            listOf(
                "馨儿" to 4,
                "丁丁（已删除）" to 1,
                "于晚晚" to 1,
                "幼辞" to 1,
            ),
            s.partnerActivities.map { it.name to it.count },
        )
        assertTrue("已归档不加上缀", s.partnerActivities.none { it.name.contains("（已归档）") })
        assertEquals("记录行里的已删伴侣带标记", listOf("丁丁（已删除）"), rowOf("p-4").partnerList)
        assertEquals("记录行里的已归档伴侣不带标记", listOf("幼辞"), rowOf("p-5").partnerList)

        // 选已删伴侣：命中 p-4，排行名带「（已删除）」
        val deleted = snapshot(WhoSelection().togglePartner("p2"))
        assertEquals(1, deleted.total)
        assertEquals(0, deleted.solo)
        assertEquals(1, deleted.partnerCount)
        assertEquals(listOf("丁丁（已删除）"), deleted.partnerActivities.map { it.name })
        assertEquals(100.0, deleted.partnerActivities.single().percent, 0.0001)
        assertEquals(3, deleted.myOrgasm)
        assertEquals(1, deleted.partnerOrgasm)
        assertEquals(1.0, deleted.avgPartnerOrgasm, 0.0001)
        assertEquals(
            listOf("口交" to 1, "被动" to 1, "阴道性交" to 1),
            deleted.types.map { it.name to it.count },
        )
        assertEquals(listOf("我" to 1), deleted.initiators.map { it.name to it.count })
        assertEquals(100.0, deleted.protectionRate, 0.0001)

        // 选已归档伴侣：命中 p-5，排行名不带后缀
        val archived = snapshot(WhoSelection().togglePartner("p3"))
        assertEquals(1, archived.total)
        assertEquals(listOf("幼辞"), archived.partnerActivities.map { it.name })
        assertEquals(
            listOf("口交" to 1, "阴道性交" to 1),
            archived.types.map { it.name to it.count },
        )
        // p-5（第 6 条伴侣记录）的主动方是「我」；「伴侣」主动的是 p-6
        assertEquals(listOf("我" to 1), archived.initiators.map { it.name to it.count })
        assertEquals(100.0, archived.protectionRate, 0.0001)
    }

    @Test
    fun purged_partner_leaves_partner_count_but_record_stays_linked() {
        runBlocking { db.partnerDao().hardDelete("p4") }

        val s = snapshot()
        assertEquals("记录仍全部在统计里", 17, s.total)
        assertEquals("p-6 仍有 partner 关联（幽灵），不算一个人", 10, s.solo)
        assertEquals("彻底删除的伴侣不计入伴侣人数", 3, s.partnerCount)
        assertEquals(
            listOf("馨儿" to 4, "丁丁" to 1, "幼辞" to 1),
            s.partnerActivities.map { it.name to it.count },
        )
        assertTrue(
            "彻底删除的伴侣不进入排行",
            s.partnerActivities.none { it.name.contains("于晚晚") || it.name.contains("（已删除）") },
        )
        assertEquals("记录行按历史真相保留关联并标已删除", listOf("于晚晚（已删除）"), rowOf("p-6").partnerList)
        assertFalse("关联保留 → 这条记录不是一个人", rowOf("p-6").solo)

        // 筛选作用于记录：即使选中的伴侣已被彻底删除，关联仍在 → 命中该记录，但人数 / 排行不计。
        val purgedSelected = snapshot(WhoSelection().togglePartner("p4"))
        assertEquals(1, purgedSelected.total)
        assertEquals(0, purgedSelected.solo)
        assertEquals(0, purgedSelected.partnerCount)
        assertTrue(purgedSelected.partnerActivities.isEmpty())
    }

    // ---------------------------------------------------------------------
    // 候选 02：时间范围
    // ---------------------------------------------------------------------

    @Test
    fun time_range_limits_every_metric() = runBlocking {
        // 只取 p-0（BETWEEN 含两端）
        val single = stats.load(base + 10 * day, base + 10 * day, WhoSelection())
        assertEquals(1, single.total)
        assertEquals(0, single.solo)
        assertEquals(1, single.partnerCount)
        assertEquals(listOf("馨儿" to 1), single.partnerActivities.map { it.name to it.count })
        assertEquals(15, single.totalDuration)
        assertEquals(15, single.avgDuration)
        assertEquals(5.0, single.avgSatisfaction, 0.0001)
        assertEquals(4, single.myOrgasm)
        assertEquals(2, single.partnerOrgasm)
        assertEquals(4.0, single.avgMyOrgasm, 0.0001)
        assertEquals(2.0, single.avgPartnerOrgasm, 0.0001)
        assertEquals(100.0, single.protectionRate, 0.0001)
        assertEquals(
            listOf("口交" to 1, "手交" to 1, "阴道性交" to 1),
            single.types.map { it.name to it.count },
        )
        assertEquals(1, single.filledTypes)
        // 分母是「有该 kind 关联的记录数」：p-0 一条记录即使关联了 2 个地点 / 2 个姿势，也只算 1。
        assertEquals(1, single.filledLocations)
        assertEquals(1, single.filledPositions)
        assertEquals(listOf("我" to 1), single.initiators.map { it.name to it.count })
        assertEquals(1, single.weekdays.sum())
        assertEquals(listOf(MonthPoint("2025-10", 1)), single.monthActivities)
        assertEquals(listOf(MonthPoint("2025-10", 15)), single.monthDurations)
        assertEquals(listOf(MonthPoint("2025-10", 4)), single.monthOrgasms)

        // 只取 solo-0..solo-4（base .. base+4 天）
        val soloWindow = stats.load(0L, base + 4 * day, WhoSelection())
        assertEquals(5, soloWindow.total)
        assertEquals(5, soloWindow.solo)
        assertEquals(0, soloWindow.partnerCount)
        assertTrue(soloWindow.partnerActivities.isEmpty())
        assertEquals(0.0, soloWindow.protectionRate, 0.0001)
        assertEquals(50, soloWindow.totalDuration) // 5 × 10
        assertEquals(10, soloWindow.avgDuration)
        assertEquals(4.0, soloWindow.avgSatisfaction, 0.0001)
        assertEquals(5, soloWindow.filledTypes)
        assertEquals(listOf("自慰" to 5), soloWindow.types.map { it.name to it.count })
        assertEquals(listOf("厕所" to 5), soloWindow.locations.map { it.name to it.count })
        assertEquals(5, soloWindow.filledLocations)
        assertTrue(soloWindow.positions.isEmpty())
        assertTrue(soloWindow.toys.isEmpty())
        assertEquals(0, soloWindow.filledPositions)
        assertEquals(0, soloWindow.filledToys)
        assertTrue(soloWindow.initiators.isEmpty())
        assertEquals(5, soloWindow.weekdays.sum())
    }

    // ---------------------------------------------------------------------
    // 历史真相 + 名称合并（字典项）
    // ---------------------------------------------------------------------

    /**
     * 历史真相 + 名称合并：
     * 旧项记录 → 彻底删除旧项（关联与 label 保留，仍计入统计、显示原名无后缀）→
     * 新建同名新 id 项并记录 → 统计按归一化名字合并为一行，计数/百分比以原分母计算。
     */
    @Test
    fun purged_old_item_and_new_same_name_item_merge_into_one_ranking_row() = runBlocking {
        val oldId = "st_rp_old"
        val name = "角色扮演"
        db.dictionaryDao().upsert(dict(DictionaryKind.SEX_TYPE, oldId, name, 20))

        val oldRecordA = records.save(RecordDraft(timestamp = base + 30 * day, sexTypeIds = listOf(oldId)))
        val oldRecordB = records.save(RecordDraft(timestamp = base + 31 * day, sexTypeIds = listOf(oldId)))

        // 删除前：旧项正常计入 19 条记录（17 + 2），2/19 ≈ 10.5%
        val before = snapshot()
        assertEquals(19, before.total)
        val beforeRow = before.types.single { it.name == name }
        assertEquals(2, beforeRow.count)
        assertEquals(10.5, beforeRow.percent, 0.1)

        // 彻底删除旧项：物理删行，关联与 label 快照保留
        assertTrue(dictionary.purge(DictionaryKind.SEX_TYPE, oldId))
        assertNull("旧字典项应被物理删除", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.SEX_TYPE.key, oldId))
        val oldLink = db.recordDao().dictionaryLinkRows(oldRecordA).single()
        assertEquals(DictionaryKind.SEX_TYPE.key, oldLink.kind)
        assertEquals(oldId, oldLink.itemId)
        assertEquals("label 快照保留", name, oldLink.label)

        // 删除后、新建前：统计仍计入，展示原名且无「（已删除）」后缀
        val afterPurge = snapshot()
        assertEquals(19, afterPurge.total)
        val purgedRow = afterPurge.types.single { it.name == name }
        assertEquals(2, purgedRow.count)
        assertEquals(10.5, purgedRow.percent, 0.1)
        assertTrue("已彻底删除的字典项不再标已删除", afterPurge.types.none { it.name.contains("（已删除）") })
        val oldRow = records.observeBetween(0L, Long.MAX_VALUE).first().single { it.record.id == oldRecordA }
        assertEquals(listOf(name), oldRow.typeList)
        assertEquals(listOf(name), db.recordDao().dictionaryLinkNames(oldRecordA).map { it.name })

        // 新建同名项（新 id），再记一条：旧项 2 条 + 新项 1 条
        val newId = when (val result = dictionary.add(DictionaryKind.SEX_TYPE, name)) {
            is DictionaryWriteResult.Saved -> result.id
            else -> error("彻底删除后应可新建同名新项，实际结果：$result")
        }
        assertTrue("新项必须是新 id", newId != oldId)
        assertNotNull(db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, newId))
        val newRecord = records.save(RecordDraft(timestamp = base + 32 * day, sexTypeIds = listOf(newId)))

        val merged = snapshot()
        assertEquals(20, merged.total)
        assertEquals("20 条记录都已填类型（类型页填充数 = 20）；百分比分母仍是全部记录", 20, merged.filledTypes)
        val mergedRows = merged.types.filter { it.name == name }
        assertEquals("旧项与新同名项按归一化名字合并为一行", 1, mergedRows.size)
        assertEquals("合并后计数 = 旧项 2 + 新项 1", 3, mergedRows.single().count)
        assertEquals("百分比按合并后计数 / 原分母 20 计算", 15.0, mergedRows.single().percent, 0.01)
        assertTrue("统计排行不出现已删除后缀", merged.types.none { it.name.contains("（已删除）") })

        val rows = records.observeBetween(0L, Long.MAX_VALUE).first()
        assertEquals(listOf(name), rows.single { it.record.id == oldRecordA }.typeList)
        assertEquals(listOf(name), rows.single { it.record.id == oldRecordB }.typeList)
        assertEquals(listOf(name), rows.single { it.record.id == newRecord }.typeList)
        assertTrue("记录列表不出现已删除后缀", rows.flatMap { it.typeList }.none { it.contains("（已删除）") })
    }
}
