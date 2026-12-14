# 数据库基线与迁移（Room）

> 当前基线：**DB v8（全新安装，v2.0.0 首次发布）**。
> 决策依据：[ADR-0001](adr/0001-fresh-install-baseline.md)、[ADR-0002](adr/0002-history-truth-label-authority.md)、[ADR-0003](adr/0003-unified-who-selection.md)、[ADR-0006](adr/0006-backup-media-manifest.md)。

## 1. 当前基线

- `AppDatabase.version = 8`；schema 只导出 `app/schemas/com.mysecret.intimatetracker.data.db.AppDatabase/8.json`。
- **v1–v7 的迁移链与 `MigrationTest` 已删除**：旧库不迁移，旧备份不恢复。升级到本基线前必须清除应用数据或重装。
- 7 张表：`partner`、`dictionary_item`、`record`、`photo`、`settings`、`record_partner_cross_ref`、`record_dictionary_ref`。
- 两张关联表的 `label` 均为 `TEXT NOT NULL`，是历史展示名的唯一真相；写入 / 改名时由 `HistoryTruth` module 维护。读取不再回查父行当前名。
- 关联表只对 `record` 挂级联外键；删除 / 彻底删除伴侣与字典项不级联删除关联与 label。
- `record` 不存 `is_solo`：一个人 = 没有任何 partner 关联，由关联推导。v2.0.0 首次发布 v8；开发期内候选 02 直接在 v8 基线内删列并重新生成 `8.json`（未新增 v9）；此前生成的含 `is_solo` 的 v8 库不兼容，需清除应用数据或重装。
- 默认项只由首次建库的 `DefaultDictionaryCallback` 写入（10 类型 / 16 地点 / 12 姿势 / 0 玩具）；升级、重启、恢复备份都不 seed。
- 候选 05（备份媒体清单 / 时间口径）不改 schema：DB 仍 v8，无迁移；备份包格式仍 `BACKUP_SCHEMA_VERSION = 3`，恢复仍只接受 DB v8。见 [ADR-0006](adr/0006-backup-media-manifest.md)。

## 2. 备份恢复的版本规则

- 备份状态包里的数据库 `user_version` 必须等于当前 `APP_DB_VERSION`（8）。
- 低于当前基线 → `RestoreOutcome.TooOld`；高于当前基线 → `RestoreOutcome.TooNew`；本机数据不变。
- 不再在临时库上跑 Room 迁移；只校验版本、复制单文件快照，再 `ATTACH` 整表替换。
- 旧版本（DB v7 及更早）的备份不再可恢复；请用当前版本重新备份。

## 3. 以后怎么改 schema

v8 已随 v2.0.0 发布；之后修改 schema 必须从 v8 建立迁移链（不再追溯 v7 及更早版本）。发版前在基线内直接调整并重生成 `8.json` 的做法仅作为历史记录，**不再允许**：

1. 修改 Entity，`APP_DB_VERSION` +1。
2. 在 `data/db/Migrations.kt` 增加显式 `Migration(old, new)`，并追加到 `ALL`。
3. `DatabaseModule.provideDatabase` 恢复 `.addMigrations(*Migrations.ALL)`。
4. 导出新的 schema JSON，补 `MigrationTest`，并在模拟器/真机跑旧基线 → 新基线的覆盖安装验证。
5. 备份恢复重新允许经 `Migrations.ALL` 迁移旧基线备份；在此之前恢复只接受当前基线。

迁移原则（重新启用后）：

- 只做正向迁移，不做破坏性回退；禁止 `INSERT OR REPLACE` 写既有行（会触发 `record` 级联）。
- 合并 / 删表按「建新表 → 搬运 → 建索引 → 删旧表」顺序，整条迁移放在事务里。
- 迁移不 seed 默认项；需要默认项时由字典页「恢复默认项」手动触发。
- 每条迁移发布前必须跑 `MigrationTest` 与旧版覆盖安装验证。

## 4. 当前验证

```powershell
$env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --console=plain
.\gradlew.bat connectedDebugAndroidTest --console=plain   # 需设备/模拟器
```

- 当前无迁移用例；`DatabaseTest` 校验 v8 表结构（含 `record` 无 `is_solo`）、默认项与清空行为；`BackupFlowTest` 校验当前基线备份 / 恢复与旧版本拒绝、媒体清单 / 清理 / 导出 / 固定时钟；`HistoryTruthModuleTest` 校验 label 真相与改名同步；`WhoSelectionTest` / `StatsReportTest` 覆盖和谁选择与统计报告；`MediaManifestTest` / `MediaLedgerTest` 覆盖媒体清单与清理计划。
