package com.mysecret.intimatetracker

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.CalendarEntry
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.data.history.HistoryTruth
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.ui.record.RecordDetail
import com.mysecret.intimatetracker.ui.record.RecordDetailViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 软删后的统一口径（历史真相，当前基线）：
 * - 统计：已软删字典项仍参与排行并显示原名（无「（已删除）」后缀），分母按「有该关联」计算
 * - 记录列表 / 日历 / 详情：已软删的类型 / 地点 / 姿势 / 玩具照常显示原名，玩具数照常计数
 * - 伴侣：已删仍带「（已删除）」标记；已删 / 已归档仍计入伴侣人数与排行（无筛选时也计入，
 *   已归档不加后缀）；彻底删除（物理删行）才不计入
 */
@RunWith(AndroidJUnit4::class)
class DeletedItemsConsistencyTest {

    private lateinit var db: AppDatabase
    private lateinit var stats: StatsRepository
    private lateinit var records: RecordRepository
    private lateinit var context: Context

    /** 测试里手动 new 的 ViewModel 不会自动 clear，必须收尾取消，否则会与 db.close() 抢连接。 */
    private val viewModels = mutableListOf<RecordDetailViewModel>()

    private val base = 1_700_000_000_000L
    private val day = 86_400_000L
    private val now = 1_700_900_000_000L

    private lateinit var recordWithAll: String
    private lateinit var recordWithLocation: String
    private lateinit var recordWithToy: String

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stats = StatsRepository(db)
        records = RecordRepository(db, SyncTrigger { })

        db.partnerDao().upsert(PartnerEntity(id = "p1", name = "伴侣一", createdAt = base, updatedAt = base))
        db.dictionaryDao().upsert(dict(DictionaryKind.SEX_TYPE, "st_test", "口交", 1))
        db.dictionaryDao().upsert(dict(DictionaryKind.POSITION, "pos_test", "侧入", 1))
        db.dictionaryDao().upsert(dict(DictionaryKind.LOCATION, "loc_test", "沙发", 1))
        db.dictionaryDao().upsert(dict(DictionaryKind.TOY, "toy_test", "跳蛋", 1))

