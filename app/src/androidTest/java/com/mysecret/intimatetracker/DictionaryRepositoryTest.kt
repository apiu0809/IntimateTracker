package com.mysecret.intimatetracker

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaries
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.repo.DefaultsResult
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.DictionaryWriteResult
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 字典仓库（v7：`dictionary_item` 单表 + `record_dictionary_ref` 关联）的回归。
 *
 * 锁住的核心语义：
 * - 名称在同类内唯一，且**软删行也占名**；跨 kind 同名 / 同 id 互不影响；
 * - 编辑只改备注 / 只改大小写或首尾空格时不查重；改名命中在用或已删项返回 [DictionaryWriteResult.NameTaken]；
 * - 彻底删除物理删行、释放名称，但历史记录关联与 label 快照保留；
 * - 默认项与自建项完全等价，`restoreDefaults` 只补缺失且未被占用的默认名称（新 id、跳过已删同名、不覆盖、追加排序）；
 * - 没有 tombstone 表，删除/彻底删除都不会写墓碑。
 */
@RunWith(AndroidJUnit4::class)
class DictionaryRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: DictionaryRepository
    private var syncCalls = 0

    @Before
    fun setUp() {
        db = newDb(withDefaults = false)
        syncCalls = 0
        repository = DictionaryRepository(db) { syncCalls++ }
    }

    @After
    fun tearDown() {
        if (db.isOpen) db.close()
    }

    // ---------------------------------------------------------------------
    // 测试辅助
    // ---------------------------------------------------------------------

    private fun newDb(withDefaults: Boolean): AppDatabase {
        val builder = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            AppDatabase::class.java,
        ).allowMainThreadQueries()
        if (withDefaults) builder.addCallback(DefaultDictionaryCallback)
        return builder.build()
    }

    /** 换成带默认项（`onCreate` 回调写入）的库；调用后需重新拿 `repository`。 */
    private fun useSeededDb() {
        if (db.isOpen) db.close()
        db = newDb(withDefaults = true)
        syncCalls = 0
        repository = DictionaryRepository(db) { syncCalls++ }
    }

    /** 直接构造字典行：用于检验 PK(kind, id)、唯一索引等仓库层之外的库级约束。 */
    private fun dict(
        kind: DictionaryKind,
        id: String,
        name: String,
        sort: Int,
        note: String? = null,
        deletedAt: Long? = null,
    ) = DictionaryEntity(
        kind = kind.key,
        id = id,
        name = name,
        nameKey = dictionaryNameKey(name),
        notes = note,
        sortOrder = sort,
        createdAt = 1_000,
        updatedAt = 1_000,
        deletedAt = deletedAt,
    )

    private suspend fun addOk(kind: DictionaryKind, name: String, note: String? = null): String {
        val result = repository.add(kind, name, note)
        assertTrue("add($kind, $name) 应成功，实际 $result", result is DictionaryWriteResult.Saved)
        return (result as DictionaryWriteResult.Saved).id
    }

    private suspend fun activeNames(kind: DictionaryKind): List<String> =
        repository.observe(kind).first().map { it.name }

    private suspend fun createRecord(id: String = "r1", at: Long = 1_700_000_000_000L) {
        db.recordDao().upsert(RecordEntity(id = id, timestamp = at, createdAt = at, updatedAt = at))
    }

    private suspend fun link(recordId: String, kind: DictionaryKind, itemId: String, label: String) {
        db.recordDao().linkDictionary(RecordDictionaryRef(recordId, kind.key, itemId, label))
    }

    private fun tableCount(name: String): Int =
        db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(name),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    private fun rawInsert(
        kind: DictionaryKind,
        id: String,
        name: String,
        now: Long = 1_000,
        deletedAt: Long? = null,
    ) {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO dictionary_item " +
                "(kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                "VALUES (?, ?, ?, ?, NULL, 1, ?, ?, ?)",
            arrayOf<Any?>(kind.key, id, name, dictionaryNameKey(name), now, now, deletedAt),
        )
    }

    // ---------------------------------------------------------------------
    // 新增 / 唯一性
    // ---------------------------------------------------------------------

    @Test
    fun add_trims_name_and_note_and_appends_sort_order() = runBlocking {
        val result = repository.add(DictionaryKind.POSITION, "  背身女上位  ", "  偏深  ")
        assertEquals(1, syncCalls)

        val item = repository.observe(DictionaryKind.POSITION).first().single()
        assertTrue(result is DictionaryWriteResult.Saved)
        assertEquals((result as DictionaryWriteResult.Saved).id, item.id)
        assertEquals("背身女上位", item.name)
        assertEquals("偏深", item.note)
        assertFalse(item.deleted)

        val entity = db.dictionaryDao().byId(DictionaryKind.POSITION.key, item.id)!!
        assertEquals("背身女上位", entity.nameKey)
        assertEquals(1, entity.sortOrder)

        addOk(DictionaryKind.POSITION, "侧入", null)
        assertEquals(listOf(1, 2), db.dictionaryDao().allActive(DictionaryKind.POSITION.key).map { it.sortOrder })
        assertEquals(2, syncCalls)
    }

    @Test
    fun add_blank_name_is_invalid_and_does_not_touch_db() = runBlocking {
        assertEquals(DictionaryWriteResult.InvalidName, repository.add(DictionaryKind.TOY, "   ", "备注"))

        assertTrue(repository.observe(DictionaryKind.TOY).first().isEmpty())
        assertTrue(db.dictionaryDao().all().isEmpty())
        assertEquals("无效输入不应触发同步", 0, syncCalls)
    }

    @Test
    fun add_keeps_notes_for_every_kind_and_blank_note_becomes_null() = runBlocking {
        addOk(DictionaryKind.TOY, "跳蛋", "入门款")
        addOk(DictionaryKind.TOY, "润滑液", "   ")
        addOk(DictionaryKind.LOCATION, "沙发", "客厅角落")
        addOk(DictionaryKind.SEX_TYPE, "素股", "不插入")

        val toys = repository.observe(DictionaryKind.TOY).first()
        assertEquals(listOf("跳蛋", "润滑液"), toys.map { it.name })
        assertEquals("入门款", toys[0].note)
        assertNull("空白备注应存 null", toys[1].note)
        assertEquals("客厅角落", repository.observe(DictionaryKind.LOCATION).first().single().note)
        assertEquals("不插入", repository.observe(DictionaryKind.SEX_TYPE).first().single().note)
    }

    @Test
    fun add_duplicate_name_in_same_kind_returns_name_taken_ignoring_case_and_spaces() = runBlocking {
        val firstId = addOk(DictionaryKind.SEX_TYPE, "BDSM", "第一批")
        syncCalls = 0

        val exact = repository.add(DictionaryKind.SEX_TYPE, "BDSM", "第二批")
        val trimmed = repository.add(DictionaryKind.SEX_TYPE, "  BDSM  ", null)
        val caseOnly = repository.add(DictionaryKind.SEX_TYPE, "bdsm", null)

        listOf(exact, trimmed, caseOnly).forEach { result ->
            assertTrue("同名应返回 NameTaken，实际 $result", result is DictionaryWriteResult.NameTaken)
            val existing = (result as DictionaryWriteResult.NameTaken).existing
            assertEquals(firstId, existing.id)
            assertEquals("BDSM", existing.name)
            assertFalse("命中的是在用项", existing.deleted)
        }
        assertEquals("冲突不应新增行", listOf("BDSM"), activeNames(DictionaryKind.SEX_TYPE))
        assertEquals("重名是正常结果，不应触发同步", 0, syncCalls)
    }

    @Test
    fun add_same_name_as_soft_deleted_item_returns_name_taken_with_deleted_flag() = runBlocking {
        val firstId = addOk(DictionaryKind.TOY, "跳蛋")
        assertTrue(repository.delete(DictionaryKind.TOY, firstId))
        syncCalls = 0

        val result = repository.add(DictionaryKind.TOY, " 跳蛋 ")

        assertTrue("软删项也占名，实际 $result", result is DictionaryWriteResult.NameTaken)
        val existing = (result as DictionaryWriteResult.NameTaken).existing
        assertEquals(firstId, existing.id)
        assertTrue("界面据此提示「恢复它」", existing.deleted)
        assertTrue(repository.observe(DictionaryKind.TOY).first().isEmpty())
        assertEquals(1, db.dictionaryDao().allIncludingDeleted(DictionaryKind.TOY.key).size)
        assertEquals("被软删项挡下不应触发同步", 0, syncCalls)
    }

    @Test
    fun same_name_and_same_id_are_allowed_across_kinds() = runBlocking {
        val locationId = addOk(DictionaryKind.LOCATION, "卧室", "地点备注")
        val positionId = addOk(DictionaryKind.POSITION, "卧室", "姿势备注")
        val sexTypeId = addOk(DictionaryKind.SEX_TYPE, "卧室", null)

        assertNotEquals(locationId, positionId)
        assertEquals("卧室", repository.observe(DictionaryKind.LOCATION).first().single().name)
        assertEquals("地点备注", repository.observe(DictionaryKind.LOCATION).first().single().note)
        assertEquals("姿势备注", repository.observe(DictionaryKind.POSITION).first().single().note)
        assertEquals("卧室", repository.observe(DictionaryKind.SEX_TYPE).first().single().name)
        assertNull(repository.observe(DictionaryKind.TOY).first().firstOrNull())

        // 主键是 (kind, id)：同一个 id 在不同 kind 下是两行，互不覆盖、互不误删。
        db.dictionaryDao().upsert(dict(DictionaryKind.SEX_TYPE, "shared", "共享类型", 9))
        db.dictionaryDao().upsert(dict(DictionaryKind.LOCATION, "shared", "共享地点", 9))
        assertEquals("共享类型", db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, "shared")?.name)
        assertEquals("共享地点", db.dictionaryDao().byId(DictionaryKind.LOCATION.key, "shared")?.name)

        assertTrue(repository.purge(DictionaryKind.LOCATION, "shared"))
        assertNotNull("删地点不能把同 id 的类型一起删掉", db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, "shared"))
        assertNull(db.dictionaryDao().byId(DictionaryKind.LOCATION.key, "shared"))
    }

    @Test
    fun find_by_name_is_kind_scoped_and_includes_deleted_but_ignores_self() = runBlocking {
        val id = addOk(DictionaryKind.LOCATION, "BDSM")

        assertEquals(id, repository.findByName(DictionaryKind.LOCATION, "  bdsm ")?.id)
        assertNull("编辑自己时不算重名", repository.findByName(DictionaryKind.LOCATION, "BDSM", excludeId = id))
        assertNull("空白名称不命中", repository.findByName(DictionaryKind.LOCATION, "   "))
        assertNull("跨 kind 不命中", repository.findByName(DictionaryKind.POSITION, "BDSM"))

        repository.delete(DictionaryKind.LOCATION, id)
        val deleted = repository.findByName(DictionaryKind.LOCATION, "bdsm")
        assertNotNull(deleted)
        assertEquals("已删除项同样算重名，界面据此提示恢复", id, deleted!!.id)
        assertTrue(deleted.deleted)
    }

    // ---------------------------------------------------------------------
    // 编辑
    // ---------------------------------------------------------------------

    @Test
    fun update_renames_and_refreshes_history_label() = runBlocking {
        val id = addOk(DictionaryKind.SEX_TYPE, "素股", "旧备注")
        createRecord("r1")
        link("r1", DictionaryKind.SEX_TYPE, id, "素股")
        syncCalls = 0

        val result = repository.update(DictionaryKind.SEX_TYPE, id, " 素股改 ", " 新备注 ")

        assertTrue("改名应成功，实际 $result", result is DictionaryWriteResult.Saved)
        assertEquals(1, syncCalls)
        val item = repository.observe(DictionaryKind.SEX_TYPE).first().single()
        assertEquals("素股改", item.name)
        assertEquals("新备注", item.note)
        val entity = db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, id)!!
        assertEquals("素股改", entity.nameKey)
        assertEquals("原 sortOrder 不变", 1, entity.sortOrder)
        assertNull(entity.deletedAt)

        assertEquals("改名要刷新历史关联的 label 快照", "素股改", db.recordDao().dictionaryLinkRows("r1").single().label)
        assertEquals("素股改", db.recordDao().dictionaryLinkNames("r1").single().name)
    }

    @Test
    fun update_with_unchanged_name_key_skips_conflict_check() = runBlocking {
        val id = addOk(DictionaryKind.POSITION, "bdsm", "旧备注")
        createRecord("r1")
        link("r1", DictionaryKind.POSITION, id, "bdsm")

        // 只改备注：name_key 没变，即使……也没有可冲突的项，必须直接保存。
        val noteOnly = repository.update(DictionaryKind.POSITION, id, "bdsm", "新备注")
        assertTrue("只改备注应成功，实际 $noteOnly", noteOnly is DictionaryWriteResult.Saved)
        assertEquals("新备注", repository.observe(DictionaryKind.POSITION).first().single().note)

        // 只改大小写 / 首尾空格：name_key 不变 → 不查重，直接保存并刷新展示名。
        val caseOnly = repository.update(DictionaryKind.POSITION, id, "  BDSM  ", "备注2")
        assertTrue("只改大小写不应判重名，实际 $caseOnly", caseOnly is DictionaryWriteResult.Saved)
        val item = repository.observe(DictionaryKind.POSITION).first().single()
        assertEquals("BDSM", item.name)
        assertEquals("备注2", item.note)
        assertEquals("bdsm", db.dictionaryDao().byId(DictionaryKind.POSITION.key, id)?.nameKey)
        assertEquals("显示名变化时刷新历史快照", "BDSM", db.recordDao().dictionaryLinkRows("r1").single().label)
        assertEquals("整张表仍只有一行", 1, db.dictionaryDao().all().size)
    }

    @Test
    fun update_rename_conflict_with_active_or_deleted_item_returns_name_taken() = runBlocking {
        val idA = addOk(DictionaryKind.POSITION, "甲")
        val idB = addOk(DictionaryKind.POSITION, "乙")
        val idC = addOk(DictionaryKind.POSITION, "丙")
        repository.delete(DictionaryKind.POSITION, idC)
        syncCalls = 0

        val againstActive = repository.update(DictionaryKind.POSITION, idA, " 乙 ", "x")
        assertTrue("改名撞在用项，实际 $againstActive", againstActive is DictionaryWriteResult.NameTaken)
        assertEquals(idB, (againstActive as DictionaryWriteResult.NameTaken).existing.id)
        assertFalse(againstActive.existing.deleted)

        val againstDeleted = repository.update(DictionaryKind.POSITION, idA, "丙", "x")
        assertTrue("改名撞已删项，实际 $againstDeleted", againstDeleted is DictionaryWriteResult.NameTaken)
        val deletedHit = (againstDeleted as DictionaryWriteResult.NameTaken).existing
        assertEquals(idC, deletedHit.id)
        assertTrue("已删除同名项也是占用", deletedHit.deleted)

        assertEquals("冲突后原项保持不变", "甲", db.dictionaryDao().byId(DictionaryKind.POSITION.key, idA)?.name)
        assertEquals("失败不应触发同步", 0, syncCalls)

        val ok = repository.update(DictionaryKind.POSITION, idA, "丁", "新备注")
        assertTrue("改成空闲名称应成功，实际 $ok", ok is DictionaryWriteResult.Saved)
        assertEquals(1, syncCalls)
        assertEquals("改名保留原位置：甲(原 sort 1) → 丁 仍排在乙前面", listOf("丁", "乙"), activeNames(DictionaryKind.POSITION))
    }

    @Test
    fun update_blank_name_missing_item_and_soft_deleted_item_are_rejected() = runBlocking {
        val id = addOk(DictionaryKind.POSITION, "侧入")
        repository.delete(DictionaryKind.POSITION, id)
        syncCalls = 0

        assertEquals(DictionaryWriteResult.InvalidName, repository.update(DictionaryKind.POSITION, id, "   ", "备注"))
        assertEquals("软删项不能用 update 改，需 restore", DictionaryWriteResult.NotFound, repository.update(DictionaryKind.POSITION, id, "新名", null))
        assertEquals(DictionaryWriteResult.NotFound, repository.update(DictionaryKind.POSITION, "missing", "新名", null))
        assertEquals(0, syncCalls)
        assertEquals("侧入", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.POSITION.key, id)?.name)
    }

    // ---------------------------------------------------------------------
    // 软删 / 恢复 / 排序
    // ---------------------------------------------------------------------

    @Test
    fun delete_soft_deletes_and_returns_false_when_already_deleted() = runBlocking {
        val id = addOk(DictionaryKind.POSITION, "站立后入")
        syncCalls = 0

        assertTrue(repository.delete(DictionaryKind.POSITION, id))
        assertEquals(1, syncCalls)
        assertTrue("管理页 / 新建记录只看未删项", repository.observe(DictionaryKind.POSITION).first().isEmpty())
        assertEquals(1, repository.observeDeleted(DictionaryKind.POSITION).first().size)
        assertTrue(repository.observeIncludingDeleted(DictionaryKind.POSITION).first().single().deleted)
        assertEquals(0, db.dictionaryDao().countActive(DictionaryKind.POSITION.key))
        assertNull(db.dictionaryDao().byId(DictionaryKind.POSITION.key, id))
        assertNotNull("软删行留在表里占名", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.POSITION.key, id)?.deletedAt)

        assertFalse("重复软删应返回 false", repository.delete(DictionaryKind.POSITION, id))
        assertFalse("不存在的项返回 false", repository.delete(DictionaryKind.POSITION, "missing"))
        assertEquals("无效软删不应触发同步", 1, syncCalls)
    }

    @Test
    fun observe_including_deleted_keeps_deleted_items_for_edit_form() = runBlocking {
        val id = addOk(DictionaryKind.TOY, "跳蛋", "入门款")
        repository.delete(DictionaryKind.TOY, id)

        assertTrue("管理页 / 新建记录仍只看未删项", repository.observe(DictionaryKind.TOY).first().isEmpty())
        assertEquals(1, repository.observeDeleted(DictionaryKind.TOY).first().size)
        val all = repository.observeIncludingDeleted(DictionaryKind.TOY).first()
        assertEquals(1, all.size)
        assertEquals("跳蛋", all.single().name)
        assertEquals("入门款", all.single().note)
        assertTrue("编辑记录时能识别这是已删项", all.single().deleted)
    }

    @Test
    fun restore_soft_deleted_item_appends_to_end_and_keeps_content() = runBlocking {
        val idA = addOk(DictionaryKind.POSITION, "甲", "旧备注")
        addOk(DictionaryKind.POSITION, "乙")
        addOk(DictionaryKind.POSITION, "丙")
        repository.delete(DictionaryKind.POSITION, idA)
        syncCalls = 0

        val result = repository.restore(DictionaryKind.POSITION, idA)

        assertTrue("恢复应成功，实际 $result", result is DictionaryWriteResult.Saved)
        assertEquals(idA, (result as DictionaryWriteResult.Saved).id)
        assertEquals(1, syncCalls)
        assertEquals("恢复项追加到末尾", listOf("乙", "丙", "甲"), activeNames(DictionaryKind.POSITION))
        val restored = repository.observe(DictionaryKind.POSITION).first().last()
        assertEquals("甲", restored.name)
        assertEquals("旧备注", restored.note)
        assertEquals(4, db.dictionaryDao().byId(DictionaryKind.POSITION.key, idA)?.sortOrder)
        assertTrue("恢复后不再出现在已删除区", repository.observeDeleted(DictionaryKind.POSITION).first().isEmpty())
    }

    @Test
    fun restore_active_item_is_idempotent_and_unknown_item_is_not_found() = runBlocking {
        val id = addOk(DictionaryKind.POSITION, "甲")
        syncCalls = 0

        val again = repository.restore(DictionaryKind.POSITION, id)
        assertTrue("恢复在用项应幂等返回 Saved，实际 $again", again is DictionaryWriteResult.Saved)
        assertEquals(1, db.dictionaryDao().all().size)
        assertEquals(listOf("甲"), activeNames(DictionaryKind.POSITION))

        assertEquals(DictionaryWriteResult.NotFound, repository.restore(DictionaryKind.POSITION, "missing"))
        assertEquals(DictionaryWriteResult.NotFound, repository.restoreAndUpdate(DictionaryKind.POSITION, "missing", "新名"))
    }

    @Test
    fun restore_and_update_applies_values_and_keeps_old_note_when_blank() = runBlocking {
        val id = addOk(DictionaryKind.POSITION, "甲", "旧备注")
        addOk(DictionaryKind.POSITION, "乙")
        addOk(DictionaryKind.POSITION, "丙")
        repository.delete(DictionaryKind.POSITION, id)
        syncCalls = 0

        val blankNote = repository.restoreAndUpdate(DictionaryKind.POSITION, id, "甲（改）", "   ")
        assertTrue("恢复并更新应成功，实际 $blankNote", blankNote is DictionaryWriteResult.Saved)
        assertEquals("恢复项追加到末尾", listOf("乙", "丙", "甲（改）"), activeNames(DictionaryKind.POSITION))
        val first = repository.observe(DictionaryKind.POSITION).first().last()
        assertEquals("备注留空时保留旧备注，不能静默清空", "旧备注", first.note)
        assertEquals(4, db.dictionaryDao().byId(DictionaryKind.POSITION.key, id)?.sortOrder)

        repository.delete(DictionaryKind.POSITION, id)
        val newNote = repository.restoreAndUpdate(DictionaryKind.POSITION, id, "甲（新）", "恢复时的新备注")
        assertTrue("再次恢复并更新应成功，实际 $newNote", newNote is DictionaryWriteResult.Saved)
        val items = repository.observe(DictionaryKind.POSITION).first()
        assertEquals(listOf("乙", "丙", "甲（新）"), items.map { it.name })
        assertEquals("恢复时填的新备注要保留", "恢复时的新备注", items.last().note)
        assertTrue(repository.observeDeleted(DictionaryKind.POSITION).first().isEmpty())
    }

    @Test
    fun restore_and_update_with_taken_name_returns_conflict_without_changing_state() = runBlocking {
        val idA = addOk(DictionaryKind.POSITION, "甲")
        val idB = addOk(DictionaryKind.POSITION, "乙")
        val idC = addOk(DictionaryKind.POSITION, "丙")
        repository.delete(DictionaryKind.POSITION, idA)
        repository.delete(DictionaryKind.POSITION, idC)
        syncCalls = 0

        val activeHit = repository.restoreAndUpdate(DictionaryKind.POSITION, idA, "乙", "x")
        assertTrue("恢复时改名撞在用项，实际 $activeHit", activeHit is DictionaryWriteResult.NameTaken)
        assertEquals(idB, (activeHit as DictionaryWriteResult.NameTaken).existing.id)
        assertFalse(activeHit.existing.deleted)

        val deletedHit = repository.restoreAndUpdate(DictionaryKind.POSITION, idA, "丙", "x")
        assertTrue("恢复时改名撞已删项，实际 $deletedHit", deletedHit is DictionaryWriteResult.NameTaken)
        val hit = (deletedHit as DictionaryWriteResult.NameTaken).existing
        assertEquals(idC, hit.id)
        assertTrue(hit.deleted)

        assertTrue("冲突后甲仍留在已删除区", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.POSITION.key, idA)?.deletedAt != null)
        assertEquals("冲突不应触发同步", 0, syncCalls)
        assertEquals(listOf("乙"), activeNames(DictionaryKind.POSITION))

        val ok = repository.restoreAndUpdate(DictionaryKind.POSITION, idA, "甲", "恢复备注")
        assertTrue("恢复原名应成功，实际 $ok", ok is DictionaryWriteResult.Saved)
        assertEquals(1, syncCalls)
        assertEquals(listOf("乙", "甲"), activeNames(DictionaryKind.POSITION))
        assertEquals("恢复备注", repository.observe(DictionaryKind.POSITION).first().last().note)
    }

    // ---------------------------------------------------------------------
    // 彻底删除 / 历史快照
    // ---------------------------------------------------------------------

    @Test
    fun purge_hard_deletes_keeps_history_label_and_releases_name() = runBlocking {
        val oldId = addOk(DictionaryKind.SEX_TYPE, "口交", "旧备注")
        createRecord("r1")
        link("r1", DictionaryKind.SEX_TYPE, oldId, "口交")
        repository.delete(DictionaryKind.SEX_TYPE, oldId)
        syncCalls = 0

        assertTrue(repository.purge(DictionaryKind.SEX_TYPE, oldId))
        assertEquals(1, syncCalls)
        assertTrue("物理删除后连全量表里也没有", db.dictionaryDao().all().isEmpty())
        assertTrue(repository.observeIncludingDeleted(DictionaryKind.SEX_TYPE).first().isEmpty())
        assertFalse("重复彻底删除返回 false", repository.purge(DictionaryKind.SEX_TYPE, oldId))
        assertEquals("失败不应触发同步", 1, syncCalls)

        // 历史真相：关联行与 label 快照保留，记录/统计还能显示最后已知名字。
        val row = db.recordDao().dictionaryLinkRows("r1").single()
        assertEquals(DictionaryKind.SEX_TYPE.key, row.kind)
        assertEquals(oldId, row.itemId)
        assertEquals("口交", row.label)
        assertEquals(listOf(oldId), db.recordDao().dictionaryIds("r1", DictionaryKind.SEX_TYPE.key))
        assertEquals("口交", db.recordDao().dictionaryLinkNames("r1").single().name)
        assertEquals("口交", db.recordDao().dictionaryHistoryLabels().single().label)

        // 名称随删行释放：可以重建同名项，但是新 id，旧记录不会自动重连。
        val newId = addOk(DictionaryKind.SEX_TYPE, "口交")
        assertNotEquals(oldId, newId)
        assertEquals("口交", repository.observe(DictionaryKind.SEX_TYPE).first().single().name)
        assertNull("旧 id 不会复活", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.SEX_TYPE.key, oldId))
        assertEquals("旧记录仍指向旧 id 与旧快照", listOf(oldId), db.recordDao().dictionaryIds("r1", DictionaryKind.SEX_TYPE.key))
        assertEquals("口交", db.recordDao().dictionaryLinkNames("r1").single().name)
        assertEquals("口交", db.recordDao().dictionaryLinkRows("r1").single().label)
        assertEquals(1, db.dictionaryDao().all().size)
    }

    @Test
    fun purge_works_on_active_item_and_is_scoped_by_kind() = runBlocking {
        val sexTypeId = addOk(DictionaryKind.SEX_TYPE, "甲")
        val locationId = addOk(DictionaryKind.LOCATION, "甲")
        syncCalls = 0

        assertFalse("kind 不匹配不能误删", repository.purge(DictionaryKind.LOCATION, sexTypeId))
        assertNotNull(db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, sexTypeId))
        assertEquals(0, syncCalls)

        assertTrue("未软删也能直接彻底删除", repository.purge(DictionaryKind.SEX_TYPE, sexTypeId))
        assertEquals(1, syncCalls)
        assertNull(db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.SEX_TYPE.key, sexTypeId))
        assertEquals("跨 kind 同名项不受影响", listOf("甲"), activeNames(DictionaryKind.LOCATION))
        assertEquals(locationId, db.dictionaryDao().byId(DictionaryKind.LOCATION.key, locationId)?.id)
        assertFalse(repository.purge(DictionaryKind.LOCATION, "missing"))
        assertEquals(1, syncCalls)
    }

    @Test
    fun delete_and_purge_never_write_tombstone_or_legacy_tables() = runBlocking {
        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
        legacyTables.forEach { assertEquals("v7 不应有旧表/墓碑表：$it", 0, tableCount(it)) }
        assertEquals(1, tableCount("dictionary_item"))
        assertEquals(1, tableCount("record_dictionary_ref"))

        val id = addOk(DictionaryKind.TOY, "跳蛋")
        repository.delete(DictionaryKind.TOY, id)
        repository.purge(DictionaryKind.TOY, id)

        legacyTables.forEach { assertEquals("删除/彻底删除后也不应出现旧表/墓碑表：$it", 0, tableCount(it)) }
        assertTrue(db.dictionaryDao().all().isEmpty())
    }

    // ---------------------------------------------------------------------
    // 排序
    // ---------------------------------------------------------------------

    @Test
    fun reorder_rewrites_flat_sort_order_and_leaves_deleted_items_alone() = runBlocking {
        listOf("甲", "乙", "丙", "丁").forEach { addOk(DictionaryKind.POSITION, it) }
        val byName = repository.observe(DictionaryKind.POSITION).first().associateBy { it.name }
        repository.delete(DictionaryKind.POSITION, byName.getValue("甲").id)
        syncCalls = 0

        repository.reorder(DictionaryKind.POSITION, listOf("丁", "丙", "乙").map { byName.getValue(it).id })

        assertEquals(listOf("丁", "丙", "乙"), activeNames(DictionaryKind.POSITION))
        assertEquals(
            listOf(1, 2, 3),
            listOf("丁", "丙", "乙").map {
                db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.POSITION.key, byName.getValue(it).id)!!.sortOrder
            },
        )
        assertEquals(
            "软删项不在重排列表里，保留旧序号",
            1,
            db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.POSITION.key, byName.getValue("甲").id)!!.sortOrder,
        )
        assertEquals(1, syncCalls)

        repository.reorder(DictionaryKind.POSITION, emptyList())
        assertEquals("空列表不产生变更也不触发同步", 1, syncCalls)
        assertEquals(listOf("丁", "丙", "乙"), activeNames(DictionaryKind.POSITION))
    }

    // ---------------------------------------------------------------------
    // 默认项 / 恢复默认项
    // ---------------------------------------------------------------------

    @Test
    fun restore_defaults_on_empty_database_adds_every_default_once() = runBlocking {
        val first = repository.restoreDefaults(DictionaryKind.POSITION)

        assertEquals(DefaultsResult(added = 12, skippedDeleted = 0), first)
        assertEquals(1, syncCalls)
        val expected = DefaultDictionaries.names(DictionaryKind.POSITION)
        val items = repository.observe(DictionaryKind.POSITION).first()
        assertEquals(expected, items.map { it.name })
        assertEquals("追加排序 1..N", (1..12).toList(), items.map { db.dictionaryDao().byId(DictionaryKind.POSITION.key, it.id)!!.sortOrder })
        assertEquals("每个默认项都是新 id", 12, items.map { it.id }.distinct().size)
        assertTrue(items.all { !it.deleted && it.note == null })

        assertEquals("没有缺失项时不再改动", DefaultsResult(added = 0, skippedDeleted = 0), repository.restoreDefaults(DictionaryKind.POSITION))
        assertEquals("没有新增不应触发同步", 1, syncCalls)

        assertEquals("玩具没有默认项", DefaultsResult(added = 0, skippedDeleted = 0), repository.restoreDefaults(DictionaryKind.TOY))
        assertTrue(repository.observe(DictionaryKind.TOY).first().isEmpty())
        assertEquals(1, syncCalls)
    }

    @Test
    fun restore_defaults_skips_soft_deleted_same_name_and_preserves_existing() = runBlocking {
        val bedId = addOk(DictionaryKind.LOCATION, "卧室", "自家卧室")
        repository.delete(DictionaryKind.LOCATION, bedId)
        val livingId = addOk(DictionaryKind.LOCATION, "客厅", "自建客厅")
        val customId = addOk(DictionaryKind.LOCATION, "我的地点", "自建")
        syncCalls = 0

        val result = repository.restoreDefaults(DictionaryKind.LOCATION)

        assertEquals("跳过已删同名 1 项，补回其余 14 项", DefaultsResult(added = 14, skippedDeleted = 1), result)
        assertEquals(1, syncCalls)

        val active = repository.observe(DictionaryKind.LOCATION).first()
        assertEquals(
            listOf("客厅", "我的地点") + DefaultDictionaries.names(DictionaryKind.LOCATION).filter { it != "卧室" && it != "客厅" },
            active.map { it.name },
        )
        assertEquals("已存在同名项不覆盖、不重建", livingId, active.first().id)
        assertEquals("自建项原样保留", customId, active.first { it.name == "我的地点" }.id)
        assertEquals("已存在同名项原样保留", "自建客厅", active.first { it.name == "客厅" }.note)
        assertEquals("自建项排在补回项之前", 3, db.dictionaryDao().byId(DictionaryKind.LOCATION.key, customId)?.sortOrder)

        val deleted = repository.observeDeleted(DictionaryKind.LOCATION).first().single()
        assertEquals("已删同名项不被覆盖、也不被跳过重建", bedId, deleted.id)
        assertEquals("卧室", deleted.name)
        assertEquals("自家卧室", deleted.note)
        assertTrue(repository.observeIncludingDeleted(DictionaryKind.LOCATION).first().single { it.name == "卧室" }.deleted)

        assertEquals("新增项追加到末尾", listOf(4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17), active.drop(2).map { db.dictionaryDao().byId(DictionaryKind.LOCATION.key, it.id)!!.sortOrder })
        assertEquals("表内共 1 条已删 + 16 条在用", 17, db.dictionaryDao().allIncludingDeleted(DictionaryKind.LOCATION.key).size)

        assertEquals("再次恢复只跳过已删同名", DefaultsResult(added = 0, skippedDeleted = 1), repository.restoreDefaults(DictionaryKind.LOCATION))
        assertEquals(1, syncCalls)
    }

    @Test
    fun restore_defaults_re_adds_renamed_and_purged_defaults_as_new_items_at_end() = runBlocking {
        useSeededDb()
        assertEquals(16, activeNames(DictionaryKind.LOCATION).size)

        val seeded = repository.observe(DictionaryKind.LOCATION).first().associateBy { it.name }
        val bed = seeded.getValue("卧室")
        val living = seeded.getValue("客厅")
        val sofa = seeded.getValue("沙发")

        assertTrue(repository.update(DictionaryKind.LOCATION, sofa.id, "沙发改", "靠窗") is DictionaryWriteResult.Saved)
        assertTrue(repository.delete(DictionaryKind.LOCATION, bed.id))
        assertTrue(repository.delete(DictionaryKind.LOCATION, living.id))
        assertTrue("彻底删除客厅，名称释放", repository.purge(DictionaryKind.LOCATION, living.id))
        val customId = addOk(DictionaryKind.LOCATION, "我的地点", "自建")
        syncCalls = 0

        val result = repository.restoreDefaults(DictionaryKind.LOCATION)

        assertEquals("补回客厅、沙发；跳过软删的卧室", DefaultsResult(added = 2, skippedDeleted = 1), result)
        assertEquals(1, syncCalls)

        val active = repository.observe(DictionaryKind.LOCATION).first()
        assertEquals(17, active.size)
        assertEquals(
            "补回项按默认顺序追加到末尾",
            listOf("我的地点", "客厅", "沙发"),
            active.takeLast(3).map { it.name },
        )
        assertEquals(
            "排在末尾的是新 id，而不是复活旧行",
            listOf(18, 19),
            active.takeLast(2).map { db.dictionaryDao().byId(DictionaryKind.LOCATION.key, it.id)!!.sortOrder },
        )
        assertEquals("默认顺序里客厅在沙发前", listOf("客厅", "沙发"), active.takeLast(2).map { it.name })

        // 改名后的旧项原样保留（不被覆盖），旧默认名字「沙发」以新 id 补回。
        val renamed = active.first { it.name == "沙发改" }
        assertEquals(sofa.id, renamed.id)
        assertEquals("靠窗", renamed.note)
        assertEquals(3, db.dictionaryDao().byId(DictionaryKind.LOCATION.key, sofa.id)?.sortOrder)

        // 新补回的客厅、沙发是全新 id，不重连旧行。
        val newLiving = active.first { it.name == "客厅" }
        val newSofa = active.first { it.name == "沙发" }
        assertNotEquals(living.id, newLiving.id)
        assertNotEquals(sofa.id, newSofa.id)
        assertNull("被彻底删除的旧客厅行不会复活", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.LOCATION.key, living.id))
        assertNotNull("旧沙发行被改名为沙发改，仍在", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.LOCATION.key, sofa.id))

        // 软删的卧室：跳过、不复活、不覆盖。
        val deleted = repository.observeDeleted(DictionaryKind.LOCATION).first().single()
        assertEquals(bed.id, deleted.id)
        assertEquals("卧室", deleted.name)
        assertEquals("我的地点", active.first { it.id == customId }.name)

        // 重复调用幂等：只剩软删同名造成 skippedDeleted。
        assertEquals(DefaultsResult(added = 0, skippedDeleted = 1), repository.restoreDefaults(DictionaryKind.LOCATION))
        assertEquals(1, syncCalls)
        assertEquals("其他 kind 的默认项不受影响", 10, activeNames(DictionaryKind.SEX_TYPE).size)
        assertEquals(12, activeNames(DictionaryKind.POSITION).size)
        assertEquals(0, activeNames(DictionaryKind.TOY).size)

        val keys = db.dictionaryDao().allIncludingDeleted(DictionaryKind.LOCATION.key).map { it.nameKey }
        assertEquals("唯一索引：同类名称不能重复", keys.size, keys.distinct().size)
    }

    @Test
    fun restore_defaults_recreates_purged_default_with_new_id_without_reconnecting_old_record() = runBlocking {
        useSeededDb()
        val old = repository.observe(DictionaryKind.SEX_TYPE).first().first { it.name == "口交" }
        createRecord("r1")
        link("r1", DictionaryKind.SEX_TYPE, old.id, "口交")
        repository.delete(DictionaryKind.SEX_TYPE, old.id)
        assertTrue(repository.purge(DictionaryKind.SEX_TYPE, old.id))
        syncCalls = 0

        val result = repository.restoreDefaults(DictionaryKind.SEX_TYPE)

        assertEquals(DefaultsResult(added = 1, skippedDeleted = 0), result)
        assertEquals(1, syncCalls)
        val items = repository.observe(DictionaryKind.SEX_TYPE).first()
        assertEquals(10, items.size)
        val recreated = items.last()
        assertEquals("口交", recreated.name)
        assertNotEquals("补回默认项用新 id", old.id, recreated.id)
        assertEquals("追加到末尾", 11, db.dictionaryDao().byId(DictionaryKind.SEX_TYPE.key, recreated.id)?.sortOrder)
        assertEquals(
            DefaultDictionaries.names(DictionaryKind.SEX_TYPE).filter { it != "口交" } + "口交",
            items.map { it.name },
        )

        // 旧记录仍指向旧 id / 旧快照，不会被新补回的默认项「认领」。
        assertEquals(listOf(old.id), db.recordDao().dictionaryIds("r1", DictionaryKind.SEX_TYPE.key))
        assertEquals("口交", db.recordDao().dictionaryLinkRows("r1").single().label)
        assertEquals("口交", db.recordDao().dictionaryLinkNames("r1").single().name)
        assertEquals(old.id, db.recordDao().dictionaryHistoryLabels().single().id)
        assertNull("旧 id 不会复活", db.dictionaryDao().byIdIncludingDeleted(DictionaryKind.SEX_TYPE.key, old.id))
        assertEquals(10, db.dictionaryDao().allIncludingDeleted(DictionaryKind.SEX_TYPE.key).size)
        assertEquals("其他 kind 的默认项原样保留", 12, db.dictionaryDao().countActive(DictionaryKind.POSITION.key))
        assertEquals(16, db.dictionaryDao().countActive(DictionaryKind.LOCATION.key))
        assertEquals(0, db.dictionaryDao().countActive(DictionaryKind.TOY.key))
        assertEquals("整表仍为 38 行（补回 1 项、没有多出来的默认项）", 38, db.dictionaryDao().all().size)
    }

    @Test
    fun default_items_behave_like_custom_items() = runBlocking {
        useSeededDb()
        val bed = repository.observe(DictionaryKind.LOCATION).first().first { it.name == "卧室" }

        val edited = repository.update(DictionaryKind.LOCATION, bed.id, "主卧", "带窗帘")
        assertTrue("默认项可以像自建项一样改名，实际 $edited", edited is DictionaryWriteResult.Saved)
        val afterEdit = repository.observe(DictionaryKind.LOCATION).first()
        assertEquals("主卧", afterEdit.first().name)
        assertEquals("带窗帘", afterEdit.first().note)
        assertTrue("默认项与自建项等价，可以直接删除", repository.delete(DictionaryKind.LOCATION, bed.id))

        assertEquals(15, activeNames(DictionaryKind.LOCATION).size)
        val deleted = repository.observeDeleted(DictionaryKind.LOCATION).first().single()
        assertEquals(bed.id, deleted.id)
        assertEquals("主卧", deleted.name)

        // 改名释放了原默认名「卧室」，所以恢复默认项会以新 id 补回「卧室」。
        val result = repository.restoreDefaults(DictionaryKind.LOCATION)
        assertEquals(DefaultsResult(added = 1, skippedDeleted = 0), result)
        val restored = repository.observe(DictionaryKind.LOCATION).first()
        assertEquals(16, restored.size)
        val bedAgain = restored.last()
        assertEquals("卧室", bedAgain.name)
        assertNotEquals(bed.id, bedAgain.id)
        assertEquals("主卧（已删）仍在已删除区，不会被覆盖", bed.id, repository.observeDeleted(DictionaryKind.LOCATION).first().single().id)
    }

    // ---------------------------------------------------------------------
    // DB 唯一索引兜底
    // ---------------------------------------------------------------------

    @Test
    fun database_unique_index_blocks_duplicate_name_per_kind_including_soft_deleted() = runBlocking {
        rawInsert(DictionaryKind.TOY, "t1", "跳蛋")

        val sameKind = runCatching { rawInsert(DictionaryKind.TOY, "t2", " 跳蛋 ") }.exceptionOrNull()
        assertTrue("同类同名（不同 id）应撞 (kind, name_key) 唯一索引，实际 $sameKind", sameKind is SQLiteConstraintException)

        rawInsert(DictionaryKind.POSITION, "t2", "跳蛋")
        assertEquals("跨 kind 同名允许", 1, db.dictionaryDao().countActive(DictionaryKind.TOY.key))
        assertEquals(1, db.dictionaryDao().countActive(DictionaryKind.POSITION.key))

        val toy = db.dictionaryDao().allActive(DictionaryKind.TOY.key).single()
        db.dictionaryDao().softDelete(DictionaryKind.TOY.key, toy.id, 2_000)
        val afterSoftDelete = runCatching { rawInsert(DictionaryKind.TOY, "t3", "跳蛋") }.exceptionOrNull()
        assertTrue("软删行仍占名，应撞唯一索引，实际 $afterSoftDelete", afterSoftDelete is SQLiteConstraintException)

        db.dictionaryDao().hardDelete(DictionaryKind.TOY.key, toy.id)
        rawInsert(DictionaryKind.TOY, "t3", "跳蛋")
        assertEquals("彻底删除后名称释放", listOf("t3"), db.dictionaryDao().allActive(DictionaryKind.TOY.key).map { it.id })
    }
}
