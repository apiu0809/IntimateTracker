# TASK_STATE — Intimate Tracker

> 快照：2026-12-15 · **v1.16.0**（versionCode 71，DB v7；已发布）；上一发布 **v1.15.3**（versionCode 70，DB v6）
> 用途：接手/继续开发时的最短上下文。先读 [`README.md`](README.md) 与 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)，本文件只记「现在在哪、怎么验、还有什么坑」。

## 1. 当前状态

- 功能完整可发布：日历、记录（日期+时分）、历史、统计、伴侣、字典、备份/恢复、应用锁、主题、导出。
- **当前版本：v1.16.0（DB v7，versionCode 71）**：
  - 数据模型：四类字典合并为 `dictionary_item`，四张字典关联表合并为 `record_dictionary_ref`；`MIGRATION_6_7` 搬运旧数据后删除旧四表 / 四关联与 `tombstone`；`is_builtin`、`sex_type.emoji` 移除；数据库共 7 张表。
  - 默认项：只在首次建库（Room `onCreate` / `DefaultDictionaryCallback`）写入 10 类型 / 16 地点 / 12 姿势 / 0 玩具；移除启动 `Seeder` 与旧内置清理；清空所有数据后字典为空、重启仍为空；字典页新增「恢复默认项」手动补齐缺失且名称未被占用的默认名（新 id、不复活旧 id、已删同名跳过、不覆盖已有项；改名的默认项保留新名，原默认名按缺失补回）。
  - 名称规则：同类内唯一覆盖「在用 + 已删除」（DB 唯一索引 `(kind, name_key)` + 仓库事务查重）；彻底删除才释放名称；新增命中在用同名只能「去编辑它 / 取消」，命中已删除同名只能「恢复它 / 取消」；编辑未改名不查重，改名命中任何现存项阻止（只给「返回修改」）；字典不再使用「仍要新建 / 仍然保存」。
  - 历史展示：字典项在记录列表 / 日历 / 详情 / 统计只显示名字，不再标「（已删除）」；软删与彻底删除都保留关联与 `label` 快照；彻底删除后重建同名（新 id）旧记录仍显示旧名；统计按归一化名称合并同名项（旧 + 新一行），分母口径不变；伴侣仍保留「已删除 / 已归档」标记与原有统计口径。
  - 编辑与交互：编辑记录保留已删 / 已彻底删除的已选项（幽灵，无后缀）；改名只在显示名变化时刷新 `label`，纯备注不刷；编辑器保存 / 重名检查 / 删除确认期间不关闭，取消重名或取消删除不丢输入。
  - 备份：整包替换恢复 = 还原备份那一刻（删除后的新备份不带回、删除前的旧备份可带回）；快照只清空 `settings`（不再有墓碑）；`DELETE_ORDER / INSERT_ORDER` 覆盖除 `settings` 外的 6 张业务表；恢复不自动 seed；旧 v6 备份经迁移恢复。
- 最近发布：
  - **v1.16.0**：DB v7 字典/关联合并；移除墓碑/启动种子/`is_builtin`/emoji；默认项仅首装 + 恢复默认项；同类名称唯一；历史字典不再标「（已删除）」、统计按名合并；编辑/删除确认保留输入。Release：https://github.com/apiu0809/IntimateTracker/releases/tag/v1.16.0
  - **v1.15.3**：修复「清空所有数据」闪退（不再用 Room `clearAllTables()`，改为自删表）；修复「恢复后进历史」闪退（Room 失效追踪表落盘 `setInMemoryTrackingMode(false)`）。
  - **v1.15.2**：日历筛选改成 5 色槽位 + 最多选 5 项（按勾选顺序上色、取消不重排、选满置灰），选项改圆角矩形 + 左缘色条。
  - **v1.15.1**：关闭 R8 混淆，保留裁剪 / 优化 / 资源压缩；崩溃堆栈可读。
  - **v1.15.0**：DB v6 清理遗留 schema（`template` / `sync_meta` / `is_hidden` / `partner_orgasm_count`）；相册支持同一套筛选；修复照片方向、删除清理、应用锁截屏保护等。
