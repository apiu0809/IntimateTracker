package com.mysecret.intimatetracker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaries
import com.mysecret.intimatetracker.data.db.DefaultDictionaryCallback
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.db.RecordPartnerCrossRef
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.domain.model.Gender
import com.mysecret.intimatetracker.domain.model.RelationshipType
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

/**
 * Room 当前基线（v8）的库级行为：
 * - 默认字典项只在**首次建库**时由 `DefaultDictionaryCallback`（Room `onCreate`）写入一次；
 *   重新打开同一文件库或在不带回调的库上打开都不会自动补种；
 * - 默认项 10 类型 / 16 地点 / 12 姿势 / 0 玩具，没有 `is_builtin` / `emoji` / 旧四表 / tombstone；
 * - 字典关联只对 record 挂级联外键：彻底删除字典项不会删历史关联，删记录才级联；
 * - 伴侣「彻底删除保留历史关联」等既有语义保持不变。
 */
@RunWith(AndroidJUnit4::class)
class DatabaseTest {

    private lateinit var context: Context

    /** 无回调的内存库：不自动写默认项，用来测非字典逻辑和「无回调不 seed」。 */
    private lateinit var db: AppDatabase

    private val opened = mutableListOf<AppDatabase>()
    private val fileDbNames = mutableListOf<String>()

