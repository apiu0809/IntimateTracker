# TASK_STATE — Intimate Tracker

> 快照：2026-12-15 · **架构改造开发基线（未发版）**：DB **v8 全新安装基线**；历史真相 **label 即真相** 已落地。
> 上一发布：**v1.16.0**（versionCode 71，DB v7，2026-12-15）。
> 用途：接手/继续开发时的最短上下文。先读 [`README.md`](README.md)、[`GLOSSARY.md`](GLOSSARY.md) 与 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)。

## 1. 当前状态

- **数据库基线**：`APP_DB_VERSION = 8`；只导出 `app/schemas/.../8.json`。v1→v7 迁移链、`MigrationTest` 与旧 schema 已删除。旧安装（DB v7 及更早）不迁移，必须清除应用数据或重装；旧备份不再恢复。见 [ADR-0001](docs/adr/0001-fresh-install-baseline.md)。
- **历史真相 module 已落地**（[ADR-0002](docs/adr/0002-history-truth-label-authority.md)）：
  - `domain/HistoryTruth.kt`：纯规则（`resolveLinkLabels` / `partnerDisplayName` / `partnerFilterLabel` / `partnerNamesFromCsv`）与类型。
  - `data/history/HistoryTruth.kt`：写侧解析 / 替换关联、字典与伴侣改名同步、详情读取、幽灵项；`HistoryTruth` 是唯一写 label 的入口。
  - 两张关联表的 `label` 为 `NOT NULL`，是历史展示名的唯一真相；读取不再回查父行当前名。
  - 列表 / 日历 SQL 读 `x.label` + 伴侣删除状态位，不再 join 字典表取名字、不再在 SQL 拼后缀；`RecordListRow` / `CalendarEntry` 用 `partnerNamesFromCsv` 渲染标记。
  - 详情 / 编辑表单 / 筛选 / 统计都走 module 规则；统计直接按 label + `dictionaryNameKey` 合并去重，已移除 `dictionaryHistoryLabels` 与 `dictionary_item` 全表读取。
  - `DeletedLabels.kt` 已移除；`DictionaryRepository` / `PartnerRepository` / `RecordRepository` 注入 `HistoryTruth`（保留测试用次级构造）。
- **已验证**（2026-12-15，Pixel_10_Pro 模拟器 Android 17 / x86_64，`-PwithX86`）：JVM **137/137**、仪器 **119/119** 通过；`assembleDebug`、`lintDebug` 通过。当前未发版，`versionName` / `versionCode` 未改。
- 其余架构候选（和谁选择 / 本地时间 / 记录表单 / 备份媒体）尚未实施；方案见本轮评审与 `GLOSSARY.md` 后续扩展。

## 2. 不要破坏的不变量

1. **label 即真相**：关联行 `label` 是唯一展示名；写入记录 / 改名必须经 `HistoryTruth` 或 repository，读取不查父行当前名。绕过 module 直接改父行不会改写历史展示名。
2. 写既有行只用 `@Upsert` / `@Update`，**禁止 `INSERT OR REPLACE`**（会触发 `record` 级联，丢照片/关联）。
3. 关联表只对 `record` 级联，保留 `label`；伴侣 / 字典项被彻底删除不删关联、不写墓碑；字典彻底删除只释放名称。
4. `record.is_solo` 表示没有伴侣；保存时按实际解析出的 partner 关联计算（`links.partners.isEmpty()`）。
5. **schema v8 是全新基线**：不再保留旧表 / 墓碑 / 兼容列；v8 之前不迁移；后续 schema 改动从 v8 起重新建立迁移链（`docs/DB_MIGRATION.md`）。
6. **字典名称同类唯一**：在用 + 已删除都占名；`dictionaryNameKey = trim + lowercase(Locale.ROOT)`；DB 唯一索引 + 仓库事务查重；彻底删除物理删行才释放。
7. **默认项只由首次建库写入**：`DefaultDictionaryCallback` / `DefaultDictionarySeeder`；启动、重启、恢复、清空后都不 seed；恢复不补默认项。测试 / 临时库需要默认项时显式加回调。
8. **历史展示与统计**：字典项只显示 label（无「（已删除）」）；伴侣保留「（已删除）」，筛选另加「（已归档）」；统计按归一化名字合并、同一记录只计一次；分母不因删除缩水；伴侣人数 / 排行排除已删 / 已归档。
9. **备份**：单设备、单向、整包替换；只接受当前 DB v8 基线备份；旧备份返回 `TooOld`；`DELETE_ORDER / INSERT_ORDER` 覆盖除 `settings` 外的 6 张表；恢复不 seed。
10. **Room 两个坑**：清空不要用 `RoomDatabase.clearAllTables()`，走 `ExportManager.clearAll()` 自删表；`DatabaseModule` 的 `setInMemoryTrackingMode(false)` 不要删。
11. 颜色只来自 `SeedScheme` / 主题角色；仅简体中文。

## 3. 代码地图（改哪里）