- 测试：v7 重构的测试已随代码更新（文档同步更新）。`MigrationTest` 增补 v6→v7 搬运、旧表 / 墓碑移除与旧同名失败策略；字典 / 记录 / 统计 / 历史 / 清空 / 备份 / 默认项相关用例按新表与新规则改写，并覆盖首次建库默认项、清空后为空、恢复默认项、同名合并统计、旧 v6 备份迁移恢复、恢复后不补默认项等场景。用例数量与结果以实际运行为准。

## 2. 不要破坏的不变量

1. 写既有行只用 `@Upsert` / `@Update`，**禁止 `INSERT OR REPLACE`**（会触发级联，丢照片/关联）。
2. 关联表只对 `record` 级联，保留 `label` 名字快照；伴侣 / 字典项被彻底删除不删关联、不写墓碑；字典彻底删除只释放名称。
3. `record.is_solo` 表示没有伴侣；筛选 / 统计 / 图标统一用这一口径，不再按类型名判断。
4. **schema v7 已无历史遗留**：`tombstone`、旧四张字典表与四张关联表、`is_builtin`、`sex_type.emoji` 已删除（v6 已删 `template` / `sync_meta` / `is_hidden` / `partner_orgasm_count`）；不要再往 schema 里加“仅兼容旧版”的表或列。
5. **字典名称同类唯一**：覆盖在用 + 已删除；归一化 `dictionaryNameKey = trim + lowercase(Locale.ROOT)`；DB 唯一索引 `(kind, name_key)` + 仓库事务查重；彻底删除物理删行才释放；不同 `kind` 可同名、可同 id（SQL / 关联始终带 `kind`）。
6. **默认项只由首次建库写入**：只经 Room `onCreate` / `DefaultDictionaryCallback`（`DefaultDictionarySeeder`）；启动、升级、恢复、清空后都不 seed，也不清理旧内置；清空后字典为空且重启仍为空；「恢复默认项」只由字典页手动触发，新 UUID id、不复活旧 id、不覆盖已有项、跳过已删同名。测试 / 临时库要默认项时必须显式 `.addCallback(DefaultDictionaryCallback)`；`BackupManager` 的恢复临时库故意不加。
7. **历史展示与统计**：字典项在记录 / 日历 / 详情 / 统计只显示名字（当前项名优先，父行不存在用 `label` 快照），不再加「（已删除）」；伴侣仍标「（已删除）」/「（已归档）」，伴侣人数与排行仍排除已删 / 已归档；统计按归一化名字合并同名项（旧 + 新一行，同一记录只计一次），类型分母 = 全部记录，地点 / 姿势 / 玩具分母 = 有该关联记录数，不因删除缩水。
8. **备份**：单设备、单向、整包替换；不要恢复 LWW / ETag / 双向合并。快照只清空 `settings`（无墓碑）；恢复不 seed；旧 v6（及 v1.11 起 DB v4/v5）备份经 `Migrations.ALL` 迁移恢复；删除后的新备份不带回，删除前的旧备份可带回。
9. **清空与 Room 的两个坑不要改回去**：清空不要用 `RoomDatabase.clearAllTables()`，走 `ExportManager.clearAll()` 自删表；`DatabaseModule` 的 `setInMemoryTrackingMode(false)` 不要删，失效追踪表必须落盘。
10. 颜色只能来自 `SeedScheme` / 主题角色，不要新增手写色板。
11. 仅简体中文；不新增 `values-*`。

## 3. 代码地图（改哪里）

