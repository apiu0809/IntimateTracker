package com.mysecret.intimatetracker

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.LocalTime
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class RecordRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: RecordRepository
    private val day = 86_400_000L
    private val base = 1_700_000_000_000L

    private fun localTimeAt(timestamp: Long): LocalTime {
        val zone = ZoneId.systemDefault()
        return LocalTime(zone, Clock.fixed(Instant.ofEpochMilli(timestamp), zone))
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        listOf(
            dict(DictionaryKind.SEX_TYPE, "st_001", "阴道性交", 0),
            dict(DictionaryKind.SEX_TYPE, "st_002", "口交", 1),
            dict(DictionaryKind.SEX_TYPE, "st_004", "自慰", 2),
            dict(DictionaryKind.POSITION, "pos_001", "正面女上位", 0),
            dict(DictionaryKind.POSITION, "pos_002", "背身女上位", 1),
            dict(DictionaryKind.POSITION, "pos_003", "传教士", 2),
            dict(DictionaryKind.POSITION, "pos_004", "跪姿后入", 3),
            dict(DictionaryKind.LOCATION, "loc_001", "卧室", 0),
            dict(DictionaryKind.TOY, "toy_1", "跳蛋", 0),
        ).forEach { db.dictionaryDao().upsert(it) }
        repository = RecordRepository(db, SyncTrigger { })
        db.partnerDao().upsert(
            PartnerEntity(
                id = "p1",
                name = "伴侣一",
                createdAt = base,
                updatedAt = base,
            ),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun dict(
        kind: DictionaryKind,
        id: String,
        name: String,
        sort: Int,
    ) = DictionaryEntity(
        kind = kind.key,
        id = id,
        name = name,
        nameKey = dictionaryNameKey(name),
        sortOrder = sort,
        createdAt = base,
        updatedAt = base,
    )

    @Test
    fun save_writes_record_and_all_cross_refs() = runBlocking {
        val id = repository.save(
            RecordDraft(
                timestamp = base,
                icon = "🔥",
                durationMinutes = 30,
                satisfaction = 4,
                initiator = Initiator.ME,
                protection = Protection.YES,
                myOrgasmCount = 1,
                partnerOrgasmCount = 2,
                partnerIds = listOf("p1"),
                sexTypeIds = listOf("st_001"),
                positionIds = listOf("pos_003"),
                toyIds = listOf("toy_1"),
                locationIds = listOf("loc_001"),
            ),
        )

        val saved = repository.find(id)
        assertEquals(30, saved?.durationMinutes)
        assertEquals(4, saved?.satisfaction)
        assertEquals(1, saved?.myOrgasmCount)
        assertEquals(2, saved?.partnerOrgasmCount)

        assertEquals(1, db.recordDao().partnerLinkCount("p1"))
        val rows = repository.observeBetween(base - day, base + day).first()
        assertEquals(1, rows.size)
        assertFalse("有伴侣关联就不是一个人", rows[0].solo)
        assertEquals(listOf("阴道性交"), rows[0].typeList)
        assertEquals(listOf("卧室"), rows[0].locationList)
        assertEquals(listOf("传教士"), rows[0].positionList)
        assertEquals(1, rows[0].toyCount)
        assertEquals("🔥", rows[0].emoji)
    }

    @Test
    fun saving_again_replaces_links_instead_of_duplicating() = runBlocking {
        val id = repository.save(
            RecordDraft(timestamp = base, partnerIds = listOf("p1"), sexTypeIds = listOf("st_001")),
        )
        repository.save(
            RecordDraft(id = id, timestamp = base, partnerIds = emptyList(), sexTypeIds = listOf("st_002")),
        )

        assertEquals(0, db.recordDao().partnerLinkCount("p1"))
        val rows = repository.observeBetween(base - day, base + day).first()
        assertEquals(listOf("口交"), rows[0].typeList)
        assertTrue(rows[0].solo)
    }

    @Test
    fun calendar_entry_falls_back_to_type_emoji() = runBlocking {
        repository.save(RecordDraft(timestamp = base, sexTypeIds = listOf("st_004")))

        val entries = repository.observeCalendar(base - day, base + day).first()
        assertEquals(1, entries.size)
        assertEquals(listOf("🖐️"), entries[0].icons)
    }

    @Test
    fun loadDraft_returns_all_selections_for_editing() = runBlocking {
        val id = repository.save(
            RecordDraft(
                timestamp = base,
                icon = "🔥",
                durationMinutes = 30,
                satisfaction = 4,
                partnerIds = listOf("p1"),
                sexTypeIds = listOf("st_001"),
                positionIds = listOf("pos_003"),
                toyIds = listOf("toy_1"),
                locationIds = listOf("loc_001"),
            ),
        )

        val draft = repository.loadDraft(id)

        assertNotNull(draft)
        assertEquals("🔥", draft!!.icon)
        assertEquals(30, draft.durationMinutes)
        assertEquals(4, draft.satisfaction)
        assertEquals(listOf("p1"), draft.partnerIds)
        assertEquals(listOf("st_001"), draft.sexTypeIds)
        assertEquals(listOf("pos_003"), draft.positionIds)
        assertEquals(listOf("toy_1"), draft.toyIds)
        assertEquals(listOf("loc_001"), draft.locationIds)
    }

    @Test
    fun save_drops_links_to_ids_that_no_longer_exist() = runBlocking {
        // 模拟「表单开着时，别处把选中项彻底删掉了」：写交叉表不能撞外键
        db.partnerDao().hardDelete("p1")

        val id = repository.save(
            RecordDraft(
                timestamp = base,
                partnerIds = listOf("p1", "p_missing"),
                sexTypeIds = listOf("st_001", "st_missing"),
                locationIds = listOf("loc_missing"),
            ),
        )

        val saved = repository.find(id)
        assertNotNull(saved)
        assertEquals(0, db.recordDao().partnerLinkCount("p1"))

        val row = repository.observeBetween(base - day, base + day).first().single()
        assertTrue("没有有效伴侣时按单人记录", row.solo)
        assertEquals("悬空 id 被过滤，只留下仍存在的类型", listOf("阴道性交"), row.typeList)
        assertTrue("地点全被过滤时列表为空", row.locationList.isEmpty())
    }

    @Test
    fun dictionary_ids_are_scoped_by_kind() = runBlocking {
        // 合并成一张表后，同一个 id 可以在不同 kind 下各有一行；关联必须按 kind 区分。
        db.dictionaryDao().upsert(dict(DictionaryKind.SEX_TYPE, "shared", "共享类型", 9))
        db.dictionaryDao().upsert(dict(DictionaryKind.LOCATION, "shared", "共享地点", 9))

        val id = repository.save(
            RecordDraft(
                timestamp = base,
                // loc_001 是地点，不应被当成类型；shared 在类型和地点各有一份。
                sexTypeIds = listOf("loc_001", "shared"),
                locationIds = listOf("shared"),
            ),
        )

        val row = repository.observeBetween(base - day, base + day).first().single { it.record.id == id }
        assertEquals(listOf("共享类型"), row.typeList)
        assertEquals(listOf("共享地点"), row.locationList)
    }

    @Test
    fun soft_deleted_dictionary_item_keeps_plain_name_in_history() = runBlocking {
        val id = repository.save(RecordDraft(timestamp = base, sexTypeIds = listOf("st_001")))

        db.dictionaryDao().softDelete(DictionaryKind.SEX_TYPE.key, "st_001", System.currentTimeMillis())

        val row = repository.observeBetween(base - day, base + day).first().single()
        assertEquals("历史字典项只显示原名，不加已删除后缀", listOf("阴道性交"), row.typeList)

        val draft = repository.loadDraft(id)!!
        assertEquals(listOf("st_001"), draft.sexTypeIds)

        repository.save(draft.copy(notes = "改个备注"))
        assertEquals(
            "编辑旧记录后，已软删项的关联仍应保留",
            listOf("st_001"),
            db.recordDao().dictionaryIds(id, DictionaryKind.SEX_TYPE.key),
        )
    }

    @Test
    fun editing_a_record_keeps_its_photos() = runBlocking {
        val id = repository.save(RecordDraft(timestamp = base, partnerIds = listOf("p1")))
        val now = 1_700_000_000_000L
        db.photoDao().insert(
            PhotoEntity(
                id = "ph1",
                recordId = id,
                relPath = "images/2024/01/ph1.jpg",
                createdAt = now,
                updatedAt = now,
            ),
        )

        repository.save(RecordDraft(id = id, timestamp = base, notes = "改备注"))

        assertEquals("编辑记录不能把照片级联删掉", 1, db.photoDao().byRecord(id).size)
    }

    @Test
    fun delete_soft_deletes_record_and_its_photos() = runBlocking {
        val id = repository.save(RecordDraft(timestamp = base, partnerIds = listOf("p1")))
        val now = 1_700_000_000_000L
        db.photoDao().insert(
            PhotoEntity(
                id = "ph1",
                recordId = id,
                relPath = "images/2024/01/ph1.jpg",
                createdAt = now,
                updatedAt = now,
            ),
        )

        repository.delete(id)

        assertNull("记录应软删", db.recordDao().find(id))
        assertTrue("照片行也应一起软删", db.photoDao().byRecord(id).isEmpty())
    }

    @Test
    fun rhythm_reports_days_since_longest_gap_and_needs_three_samples() = runBlocking {
        val now = (base / day) * day + 12 * 3_600_000L
        repository.save(RecordDraft(timestamp = now - 2 * day))
        repository.save(RecordDraft(timestamp = now - 6 * day))
        repository.save(RecordDraft(timestamp = now - 8 * day))
        repository.save(RecordDraft(timestamp = now - 12 * day))

        val stats = repository.rhythm(time = localTimeAt(now))
        assertEquals(2, stats.daysSinceLast)
        assertEquals(4, stats.longestGapDays)
        assertEquals(3..5, stats.usualRange)
    }

    @Test
    fun rhythm_is_empty_when_no_records() = runBlocking {
        val stats = repository.rhythm(time = localTimeAt(base))
        assertNull(stats.daysSinceLast)
        assertNull(stats.longestGapDays)
        assertNull(stats.usualRange)
    }
}
