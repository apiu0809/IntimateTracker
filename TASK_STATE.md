# TASK_STATE — Intimate Tracker

> 快照：2026-11-30 · **v1.15.3**（versionCode 70，DB v6）
> 用途：接手/继续开发时的最短上下文。先读 [`README.md`](README.md) 与 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)，本文件只记「现在在哪、怎么验、还有什么坑」。

## 1. 当前状态

- 功能完整可发布：日历、记录（日期+时分）、历史、统计、伴侣、字典、备份/恢复、应用锁、主题、导出。
- 最近四个版本：
  - **v1.15.3**：修复「清空所有数据」崩溃（不再用 Room 的 `clearAllTables()`，改为自删表）；清空失败只提示不闪退。
  - **v1.15.2**：日历筛选改成 5 色槽位 + 最多选 5 项（按勾选顺序上色、取消不重排、选满置灰），选项改圆角矩形 + 左缘色条。
  - **v1.15.1**：关闭 R8 混淆，保留裁剪/优化/资源压缩；崩溃堆栈可读，APK 3.52MB → 3.59MB。
  - **v1.15.0**：DB v6 清理遗留 schema（`template` / `sync_meta` / `is_hidden` / `partner_orgasm_count`）；相册支持同一套筛选；修复照片方向、删除清理、应用锁截屏保护等。
- v1.14 清理：删除已无 UI 入口的模板仓库与模板用例、28 个未引用字符串、废弃的自动同步分析稿/一次性发布脚本/图标候选与构建日志。当前 JVM 单测 125 项、仪器测试 92 项。
- 本轮修复：照片/头像按 EXIF 转正；删除记录时清理照片行与文件并触发备份，删除单张照片也触发备份；应用锁开关运行时同步 `FLAG_SECURE`；WebDAV 设置不再写入明文密码残留；统计小数固定 Locale；补充 `dataExtractionRules`；日历筛选改为 5 色槽位 + 最多选 5 项（按勾选顺序上色，取消不重排）；「清空所有数据」不再调用 `Room.clearAllTables()`（见 §5 风险）；恢复后进历史不再因 Room 失效追踪表崩溃（见 §5 风险）。

## 2. 不要破坏的不变量

1. 写既有行只用 `@Upsert` / `@Update`，**禁止 `INSERT OR REPLACE`**（会触发级联，丢照片/关联）。
2. 关联表只对 `record` 级联，保留 `label` 名字快照；彻底删除父行不删关联。
3. `record.is_solo` 表示没有伴侣；筛选/统计/图标统一用这一口径，不再按类型名判断。
4. **schema v6 已无历史遗留**：`template` / `sync_meta` / `is_hidden` / `partner_orgasm_count` 已删除；不要再往 schema 里加“仅兼容旧版”的表或列。
5. 备份是单设备、单向、整包替换；不要恢复 LWW/ETag/双向合并。
6. 颜色只能来自 `SeedScheme` / 主题角色，不要新增手写色板。
7. 仅简体中文；不新增 `values-*`。

## 3. 代码地图（改哪里）

| 需求 | 入口 |
|---|---|
| 记录表单/详情 | `ui/record/AddRecordScreen.kt`、`RecordDetailScreen.kt`、`AddRecordViewModel.kt` |
| 日历/节奏卡/筛选 | `ui/calendar/*`、`domain/RhythmCalculator.kt`、`domain/WhoFilter.kt` |
| 历史 | `ui/history/*` |
| 统计 | `ui/stats/*`、`data/repo/StatsRepository.kt`、`data/db/StatsDao.kt` |
| 伴侣/字典 | `ui/partner/*`、`ui/dictionary/*`、`data/repo/*Repository.kt` |
| 备份/恢复 | `data/sync/BackupManager.kt`、`SnapshotBuilder.kt`、`BackupArchive.kt`、`ui/sync/*` |
| 自动备份 | `data/sync/SyncScheduler.kt`、`SyncWorker.kt`、`MediaFillWorker.kt` |
| 主题/壁纸 | `ui/theme/SeedScheme.kt`、`WallpaperSeed.kt`、`ui/prefs/PreferencesScreen.kt` |
| 数据库 | `data/db/{Entities,Daos,AppDatabase,Migrations,Seed}.kt`、`app/schemas/` |

## 4. 验证命令（Windows / PowerShell）

```powershell
$env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"   # JDK 21

# JVM 单测（125 项）
.\gradlew.bat testDebugUnitTest --console=plain

# 构建
.\gradlew.bat assembleDebug --console=plain
.\gradlew.bat lintDebug --console=plain

# 仪器测试（93 项，需设备/模拟器）
.\gradlew.bat connectedDebugAndroidTest --console=plain

# 模拟器（可选）
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
Start-Process "$sdk\emulator\emulator.exe" -ArgumentList "-avd","Pixel_10_Pro","-no-window","-no-audio","-no-snapshot","-no-boot-anim","-gpu","swiftshader_indirect"
& "$sdk\platform-tools\adb.exe" wait-for-device
```

