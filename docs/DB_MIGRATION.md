# 数据库迁移方案（Room）

> 目标：任何一次 schema 变更都不丢用户数据；即使升级失败，旧库与用户事先保留的导出包 / 旧备份仍可用于恢复。

## 现状

- `AppDatabase` 当前 `version = 7`
- 7 张表：`partner`、`dictionary_item`、`record`、`photo`、`settings`、`record_partner_cross_ref`、`record_dictionary_ref`；schema JSON 已导出到 `app/schemas/`（1–7）
- `DatabaseModule.provideDatabase` 已配置 `.addMigrations(*Migrations.ALL)`、`.addCallback(DefaultDictionaryCallback)` 与 `.setInMemoryTrackingMode(false)`
- 已完成迁移：
  - **v1 → v2**：`photo` 表新增 `updated_at INTEGER NOT NULL DEFAULT 0`，用 `COALESCE(deleted_at, created_at)` 回填；照片行参与 WebDAV 逐行同步
  - **v2 → v3**：`sex_type` / `location` 新增 `notes TEXT`（字典管理页的「备注」）
  - **v3 → v4**：5 张关联表新增 `label TEXT`（名字快照），并去掉指向 `partner` / 4 张字典表的外键（只保留 `record` 级联）；用父表 `name` 回填 `label`。动机见 [`ARCHITECTURE.md`](ARCHITECTURE.md) §3 历史真相不变量：彻底删除词条不能 CASCADE 掉历史关联
  - **v4 → v5**：`position` 删除 `intensity`（姿势强度功能移除）。API 26 的 SQLite 不支持 `DROP COLUMN`，重建表并搬 `id / name / notes / is_builtin / is_hidden / sort_order / created_at / updated_at / deleted_at`；旧强度值直接丢弃（按产品要求不考虑旧版兼容）
  - **v5 → v6**：删除 `template` / `sync_meta` 表；四类字典重建去掉 `is_hidden`；`record_partner_cross_ref` 重建去掉 `partner_orgasm_count`。业务行、排序、备注、`label` 快照全部保留
  - **v6 → v7**：四类字典合并为 `dictionary_item`，四张字典关联表合并为 `record_dictionary_ref`；删除 `tombstone`、`is_builtin`、`sex_type.emoji` 与旧四表/四关联表。旧数据按 kind 搬运、重算 `name_key`；旧库同类同名采用「明确失败」策略（见下）
- 验证：v1→v6 已在模拟器与 `MigrationTest` 上实际验证（真机 v1.13（v4）→ v1.15（v6）覆盖安装见 CHANGELOG）；v7 重构已在 Pixel_10_Pro 模拟器（Android 17 / x86_64）全量仪器测试中通过 v6→v7 搬运、v4→v7 全链与旧库同类同名失败用例；2026-12-15 真机 24129PN74C 验证 v1.15.3（DB v6）覆盖安装 v1.16.0（DB v7）数据保留、导出库 `user_version=7`，以及旧 v6 备份本地恢复。

### v6 → v7 迁移要点

新建两张表并搬运旧数据（`Migrations.MIGRATION_6_7`）：

| v6 旧表 | v7 新表 | 搬运规则 |
|---|---|---|
| `sex_type` | `dictionary_item` | `kind='sex_type'`；保留 `id/name/notes/sort_order/created_at/updated_at/deleted_at`；丢弃 `emoji`、`is_builtin`；`name_key = dictionaryNameKey(name)` |
| `position` | `dictionary_item` | `kind='position'`；丢弃 `is_builtin`；重算 `name_key` |
| `toy` | `dictionary_item` | `kind='toy'`；丢弃 `is_builtin`；重算 `name_key` |
| `location` | `dictionary_item` | `kind='location'`；丢弃 `is_builtin`；重算 `name_key` |
| `record_sex_type_cross_ref` | `record_dictionary_ref` | `kind='sex_type'`；`sex_type_id → item_id`；保留 `label` |
| `record_position_cross_ref` | `record_dictionary_ref` | `kind='position'`；`position_id → item_id`；保留 `label` |
| `record_toy_cross_ref` | `record_dictionary_ref` | `kind='toy'`；`toy_id → item_id`；保留 `label` |
| `record_location_cross_ref` | `record_dictionary_ref` | `kind='location'`；`location_id → item_id`；保留 `label` |
| `tombstone` | —（删除） | 不搬运；v7 起彻底删除不再写墓碑 |
| `partner` / `record` / `photo` / `settings` / `record_partner_cross_ref` | 原样保留 | v6→v7 不改结构 |

