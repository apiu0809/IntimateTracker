package com.mysecret.intimatetracker

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.data.repo.PartnerRepository
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.repo.RecordDraft
import com.mysecret.intimatetracker.data.repo.RecordRepository
import com.mysecret.intimatetracker.data.repo.SettingsRepository
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.model.Gender
import com.mysecret.intimatetracker.domain.model.RelationshipType
import com.mysecret.intimatetracker.ui.calendar.CalendarViewModel
import com.mysecret.intimatetracker.ui.history.HistoryViewModel
import com.mysecret.intimatetracker.ui.stats.StatisticsViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 伴侣被彻底删除后，日历 / 历史 / 统计的「和谁」筛选应自动剔除它，避免留下看不见的筛选条件。 */
@RunWith(AndroidJUnit4::class)
class FilterPruneTest {

    private lateinit var db: AppDatabase
    private lateinit var partnerRepository: PartnerRepository
    private lateinit var recordRepository: RecordRepository
    private lateinit var statsRepository: StatsRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var photoRepository: PhotoRepository

    /** 测试里手动 new 的 ViewModel 不会自动 clear，必须收尾取消，否则会与 db.close() 抢连接。 */
    private val viewModels = mutableListOf<androidx.lifecycle.ViewModel>()

    private fun <T : androidx.lifecycle.ViewModel> track(vm: T): T {
        viewModels += vm
        return vm
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        partnerRepository = PartnerRepository(db.partnerDao(), db, SyncTrigger { })
        recordRepository = RecordRepository(db, SyncTrigger { })
        statsRepository = StatsRepository(db)
        settingsRepository = SettingsRepository(db.settingsDao(), SyncTrigger { })
        photoRepository = PhotoRepository(context, db, SyncTrigger { })

        db.partnerDao().upsert(
            PartnerEntity(id = "p1", name = "伴侣一", createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_000_000L),
        )
    }

    @After
    fun tearDown() {
        // 先停掉 ViewModel 的协程并等主线程空闲，再关库；否则 FilterPruneTest 偶发
        // 「Process crashed: SQLiteConnectionPool.close()」。
        viewModels.forEach { it.viewModelScope.cancel() }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        db.close()
    }

    @Test
    fun calendar_filter_keeps_deleted_partner_selectable() {
        val vm = track(CalendarViewModel(recordRepository, settingsRepository, partnerRepository))
        // 先等伴侣列表真正加载：筛选面板的 chip 在列表出来之前点不到。
        // ViewModel 直接收集 observeFilterable 做裁剪，不再经过 StateFlow 的初始空列表。
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.togglePartner("p1")
        assertEquals(setOf("p1"), vm.filter.partnerIds)

        runBlocking { partnerRepository.delete("p1") }

        // 软删的伴侣仍要留在筛选面板（名字标「（已删除）」），否则它名下的记录在筛选开启时看不到
        awaitUntil("删除的伴侣没有回到筛选列表") {
            vm.partners.value.any { it.id == "p1" && it.deletedAt != null }
        }
        assertEquals("筛选不应被清掉", setOf("p1"), vm.filter.partnerIds)
    }

    @Test
    fun history_filter_keeps_archived_partner_selectable() {
        val vm = track(HistoryViewModel(recordRepository, photoRepository, partnerRepository))
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.togglePartner("p1")
        assertEquals(setOf("p1"), vm.filter.who.partnerIds)

        runBlocking { partnerRepository.setArchived("p1", true) }

        awaitUntil("归档的伴侣没有回到筛选列表") {
            vm.partners.value.any { it.id == "p1" && it.isArchived }
        }
        assertEquals("筛选不应被清掉", setOf("p1"), vm.filter.who.partnerIds)
    }

    @Test
    fun calendar_filter_drops_purged_partner() {
        val vm = track(CalendarViewModel(recordRepository, settingsRepository, partnerRepository))
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.togglePartner("p1")

        runBlocking {
            partnerRepository.delete("p1")
            partnerRepository.purge("p1")
        }

        // 彻底删除后连行都没了，不能再留一个看不见的筛选条件
        awaitUntil("彻底删除后筛选未清理") { vm.filter.partnerIds.isEmpty() }
        assertTrue(vm.filter.partnerIds.isEmpty())
    }

