package com.mysecret.intimatetracker.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind

/**
 * 数据库迁移集中登记处。
 *
 * 规则：
 * 1. 修改任何 Entity（加/删字段、改类型、加索引、加表）时，`AppDatabase.version` +1；
 * 2. 在 [ALL] 中追加一条显式 `Migration(old, new)`，禁止使用破坏性回退；
 * 3. 迁移后导出新的 schema JSON 到 `app/schemas/`（KSP 已配置），并提交入库；
 * 4. 每条迁移补一个 `MigrationTest`（见 docs/DB_MIGRATION.md）。
 */
object Migrations {

    /**
     * v2：photo 表新增 `updated_at`，用于跨设备同步的逐行 LWW。
     * 旧数据用 `deleted_at`（若已删除）或 `created_at` 回填。
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE photo ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE photo SET updated_at = COALESCE(deleted_at, created_at)")
        }
    }

    /**
     * v3：`sex_type` / `location` 新增 `notes`，用于字典管理里的「说明」。
     * 姿势与情趣用品本来就有 `notes`，四类字典自此字段对齐。
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE sex_type ADD COLUMN notes TEXT")
            db.execSQL("ALTER TABLE location ADD COLUMN notes TEXT")
        }
    }

    /**
     * v4：5 张关联表增加 `label` 快照列，并去掉指向伴侣 / 字典的外键。
     *
     * 动机（历史真相）：记录和伴侣 / 字典的关联是「发生过的事实」，不能因为词典条目被
     * 彻底删除（物理删行 + 墓碑）而跟着 CASCADE 消失。加了 `label` 之后，
     * 关联行自己带着当时的名字，父行不存在时照样能展示，只是标「（已删除）」。
     *
     * 旧库回填：用父表当前的 `name` 填入 `label`（与升级前的展示完全一致）。
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            rebuildCrossRefTable(db, table = "record_partner_cross_ref", parentTable = "partner", parentIdColumn = "partner_id", extraColumn = "partner_orgasm_count")
            rebuildCrossRefTable(db, table = "record_sex_type_cross_ref", parentTable = "sex_type", parentIdColumn = "sex_type_id")
            rebuildCrossRefTable(db, table = "record_position_cross_ref", parentTable = "position", parentIdColumn = "position_id")
            rebuildCrossRefTable(db, table = "record_toy_cross_ref", parentTable = "toy", parentIdColumn = "toy_id")
            rebuildCrossRefTable(db, table = "record_location_cross_ref", parentTable = "location", parentIdColumn = "location_id")
        }
    }

    /**
     * 重建一张关联表：只保留指向 `record` 的外键（删记录才需要级联），
     * 新增 `label` 列并用父表名字回填，最后补回两条索引（与 Entity 声明一致）。
     */
    private fun rebuildCrossRefTable(
        db: SupportSQLiteDatabase,
        table: String,
        parentTable: String,
        parentIdColumn: String,
        extraColumn: String? = null,
    ) {
        val extraDef = if (extraColumn != null) ", $extraColumn INTEGER" else ""
        val extraSelect = if (extraColumn != null) ", $extraColumn" else ""
        val tmp = "${table}_v4"
        db.execSQL(
            "CREATE TABLE $tmp (" +
                "record_id TEXT NOT NULL, " +
                "$parentIdColumn TEXT NOT NULL" +
                extraDef +
                ", label TEXT, " +
                "PRIMARY KEY(record_id, $parentIdColumn), " +
                "FOREIGN KEY(record_id) REFERENCES record(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "INSERT INTO $tmp (record_id, $parentIdColumn$extraSelect, label) " +
                "SELECT record_id, $parentIdColumn$extraSelect, " +
                "(SELECT name FROM $parentTable WHERE id = $parentIdColumn) FROM $table",
        )
        db.execSQL("DROP TABLE $table")
        db.execSQL("ALTER TABLE $tmp RENAME TO $table")
        db.execSQL("CREATE INDEX index_${table}_record_id ON $table(record_id)")
        db.execSQL("CREATE INDEX index_${table}_$parentIdColumn ON $table($parentIdColumn)")
    }

