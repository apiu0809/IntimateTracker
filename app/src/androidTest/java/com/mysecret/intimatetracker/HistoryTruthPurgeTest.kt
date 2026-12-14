package com.mysecret.intimatetracker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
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

/**
 * 「彻底删除」也必须守住历史真相（彻底删除只物理删行，不再写墓碑）：
 *
 * 伴侣 / 字典项被物理删除（行没了）之后，
 * - 记录与它的关联、label 快照不能消失（关联表只有指向 record 的外键）；
 * - 字典项名字用父行当前名 / 关联快照还原，只显示原名，不再加「（已删除）」；
 * - 伴侣名字用关联快照还原，并继续标「（已删除）」；
 * - 统计排行、分母、玩具数都不缩水；伴侣软删后仍计入伴侣人数与排行（带「（已删除）」），
 *   彻底删除（物理删行）后不再计入伴侣人数 / 排行；
 * - 再编辑这条记录时，关联照常回写；已彻底删除的选项仍作为幽灵选项展示。
 */
@RunWith(AndroidJUnit4::class)
class HistoryTruthPurgeTest {

    private lateinit var db: AppDatabase
    private lateinit var partners: PartnerRepository
    private lateinit var dictionary: DictionaryRepository
    private lateinit var records: RecordRepository
    private lateinit var stats: StatsRepository

    private val base = 1_700_000_000_000L
    private lateinit var recordId: String

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        partners = PartnerRepository(db.partnerDao(), db, SyncTrigger { })
        dictionary = DictionaryRepository(db, SyncTrigger { })
        records = RecordRepository(db, SyncTrigger { })
        stats = StatsRepository(db)

        db.partnerDao().upsert(PartnerEntity(id = "p1", name = "伴侣一", createdAt = base, updatedAt = base))
        listOf(
            dict(DictionaryKind.SEX_TYPE, "st_test", "口交", 1),
            dict(DictionaryKind.POSITION, "pos_test", "侧入", 1),
            dict(DictionaryKind.LOCATION, "loc_test", "沙发", 1),
            dict(DictionaryKind.TOY, "toy_test", "跳蛋", 1),
        ).forEach { db.dictionaryDao().upsert(it) }

        recordId = records.save(
            RecordDraft(
                timestamp = base,
                partnerIds = listOf("p1"),
                sexTypeIds = listOf("st_test"),
                positionIds = listOf("pos_test"),
                locationIds = listOf("loc_test"),
                toyIds = listOf("toy_test"),
            ),
        )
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

    private fun row() = runBlocking { records.observeBetween(0L, Long.MAX_VALUE).first().single() }

    private fun snapshot() = runBlocking { stats.load(0L, Long.MAX_VALUE, WhoSelection()) }

    private fun dictionaryRow(kind: DictionaryKind, id: String) = runBlocking {
        db.dictionaryDao().byIdIncludingDeleted(kind.key, id)
    }

    @Test
    fun purged_partner_keeps_link_and_name_but_leaves_stats() = runBlocking {
        partners.delete("p1")
        val softDeleted = snapshot()
        assertEquals("软删伴侣仍计入伴侣人数", 1, softDeleted.partnerCount)
        assertEquals(
            "软删伴侣的排行名带「（已删除）」",
            listOf("伴侣一（已删除）"),
            softDeleted.partnerActivities.map { it.name },
        )

        partners.purge("p1")

        assertNull("伴侣行已被物理删除", db.partnerDao().findIncludingDeleted("p1"))

        val row = row()
        assertEquals("关联 id 不变", listOf("p1"), row.partnerIdList)
        assertEquals("名字用快照还原并标注", listOf("伴侣一（已删除）"), row.partnerList)
        assertEquals("彻底删除（物理删行）的伴侣不再计入伴侣人数", 0, snapshot().partnerCount)
        assertTrue("伴侣排行同样不计已彻底删除的伴侣", snapshot().partnerActivities.isEmpty())

        val link = db.recordDao().partnerLinkNames(recordId).single()
        assertEquals("伴侣一", link.name)
        assertTrue("伴侣仍标记已删除", link.deleted)
        assertEquals("伴侣关联行与 label 快照仍保留", "伴侣一", db.recordDao().partnerLinkRows(recordId).single().label)
    }

    @Test
    fun purged_sex_type_stays_in_ranking_and_record_row() = runBlocking {
        dictionary.delete(DictionaryKind.SEX_TYPE, "st_test")
        dictionary.purge(DictionaryKind.SEX_TYPE, "st_test")

        assertNull("类型行已被物理删除", dictionaryRow(DictionaryKind.SEX_TYPE, "st_test"))

        val after = snapshot()
        assertEquals("已彻底删除的类型仍参与排行", 1, after.types.size)
        assertEquals("口交", after.types.single().name)
        assertTrue("彻底删除后也不加「（已删除）」", after.types.none { it.name.contains("（已删除）") })
        assertEquals(1, after.types.single().count)
        assertEquals("类型分母不因删除缩水", 1, after.filledTypes)
        assertEquals(listOf("口交"), row().typeList)

        // 关联行与 label 快照仍在；详情 / 编辑表单的读取路径同样拿到原名
        val link = db.recordDao().dictionaryLinkRows(recordId)
            .single { it.kind == DictionaryKind.SEX_TYPE.key }
        assertEquals("st_test", link.itemId)
        assertEquals("口交", link.label)
        assertEquals(
            listOf("口交"),
            db.recordDao().dictionaryLinkNames(recordId)
                .filter { it.kind == DictionaryKind.SEX_TYPE.key }
                .map { it.name },
        )
    }