| 需求 | 入口 |
|---|---|
| 记录表单 / 详情 | `ui/record/AddRecordScreen.kt`、`RecordDetailScreen.kt`、`AddRecordViewModel.kt`、`RecordDetailViewModel.kt` |
| 编辑记录幽灵选项 | `ui/record/AddRecordViewModel.kt`（`links` / `dictionaryOptions`）、`data/repo/RecordRepository.kt`（`loadDraft` / `save`） |
| 日历 / 节奏卡 / 筛选 | `ui/calendar/*`、`domain/RhythmCalculator.kt`、`domain/WhoFilter.kt` |
| 历史 | `ui/history/*`、`ui/component/RecordRowItem.kt` |
| 统计 | `ui/stats/*`、`data/repo/StatsRepository.kt`（`collectDictionary` / `namedDictionary` 按归一化名字合并、按记录去重）、`data/db/StatsDao.kt`（`dictionaryRefs`） |
| 伴侣 | `ui/partner/*`、`data/repo/PartnerRepository.kt` |
| 字典 / 名称规则 | `ui/dictionary/*`、`data/repo/DictionaryRepository.kt`（`DictionaryWriteResult`、`restoreDefaults`、`restoreAndUpdate`）、`domain/model/DictionaryKind.kt`、`domain/DictionaryNames.kt` |
| 默认项 / 首次建库 | `data/db/Seed.kt`（`DefaultDictionaries` / `DefaultDictionarySeeder` / `DefaultDictionaryCallback`）、`di/DatabaseModule.kt` |
| 历史展示 / 已删除标记 | `domain/DeletedLabels.kt`、`domain/RecordIcons.kt`、`ui/record/AddRecordScreen.kt`、`RecordDetailViewModel.kt`、`Daos.kt` 的 SQL |
| 备份 / 恢复 | `data/sync/BackupManager.kt`（`DELETE_ORDER` / `INSERT_ORDER`、`migrateRestoredDb`）、`SnapshotBuilder.kt`（只清空 `settings`）、`BackupArchive.kt`、`ui/sync/*` |
| 自动备份 | `data/sync/SyncScheduler.kt`、`SyncWorker.kt`、`MediaFillWorker.kt` |
| 清空所有数据 | `data/repo/ExportManager.kt`（`clearAll`）、`ui/more/MoreViewModel.kt` |
| 主题 / 壁纸 | `ui/theme/SeedScheme.kt`、`WallpaperSeed.kt`、`ui/prefs/PreferencesScreen.kt` |
| 数据库 | `data/db/{Entities,Daos,AppDatabase,Migrations,Seed,StatsDao}.kt`、`app/schemas/`（当前 1–7） |

## 4. 验证命令（Windows / PowerShell）

```powershell
$env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"   # JDK 21

# JVM 单测（用例数量以实际为准）
.\gradlew.bat testDebugUnitTest --console=plain

# 构建 / lint
.\gradlew.bat assembleDebug --console=plain
.\gradlew.bat lintDebug --console=plain

# 仪器测试（需设备/模拟器；数据层改动必须另跑 MigrationTest；数量以实际为准）
.\gradlew.bat connectedDebugAndroidTest --console=plain

# 模拟器（可选）
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
Start-Process "$sdk\emulator\emulator.exe" -ArgumentList "-avd","Pixel_10_Pro","-no-window","-no-audio","-no-snapshot","-no-boot-anim","-gpu","swiftshader_indirect"
& "$sdk\platform-tools\adb.exe" wait-for-device
```

- 数据层 / 迁移改动必须跑 `MigrationTest`（真机 / 模拟器），并提交新导出的 schema JSON。
- 只改 UI 时至少 `assembleDebug` + JVM 单测；发版前 `assembleRelease` + 全量仪器测试。
- v7 重构的测试已随代码更新；发版前以实际运行结果为准，不把用例数量写死进文档。

## 5. 当前风险 / 环境坑