    @Test
    fun history_filter_drops_purged_partner_but_keeps_solo() {
        val vm = track(HistoryViewModel(recordRepository, photoRepository, partnerRepository))
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.toggleOnlySolo()
        vm.togglePartner("p1")
        assertEquals(2, vm.filter.who.activeCount)

        runBlocking {
            partnerRepository.delete("p1")
            partnerRepository.purge("p1")
        }

        // 彻底删除后连行都没了，不能再留一个看不见的筛选条件；「一个人」不依赖伴侣行，应保留
        awaitUntil("彻底删除后筛选未清理") { vm.filter.who.partnerIds.isEmpty() }
        assertTrue(vm.filter.who.partnerIds.isEmpty())
        assertTrue("一个人仍保留", vm.filter.who.onlySolo)
        assertEquals(1, vm.filter.who.activeCount)
    }

    @Test
    fun statistics_filter_keeps_deleted_and_archived_partner_selectable() {
        val vm = track(StatisticsViewModel(statsRepository, partnerRepository))
        // 选项来源与日历 / 历史一致：含已删除 / 已归档，先等列表真正加载再勾选
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.togglePartner("p1")
        assertEquals(setOf("p1"), vm.who.partnerIds)

        runBlocking { partnerRepository.setArchived("p1", true) }
        awaitUntil("归档的伴侣没有回到筛选列表") {
            vm.partners.value.any { it.id == "p1" && it.isArchived }
        }
        assertEquals("归档不影响已选的「和谁」", setOf("p1"), vm.who.partnerIds)

        runBlocking { partnerRepository.delete("p1") }
        awaitUntil("删除的伴侣没有回到筛选列表") {
            vm.partners.value.any { it.id == "p1" && it.deletedAt != null }
        }
        assertEquals("软删不影响已选的「和谁」", setOf("p1"), vm.who.partnerIds)
        assertEquals(1, vm.who.activeCount)
    }

    @Test
    fun statistics_filter_drops_purged_partner_but_keeps_solo() {
        val vm = track(StatisticsViewModel(statsRepository, partnerRepository))
        awaitUntil("伴侣列表未加载") { vm.partners.value.any { it.id == "p1" } }
        vm.toggleOnlySolo()
        vm.togglePartner("p1")
        assertEquals(2, vm.who.activeCount)

        runBlocking {
            partnerRepository.delete("p1")
            partnerRepository.purge("p1")
        }

        // 彻底删除后连行都没了，不能再留一个看不见的筛选条件；「一个人」不依赖伴侣行，应保留
        awaitUntil("彻底删除后筛选未清理") { vm.who.partnerIds.isEmpty() }
        assertTrue(vm.who.partnerIds.isEmpty())
        assertTrue("一个人仍保留", vm.who.onlySolo)
        assertEquals(1, vm.who.activeCount)
    }

    @Test
    fun partner_history_list_keeps_archived_and_deleted() = runBlocking {
        partnerRepository.setArchived("p1", true)
        partnerRepository.delete("p1")

        assertTrue("活跃列表排除归档与已删", partnerRepository.observeActive().first().isEmpty())
        val history = partnerRepository.observeAllHistory().first()
        assertEquals(1, history.size)
        assertNotNull(history.single().deletedAt)
        assertTrue(history.single().isArchived)
    }

    @Test
    fun partner_restore_brings_it_back() = runBlocking {
        partnerRepository.delete("p1")
        assertTrue(partnerRepository.observeActive().first().isEmpty())
        assertEquals(1, partnerRepository.observeDeleted().first().size)

        partnerRepository.restore("p1")

        assertEquals(listOf("p1"), partnerRepository.observeActive().first().map { it.id })
        assertTrue(partnerRepository.observeDeleted().first().isEmpty())
    }