- 数据层改动必须另跑 `MigrationTest`（真机/模拟器），并提交新导出的 schema JSON。
- 只改 UI 时至少 `assembleDebug` + JVM 单测；发版前 `assembleRelease`。

## 5. 当前风险 / 环境坑

| 类别 | 说明 |
|---|---|
| 环境 | 机器 PATH 里没有 `java`；`gradle.properties` 已固定 `org.gradle.java.home`，不要删 |
| 真机 | MIUI 每次 ADB 安装弹「USB 安装提示」，10 秒内不点「继续安装」会 `INSTALL_FAILED_USER_RESTRICTED` |
| 真机 | 已装 release 签名包时，debug 测试包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；别为跑测试卸载真机应用（会清数据） |
| 模拟器 | 需要 `-PwithX86` 才产出 x86_64 包 |
| 数据 | `pm clear` 会清掉 `SecureStore` 里的 WebDAV 密码；恢复后需重填密码 |
| Room | **不要用 `RoomDatabase.clearAllTables()`**：Room 2.8 的 `performClear` 会先冲 `room_table_modification_log`（默认是每个连接一份的 TEMP 型内存表）写记录，系统 SQLite 驱动下可能落到没有该表的连接上抛 `no such table`（v1.15.2 真机「清空所有数据」崩溃）。清空走 `ExportManager.clearAll()` 的自删表实现 |
| Room | **失效追踪表必须落盘**：`DatabaseModule` 的 `setInMemoryTrackingMode(false)` 不要删。默认的 TEMP 表 + TEMP 触发器只存在于初始化它的那条 SQLite 连接；系统 SQLite 驱动 + WAL 下，恢复流程走 `openHelper.writableDatabase` 后，`syncTriggers` 的 `INSERT ... VALUES(2, 0)` 可能落到没有该表的连接，抛 `no such table: room_table_modification_log`（v1.15.3 真机「恢复后进历史」崩溃）。落盘后主库会多出 `room_table_modification_log` 与一整套 `room_table_modification_trigger_*`，属于预期 schema |
| 迁移 | 只做正向 v1→v6；旧版本 App 打不开新 schema，发版说明需提示不要降级 |
| 备份 | 加密口令丢失 = 无法恢复；旧备份布局（`IntimateTracker/current.zip`、`history/*`）不再读取 |
| 测试 | 生物识别成功路径无 instrumentation 覆盖，需真机手测 |
| 发布 | `keystore/release.jks` + `keystore.properties` 必须单独备份；`releases/` 不入库 |
| 遗留 | `evidence/` 为历史截图，不影响构建 |

## 6. 待办 / 可选

- [ ] 生物识别成功路径补一次真机验证记录（其余路径已有测试）。
- [x] release 开启 R8 代码/资源裁剪，但关闭混淆（`-dontobfuscate`）；崩溃堆栈可读，APK 从 v1.15.0 的 3.52MB 变为 3.59MB。
- [ ] 可选：补 x86_64 正式包（当前仅调试用）。
- [ ] 可选：清理 `releases/` 中过旧的本地 APK（已发布到 GitHub，可按需删除）。
- [x] DB v6 已删除 `template` / `sync_meta` / `is_hidden` / `partner_orgasm_count`，见 v5→v6 迁移与 `MigrationTest`。
- [x] 真机覆盖安装 v1.15.0 / v1.15.1（v1.13 → v6）：版本号 67/68 启动正常，导出库 `PRAGMA user_version=6`，原有数据行保留。
- [x] v1.15.2 在模拟器 Pixel_10_Pro（Android 17）验证：release 包冷启动正常，筛选面板「未选 / 3 选 / 5 选置灰 / 取消一项」四种状态与月历环色见 `evidence/calendar-filter/selection-order-colours.png`。
- [ ] v1.15.3 真机覆盖安装后点一次「清空所有数据」复验（模拟器已过 `ClearAllDataTest`，真机崩溃原因依赖设备连接状态，必须真机复验）。
- [x] v1.15.3 真机（24129PN74C / Android 17）验证恢复崩溃：用本地快照走 `restorePackage`（与云端恢复同一条路径，含 2 条记录）→ 进历史；修复前必现 `no such table: room_table_modification_log`，`setInMemoryTrackingMode(false)` 后正常，库内出现持久化追踪表 + 36 个触发器。

## 7. 文档维护

- 改功能/数据/备份：更新 `docs/ARCHITECTURE.md`，必要时同步 `README.md`。
- 每个版本：更新 `CHANGELOG.md`（唯一发布说明来源）。
- 重大版本/架构转折：追加 `docs/HISTORY.md`。
- 不要恢复 `prd.md` / `prd-v1.1.md` / `docs/自动同步-方案分析.md` 中的旧设计；原文在 git 历史 `e806f8f`。
