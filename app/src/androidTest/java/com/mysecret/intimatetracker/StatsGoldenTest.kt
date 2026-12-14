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
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
        // ---- 10 条单人记录：自慰；厕所7 / 卧室1 / 无地点2 ----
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
                isSolo = true,
                duration = 10,
                satisfaction = 4,
                myOrgasm = 0,
                sexTypes = listOf("st_004"), // 自慰
                locations = locations,
            )
        }

        // ---- 7 条伴侣记录 ----
        // 地点：卧室7；另有一条加沙发、一条加窗前、一条加客厅、一条加电影院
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
                isSolo = false,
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

    private fun insertRecord(
        id: String,
        timestamp: Long,
        isSolo: Boolean,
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
                isSolo = isSolo,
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

    private fun snapshot() = runBlocking { stats.load(0L, Long.MAX_VALUE, null) }

    private fun soloSnapshot() = runBlocking { stats.load(0L, Long.MAX_VALUE, null, soloOnly = true) }

    @Test
    fun solo_filter_keeps_only_records_without_partner() {
        val s = soloSnapshot()

        assertEquals(10, s.total)
        assertEquals(10, s.solo)
        assertEquals("一个人筛选下伴侣人数必须是 0", 0, s.partnerCount)
        assertEquals(10, s.types.associateBy { it.name }.getValue("自慰").count)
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
        val locations = snapshot().locations.associateBy { it.name }

        assertEquals(10, locations.getValue("卧室").count)
        assertEquals(67, locations.getValue("卧室").percent.roundToInt())
        assertEquals(7, locations.getValue("厕所").count)
        assertEquals(47, locations.getValue("厕所").percent.roundToInt())
    }

    @Test
    fun position_percentages_use_filled_records_as_denominator() {
        val positions = snapshot().positions.associateBy { it.name }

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
    }

    @Test
    fun weekday_distribution_sums_to_total() {
        val s = snapshot()

        assertEquals(17, s.weekdays.sum())
        assertEquals(7, s.weekdays.size)
    }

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
        assertEquals("类型分母仍是全部记录", 20, merged.filledTypes)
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
