package com.mysecret.intimatetracker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.CalendarEntry
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.data.history.HistoryTruth
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.DictionaryWriteResult
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Gender
import com.mysecret.intimatetracker.domain.model.RelationshipType
import com.mysecret.intimatetracker.domain.partnerFilterLabel
import com.mysecret.intimatetracker.domain.WhoSelection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 历史真相 module 的集成行为（label 即真相）：
 * - 写入 / 改名时同步 label；读取直接使用 label，不再回查父行当前名；
 * - 父行删除保留关联与 label；伴侣标记只由父行状态决定；
 * - 记录行、日历、详情、统计走同一份 label。
 */
@RunWith(AndroidJUnit4::class)
class HistoryTruthModuleTest {

    private lateinit var db: AppDatabase
    private lateinit var history: HistoryTruth
    private lateinit var partners: PartnerRepository
    private lateinit var dictionary: DictionaryRepository
    private lateinit var records: RecordRepository
    private lateinit var stats: StatsRepository

    private val base = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        history = HistoryTruth(db)
        partners = PartnerRepository(db.partnerDao(), db, SyncTrigger { }, history)
        dictionary = DictionaryRepository(db, SyncTrigger { }, history)
        records = RecordRepository(db, SyncTrigger { }, history)
        stats = StatsRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun addPartner(id: String, name: String) {
        db.partnerDao().upsert(PartnerEntity(id = id, name = name, createdAt = base, updatedAt = base))
    }

    private suspend fun addDict(kind: DictionaryKind, id: String, name: String) {
        db.dictionaryDao().upsert(
            DictionaryEntity(
                kind = kind.key,
                id = id,
                name = name,
                nameKey = dictionaryNameKey(name),
                createdAt = base,
                updatedAt = base,
            ),
        )
    }

    private suspend fun rowOf(id: String): RecordListRow =
        records.observeBetween(0L, Long.MAX_VALUE).first().single { it.record.id == id }

    private suspend fun calendarOf(id: String): CalendarEntry =
        records.observeCalendar(0L, Long.MAX_VALUE).first().single { it.recordId == id }

    @Test
    fun save_writes_current_labels_and_drops_dangling_links() = runBlocking {
        addPartner("p1", "伴侣一")
        addDict(DictionaryKind.SEX_TYPE, "st1", "口交")

        val id = records.save(
            RecordDraft(
                timestamp = base,
                partnerIds = listOf("p1", "missing"),
                sexTypeIds = listOf("st1", "missing"),
            ),
        )

        assertEquals("伴侣一", db.recordDao().partnerLinkRows(id).single().label)
        assertEquals("口交", db.recordDao().dictionaryLinkRows(id).single().label)

        val row = rowOf(id)
        assertFalse("有有效伴侣关联就不是一个人", row.solo)
        assertEquals(listOf("伴侣一"), row.partnerList)
        assertEquals(listOf("口交"), row.typeList)
        assertEquals(listOf("伴侣一"), calendarOf(id).partnerList)
        val detail = history.linksFor(id)
        assertEquals(listOf("伴侣一"), detail.partners)
        assertEquals(listOf("口交"), detail.types)

        val snapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals("口交", snapshot.types.single().name)
        assertEquals(1, snapshot.types.single().count)
        assertEquals("伴侣一", snapshot.partnerActivities.single().name)
    }

    @Test
    fun editing_keeps_ghost_labels_and_solo_follows_resolved_partners() = runBlocking {
        addPartner("p1", "伴侣一")
        addDict(DictionaryKind.SEX_TYPE, "st1", "口交")
        val id = records.save(
            RecordDraft(timestamp = base, partnerIds = listOf("p1"), sexTypeIds = listOf("st1")),
        )

        partners.delete("p1")
        partners.purge("p1")
        dictionary.delete(DictionaryKind.SEX_TYPE, "st1")
        dictionary.purge(DictionaryKind.SEX_TYPE, "st1")

        val draft = records.loadDraft(id)!!
        records.save(draft.copy(notes = "改个备注"))

        val row = rowOf(id)
        assertEquals("幽灵伴侣沿用旧 label 并带标记", listOf("伴侣一（已删除）"), row.partnerList)
        assertEquals("幽灵字典项只显示旧 label", listOf("口交"), row.typeList)
        assertFalse("幽灵伴侣仍是关联，不能算一个人", row.solo)
        assertEquals(listOf("伴侣一（已删除）"), history.linksFor(id).partners)

        records.save(draft.copy(partnerIds = emptyList(), sexTypeIds = emptyList()))
        assertTrue("取消所有关联后才是真正一个人", rowOf(id).solo)
        assertTrue("取消后关联清空", db.recordDao().partnerLinkRows(id).isEmpty())
        assertEquals(emptyList<String>(), rowOf(id).partnerList)
    }