    @Test
    fun purged_location_position_and_toy_keep_history() = runBlocking {
        dictionary.purge(DictionaryKind.LOCATION, "loc_test")
        dictionary.purge(DictionaryKind.POSITION, "pos_test")
        dictionary.purge(DictionaryKind.TOY, "toy_test")

        assertNull("地点行已被物理删除", dictionaryRow(DictionaryKind.LOCATION, "loc_test"))
        assertNull("姿势行已被物理删除", dictionaryRow(DictionaryKind.POSITION, "pos_test"))
        assertNull("玩具行已被物理删除", dictionaryRow(DictionaryKind.TOY, "toy_test"))

        val row = row()
        assertEquals(listOf("沙发"), row.locationList)
        assertEquals(listOf("侧入"), row.positionList)
        assertEquals("玩具数照常计数", 1, row.toyCount)

        val after = snapshot()
        assertEquals("沙发", after.locations.single().name)
        assertEquals("侧入", after.positions.single().name)
        assertEquals("跳蛋", after.toys.single().name)
        assertEquals(1, after.locations.single().count)
        assertEquals(1, after.positions.single().count)
        assertEquals(1, after.toys.single().count)
        assertEquals(1, after.filledLocations)
        assertEquals(1, after.filledPositions)
        assertEquals(1, after.filledToys)
        assertTrue(
            "彻底删除的字典项不再标注已删除",
            (after.locations + after.positions + after.toys).none { it.name.contains("（已删除）") },
        )

        val detailNames = db.recordDao().dictionaryLinkNames(recordId)
        assertEquals(listOf("沙发"), detailNames.filter { it.kind == DictionaryKind.LOCATION.key }.map { it.name })
        assertEquals(listOf("侧入"), detailNames.filter { it.kind == DictionaryKind.POSITION.key }.map { it.name })
        assertEquals(listOf("跳蛋"), detailNames.filter { it.kind == DictionaryKind.TOY.key }.map { it.name })
    }

    @Test
    fun editing_after_purge_keeps_the_associations() = runBlocking {
        partners.delete("p1")
        partners.purge("p1")
        dictionary.delete(DictionaryKind.SEX_TYPE, "st_test")
        dictionary.purge(DictionaryKind.SEX_TYPE, "st_test")

        val draft = records.loadDraft(recordId)
        assertNotNull("草稿仍可读取", draft)
        val loaded = draft!!
        assertTrue("草稿仍带着已彻底删除的伴侣 id", loaded.partnerIds.contains("p1"))
        assertTrue("草稿仍带着已彻底删除的类型 id", loaded.sexTypeIds.contains("st_test"))
        assertTrue("其它关联也仍在草稿里", loaded.positionIds.contains("pos_test"))
        assertTrue(loaded.locationIds.contains("loc_test"))
        assertTrue(loaded.toyIds.contains("toy_test"))

        records.save(loaded.copy(notes = "改个备注"))

        val row = row()
        assertEquals("伴侣仍按历史真相显示", listOf("伴侣一（已删除）"), row.partnerList)
        assertEquals("字典项显示原名且无后缀", listOf("口交"), row.typeList)
        assertEquals(1, db.recordDao().partnerLinkCount("p1"))
        val typeLink = db.recordDao().dictionaryLinkRows(recordId)
            .single { it.kind == DictionaryKind.SEX_TYPE.key }
        assertEquals("st_test", typeLink.itemId)
        assertEquals("口交", typeLink.label)
        assertEquals("其它已存在的关联照常回写", listOf("沙发"), row.locationList)
        assertEquals(listOf("侧入"), row.positionList)
        assertEquals(1, row.toyCount)
    }

    @Test
    fun rename_refreshes_snapshot_before_purge() = runBlocking {
        dictionary.update(DictionaryKind.SEX_TYPE, "st_test", "口爱")

        // 改名当刻：展示用父行当前名字（无标记），label 快照同步刷新
        assertEquals(listOf("口爱"), row().typeList)
        assertEquals(
            "口爱",
            db.recordDao().dictionaryLinkRows(recordId)
                .single { it.kind == DictionaryKind.SEX_TYPE.key }
                .label,
        )

        dictionary.purge(DictionaryKind.SEX_TYPE, "st_test")

        // 彻底删除后：快照已是最后一次已知名字，而不是旧名；仍不加「（已删除）」
        assertEquals(listOf("口爱"), row().typeList)
        assertEquals("口爱", snapshot().types.single().name)
        assertTrue("彻底删除后不显示已删除后缀", snapshot().types.none { it.name.contains("（已删除）") })
    }

    @Test
    fun purged_items_are_exposed_as_ghost_options_for_the_edit_form() = runBlocking {
        partners.delete("p1")
        partners.purge("p1")
        dictionary.delete(DictionaryKind.SEX_TYPE, "st_test")
        dictionary.purge(DictionaryKind.SEX_TYPE, "st_test")

        val links = db.recordDao().observeLinkRows(recordId).first()
        val ghostPartner = links.single { it.kind == "partner" && it.linkId == "p1" }
        val ghostType = links.single { it.kind == "sex_type" && it.linkId == "st_test" }
        assertEquals("伴侣一", ghostPartner.label)
        assertEquals("口交", ghostType.label)
        assertTrue(
            "幽灵选项的 label 是最后一次已知名字，不带已删除后缀",
            links.none { it.label?.contains("（已删除）") == true },
        )
    }
}