| 类别 | 说明 |
|---|---|
| 环境 | 机器 PATH 里没有 `java`；`gradle.properties` 已固定 `org.gradle.java.home`，不要删 |
| 真机 | MIUI 每次 ADB 安装弹「USB 安装提示」，10 秒内不点「继续安装」会 `INSTALL_FAILED_USER_RESTRICTED` |
| 真机 | 已装 release 签名包时，debug 测试包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；别为跑测试卸载真机应用（会清数据） |
| 模拟器 | 需要 `-PwithX86` 才产出 x86_64 包 |
| 数据 | `pm clear` 会清掉 `SecureStore` 里的 WebDAV 密码与备份加密口令；恢复后需重填 |
| 数据 | 清空所有数据后字典保持为空（不再自动补默认项）；要默认项需手动点字典页「恢复默认项」 |
| Room | **不要用 `RoomDatabase.clearAllTables()`**：Room 2.8 的 `performClear` 会先冲 `room_table_modification_log`（默认是每个连接一份的 TEMP 型内存表）写记录，系统 SQLite 驱动下可能落到没有该表的连接上抛 `no such table`（v1.15.2 真机「清空所有数据」崩溃）。清空走 `ExportManager.clearAll()` 的自删表实现 |
| Room | **失效追踪表必须落盘**：`DatabaseModule` 的 `setInMemoryTrackingMode(false)` 不要删。默认的 TEMP 表 + TEMP 触发器只存在于初始化它的那条 SQLite 连接；系统 SQLite 驱动 + WAL 下，恢复流程走 `openHelper.writableDatabase` 后，`syncTriggers` 的 `INSERT ... VALUES(2, 0)` 可能落到没有该表的连接，抛 `no such table: room_table_modification_log`（v1.15.3 真机「恢复后进历史」崩溃）。落盘后主库会多出 `room_table_modification_log` 与一整套 `room_table_modification_trigger_*`，属于预期 schema |
| 迁移 | 只做正向 v1→v7；旧版本 App 打不开新 schema，发版说明需提示不要降级 |
| 迁移 | v6→v7 为字典加同类唯一名称索引：若旧库同类内存在归一化同名项（含已删；旧版曾允许「仍要新建 / 仍然保存」），`copyLegacyDictionary` 会抛 `IllegalStateException` 明确失败，不静默合并 / 改名；迁移失败回滚、旧库保留，但 App 当前没有迁移失败提示页。发布前用 SQL 自查存量库；遇到可先用旧版 v1.15.3 改名后再升级（保留备份）；旧 v6 备份含同名项时恢复按无效包失败 |
| 默认项 | 只在首次建库写入；不要在 `TrackerApp` 启动 / 升级 / 恢复后重新加 seed，也不要恢复旧内置清理。改过名的默认项保留新名，原默认名按缺失补回新 id。测试里需要默认项时显式 `.addCallback(DefaultDictionaryCallback)` |
| 字典 | 已删项仍占名：要重建同名项需先从「已删除」彻底删除旧项（旧记录关联与 `label` 仍保留，统计按同名合并）；不同 `kind` 允许同名 / 同 id，关联与统计查询必须同时带 `kind` |
| 备份 | 加密口令丢失 = 无法恢复；v1.11 之前的旧备份布局不再读取；v1.11 起的状态包（DB v4–v6）可经迁移恢复；删除后的新备份不带回已删项、删除前的旧备份可带回（预期语义，不是 bug） |
| 测试 | 生物识别成功路径无 instrumentation 覆盖，需真机手测；v7 已在模拟器全量跑通（2026-12-14：JVM 129/129、仪器 123/123、lint/assembleDebug/assembleRelease 通过），并于 2026-12-15 在真机 24129PN74C 验证 v6→v7 覆盖安装、旧 v6 备份恢复、清空与恢复默认项 |
| 发布 | `keystore/release.jks` + `keystore.properties` 必须单独备份；`releases/` 不入库 |
| 遗留 | `evidence/` 为历史截图，不影响构建 |

## 6. 待办 / 可选