    /**
     * v5：position 去掉 intensity（姿势强度功能移除）。
     *
     * SQLite / API 26 不支持 `DROP COLUMN`，按 Room 推荐重建表并逐列搬数据；
     * 旧强度值直接丢弃（按产品要求不考虑旧版兼容），其余字段与记录关联完全保留。
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE position_v5 (" +
                    "id TEXT NOT NULL, name TEXT NOT NULL, notes TEXT, " +
                    "is_builtin INTEGER NOT NULL, is_hidden INTEGER NOT NULL, " +
                    "sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, deleted_at INTEGER, PRIMARY KEY(id))",
            )
            db.execSQL(
                "INSERT INTO position_v5 (id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at) " +
                    "SELECT id, name, notes, is_builtin, is_hidden, sort_order, created_at, updated_at, deleted_at FROM position",
            )
            db.execSQL("DROP TABLE position")
            db.execSQL("ALTER TABLE position_v5 RENAME TO position")
        }
    }

    /**
     * v6：删除已无业务入口的历史 schema。
     *
     * - `template`（v1.5 起无 UI）与 `sync_meta`（v1.11 起不再读写）整表删除；
     * - 四类字典删除 `is_hidden`（隐藏功能已移除）；
     * - `record_partner_cross_ref` 删除从未读写的 `partner_orgasm_count`。
     *
     * 不再考虑旧版 App 兼容，但当前用户数据（行、关联、label 快照）必须原样保留。
     * API 26 的 SQLite 不支持 DROP COLUMN，按 Room 推荐重建表。
     */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS template")
            db.execSQL("DROP TABLE IF EXISTS sync_meta")

            rebuildDictionaryTable(
                db,
                table = "sex_type",
                definition = "id TEXT NOT NULL, name TEXT NOT NULL, emoji TEXT NOT NULL, notes TEXT, " +
                    "is_builtin INTEGER NOT NULL, sort_order INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER",
            )
            rebuildDictionaryTable(
                db,
                table = "position",
                definition = "id TEXT NOT NULL, name TEXT NOT NULL, notes TEXT, " +
                    "is_builtin INTEGER NOT NULL, sort_order INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER",
            )
            rebuildDictionaryTable(
                db,
                table = "toy",
                definition = "id TEXT NOT NULL, name TEXT NOT NULL, notes TEXT, " +
                    "is_builtin INTEGER NOT NULL, sort_order INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER",
            )
            rebuildDictionaryTable(
                db,
                table = "location",
                definition = "id TEXT NOT NULL, name TEXT NOT NULL, notes TEXT, " +
                    "is_builtin INTEGER NOT NULL, sort_order INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER",
            )