- `dictionary_item`：`kind, id, name, name_key, notes, sort_order, created_at, updated_at, deleted_at`，PK `(kind, id)`，唯一索引 `(kind, name_key)`、索引 `(kind, deleted_at, sort_order)`。
- `record_dictionary_ref`：`record_id, kind, item_id, label`，PK `(record_id, kind, item_id)`，只对 `record` 级联，索引 `record_id` 与 `(kind, item_id)`。
- `name_key` 用与仓库/默认项相同的 `domain.dictionaryNameKey`（`trim().lowercase(Locale.ROOT)`）重算，保证「界面认为同名 = 数据库认为同名」。
- **旧同名失败策略**：旧版字典曾允许「仍要新建 / 仍然保存」绕过重名检查，因此 v6 库同一类内可能存在归一化同名项（含已删除）。`copyLegacyDictionary` 会先按归一化名去重检查，一旦发现同名即抛 `IllegalStateException("字典迁移失败：<旧表> 存在同名项「<name>」，无法写入唯一名称约束")`；**不静默改名、不合并、不丢弃行**。迁移在事务中执行，失败会回滚，旧库保持 v6 与原数据；但 App 当前没有迁移失败提示页，升级前必须确认存量库无同类同名数据。
- **迁移不写默认项**：`DefaultDictionaryCallback.onCreate` 只在首次建库触发，升级不会 seed；旧内置项随旧行原样搬运（在用的仍在用、软删的仍在「已删除」、已彻底删除的保持不存在），不再自动增删或清理旧内置。
- 旧 `tombstone` 行直接丢弃：v7 不再依赖墓碑；已彻底删除的项不会因升级回来；旧备份仍可通过整包替换还原（见备份文档）。

## 设计原则

1. **禁止破坏性回退**：release 包绝不调用 `fallbackToDestructiveMigration()`，否则升级即清空数据
2. **每条迁移显式编写**：`ALTER TABLE` / 重建表 / 搬运表，写清注释与影响表；合并/删表迁移按「建新表 → 搬运 → 建索引 → 删旧表」顺序写，保证任何一步失败可整体回滚
3. **迁移可测试**：用 `MigrationTestHelper` 从旧 schema JSON 建库，跑迁移后与旧数据比对；合并表迁移至少断言旧行全部搬到新表、旧表/墓碑消失、名称与 `label` 保留
4. **先备份再迁移**（未实现，可选增强）：启动时若检测到 `version < 当前`，先把 `tracker.db` 复制为 `tracker.pre-migration.db`，迁移成功后再删
5. **不要用启动 seed 兜底数据**：默认项只在首次建库（Room `onCreate` / `DefaultDictionaryCallback`）写入；升级、重启、恢复备份都不 seed。需要默认项时由用户手动点字典页「恢复默认项」，迁移必须自己把旧数据搬完整

## 落地步骤（下次改 schema 时照做）

1. 改 Entity（`data/db/Entities.kt`）
2. `AppDatabase.version` 从当前 7 递增为 8，并把新 Entity 加进 `@Database(entities = [...])`
3. 在 `Migrations.kt` 增加显式迁移，并追加到 `ALL`：

```kotlin
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE record ADD COLUMN mood TEXT")   // 示例：加可空列
    }
}
val ALL = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
    MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
)
```

4. 若新增 / 删除 / 重命名表：同步 `BackupManager.DELETE_ORDER` 与 `INSERT_ORDER`（删子表在前、插父表在前；`settings` 由白名单单独恢复，不参与替换）。漏改会导致恢复整表替换遗漏新表或残留旧数据。涉及字典时同步 `dictionary_item` 的唯一索引与 `DictionaryKind.key` 的 SQL 引用（`RecordDao`、`StatsDao`、`StatsRepository`）
5. 确认 `DatabaseModule` 仍使用 `.addMigrations(*Migrations.ALL)`、`.addCallback(DefaultDictionaryCallback)`、`.setInMemoryTrackingMode(false)`（已有，勿删）
6. 构建生成 `app/schemas/.../8.json`，提交入库
7. 加测试：

```kotlin
@get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

@Test fun migrate_7_to_8_keepsRows() {
    helper.createDatabase("migration-test", 7).use { db ->
        db.execSQL(
            "INSERT INTO record(id, timestamp, my_orgasm_count, partner_orgasm_count, is_solo, created_at, updated_at) " +
                "VALUES('r1', 1, 0, 0, 0, 1, 1)",
        )
    }
    helper.runMigrationsAndValidate("migration-test", 8, true, MIGRATION_7_8).use { db ->
        db.query("SELECT COUNT(*) FROM record").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
    }
}
```

   - 合并/删表类迁移参考 `migrate_6_to_7` 的写法：旧表数据逐行搬入新表并断言计数、排序、备注、`label`；旧表与 `tombstone` 在 `sqlite_master` 中消失；同类同名旧数据可另写失败用例
   - 若测试需要默认字典项，Room builder 要显式 `.addCallback(DefaultDictionaryCallback)`；不想要默认项的测试不要加