    @Test
    fun partner_restore_unarchives_and_returns_to_active_list() = runBlocking {
        partnerRepository.setArchived("p1", true)
        partnerRepository.delete("p1")
        assertTrue(partnerRepository.observeActive().first().isEmpty())

        partnerRepository.restore("p1")

        assertEquals(
            "恢复应同时取消归档，否则它只是从「已删除」挪进「已归档」，看起来像没恢复",
            listOf("p1"),
            partnerRepository.observeActive().first().map { it.id },
        )
    }

    @Test
    fun partner_restore_and_update_keeps_the_values_just_typed() = runBlocking {
        partnerRepository.setArchived("p1", true)
        partnerRepository.delete("p1")

        partnerRepository.restoreAndUpdate(
            id = "p1",
            name = "伴侣一改",
            gender = Gender.FEMALE,
            relationship = RelationshipType.LOVER,
            notes = "恢复时填的备注",
            avatarPath = null,
        )

        val restored = partnerRepository.observeActive().first().single()
        assertEquals("伴侣一改", restored.name)
        assertEquals(Gender.FEMALE, restored.gender)
        assertEquals(RelationshipType.LOVER, restored.relationshipType)
        assertEquals("恢复时填的备注", restored.notes)
        assertFalse(restored.isArchived)
        assertNull(restored.deletedAt)
    }

    @Test
    fun partner_find_by_name_includes_deleted_but_ignores_self() = runBlocking {
        assertEquals("p1", partnerRepository.findByName(" 伴侣一 ")?.id)
        assertNull(partnerRepository.findByName("伴侣一", excludeId = "p1"))

        partnerRepository.delete("p1")
        val deleted = partnerRepository.findByName("伴侣一")
        assertEquals("已删除伴侣同样算重名", "p1", deleted?.id)
        assertNotNull(deleted?.deletedAt)
    }

    @Test
    fun partner_rename_and_restore_keep_the_record_links() = runBlocking {
        val now = 1_700_000_000_000L
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now))
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r1", partnerId = "p1", label = "伴侣一"))

        partnerRepository.save("p1", "伴侣一改", Gender.FEMALE, RelationshipType.LOVER, "备注")
        assertEquals("改名不能把记录关联级联删掉", 1, db.recordDao().partnerLinkCount("p1"))

        partnerRepository.delete("p1")
        partnerRepository.restore("p1")
        assertEquals("恢复后记录关联仍在", 1, db.recordDao().partnerLinkCount("p1"))
    }

    @Test
    fun partner_purge_removes_row_but_keeps_record_history_link() = runBlocking {
        val now = 1_700_000_000_000L
        val recordId = recordRepository.save(RecordDraft(timestamp = now, partnerIds = listOf("p1")))
        assertEquals(1, db.recordDao().partnerLinkCount("p1"))

        partnerRepository.delete("p1")
        partnerRepository.purge("p1")

        // 彻底删除只物理删行，不再写墓碑：全量表与 partner 表里都不该再有它
        assertTrue("物理删除后连全量表里也没有", partnerRepository.observeAllHistory().first().isEmpty())
        assertNull("partner 表里已无该行", db.partnerDao().findIncludingDeleted("p1"))

        // 历史关联与名字快照必须保留（关联表只对 record 挂外键，删伴侣不应级联）
        assertEquals("历史关联保留", 1, db.recordDao().partnerLinkCount("p1"))
        val row = recordRepository.observeBetween(0L, Long.MAX_VALUE).first().single { it.record.id == recordId }
        assertEquals("关联 id 不变", listOf("p1"), row.partnerIdList)
        assertEquals("历史记录仍显示已删除伴侣", listOf("伴侣一（已删除）"), row.partnerList)
        val ghost = db.recordDao().observeLinkRows(recordId).first().single { it.kind == "partner" }
        assertEquals("编辑表单的幽灵选项仍能拿到最后已知名字", "p1", ghost.linkId)
        assertEquals("伴侣一", ghost.label)
    }

    private fun awaitUntil(message: String, timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        fail(message)
    }
}