| 需求 | 入口 |
|---|---|
| 历史真相 / label 规则 | `domain/HistoryTruth.kt`、`data/history/HistoryTruth.kt` |
| 记录保存 / 详情 / 编辑幽灵项 | `data/repo/RecordRepository.kt`、`ui/record/RecordDetailViewModel.kt`、`AddRecordViewModel.kt` |
| 列表 / 日历展示名 | `data/db/Daos.kt` 的 `RecordDao` 查询与 `RecordListRow` / `CalendarEntry` |
| 统计 | `data/repo/StatsRepository.kt`、`data/db/StatsDao.kt`、`ui/stats/*` |
| 字典 / 伴侣改名同步 | `DictionaryRepository.kt`、`PartnerRepository.kt`（调 `HistoryTruth.sync*`） |
| 数据库 | `data/db/{Entities,Daos,AppDatabase,Seed,StatsDao}.kt`、`app/schemas/.../8.json` |
| 备份 / 恢复 | `data/sync/BackupManager.kt`、`BackupModels.kt`、`BackupArchive.kt`、`SnapshotBuilder.kt` |
| 自动备份 | `data/sync/SyncScheduler.kt`、`SyncWorker.kt`、`MediaFillWorker.kt` |
| 清空所有数据 | `data/repo/ExportManager.kt`、`ui/more/MoreViewModel.kt` |
| 基线 / 决策 / 术语 | `docs/adr/`、`GLOSSARY.md`、`docs/DB_MIGRATION.md` |

## 4. 验证命令（Windows / PowerShell）

```powershell
$env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"

# JVM 单测
.\gradlew.bat testDebugUnitTest --console=plain

# 构建 / lint
.\gradlew.bat assembleDebug --console=plain
.\gradlew.bat lintDebug --console=plain

# 仪器测试：模拟器为 x86_64，必须带 -PwithX86
$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat connectedDebugAndroidTest -PwithX86 --console=plain
```

- 本次结果：JVM 137/137、仪器 119/119（模拟器）、`assembleDebug`、`lintDebug` 通过。
- 模拟器如果装过 release 签名包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`：先 `adb -s emulator-5554 uninstall com.mysecret.intimatetracker`；**不要卸载真机 24129PN74C 上的 release 包**（会清数据）。
- 后续重新引入 schema 迁移时：必须补 `MigrationTest`、导出新 schema，并跑旧基线覆盖安装验证。

## 5. 当前风险 / 注意

| 类别 | 说明 |
|---|---|
| 全新基线 | DB v8 不迁移旧库，旧备份不恢复；旧安装必须清数据 / 重装。发版说明必须提示这一点。 |
| 写入绕过 | 直接改父行（DAO / SQL）不会同步 label，历史展示保持旧 label；所有写入 / 改名必须走 repository / `HistoryTruth`。新增写入口时补测试。 |
| 备份版本 | 恢复只接受 `user_version == 8`；旧备份 `TooOld`，更新备份 `TooNew`。v8 之后恢复迁移能力前不要放宽。 |
| 无迁移测试 | 当前没有 `MigrationTest`；未来第一次 v8→v9 改动前先恢复迁移链与测试。 |
| 模拟器 | 需 `-PwithX86`；release/debug 签名冲突见上。 |
| 真机 | release 签名包存在时 debug 测试包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；不要为跑测试卸载真机应用。 |
| 生物识别 | 成功路径无 instrumentation 覆盖，仍需真机手测。 |
| 发版 | 尚未升 `versionCode` / `versionName`、未写 `CHANGELOG.md`；本轮为架构改造开发基线。 |

## 6. 待办 / 后续

- [x] DB v8 全新基线：删除迁移链 / 旧 schema / `MigrationTest` / 旧备份迁移恢复；恢复只校验当前版本。
- [x] 历史真相 module：label 即真相、写入 / 改名同步、读取标记、统计直读 label、幽灵项与详情 adapter。
- [x] 新增 `HistoryTruthRulesTest`（纯规则）与 `HistoryTruthModuleTest`（Room 集成）；更新现有测试与文档。
- [x] 全量验证：JVM 137/137、仪器 119/119、`assembleDebug`、`lintDebug`。
- [ ] 其余架构候选：和谁选择 / 本地时间 / 记录表单 / 备份媒体（按评审顺序逐个设计、实施）。
- [ ] 发版前：确定新版本号（DB v8 是破坏性基线变更）、更新 `CHANGELOG.md`、在 `docs/HISTORY.md` 记录本轮架构转折、真机清数据后验证。
- [ ] 生物识别成功路径补一次真机验证。

## 7. 文档维护

- 历史真相 / label / 统计口径：`ARCHITECTURE.md`、`README.md`、`GLOSSARY.md`、`TASK_STATE.md`。
- 不可逆决策：`docs/adr/`；新增 / 推翻 ADR 必须显式记录。
- 数据库基线 / 后续迁移：`docs/DB_MIGRATION.md` + 导出 schema。
- 每个发布版本：`CHANGELOG.md`；重大版本 / 架构转折：`docs/HISTORY.md`。