- [x] 2026-12-14：`testDebugUnitTest` 129/129、`assembleDebug`、`assembleRelease`、`lintDebug` 通过；Pixel_10_Pro 模拟器（Android 17 / x86_64）全量仪器测试 123/123 通过（含 `MigrationTest` v6→v7 / v4→v7 / 旧同名失败、`BackupFlowTest` 旧 v6 备份恢复、`StatsMergeDedupTest`），结果已写入 `CHANGELOG.md`。
- [x] 定版 v1.16.0：`versionCode 71 / versionName 1.16.0`；`CHANGELOG.md` 的 `[1.16.0] - 2026-12-15` 定稿；`README.md` 当前版本、`docs/HISTORY.md` 里程碑、`docs/ARCHITECTURE.md` 标题同步。
- [x] 真机 24129PN74C（Android 17）覆盖安装 v1.15.3（versionCode 70 / DB v6）→ v1.16.0（71 / DB v7）：4 个伴侣、3 条记录（1 在用 + 2 软删）、自定义位置 `V6Keep`、软删位置「双腿抬高」、记录关联与 `label` 全部保留；真机导出库 `user_version=7`，旧四表 / 四关联 / tombstone 不存在。
- [x] 真机验证 v7 备份 / 清空链路：用升级前导出的 v6 备份本地恢复成功（1 条在用记录、0 张照片；恢复后库为 v7 且字典/关联一致）；清空所有数据后字典为空、清空不崩溃；手动「恢复默认项」只补回 12 个姿势，重启后其他字典仍为空、不自动补种。
- [ ] 可选真机补验：彻底删除后再备份 → 恢复新备份不带回、恢复删除前旧备份可带回（`BackupFlowTest` 已在模拟器覆盖）。
- [x] 发布 v1.16.0：commit `b119d5f`、tag `v1.16.0`、push 与 GitHub Release 已完成：https://github.com/apiu0809/IntimateTracker/releases/tag/v1.16.0（APK `IntimateTracker-v1.16.0-arm64-v8a.apk`，SHA-256 `0ec72b7c...88cdf`）。
- [ ] 生物识别成功路径补一次真机验证记录（其余路径已有测试）。
- [x] release 开启 R8 代码/资源裁剪，但关闭混淆（`-dontobfuscate`）；崩溃堆栈可读。
- [ ] 可选：补 x86_64 正式包（当前仅调试用）。
- [ ] 可选：清理 `releases/` 中过旧的本地 APK（已发布到 GitHub，可按需删除）。
- [x] DB v6 已删除 `template` / `sync_meta` / `is_hidden` / `partner_orgasm_count`，见 v5→v6 迁移与 `MigrationTest`。
- [x] 真机覆盖安装 v1.15.0 / v1.15.1（v1.13 → v6）：版本号 67/68 启动正常，导出库 `PRAGMA user_version=6`，原有数据行保留。
- [x] v1.15.2 在模拟器 Pixel_10_Pro（Android 17）验证：release 包冷启动正常，筛选面板「未选 / 3 选 / 5 选置灰 / 取消一项」四种状态与月历环色见 `evidence/calendar-filter/selection-order-colours.png`。
- [x] v1.15.3 真机（24129PN74C / Android 17）验证恢复崩溃：用本地快照走 `restorePackage`（与云端恢复同一条路径，含 2 条记录）→ 进历史；修复前必现 `no such table: room_table_modification_log`，`setInMemoryTrackingMode(false)` 后正常，库内出现持久化追踪表与触发器。

## 7. 文档维护

- 改功能/数据/备份：更新 `docs/ARCHITECTURE.md`，必要时同步 `README.md`。
- 改字典默认项 / 名称规则 / 历史展示 / 统计口径：同步 `docs/ARCHITECTURE.md` 与 `README.md`，并检查本文件不变量。
- 改 schema：更新 `docs/DB_MIGRATION.md` 与本文件；提交导出的 schema JSON。
- 每个版本：更新 `CHANGELOG.md`（唯一发布说明来源）。
- 重大版本/架构转折：追加 `docs/HISTORY.md`（v1.16.0 条目已补日期 2026-12-15）。
- 不要恢复 `prd.md` / `prd-v1.1.md` / `docs/自动同步-方案分析.md` 中的旧设计；原文在 git 历史 `e806f8f`。