            val partnerRef = "record_partner_cross_ref"
            val tmp = "${partnerRef}_v6"
            db.execSQL(
                "CREATE TABLE $tmp (" +
                    "record_id TEXT NOT NULL, partner_id TEXT NOT NULL, label TEXT, " +
                    "PRIMARY KEY(record_id, partner_id), " +
                    "FOREIGN KEY(record_id) REFERENCES record(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
            )
            db.execSQL("INSERT INTO $tmp (record_id, partner_id, label) SELECT record_id, partner_id, label FROM $partnerRef")
            db.execSQL("DROP TABLE $partnerRef")
            db.execSQL("ALTER TABLE $tmp RENAME TO $partnerRef")
            db.execSQL("CREATE INDEX index_record_partner_cross_ref_record_id ON $partnerRef(record_id)")
            db.execSQL("CREATE INDEX index_record_partner_cross_ref_partner_id ON $partnerRef(partner_id)")
        }
    }

    /**
     * 重建字典表：保留所有业务列与主键，去掉 `is_hidden`。
     * 字典表没有索引，重建后不需要补索引。
     */
    private fun rebuildDictionaryTable(db: SupportSQLiteDatabase, table: String, definition: String) {
        val columns = "id, name" +
            (if (table == "sex_type") ", emoji" else "") +
            ", notes, is_builtin, sort_order, created_at, updated_at, deleted_at"
        val tmp = "${table}_v6"
        db.execSQL("CREATE TABLE $tmp ($definition, PRIMARY KEY(id))")
        db.execSQL("INSERT INTO $tmp ($columns) SELECT $columns FROM $table")
        db.execSQL("DROP TABLE $table")
        db.execSQL("ALTER TABLE $tmp RENAME TO $table")
    }

    /**
     * v7：四类字典合并为 `dictionary_item`，四张字典关联表合并为 `record_dictionary_ref`，
     * 删除 `tombstone`、`is_builtin`、`sex_type.emoji`。
     *
     * 旧字典与关联按 kind 搬运；`name_key` 用与应用一致的归一化函数重新计算。
     * 应用已确认无存量同名数据，若旧库真的存在同类同名项，迁移会明确失败而不是静默改数据。
     */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS dictionary_item (" +
                    "kind TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, name_key TEXT NOT NULL, " +
                    "notes TEXT, sort_order INTEGER NOT NULL, created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, deleted_at INTEGER, PRIMARY KEY(kind, id))",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_dictionary_item_kind_name_key " +
                    "ON dictionary_item(kind, name_key)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_dictionary_item_kind_deleted_at_sort_order " +
                    "ON dictionary_item(kind, deleted_at, sort_order)",
            )

            copyLegacyDictionary(db, oldTable = "sex_type", kind = DictionaryKind.SEX_TYPE)
            copyLegacyDictionary(db, oldTable = "position", kind = DictionaryKind.POSITION)
            copyLegacyDictionary(db, oldTable = "toy", kind = DictionaryKind.TOY)
            copyLegacyDictionary(db, oldTable = "location", kind = DictionaryKind.LOCATION)

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS record_dictionary_ref (" +
                    "record_id TEXT NOT NULL, kind TEXT NOT NULL, item_id TEXT NOT NULL, label TEXT, " +
                    "PRIMARY KEY(record_id, kind, item_id), " +
                    "FOREIGN KEY(record_id) REFERENCES record(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_record_dictionary_ref_record_id ON record_dictionary_ref(record_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_record_dictionary_ref_kind_item_id ON record_dictionary_ref(kind, item_id)")

            copyLegacyLinks(db, oldTable = "record_sex_type_cross_ref", oldIdColumn = "sex_type_id", kind = DictionaryKind.SEX_TYPE)
            copyLegacyLinks(db, oldTable = "record_position_cross_ref", oldIdColumn = "position_id", kind = DictionaryKind.POSITION)
            copyLegacyLinks(db, oldTable = "record_toy_cross_ref", oldIdColumn = "toy_id", kind = DictionaryKind.TOY)
            copyLegacyLinks(db, oldTable = "record_location_cross_ref", oldIdColumn = "location_id", kind = DictionaryKind.LOCATION)

            db.execSQL("DROP TABLE IF EXISTS record_sex_type_cross_ref")
            db.execSQL("DROP TABLE IF EXISTS record_position_cross_ref")
            db.execSQL("DROP TABLE IF EXISTS record_toy_cross_ref")
            db.execSQL("DROP TABLE IF EXISTS record_location_cross_ref")
            db.execSQL("DROP TABLE IF EXISTS sex_type")
            db.execSQL("DROP TABLE IF EXISTS position")
            db.execSQL("DROP TABLE IF EXISTS toy")
            db.execSQL("DROP TABLE IF EXISTS location")
            db.execSQL("DROP TABLE IF EXISTS tombstone")
        }
    }

    private fun copyLegacyDictionary(
        db: SupportSQLiteDatabase,
        oldTable: String,
        kind: DictionaryKind,
    ) {
        val seenNames = HashSet<String>()
        db.query(
            "SELECT id, name, notes, sort_order, created_at, updated_at, deleted_at " +
                "FROM $oldTable ORDER BY sort_order, name",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val nameKey = dictionaryNameKey(name)
                if (!seenNames.add(nameKey)) {
                    throw IllegalStateException(
                        "字典迁移失败：$oldTable 存在同名项「$name」，无法写入唯一名称约束",
                    )
                }
                db.execSQL(
                    "INSERT INTO dictionary_item " +
                        "(kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(
                        kind.key,
                        id,
                        name,
                        nameKey,
                        if (cursor.isNull(2)) null else cursor.getString(2),
                        cursor.getInt(3),
                        cursor.getLong(4),
                        cursor.getLong(5),
                        if (cursor.isNull(6)) null else cursor.getLong(6),
                    ),
                )
            }
        }
    }

    private fun copyLegacyLinks(
        db: SupportSQLiteDatabase,
        oldTable: String,
        oldIdColumn: String,
        kind: DictionaryKind,
    ) {
        db.execSQL(
            "INSERT INTO record_dictionary_ref (record_id, kind, item_id, label) " +
                "SELECT record_id, ?, $oldIdColumn, label FROM $oldTable",
            arrayOf<Any?>(kind.key),
        )
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
    )
}