8. 真机演练：装旧版 → 造数据（含已删除 / 已彻底删除项）→ 覆盖安装新版 → 校验数据、关键页面与统计

> 注意：v6 已删除 `template`、`sync_meta`、四类字典的 `is_hidden` 与关联表的 `partner_orgasm_count`；v7 已删除 `tombstone`、旧四张字典表与四张关联表、`is_builtin`、`sex_type.emoji`。
> 后续 schema 不再为旧版 App 保留兼容字段。备份恢复时 `BackupManager.DELETE_ORDER / INSERT_ORDER` 只列出当前除 `settings` 外的 6 张业务表（`settings` 单独走白名单），旧包里的多余表会被忽略；旧 v6 备份恢复时，包内数据库会先经 `Migrations.ALL`（含 `MIGRATION_6_7`）升到 v7，再执行整表替换。

## 各类变更的写法

| 变更 | 写法 | 注意 |
|---|---|---|
| 加可空列 | `ALTER TABLE x ADD COLUMN y TEXT` | 最简单 |
| 加非空列 | `ADD COLUMN y INTEGER NOT NULL DEFAULT 0` | 必须给默认值 |
| 删列 | 新建表 → `INSERT SELECT` → 删旧表 → 重命名 | 保留数据；API 26 不支持 `DROP COLUMN` |
| 改类型/约束 | 同上（重建表） | 外键表需按 Room 方式处理，重建前后保证索引、外键与 Entity 完全一致 |
| 加索引 | `CREATE INDEX ...`（唯一索引用 `CREATE UNIQUE INDEX`） | 与 Entity 的 `@Index`/`@Entity(indices)` 保持一致；先确认旧数据不违反唯一约束，并定义冲突策略（失败/改名/合并） |
| 加表 | `CREATE TABLE ...` + 索引 | 字段与 Entity 完全一致（含默认值）；同步 `BackupManager` 表顺序 |
| 合并表 | 建新表 → 逐表 `INSERT SELECT`（附 `kind` 等区分列）→ 建索引 → 删旧表 | 保留 id、快照、排序、软删与时间戳；旧同名/唯一键冲突必须先定策略（参考 v6→v7 的明确失败） |
| 删表 | `DROP TABLE IF EXISTS` | 同步清理 Entity/DAO/仓库/测试与 `BackupManager` 表顺序；需要保留历史时先搬到新表 |

## 回滚与兜底

- 迁移失败时：SQLite / Room 在事务中执行升级，失败回滚，**不删库**，旧库版本与数据保留；异常向上抛出。当前**没有**「数据库不可用」提示页，也**没有**自动的迁移前备份（`tracker.pre-migration.db` 未实现）。因此每条迁移发布前必须跑 `MigrationTest` + 真机旧版覆盖安装验证。
- 若确认迁移写错且已发布：只能发新版补 `Migration`，**不能**用破坏性回退；发版说明提示「不要降级」。
- 旧 v6 备份恢复：`BackupManager.migrateRestoredDb` 在临时库上跑 `Migrations.ALL`，成功后再整表替换；若旧包内同类同名导致迁移失败，恢复按无效包失败，本机数据不变。
- 用户侧兜底：升级前先保留导出包 / 旧备份；若确实遇到同类同名导致迁移失败，需先在旧版 v1.15.3（DB v6）中改名（或备份后手工处理数据库）再升级。

## 风险清单

| 风险 | 缓解 |
|---|---|
| 迁移 SQL 与 Entity 不一致 | `MigrationTestHelper` 校验 + schema JSON diff + 真机覆盖安装 |
| 旧 v6 库同类内存在归一化同名项（含软删；旧版曾允许「仍要新建 / 仍然保存」） | v7 唯一索引会冲突，`copyLegacyDictionary` 会明确抛异常、不静默合并/改名；发布前用 SQL 自查存量库；这类用户先用旧版改名或手工处理后升级；旧 v6 备份恢复同理按无效包失败 |
| 外键导致重建表 / 整表替换失败 | 重建表保证外键与 Entity 一致；备份替换按 `DELETE_ORDER`（子→父）与 `INSERT_ORDER`（父→子）执行；新增表时同步顺序 |
| 大表迁移耗时 | 迁移在 Room 首次打开时同步执行，数据量大时加进度提示 |
| 用户降级安装 | 旧版本无法打开新 schema，会崩；需在发版说明中提示「不要降级」 |
| 默认项 / 旧内置清理回归 | 启动与升级不再 seed / 清理；默认项只由 `DefaultDictionaryCallback.onCreate` 写入，恢复默认项只由字典页手动触发；测试覆盖首次建库、重启不重种、清空后为空、恢复后不补 |