    @Test
    fun rename_syncs_all_history_labels_and_stats() = runBlocking {
        addPartner("p1", "旧伴侣")
        addDict(DictionaryKind.SEX_TYPE, "st1", "旧类型")
        val id = records.save(
            RecordDraft(timestamp = base, partnerIds = listOf("p1"), sexTypeIds = listOf("st1")),
        )

        partners.save("p1", "新伴侣", Gender.FEMALE, RelationshipType.LOVER, "备注")
        assertTrue(dictionary.update(DictionaryKind.SEX_TYPE, "st1", "新类型") is DictionaryWriteResult.Saved)

        assertEquals("新伴侣", db.recordDao().partnerLinkRows(id).single().label)
        assertEquals("新类型", db.recordDao().dictionaryLinkRows(id).single().label)
        assertEquals(listOf("新伴侣"), rowOf(id).partnerList)
        assertEquals(listOf("新类型"), rowOf(id).typeList)
        assertEquals(listOf("新伴侣"), calendarOf(id).partnerList)
        assertEquals(listOf("新伴侣"), history.linksFor(id).partners)
        assertEquals(listOf("新类型"), history.linksFor(id).types)

        val snapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals("新类型", snapshot.types.single().name)
        assertEquals("新伴侣", snapshot.partnerActivities.single().name)
    }

    @Test
    fun partner_markers_follow_delete_archive_and_restore() = runBlocking {
        addPartner("p1", "伴侣一")
        val id = records.save(RecordDraft(timestamp = base, partnerIds = listOf("p1")))

        assertEquals(listOf("伴侣一"), rowOf(id).partnerList)
        assertEquals("伴侣一", partnerFilterLabel("伴侣一", deleted = false, archived = false))

        partners.delete("p1")
        assertEquals(listOf("伴侣一（已删除）"), rowOf(id).partnerList)
        assertEquals(listOf("伴侣一（已删除）"), history.linksFor(id).partners)
        assertEquals("伴侣一（已删除）", partnerFilterLabel("伴侣一", deleted = true, archived = false))
        val deletedSnapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals("已删伴侣仍计入伴侣人数", 1, deletedSnapshot.partnerCount)
        assertEquals(
            listOf("伴侣一（已删除）"),
            deletedSnapshot.partnerActivities.map { it.name },
        )

        partners.restore("p1")
        assertEquals(listOf("伴侣一"), rowOf(id).partnerList)
        val restoredSnapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals(1, restoredSnapshot.partnerCount)
        assertEquals(listOf("伴侣一"), restoredSnapshot.partnerActivities.map { it.name })

        partners.setArchived("p1", true)
        assertEquals("归档不改变记录行里的名字标记", listOf("伴侣一"), rowOf(id).partnerList)
        assertEquals("伴侣一（已归档）", partnerFilterLabel("伴侣一", deleted = false, archived = true))
        val archivedSnapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals("已归档伴侣仍计入伴侣人数", 1, archivedSnapshot.partnerCount)
        assertEquals(
            "归档伴侣在排行里按记录行口径不加标记",
            listOf("伴侣一"),
            archivedSnapshot.partnerActivities.map { it.name },
        )
    }

    @Test
    fun read_uses_label_as_truth_and_repository_writes_keep_it_current() = runBlocking {
        addPartner("p1", "旧伴侣")
        addDict(DictionaryKind.SEX_TYPE, "st1", "旧类型")
        val id = records.save(
            RecordDraft(timestamp = base, partnerIds = listOf("p1"), sexTypeIds = listOf("st1")),
        )

        // 绕过 module / repository 直接改父行：读取仍显示 label，不会偷偷回查父行名。
        db.partnerDao().upsert(db.partnerDao().findIncludingDeleted("p1")!!.copy(name = "直接改名"))
        db.dictionaryDao().upsert(
            db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.SEX_TYPE.key, "st1")!!
                .copy(name = "直接改名", nameKey = dictionaryNameKey("直接改名")),
        )
        assertEquals(listOf("旧伴侣"), rowOf(id).partnerList)
        assertEquals(listOf("旧类型"), rowOf(id).typeList)

        // 走 repository 的改名会同步 label，读取随之更新。
        partners.save("p1", "走仓库改名", Gender.UNKNOWN, RelationshipType.OTHER, null)
        dictionary.update(DictionaryKind.SEX_TYPE, "st1", "走仓库改名")
        assertEquals(listOf("走仓库改名"), rowOf(id).partnerList)
        assertEquals(listOf("走仓库改名"), rowOf(id).typeList)
    }
}