    private val expectedDefaults = mapOf(
        DictionaryKind.SEX_TYPE to 10,
        DictionaryKind.LOCATION to 16,
        DictionaryKind.POSITION to 12,
        DictionaryKind.TOY to 0,
    )
    private val expectedDefaultTotal = 38

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = inMemory(withDefaults = false)
    }

    @After
    fun tearDown() {
        if (db.isOpen) runCatching { db.close() }
        opened.forEach { if (it.isOpen) runCatching { it.close() } }
        opened.clear()
        fileDbNames.forEach { context.deleteDatabase(it) }
        fileDbNames.clear()
    }

    // ---------------------------------------------------------------------
    // 测试辅助：Room builder
    // ---------------------------------------------------------------------

    private fun track(database: AppDatabase): AppDatabase {
        opened += database
        return database
    }

    private fun inMemory(withDefaults: Boolean): AppDatabase {
        val builder = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
        if (withDefaults) builder.addCallback(DefaultDictionaryCallback)
        return builder.build()
    }

    private fun openFileDb(name: String, withDefaults: Boolean): AppDatabase {
        val builder = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .allowMainThreadQueries()
        if (withDefaults) builder.addCallback(DefaultDictionaryCallback)
        return builder.build()
    }

    /** 删掉同名旧库后按「首次建库」打开（onCreate 会触发）。 */
    private fun freshFileDb(name: String, withDefaults: Boolean = true): AppDatabase {
        context.deleteDatabase(name)
        if (name !in fileDbNames) fileDbNames += name
        return track(openFileDb(name, withDefaults))
    }

    private fun dict(
        kind: DictionaryKind,
        id: String,
        name: String,
        sort: Int,
        now: Long = 1_000,
    ) = DictionaryEntity(
        kind = kind.key,
        id = id,
        name = name,
        nameKey = dictionaryNameKey(name),
        sortOrder = sort,
        createdAt = now,
        updatedAt = now,
    )

    // ---------------------------------------------------------------------
    // 默认项：只在首次建库写入
    // ---------------------------------------------------------------------

    @Test
    fun first_creation_with_default_callback_writes_38_default_items() = runBlocking {
        val seeded = track(inMemory(withDefaults = true))

        expectedDefaults.forEach { (kind, count) ->
            val active = seeded.dictionaryDao().allActive(kind.key)
            val all = seeded.dictionaryDao().allIncludingDeleted(kind.key)
            assertEquals("$kind 默认项数量", count, active.size)
            assertEquals("首次建库不应有已删默认项", count, all.size)
            assertEquals("$kind 默认项名称与顺序", DefaultDictionaries.names(kind), active.map { it.name })
            assertEquals("$kind 排序从 1 开始连续", (1..count).toList(), active.map { it.sortOrder })
            active.forEach { item ->
                assertEquals("${item.name} 的 name_key 必须是归一化名称", dictionaryNameKey(item.name), item.nameKey)
                assertNull("默认项没有备注", item.notes)
                assertNull("默认项创建时未删除", item.deletedAt)
                assertTrue("默认项应有创建时间", item.createdAt > 0)
            }
        }
        assertEquals("默认项总数 10+16+12+0", expectedDefaultTotal, seeded.dictionaryDao().all().size)
        assertEquals(
            "dictionary_item.kind 只写入有默认项的三类 key（toy 默认为空）",
            setOf("sex_type", "location", "position"),
            seeded.dictionaryDao().all().map { it.kind }.toSet(),
        )
    }

    @Test
    fun reopening_the_same_file_database_does_not_seed_again() = runBlocking {
        val name = "database-seed-reopen.db"
        val first = freshFileDb(name, withDefaults = true)
        assertEquals(expectedDefaultTotal, first.dictionaryDao().all().size)

        // 用户删了一个默认项（软删）并彻底删除了另一个默认项，又自建了一个玩具。
        val locations = first.dictionaryDao().allActive(DictionaryKind.LOCATION.key)
        val bed = locations.first { it.name == "卧室" }
        val sofa = locations.first { it.name == "沙发" }
        assertEquals(1, first.dictionaryDao().softDelete(DictionaryKind.LOCATION.key, bed.id, 2_000))
        assertEquals(1, first.dictionaryDao().hardDelete(DictionaryKind.LOCATION.key, sofa.id))
        first.dictionaryDao().upsert(dict(DictionaryKind.TOY, "toy_custom", "跳蛋", sort = 1, now = 3_000))
        first.close()

        // 用同一个 builder 配置（仍带 onCreate 回调）重新打开已有文件：onCreate 不会再跑。
        val reopened = track(openFileDb(name, withDefaults = true))
        val locationsAfter = reopened.dictionaryDao().allActive(DictionaryKind.LOCATION.key)
        assertEquals("重开不重种：地点仍少 2 项", 14, locationsAfter.size)
        assertTrue("被彻底删除的沙发不应复活", locationsAfter.none { it.name == "沙发" })
        assertTrue("被软删的卧室不应自动恢复", locationsAfter.none { it.name == "卧室" })
        val deletedBed = reopened.dictionaryDao().byIdIncludingDeleted(DictionaryKind.LOCATION.key, bed.id)
        assertNotNull("软删的默认项仍在已删除区", deletedBed?.deletedAt)
        assertNull("彻底删除的默认项不会因重开回填", reopened.dictionaryDao().byNameKey(DictionaryKind.LOCATION.key, dictionaryNameKey("沙发")))
        assertEquals("重开不重种：表内保持 38 行（38 - 1 彻底删 + 1 自建）", expectedDefaultTotal, reopened.dictionaryDao().all().size)
        assertEquals(10, reopened.dictionaryDao().countActive(DictionaryKind.SEX_TYPE.key))
        assertEquals(12, reopened.dictionaryDao().countActive(DictionaryKind.POSITION.key))
        assertEquals(1, reopened.dictionaryDao().countActive(DictionaryKind.TOY.key))
        assertNotNull("自建项保留", reopened.dictionaryDao().byId(DictionaryKind.TOY.key, "toy_custom"))
        reopened.close()

        // 真正的「全新库」才会重新写入默认项。
        context.deleteDatabase(name)
        val fresh = track(openFileDb(name, withDefaults = true))
        assertEquals("删除数据库文件后重新建库才会重新写入默认项", expectedDefaultTotal, fresh.dictionaryDao().all().size)
        assertEquals(16, fresh.dictionaryDao().countActive(DictionaryKind.LOCATION.key))
        assertNull("新库没有旧自建项", fresh.dictionaryDao().byId(DictionaryKind.TOY.key, "toy_custom"))
    }

    @Test
    fun database_without_callback_never_auto_seeds() = runBlocking {
        // 内存库不加回调：不自动写默认项。
        assertTrue(db.dictionaryDao().all().isEmpty())
        expectedDefaults.keys.forEach { kind ->
            assertEquals("$kind 不应自动写入", 0, db.dictionaryDao().countActive(kind.key))
        }

        // 文件库也不加回调：建库时不写；之后再带回调打开已有库也不会补种（onCreate 只跑一次）。
        val name = "database-seed-no-callback.db"
        val noCallback = freshFileDb(name, withDefaults = false)
        assertTrue(noCallback.dictionaryDao().all().isEmpty())
        noCallback.dictionaryDao().upsert(dict(DictionaryKind.LOCATION, "loc_custom", "我的地点", sort = 1))
        noCallback.close()

        val withCallback = track(openFileDb(name, withDefaults = true))
        assertEquals("已有库重新打开不会触发 onCreate", listOf("我的地点"), withCallback.dictionaryDao().all().map { it.name })
        assertEquals(0, withCallback.dictionaryDao().countActive(DictionaryKind.SEX_TYPE.key))
        assertEquals(0, withCallback.dictionaryDao().countActive(DictionaryKind.POSITION.key))
        assertEquals(0, withCallback.dictionaryDao().countActive(DictionaryKind.TOY.key))
    }

    @Test
    fun deleting_every_default_item_keeps_dictionary_empty_after_reopen() = runBlocking {
        val name = "database-seed-purged-all.db"
        val first = freshFileDb(name, withDefaults = true)
        assertEquals(expectedDefaultTotal, first.dictionaryDao().all().size)

        // 用户把默认项全部彻底删除（模拟「清空字典 / 清空数据」）。
        first.dictionaryDao().all().forEach { first.dictionaryDao().hardDelete(it.kind, it.id) }
        assertTrue(first.dictionaryDao().all().isEmpty())
        first.close()

        val reopened = track(openFileDb(name, withDefaults = true))
        assertTrue("清空后重开不补默认项", reopened.dictionaryDao().all().isEmpty())
        expectedDefaults.keys.forEach { kind ->
            assertEquals("$kind 清空后仍为空", 0, reopened.dictionaryDao().countActive(kind.key))
        }
    }

    // ---------------------------------------------------------------------
    // 当前基线 schema
    // ---------------------------------------------------------------------

    @Test
    fun schema_has_current_dictionary_tables_and_no_legacy_tables_or_columns() = runBlocking {
        val tables = tableNames()
        assertTrue(
            "当前基线应有两张合并后的关联 / 字典表",
            tables.containsAll(setOf("dictionary_item", "record_dictionary_ref")),
        )
        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
        legacyTables.forEach { table ->
            assertFalse("当前基线不应存在旧表/墓碑表：$table", tables.contains(table))
        }

        assertEquals(
            "dictionary_item 列（无 emoji / is_builtin / is_hidden）",
            listOf("kind", "id", "name", "name_key", "notes", "sort_order", "created_at", "updated_at", "deleted_at"),
            columns("dictionary_item"),
        )
        assertEquals("dictionary_item 主键 (kind, id)", listOf("kind", "id"), primaryKeyColumns("dictionary_item"))
        assertEquals(
            "dictionary_item 唯一索引 (kind, name_key)",
            listOf(listOf("kind", "name_key")),
            uniqueIndexColumns("dictionary_item"),
        )
        assertTrue(
            "dictionary_item 有排序查询索引",
            indexColumns("dictionary_item").contains(listOf("kind", "deleted_at", "sort_order")),
        )

        assertEquals(
            "record_dictionary_ref 列",
            listOf("record_id", "kind", "item_id", "label"),
            columns("record_dictionary_ref"),
        )
        assertEquals(
            "record 列（一个人由关联推导，不再存 is_solo）",
            listOf(
                "id",
                "timestamp",
                "icon",
                "duration_minutes",
                "satisfaction",
                "initiator",
                "protection_used",
                "my_orgasm_count",
                "partner_orgasm_count",
                "notes",
                "created_at",
                "updated_at",
                "deleted_at",
            ),
            columns("record"),
        )
        assertEquals(
            "record_dictionary_ref 主键 (record_id, kind, item_id)",
            listOf("record_id", "kind", "item_id"),
            primaryKeyColumns("record_dictionary_ref"),
        )
        val fks = foreignKeys("record_dictionary_ref")
        assertEquals("只对 record 挂一个外键", 1, fks.size)
        assertEquals("record_id", fks.single().from)
        assertEquals("record", fks.single().table)
        assertEquals("CASCADE", fks.single().onDelete)
    }

    @Test
    fun dictionary_ref_survives_item_purge_and_only_cascades_with_record() = runBlocking {
        val now = 1_000L
        db.dictionaryDao().upsert(dict(DictionaryKind.SEX_TYPE, "st_1", "口交", sort = 1, now = now))
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now))
        db.recordDao().linkDictionary(RecordDictionaryRef("r1", DictionaryKind.SEX_TYPE.key, "st_1", "口交"))

        db.dictionaryDao().hardDelete(DictionaryKind.SEX_TYPE.key, "st_1")
        assertEquals(
            "彻底删除字典项不能删掉历史关联（record_dictionary_ref 没有字典外键）",
            listOf("口交"),
            db.recordDao().dictionaryLinkRows("r1").map { it.label },
        )
        assertEquals("口交", db.recordDao().dictionaryLinkNames("r1").single().name)

        // 只有物理删除记录才级联清理关联（与旧四张关联表一致）。
        db.openHelper.writableDatabase.execSQL("DELETE FROM record WHERE id = 'r1'")
        assertTrue("删记录后关联随外键级联清空", db.recordDao().dictionaryLinkRows("r1").isEmpty())
    }

    // ---------------------------------------------------------------------
    // 既有：伴侣 / 记录基础语义
    // ---------------------------------------------------------------------

    @Test
    fun hard_deleting_partner_keeps_cross_ref_for_history() = runBlocking {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(
            PartnerEntity(
                id = "p1",
                name = "测试伴侣",
                gender = Gender.FEMALE,
                relationshipType = RelationshipType.CASUAL,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.recordDao().upsert(
            RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now),
        )
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r1", partnerId = "p1", label = "测试伴侣"))

        assertEquals(1, db.recordDao().partnerLinkCount("p1"))

        db.partnerDao().hardDelete("p1")

        // 历史真相：彻底删除伴侣只删伴侣本身，记录与它的关联（含名字快照）必须留下
        assertEquals(1, db.recordDao().partnerLinkCount("p1"))
        assertEquals(0, db.partnerDao().countActive())
        val shown = db.recordDao().partnerLinkNames("r1").single()
        assertEquals("测试伴侣", shown.name)
        assertEquals("父行不存在时按历史真相标注已删除", true, shown.deleted)
    }

    @Test
    fun soft_deleted_partner_disappears_from_active_flow() = runBlocking {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(
            PartnerEntity(id = "p2", name = "已删除", createdAt = now, updatedAt = now),
        )
        assertEquals(1, db.partnerDao().observeActive().first().size)

        db.partnerDao().softDelete("p2", now)

        assertEquals(0, db.partnerDao().observeActive().first().size)
        assertEquals(0, db.partnerDao().countActive())
    }

    @Test
    fun archiving_keeps_partner_but_hides_from_active_list() = runBlocking {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(
            PartnerEntity(id = "p3", name = "已归档", createdAt = now, updatedAt = now),
        )

        db.partnerDao().setArchived("p3", true, now)

        assertEquals(0, db.partnerDao().observeActive().first().size)
        assertEquals(1, db.partnerDao().observeArchived().first().size)
        assertEquals(1, db.partnerDao().countActive())
        assertNotNull(db.partnerDao().find("p3"))
    }

    @Test
    fun soft_delete_keeps_history_link_but_hides_partner() = runBlocking {
        val now = System.currentTimeMillis()
        db.partnerDao().upsert(PartnerEntity(id = "p9", name = "软删", createdAt = now, updatedAt = now))
        db.recordDao().upsert(RecordEntity(id = "r9", timestamp = now, createdAt = now, updatedAt = now))
        db.recordDao().linkPartner(RecordPartnerCrossRef(recordId = "r9", partnerId = "p9", label = "软删"))

        db.partnerDao().softDelete("p9", now)

        // 软删只隐藏伴侣，历史记录上的关联保留（统计口径据此过滤）
        assertEquals(0, db.partnerDao().countActive())
        assertEquals(1, db.recordDao().partnerLinkCount("p9"))
    }

    @Test
    fun record_last_timestamp_and_count() = runBlocking {
        val now = System.currentTimeMillis()
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now - 1000, createdAt = now, updatedAt = now))
        db.recordDao().upsert(RecordEntity(id = "r2", timestamp = now, createdAt = now, updatedAt = now))

        assertEquals(2, db.recordDao().countActive())
        assertEquals(now, db.recordDao().lastTimestamp())
    }

    // ---------------------------------------------------------------------
    // schema 断言辅助
    // ---------------------------------------------------------------------

    private fun tableNames(): Set<String> =
        db.openHelper.writableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun columns(table: String): List<String> =
        db.openHelper.writableDatabase.query("PRAGMA table_info(\"$table\")").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }

    private fun primaryKeyColumns(table: String): List<String> =
        db.openHelper.writableDatabase.query("PRAGMA table_info(\"$table\")").use { cursor ->
            val pk = mutableListOf<Pair<Int, String>>()
            while (cursor.moveToNext()) {
                val order = cursor.getInt(cursor.getColumnIndexOrThrow("pk"))
                if (order > 0) pk += order to cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            pk.sortedBy { it.first }.map { it.second }
        }

    private fun indexColumns(table: String): List<List<String>> {
        val database = db.openHelper.writableDatabase
        val names = mutableListOf<String>()
        database.query("PRAGMA index_list(\"$table\")").use { cursor ->
            while (cursor.moveToNext()) {
                names += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
        }
        return names.map { index ->
            database.query("PRAGMA index_info(\"$index\")").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
        }
    }

    private fun uniqueIndexColumns(table: String): List<List<String>> {
        val database = db.openHelper.writableDatabase
        val names = mutableListOf<String>()
        database.query("PRAGMA index_list(\"$table\")").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                // 复合主键会生成 sqlite_autoindex_*，不属于显式声明的唯一索引。
                if (cursor.getInt(cursor.getColumnIndexOrThrow("unique")) == 1 && !name.startsWith("sqlite_autoindex_")) {
                    names += name
                }
            }
        }
        return names.map { index ->
            database.query("PRAGMA index_info(\"$index\")").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
        }
    }

    private data class ForeignKey(val from: String, val table: String, val onDelete: String)

    private fun foreignKeys(table: String): List<ForeignKey> =
        db.openHelper.writableDatabase.query("PRAGMA foreign_key_list(\"$table\")").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        ForeignKey(
                            from = cursor.getString(cursor.getColumnIndexOrThrow("from")),
                            table = cursor.getString(cursor.getColumnIndexOrThrow("table")),
                            onDelete = cursor.getString(cursor.getColumnIndexOrThrow("on_delete")),
                        ),
                    )
                }
            }
        }
}
