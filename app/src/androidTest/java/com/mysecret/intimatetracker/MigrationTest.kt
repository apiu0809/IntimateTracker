package com.mysecret.intimatetracker

import android.database.sqlite.SQLiteException
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.Migrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 数据库迁移回归：v1 → … → v7。
 *
 * 校验点是「旧库能升上来」+「新列/表存在且旧数据保留」，不重复测业务逻辑。
 * schema 由 KSP 导出到 `app/schemas`，测试通过 `androidTest` assets 读取。
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun migrate_2_to_3_adds_notes_to_sex_type_and_location() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('st_test', '测试类型', '❤️', 0, 0, 99, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO location (id, name, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('loc_test', '沙发', 0, 0, 99, 1000, 1000)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, Migrations.MIGRATION_2_3)

        db.query("SELECT name, notes FROM sex_type WHERE id = 'st_test'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("测试类型", cursor.getString(0))
            assertNull(cursor.getString(1))
        }
        db.query("SELECT name, notes FROM location WHERE id = 'loc_test'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("沙发", cursor.getString(0))
            assertNull(cursor.getString(1))
        }
    }

    @Test
    fun migrate_1_to_4_runs_every_step() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO photo (id, record_id, rel_path, created_at) " +
                    "VALUES ('ph_test', 'rec_test', 'images/2026/01/a.jpg', 1234)",
            )
            db.execSQL(
                "INSERT INTO location (id, name, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('loc_old', '老地点', 1, 0, 1, 1000, 1000)",
            )
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            Migrations.MIGRATION_1_2,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
        )

        db.query("SELECT updated_at FROM photo WHERE id = 'ph_test'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1234L, cursor.getLong(0))
        }
        db.query("SELECT notes FROM location WHERE id = 'loc_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertNull(cursor.getString(0))
        }
    }

    /**
     * v4 的核心承诺：关联行自带名字快照，且不再对伴侣 / 字典挂级联外键。
     * 升级后物理删除父行，历史关联必须还在。
     */
    @Test
    fun migrate_3_to_4_backfills_labels_and_drops_parent_cascade() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO partner (id, name, gender, relationship_type, is_archived, sort_order, created_at, updated_at) " +
                    "VALUES ('p_old', '旧伴侣', 'FEMALE', 'LOVER', 0, 1, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('st_old', '旧类型', '❤️', 0, 0, 1, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record (id, timestamp, my_orgasm_count, partner_orgasm_count, is_solo, created_at, updated_at) " +
                    "VALUES ('r_old', 1000, 0, 0, 0, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record_partner_cross_ref (record_id, partner_id, partner_orgasm_count) " +
                    "VALUES ('r_old', 'p_old', 2)",
            )
            db.execSQL(
                "INSERT INTO record_sex_type_cross_ref (record_id, sex_type_id) VALUES ('r_old', 'st_old')",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, Migrations.MIGRATION_3_4)

        db.query(
            "SELECT label, partner_orgasm_count FROM record_partner_cross_ref WHERE partner_id = 'p_old'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧伴侣", cursor.getString(0))
            assertEquals(2, cursor.getInt(1))
        }
        db.query("SELECT label FROM record_sex_type_cross_ref WHERE sex_type_id = 'st_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧类型", cursor.getString(0))
        }

        // 没有父表外键了：彻底删除伴侣 / 字典项不再级联掉历史关联
        db.execSQL("DELETE FROM partner WHERE id = 'p_old'")
        db.execSQL("DELETE FROM sex_type WHERE id = 'st_old'")
        db.query("SELECT COUNT(*) FROM record_partner_cross_ref").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("伴侣删除后关联必须留下", 1, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM record_sex_type_cross_ref").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("字典删除后关联必须留下", 1, cursor.getInt(0))
        }
    }

    /**
     * v5 的核心承诺：position 去掉 intensity 列，但行、排序与备注都保留。
     * （旧强度值直接丢弃，按「不考虑旧版兼容」处理。）
     */
    @Test
    fun migrate_4_to_5_drops_position_intensity_and_keeps_rows() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO position (id, name, intensity, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('pos_old', '旧姿势', 'HIGH', '旧备注', 1, 0, 3, 1000, 1000)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, Migrations.MIGRATION_4_5)

        db.query("SELECT name, notes, is_builtin, sort_order FROM position WHERE id = 'pos_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧姿势", cursor.getString(0))
            assertEquals("旧备注", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            assertEquals(3, cursor.getInt(3))
        }
        db.query("SELECT * FROM position WHERE 1 = 0").use { cursor ->
            assertTrue("v5 的 position 不应再有 intensity 列", cursor.columnNames.none { it == "intensity" })
        }
    }

    /**
     * v6：删掉遗留表/列，但字典、关联与名字快照必须原样保留。
     */
    @Test
    fun migrate_5_to_6_drops_legacy_schema_and_keeps_rows() {
        helper.createDatabase(TEST_DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('st_old', '旧类型', '❤️', '备注', 1, 0, 1, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO position (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('pos_old', '旧姿势', '旧备注', 1, 0, 2, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO toy (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('toy_old', '旧玩具', NULL, 1, 0, 3, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO location (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('loc_old', '旧地点', NULL, 1, 0, 4, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO partner (id, name, gender, relationship_type, is_archived, sort_order, created_at, updated_at) " +
                    "VALUES ('p_old', '旧伴侣', 'FEMALE', 'LOVER', 0, 1, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record (id, timestamp, my_orgasm_count, partner_orgasm_count, is_solo, created_at, updated_at) " +
                    "VALUES ('r_old', 1000, 0, 0, 0, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record_partner_cross_ref (record_id, partner_id, partner_orgasm_count, label) " +
                    "VALUES ('r_old', 'p_old', 2, '旧伴侣')",
            )
            db.execSQL("INSERT INTO template (id, name, payload_json, created_at, updated_at) VALUES ('t1', '模板', '{}', 1, 1)")
            db.execSQL(
                "INSERT INTO sync_meta (id, device_id, remote_etag, last_sync_at, last_sync_result) " +
                    "VALUES (1, 'device', 'etag', 1, 'ok')",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, Migrations.MIGRATION_5_6)

        db.query("SELECT name, emoji, notes, sort_order FROM sex_type WHERE id = 'st_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧类型", cursor.getString(0))
            assertEquals("❤️", cursor.getString(1))
            assertEquals("备注", cursor.getString(2))
            assertEquals(1, cursor.getInt(3))
        }
        db.query("SELECT name, notes FROM position WHERE id = 'pos_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧姿势", cursor.getString(0))
            assertEquals("旧备注", cursor.getString(1))
        }
        db.query("SELECT label FROM record_partner_cross_ref WHERE partner_id = 'p_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧伴侣", cursor.getString(0))
        }
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name IN ('template', 'sync_meta')").use { cursor ->
            assertEquals("遗留表应已删除", 0, cursor.count)
        }
        db.query("PRAGMA table_info(sex_type)").use { cursor ->
            val columns = buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue("sex_type 不应再有 is_hidden", "is_hidden" !in columns)
        }
        db.query("PRAGMA table_info(record_partner_cross_ref)").use { cursor ->
            val columns = buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue("关联表不应再有 partner_orgasm_count", "partner_orgasm_count" !in columns)
        }
    }

    /**
     * 真机从 v4（v1.13 的数据）升级时实际走 v4→v5→v6：
     * 姿势强度、is_hidden 和遗留表都要消失，业务行与备注保留。
     */
    @Test
    fun migrate_4_to_6_runs_v5_and_v6() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO position (id, name, intensity, notes, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('pos_old', '旧姿势', 'HIGH', '旧备注', 1, 0, 3, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, is_builtin, is_hidden, sort_order, created_at, updated_at) " +
                    "VALUES ('st_old', '旧类型', '❤️', 1, 0, 1, 1000, 1000)",
            )
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
        )

        db.query("SELECT name, notes, sort_order FROM position WHERE id = 'pos_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧姿势", cursor.getString(0))
            assertEquals("旧备注", cursor.getString(1))
            assertEquals(3, cursor.getInt(2))
        }
        db.query("SELECT name FROM sex_type WHERE id = 'st_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧类型", cursor.getString(0))
        }
        db.query("PRAGMA table_info(position)").use { cursor ->
            val columns = buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue("position 不应再有 intensity", "intensity" !in columns)
            assertTrue("position 不应再有 is_hidden", "is_hidden" !in columns)
        }
    }

    /**
     * v7 的核心承诺：旧四张字典表合并成 `dictionary_item`，旧四张关联表合并成
     * `record_dictionary_ref`，删除 tombstone / is_builtin / emoji，业务数据原样搬运。
     *
     * 校验点：
     * - 四类字典各至少一项（含备注 / 排序 / 软删状态 / 跨 kind 同名）；
     * - `name_key` 按应用同一归一化函数重算（"Solo" → "solo"）；
     * - 四类关联（含已软删项、已不存在父行的历史关联）与 label 快照全部保留；
     * - partner / photo / record / settings 不受影响；
     * - 旧表与 tombstone 全部消失，唯一索引 `(kind, name_key)` 生效。
     */
    @Test
    fun migrate_6_to_7_moves_legacy_dictionaries_and_links_into_merged_tables() {
        helper.createDatabase(TEST_DB, 6).use { db ->
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) VALUES " +
                    "('st_1', '口交', '👄', '旧备注', 1, 2, 1000, 1100, NULL), " +
                    "('st_2', 'Solo', '❤️', NULL, 0, 3, 1000, 1200, 1500), " +
                    "('st_3', '卧室', '❤️', NULL, 0, 4, 1000, 1100, NULL)",
            )
            db.execSQL(
                "INSERT INTO position (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('pos_1', '传教士', '旧姿势备注', 1, 1, 1000, 1100, NULL)",
            )
            db.execSQL(
                "INSERT INTO toy (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('toy_1', '跳蛋', '入门', 1, 1, 1000, 1100, NULL)",
            )
            db.execSQL(
                "INSERT INTO location (id, name, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) VALUES " +
                    "('loc_1', '卧室', '旧地点备注', 1, 1, 1000, 1100, NULL), " +
                    "('loc_2', '沙发', NULL, 0, 2, 1000, 1100, 1600)",
            )
            db.execSQL(
                "INSERT INTO partner (id, name, gender, relationship_type, avatar_path, notes, is_archived, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('p_old', '旧伴侣', 'FEMALE', 'LOVER', NULL, NULL, 0, 1, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO record (id, timestamp, icon, duration_minutes, satisfaction, initiator, protection_used, " +
                    "my_orgasm_count, partner_orgasm_count, is_solo, notes, created_at, updated_at, deleted_at) " +
                    "VALUES ('r_old', 1000, NULL, NULL, NULL, NULL, NULL, 1, 0, 0, NULL, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO photo (id, record_id, rel_path, width, height, size_bytes, created_at, updated_at, deleted_at) " +
                    "VALUES ('ph_old', 'r_old', 'images/2026/01/a.jpg', NULL, NULL, NULL, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO record_partner_cross_ref (record_id, partner_id, label) " +
                    "VALUES ('r_old', 'p_old', '旧伴侣')",
            )
            db.execSQL(
                "INSERT INTO record_sex_type_cross_ref (record_id, sex_type_id, label) VALUES " +
                    "('r_old', 'st_1', '口交-旧标签'), ('r_old', 'st_2', 'Solo')",
            )
            db.execSQL(
                "INSERT INTO record_position_cross_ref (record_id, position_id, label) " +
                    "VALUES ('r_old', 'pos_1', '旧姿势标签')",
            )
            // toy_missing：旧版已经彻底删除、只剩关联快照的历史项。
            db.execSQL(
                "INSERT INTO record_toy_cross_ref (record_id, toy_id, label) VALUES " +
                    "('r_old', 'toy_1', '跳蛋'), ('r_old', 'toy_missing', '丢失的玩具')",
            )
            db.execSQL(
                "INSERT INTO record_location_cross_ref (record_id, location_id, label) " +
                    "VALUES ('r_old', 'loc_1', '卧室')",
            )
            db.execSQL(
                "INSERT INTO tombstone (table_name, row_id, deleted_at) VALUES " +
                    "('sex_type', 'st_legacy', 1200), ('location', 'loc_legacy', 1300), ('partner', 'p_legacy', 1400)",
            )
            db.execSQL("INSERT INTO settings (key, value) VALUES ('theme.mode', 'DARK')")
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 7, true, Migrations.MIGRATION_6_7)

        // ---- dictionary_item：旧四表按 kind 搬运，name_key 重新归一化 ----
        val dictionaryRows = mutableListOf<List<String?>>()
        db.query(
            "SELECT kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at " +
                "FROM dictionary_item ORDER BY kind, sort_order, id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                dictionaryRows += listOf(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getInt(5).toString(),
                    cursor.getLong(6).toString(),
                    cursor.getLong(7).toString(),
                    if (cursor.isNull(8)) null else cursor.getLong(8).toString(),
                )
            }
        }
        assertEquals(
            listOf(
                // location（loc_2 软删状态保留；loc_1 与 sex_type.st_3 同名，跨 kind 允许）
                listOf("location", "loc_1", "卧室", "卧室", "旧地点备注", "1", "1000", "1100", null),
                listOf("location", "loc_2", "沙发", "沙发", null, "2", "1000", "1100", "1600"),
                // position
                listOf("position", "pos_1", "传教士", "传教士", "旧姿势备注", "1", "1000", "1100", null),
                // sex_type：Solo 的 name_key 必须重算为 solo
                listOf("sex_type", "st_1", "口交", "口交", "旧备注", "2", "1000", "1100", null),
                listOf("sex_type", "st_2", "Solo", "solo", null, "3", "1000", "1200", "1500"),
                listOf("sex_type", "st_3", "卧室", "卧室", null, "4", "1000", "1100", null),
                // toy
                listOf("toy", "toy_1", "跳蛋", "跳蛋", "入门", "1", "1000", "1100", null),
            ),
            dictionaryRows,
        )

        // ---- record_dictionary_ref：四类旧关联按 kind 合并，label 快照原样保留 ----
        val linkRows = mutableListOf<List<String?>>()
        db.query(
            "SELECT record_id, kind, item_id, label FROM record_dictionary_ref ORDER BY kind, item_id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                linkRows += listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3))
            }
        }
        assertEquals(
            listOf(
                listOf("r_old", "location", "loc_1", "卧室"),
                listOf("r_old", "position", "pos_1", "旧姿势标签"),
                listOf("r_old", "sex_type", "st_1", "口交-旧标签"),
                listOf("r_old", "sex_type", "st_2", "Solo"),
                listOf("r_old", "toy", "toy_1", "跳蛋"),
                listOf("r_old", "toy", "toy_missing", "丢失的玩具"),
            ),
            linkRows,
        )

        // ---- partner / photo / record / settings 不受影响 ----
        db.query("SELECT label FROM record_partner_cross_ref WHERE record_id = 'r_old' AND partner_id = 'p_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧伴侣", cursor.getString(0))
        }
        db.query("SELECT name FROM partner WHERE id = 'p_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧伴侣", cursor.getString(0))
        }
        db.query("SELECT rel_path FROM photo WHERE id = 'ph_old' AND record_id = 'r_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("images/2026/01/a.jpg", cursor.getString(0))
        }
        db.query("SELECT COUNT(*) FROM record WHERE id = 'r_old' AND my_orgasm_count = 1 AND is_solo = 0").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        db.query("SELECT value FROM settings WHERE key = 'theme.mode'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("DARK", cursor.getString(0))
        }

        // ---- 旧表 / tombstone 全部消失 ----
        val legacyTables = listOf(
            "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        )
        legacyTables.forEach { table ->
            assertTrue("v7 迁移后旧表/墓碑表应已删除：$table", !db.tableExists(table))
        }
        assertTrue(db.tableExists("dictionary_item"))
        assertTrue(db.tableExists("record_dictionary_ref"))

        // ---- 新表列：没有 is_builtin / emoji / is_hidden ----
        assertEquals(
            listOf("kind", "id", "name", "name_key", "notes", "sort_order", "created_at", "updated_at", "deleted_at"),
            db.columnNames("dictionary_item"),
        )
        assertEquals(
            listOf("record_id", "kind", "item_id", "label"),
            db.columnNames("record_dictionary_ref"),
        )

        // ---- 唯一索引 (kind, name_key)：在用与已删都占名，跨 kind 同名允许 ----
        db.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_dictionary_item_kind_name_key'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("唯一索引应随迁移创建", 1, cursor.getInt(0))
        }
        val duplicateActive = assertThrows(SQLiteException::class.java) {
            db.execSQL(
                "INSERT INTO dictionary_item (kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('sex_type', 'st_dup', '口交', '口交', NULL, 9, 1, 1, NULL)",
            )
        }
        assertTrue("同名在用项应撞唯一索引：${duplicateActive.message}", duplicateActive.isUniqueViolation())
        val duplicateDeleted = assertThrows(SQLiteException::class.java) {
            db.execSQL(
                "INSERT INTO dictionary_item (kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('sex_type', 'st_dup', 'solo', 'solo', NULL, 9, 1, 1, NULL)",
            )
        }
        assertTrue("已软删项仍占名（Solo/solo 归一后同名）：${duplicateDeleted.message}", duplicateDeleted.isUniqueViolation())

        db.execSQL(
            "INSERT INTO dictionary_item (kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                "VALUES ('position', 'pos_dup', '口交', '口交', NULL, 9, 1, 1, NULL)",
        )
        db.query("SELECT COUNT(*) FROM dictionary_item WHERE name_key = '口交'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("跨 kind 同名允许共存", 2, cursor.getInt(0))
        }
    }

    /**
     * 整链回归：v4（v1.13 的数据）→ v7。中间经过去强度、删遗留表、合并字典表，
     * 旧字典 / 关联 / label / 伴侣关联都必须跟着走完。
     */
    @Test
    fun migrate_4_to_7_carries_legacy_dictionaries_and_links_through_every_step() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO sex_type (id, name, emoji, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('st_old', '旧类型', '❤️', '旧备注', 1, 0, 1, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO position (id, name, intensity, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('pos_old', '旧姿势', 'HIGH', '旧姿势备注', 1, 0, 2, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO toy (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('toy_old', '旧玩具', NULL, 1, 0, 3, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO location (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at) " +
                    "VALUES ('loc_old', '旧地点', NULL, 1, 0, 4, 1000, 1000, NULL)",
            )
            db.execSQL(
                "INSERT INTO partner (id, name, gender, relationship_type, is_archived, sort_order, created_at, updated_at) " +
                    "VALUES ('p_old', '旧伴侣', 'FEMALE', 'LOVER', 0, 1, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record (id, timestamp, my_orgasm_count, partner_orgasm_count, is_solo, created_at, updated_at) " +
                    "VALUES ('r_old', 1000, 0, 0, 0, 1000, 1000)",
            )
            db.execSQL(
                "INSERT INTO record_partner_cross_ref (record_id, partner_id, partner_orgasm_count, label) " +
                    "VALUES ('r_old', 'p_old', 2, '旧伴侣')",
            )
            db.execSQL("INSERT INTO record_sex_type_cross_ref (record_id, sex_type_id, label) VALUES ('r_old', 'st_old', '旧类型')")
            db.execSQL("INSERT INTO record_position_cross_ref (record_id, position_id, label) VALUES ('r_old', 'pos_old', '旧姿势')")
            db.execSQL("INSERT INTO record_toy_cross_ref (record_id, toy_id, label) VALUES ('r_old', 'toy_old', '旧玩具')")
            db.execSQL("INSERT INTO record_location_cross_ref (record_id, location_id, label) VALUES ('r_old', 'loc_old', '旧地点')")
            db.execSQL("INSERT INTO tombstone (table_name, row_id, deleted_at) VALUES ('sex_type', 'st_legacy', 1200)")
            db.execSQL("INSERT INTO template (id, name, payload_json, created_at, updated_at) VALUES ('t1', '模板', '{}', 1, 1)")
            db.execSQL(
                "INSERT INTO sync_meta (id, device_id, remote_etag, last_sync_at, last_sync_result) " +
                    "VALUES (1, 'device', 'etag', 1, 'ok')",
            )
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            7,
            true,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
        )

        val dictionaryRows = mutableListOf<List<String?>>()
        db.query(
            "SELECT kind, id, name, name_key, notes, sort_order FROM dictionary_item ORDER BY kind, sort_order, id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                dictionaryRows += listOf(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getInt(5).toString(),
                )
            }
        }
        assertEquals(
            listOf(
                listOf("location", "loc_old", "旧地点", "旧地点", null, "4"),
                listOf("position", "pos_old", "旧姿势", "旧姿势", "旧姿势备注", "2"),
                listOf("sex_type", "st_old", "旧类型", "旧类型", "旧备注", "1"),
                listOf("toy", "toy_old", "旧玩具", "旧玩具", null, "3"),
            ),
            dictionaryRows,
        )

        val linkRows = mutableListOf<List<String?>>()
        db.query("SELECT record_id, kind, item_id, label FROM record_dictionary_ref ORDER BY kind, item_id").use { cursor ->
            while (cursor.moveToNext()) {
                linkRows += listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3))
            }
        }
        assertEquals(
            listOf(
                listOf("r_old", "location", "loc_old", "旧地点"),
                listOf("r_old", "position", "pos_old", "旧姿势"),
                listOf("r_old", "sex_type", "st_old", "旧类型"),
                listOf("r_old", "toy", "toy_old", "旧玩具"),
            ),
            linkRows,
        )

        // 伴侣关联的 label 保留，partner_orgasm_count 已按 v6 删除。
        assertEquals(
            listOf("record_id", "partner_id", "label"),
            db.columnNames("record_partner_cross_ref"),
        )
        db.query("SELECT label FROM record_partner_cross_ref WHERE record_id = 'r_old' AND partner_id = 'p_old'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("旧伴侣", cursor.getString(0))
        }

        listOf(
            "template", "sync_meta", "tombstone",
            "sex_type", "position", "toy", "location",
            "record_sex_type_cross_ref", "record_position_cross_ref",
            "record_toy_cross_ref", "record_location_cross_ref",
        ).forEach { table ->
            assertTrue("v7 迁移后旧表应全部删除：$table", !db.tableExists(table))
        }
        assertEquals(
            listOf("kind", "id", "name", "name_key", "notes", "sort_order", "created_at", "updated_at", "deleted_at"),
            db.columnNames("dictionary_item"),
        )
    }

    /**
     * 旧库同类同名时迁移必须明确失败（事务回滚、不静默丢数据），而不是写入一半或改坏名称。
     * 应用已确认无存量同名，这里锁住「失败要响」这条兜底约定。
     */
    @Test
    fun migrate_6_to_7_fails_loudly_on_duplicate_legacy_names() {
        try {
            helper.createDatabase(TEST_DB_DUPLICATE, 6).use { db ->
                db.execSQL(
                    "INSERT INTO sex_type (id, name, emoji, notes, is_builtin, sort_order, created_at, updated_at, deleted_at) VALUES " +
                        "('st_a', 'Solo', '❤️', NULL, 0, 1, 1000, 1000, NULL), " +
                        "('st_b', 'solo', '❤️', NULL, 0, 2, 1000, 1000, NULL)",
                )
            }

            val error = runCatching {
                helper.runMigrationsAndValidate(TEST_DB_DUPLICATE, 7, true, Migrations.MIGRATION_6_7)
            }.exceptionOrNull()

            assertNotNull("v6 同类同名应让迁移明确失败，而不是静默丢数据", error)
            val messages = generateSequence(error) { it.cause }
                .mapNotNull { it.message }
                .joinToString(" | ")
            assertTrue("错误信息应指出重复的旧表与名称：$messages", messages.contains("同名项") && messages.contains("sex_type"))
            assertTrue("错误信息应指出冲突名称（归一化后同为 solo）：$messages", messages.contains("solo"))
        } finally {
            runCatching {
                InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(TEST_DB_DUPLICATE)
            }
        }
    }

    private fun SupportSQLiteDatabase.tableExists(name: String): Boolean =
        query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(name)).use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) > 0
        }

    private fun SupportSQLiteDatabase.columnNames(table: String): List<String> =
        query("PRAGMA table_info(\"$table\")").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }

    private fun SQLiteException.isUniqueViolation(): Boolean {
        val text = message.orEmpty()
        return text.contains("UNIQUE", ignoreCase = true) || text.contains("2067") || text.contains("1555")
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val TEST_DB_DUPLICATE = "migration-test-dup.db"
    }
}