        // r1：伴侣 + 类型 + 姿势 + 地点 + 玩具；r2：只有地点；r3：只有玩具
        recordWithAll = records.save(
            RecordDraft(
                timestamp = base,
                partnerIds = listOf("p1"),
                sexTypeIds = listOf("st_test"),
                positionIds = listOf("pos_test"),
                locationIds = listOf("loc_test"),
                toyIds = listOf("toy_test"),
            ),
        )
        recordWithLocation = records.save(RecordDraft(timestamp = base + day, locationIds = listOf("loc_test")))
        recordWithToy = records.save(RecordDraft(timestamp = base + 2 * day, toyIds = listOf("toy_test")))
    }

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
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

    private fun snapshot() = runBlocking { stats.load(0L, Long.MAX_VALUE, WhoSelection()) }

    private fun allRows(): List<RecordListRow> = runBlocking {
        records.observeBetween(0L, Long.MAX_VALUE).first()
    }

    private fun rowOf(id: String): RecordListRow = allRows().first { it.record.id == id }

    private fun allCalendar(): List<CalendarEntry> = runBlocking {
        records.observeCalendar(0L, Long.MAX_VALUE).first()
    }

    private fun calendarOf(id: String): CalendarEntry = allCalendar().first { it.recordId == id }

    /** 走真实详情页的读取路径（RecordDetailViewModel → dictionaryLinkNames / partnerLinkNames）。 */
    private fun detailOf(id: String): RecordDetail {
        val vm = RecordDetailViewModel(
            context = context,
            records = records,
            photos = PhotoRepository(context, db, SyncTrigger { }),
            history = HistoryTruth(db),
            savedStateHandle = SavedStateHandle(mapOf("recordId" to id)),
        )
        viewModels += vm
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            vm.detail?.let { return it }
            Thread.sleep(20)
        }
        fail("记录详情未在 5 秒内加载：$id")
        error("unreachable")
    }

    @Test
    fun deleted_partner_stays_in_records_and_stats_with_marker() = runBlocking {
        assertEquals(3, snapshot().total)
        assertEquals(1, snapshot().partnerCount)
        assertEquals(listOf("伴侣一"), snapshot().partnerActivities.map { it.name })

        db.partnerDao().softDelete("p1", now)

        val after = snapshot()
        assertEquals("记录本身不受影响", 3, after.total)
        assertEquals("已删伴侣仍计入伴侣人数", 1, after.partnerCount)
        assertEquals("伴侣人数与排行口径一致", 1, after.partnerActivities.size)
        assertEquals("已删伴侣在排行里带「（已删除）」", listOf("伴侣一（已删除）"), after.partnerActivities.map { it.name })
        assertEquals("排行百分比分母 = total", 1 * 100.0 / 3, after.partnerActivities.single().percent, 0.01)
        assertEquals("记录列表按历史真相展示已删伴侣", listOf("伴侣一（已删除）"), rowOf(recordWithAll).partnerList)
        assertEquals("日历同样保留已删伴侣", listOf("伴侣一（已删除）"), calendarOf(recordWithAll).partnerList)
    }

    @Test
    fun archived_partner_stays_in_stats_without_marker() = runBlocking {
        assertEquals(1, snapshot().partnerCount)

        db.partnerDao().setArchived("p1", true, now)

        val after = snapshot()
        assertEquals("已归档伴侣仍计入伴侣人数", 1, after.partnerCount)
        assertEquals(
            "已归档伴侣在排行里按记录行口径不加标记",
            listOf("伴侣一"),
            after.partnerActivities.map { it.name },
        )
        assertEquals("记录仍显示归档伴侣（未删除，不加标记）", listOf("伴侣一"), rowOf(recordWithAll).partnerList)
        assertEquals(3, after.total)
    }

    @Test
    fun deleted_type_stays_in_stats_rows_and_calendar_with_plain_name() {
        assertEquals(1, snapshot().types.single().count)

        runBlocking { db.dictionaryDao().softDelete(DictionaryKind.SEX_TYPE.key, "st_test", now) }

        val after = snapshot()
        assertEquals("已删类型仍参与统计", 1, after.types.size)
        assertEquals("字典历史只显示原名，不再加「（已删除）」", "口交", after.types.single().name)
        assertEquals(1, after.types.single().count)
        assertEquals("类型页填充数 = 有类型关联的记录数（只有 r1 有类型）", 1, after.filledTypes)
        assertEquals(33.3, after.types.single().percent, 0.1)
        assertTrue(after.types.none { it.name.contains("（已删除）") })
        assertEquals("记录行同时展示已删类型原名", listOf("口交"), rowOf(recordWithAll).typeList)
        assertEquals("日历同样展示原名", listOf("口交"), calendarOf(recordWithAll).typeList)
    }

    @Test
    fun deleted_location_stays_in_stats_and_record_rows_with_plain_name() {
        val before = snapshot()
        assertEquals(2, before.filledLocations)
        assertEquals(100.0, before.locations.single().percent, 0.01)

        runBlocking { db.dictionaryDao().softDelete(DictionaryKind.LOCATION.key, "loc_test", now) }

        val after = snapshot()
        assertEquals("已删地点仍参与统计", 1, after.locations.size)
        assertEquals("沙发", after.locations.single().name)
        assertEquals(2, after.locations.single().count)
        assertEquals("分母按「有地点关联」算，不因删除缩水", 2, after.filledLocations)
        assertEquals(100.0, after.locations.single().percent, 0.01)
        assertTrue(after.locations.none { it.name.contains("（已删除）") })
        assertEquals("记录行同时展示已删地点原名", listOf("沙发"), rowOf(recordWithAll).locationList)
        assertEquals(listOf("沙发"), rowOf(recordWithLocation).locationList)
    }

    @Test
    fun deleted_position_stays_in_stats_and_record_rows_with_plain_name() {
        val before = snapshot()
        assertEquals(1, before.filledPositions)
        assertEquals(100.0, before.positions.single().percent, 0.01)

        runBlocking { db.dictionaryDao().softDelete(DictionaryKind.POSITION.key, "pos_test", now) }

        val after = snapshot()
        assertEquals("已删姿势仍参与统计", 1, after.positions.size)
        assertEquals("侧入", after.positions.single().name)
        assertEquals(1, after.positions.single().count)
        assertEquals("分母按「有姿势关联」算，不因删除缩水", 1, after.filledPositions)
        assertEquals(100.0, after.positions.single().percent, 0.01)
        assertTrue(after.positions.none { it.name.contains("（已删除）") })
        assertEquals("记录行同时展示已删姿势原名", listOf("侧入"), rowOf(recordWithAll).positionList)
    }

    @Test
    fun deleted_toy_stays_in_stats_record_toy_count_and_calendar() {
        assertEquals(2, snapshot().filledToys)
        assertEquals(
            mapOf(recordWithAll to 1, recordWithLocation to 0, recordWithToy to 1),
            allRows().associate { it.record.id to it.toyCount },
        )

        runBlocking { db.dictionaryDao().softDelete(DictionaryKind.TOY.key, "toy_test", now) }

        val after = snapshot()
        assertEquals("已删玩具仍参与统计", 1, after.toys.size)
        assertEquals("跳蛋", after.toys.single().name)
        assertEquals(2, after.toys.single().count)
        assertEquals(2, after.filledToys)
        assertTrue(after.toys.none { it.name.contains("（已删除）") })
        assertEquals("记录列表的玩具数同样按历史真相保留", 1, rowOf(recordWithAll).toyCount)
        assertEquals(1, rowOf(recordWithToy).toyCount)
        assertEquals("日历的玩具数同样保留", 1, calendarOf(recordWithAll).toyCount)
        assertEquals(1, calendarOf(recordWithToy).toyCount)
        val softDeleted = runBlocking {
            db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.TOY.key, "toy_test")?.deletedAt
        }
        assertNotNull("软删保留行本身", softDeleted)
    }

    @Test
    fun soft_deleted_items_and_partner_keep_history_in_detail_calendar_and_stats() {
        runBlocking {
            db.dictionaryDao().softDelete(DictionaryKind.SEX_TYPE.key, "st_test", now)
            db.dictionaryDao().softDelete(DictionaryKind.POSITION.key, "pos_test", now)
            db.dictionaryDao().softDelete(DictionaryKind.LOCATION.key, "loc_test", now)
            db.dictionaryDao().softDelete(DictionaryKind.TOY.key, "toy_test", now)
            db.partnerDao().softDelete("p1", now)
        }

        // 详情：四类字典都显示原名，无「（已删除）」；伴侣仍保留已删除标记
        val detail = detailOf(recordWithAll)
        assertEquals("详情里的类型用原名", listOf("口交"), detail.types)
        assertEquals("详情里的地点用原名", listOf("沙发"), detail.locations)
        assertEquals("详情里的姿势用原名", listOf("侧入"), detail.positions)
        assertEquals("详情里的玩具用原名", listOf("跳蛋"), detail.toys)
        assertEquals("伴侣仍保留已删除标记", listOf("伴侣一（已删除）"), detail.partners)

        // 记录列表
        val row = rowOf(recordWithAll)
        assertEquals(listOf("口交"), row.typeList)
        assertEquals(listOf("沙发"), row.locationList)
        assertEquals(listOf("侧入"), row.positionList)
        assertEquals(1, row.toyCount)
        assertEquals(listOf("伴侣一（已删除）"), row.partnerList)

        // 日历
        val entry = calendarOf(recordWithAll)
        assertEquals(listOf("口交"), entry.typeList)
        assertEquals(1, entry.toyCount)
        assertEquals(listOf("伴侣一（已删除）"), entry.partnerList)

        // 统计
        val after = snapshot()
        assertEquals("口交", after.types.single().name)
        assertEquals("沙发", after.locations.single().name)
        assertEquals("侧入", after.positions.single().name)
        assertEquals("跳蛋", after.toys.single().name)
        assertTrue(
            "字典统计不出现已删除后缀",
            (after.types + after.locations + after.positions + after.toys).none { it.name.contains("（已删除）") },
        )
        assertEquals("已删伴侣仍计入伴侣人数", 1, after.partnerCount)
        assertEquals("已删伴侣排行名带「（已删除）」", listOf("伴侣一（已删除）"), after.partnerActivities.map { it.name })
    }
}
