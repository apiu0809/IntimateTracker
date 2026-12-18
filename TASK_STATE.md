# TASK_STATE — Intimate Tracker

> 快照：2026-12-18 · **v2.1.1**（versionCode 74，DB v8；已发布）；上一发布 **v2.1.0**（versionCode 73，DB v8，2026-12-18）。
> 用途：接手/继续开发时的最短上下文。先读 [`README.md`](README.md)、[`GLOSSARY.md`](GLOSSARY.md) 与 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)。

## 1. 当前状态

- **v2.1.0（versionCode 73，DB v8，2026-12-18；已发布）**：相册查看器与四档双指网格（v2.1.1 起查看器改为整屏照片视口 + 悬浮 UI）；更早的 v2.0.0（versionCode 72）为架构改造汇总版（历史真相 / 统一和谁选择与统计报告 / 本地时间 / 记录编辑器 / 备份媒体清单），旧库与旧备份不兼容。变更明细见 [`CHANGELOG.md`](CHANGELOG.md) 2.1.0 / 2.0.0 节；发布产物见 §6。
- **当前版本：v2.1.1（versionCode 74，DB v8，2026-12-18；已发布）——查看器切换抖动修复**：
  - **查看器**：`ui/component/PhotoViewer.kt` 是 AppNav 持有的同窗口全屏浮层（`PhotoViewerRequest` / `PhotoViewerOverlay`）。照片视口**两种状态都固定整屏 `Fit`**（不按 UI 留白重排）；常规态 / 沉浸态共用同一照片矩形与缩放，单击只切背景色与悬浮 UI，**不 re-fit、不位移**（修复切换抖动，两种状态一样贴边）。常规态 = 顶部主题色**渐变蒙层**（状态栏下 60dp 工具栏对齐 `ScreenScaffold`，向下 44dp 淡出）+ 底部**渐变托底** + 日期（安全区 + 24dp），都悬浮在照片上面一层、不占照片布局；hero 层在 UI 层下面。单击约 300ms 确认后进纯黑沉浸态（App UI + 状态栏 + 手势条全隐藏，照片位置不变；再单击恢复；首次进入会弹一次 Android 标准全屏提示）；系统返回任何状态都直接关闭并回原页面原位置。双击命中区：常规态 = 顶栏下沿..日期区上沿，沉浸态 = 整屏。
  - **手势**：双击 1×↔2×（点击处锚点；**任意放大态双击一律回 1×**）；双指 1–6×（焦点锚点）；放大后单指平移按图片实际显示区域限位；拖到边缘继续拖 72dp 翻到相邻图（新图复位 1×）；1× 横滑翻页带轻量视差 / 淡入；切页复位缩放、显隐状态保持；放大时单击照常显隐 UI、不改缩放。数学全在 `domain/PhotoZoom.kt`。
  - **日期 / 加载 / hero**：底部日期统一取**记录日期**（相册与记录详情两入口一致，`ViewerPhoto.timestamp` = record timestamp）；查看器自解码（最长边 ≤3072）+ 占位 + 淡入 + 失败「照片无法加载 / 重试」+ 当前页 ±1 预取；hero 两处入口都做（缩略图矩形 ↔ 整屏 `Fit` 照片矩形，crop→fit 矩阵插值、圆角过渡；hero 画在悬浮 UI 层下面；相册关闭时若当前缩略图不在视口，先滚到当前张再飞回）。
  - **网格**：`ui/history/AlbumGrid.kt` + `domain/AlbumTimeline.kt` 四档——日视图 4 列（默认）→ 日视图 5 列 → 月视图 8 列 → 年视图 16 列；跟手连续捏合（列数 / 间距连续变化、分组标题实时切换）+ 松手弹簧吸附 + 以捏合处照片为锚点（落在标题 / 缝隙时取最近一张）且换档时保持视口位置；分组标题：今天 / 昨天 / `M月d日 EEEE`（跨年 `yyyy年M月d日 EEEE`）/ `yyyy年M月` / `yyyy年`，四档全部吸顶；视觉照参考图（满宽、无外边距、无圆角、1:1、缝 2/2/1/0.75dp）；缩略图按压反馈、占位 + 淡入、筛选 / 数据变化 `animateItem`；档位存 `HistoryViewModel.albumZoomLevel`（**本次运行内保持**；重启回默认 4 列）。
  - **测试**：`AlbumTimelineTest` 34 + `PhotoZoomTest` 42；JVM **304/304**（26 suites）；仪器 **142/142**；`assembleDebug`、`assembleRelease`（R8）、`lintDebug`（0 errors / 39 warnings）通过；模拟器（Pixel_10_Pro，Android 17，x86_64）逐项录屏验收。v2.1.0：四档捏合 / 锚点 / 档位保持 / 年视图打开、双击 2× 与回 1×、双指到 5×、放大时单击显隐、放大平移 + 边缘续拉翻页、1× 翻页、hero 开（相册 / 记录详情）/ 关 / 翻 10 页后自动滚回当前张、沉浸态返回、加载占位 / 坏图重试、浅色与深色主题。v2.1.1：9:16 测试图常规态 vs 沉浸态照片区域 y=421–2511 逐像素一致（行差 <2/255）；20fps 录屏单击切换中部帧差 0.00（无缩放 / 位移 / 回弹）；整屏视口下双击、双指、放大态单击显隐、边缘续拉、1× 翻页、相册 / 记录详情 hero 进出、坏图重试、深浅主题重验通过。未改 DB / 备份 / 活动 tab；临时手势驱动（旧 UiGestureDriver、ViewerGestureCheck）仅用于验收，已移除；留档在 `captures/album-refresh/`（v2.1.0）与 `captures/album-viewer-fix/`（v2.1.1），均不入库。
- **数据库基线**：`APP_DB_VERSION = 8`；只导出 `app/schemas/.../8.json`。v1→v7 迁移链、`MigrationTest` 与旧 schema 已删除。旧安装（DB v7 及更早）不迁移，必须清除应用数据或重装；旧备份不再恢复。见 [ADR-0001](docs/adr/0001-fresh-install-baseline.md)。
- **历史真相 module 已落地**（[ADR-0002](docs/adr/0002-history-truth-label-authority.md)）：
  - `domain/HistoryTruth.kt`：纯规则（`resolveLinkLabels` / `partnerDisplayName` / `partnerFilterLabel` / `partnerNamesFromCsv`）与类型。
  - `data/history/HistoryTruth.kt`：写侧解析 / 替换关联、字典与伴侣改名同步、详情读取、幽灵项；`HistoryTruth` 是唯一写 label 的入口。
  - 两张关联表的 `label` 为 `NOT NULL`，是历史展示名的唯一真相；读取不再回查父行当前名。
  - 列表 / 日历 SQL 读 `x.label` + 伴侣删除状态位，不再 join 字典表取名字、不再在 SQL 拼后缀；`RecordListRow` / `CalendarEntry` 用 `partnerNamesFromCsv` 渲染标记。
  - 详情 / 编辑表单 / 筛选 / 统计都走 module 规则；统计直接按 label + `dictionaryNameKey` 合并去重，已移除 `dictionaryHistoryLabels` 与 `dictionary_item` 全表读取。
  - `DeletedLabels.kt` 已移除；`DictionaryRepository` / `PartnerRepository` / `RecordRepository` 注入 `HistoryTruth`（保留测试用次级构造）。
- **和谁选择 / 统计报告 module 已落地**（[ADR-0003](docs/adr/0003-unified-who-selection.md)）：
  - `domain/WhoSelection.kt`：`partnerSlots` + `soloSlot`，`WHO_SELECTION_LIMIT = 5`；`togglePartner` / `toggleSolo` / `retainAvailable` / `matches` / `activeCount` / `isFull`；匹配复用 `domain/WhoFilter.kt` 的 `matchesWho`。
  - 日历 / 历史 / 统计共用 `WhoSelection`：选项来源统一为 `PartnerRepository.observeFilterable()`（一个人 + 含已删 / 已归档伴侣）；无选择 = 全部；多选 = OR；一个人可与伴侣同选；三处 ViewModel 用 `retainAvailable` 剔除彻底删除的伴侣（直接 collect `observeFilterable()`，避免初始空列表误清）。
  - `CalendarFilter` 与 `StatsTarget` 已删除；`CalendarViewModel.filter: WhoSelection`，`HistoryFilter(who, start, end)`，`StatsQuery(period, who, customStart, customEnd)`（自订起止为 `LocalDate?`）；共享 UI `ui/component/WhoFilterSection.kt`（5 色参考块、未筛选 / 已选 X/5、彩色 chip、选满置灰、`filterLabel()`）；日历环色仍只在 `RingColor.kt` 按槽位取 `PartnerColors`；历史保留日期范围（角标 = 日期范围 1 项 + 和谁已选数）；统计「和谁」改为多选 bottom sheet，无选择显示「全部」。
- `record.is_solo` 已从 `RecordEntity` / `RecordDraft` / `RecordRepository` / `AddRecordViewModel` / 全部 SQL 与 fixture 删除；一个人 = 没有任何 partner 关联，`RecordListRow.solo` / `CalendarEntry.solo` 继续由 `partnerIdList` 推导，统计由 `partnerRefs` 推导。`APP_DB_VERSION` 仍为 8，已重新生成 `8.json`（v8 发布前直接改基线，不新增 v9）。
  - `StatsDao` 只剩 3 条范围加载（`recordsBetween` / `dictionaryRefsBetween` / `partnerRefsBetween`）；`data/repo/StatsReport.kt` 的纯 `build(records, dictionaryRefs, partnerRefs, partners, who, time)` 一次完成 who 过滤与全部指标；`StatsRepository.load(from, to, who, time)` 加载后交给它；15 条重复 scope 的聚合 SQL 与 `CountItem` / `WeekdayCount` / `MonthCount` / `SumRow` 已删除。
  - 统计新口径：伴侣人数 / 排行计入作用域内被记录关联且 `partner` 行仍存在的伴侣（含已删 / 已归档，无筛选时同样计入）；彻底删除不计入；排行名 = 关联 label + `partnerDisplayName(label, deleted)`（已删带「（已删除）」、已归档不带）；百分比分母 = `total`；多选只筛选记录。字典 label 合并 / 同记录去重 / 分母、防护分母、平均伴侣高潮分母、主动方、星期、月度均按 `ARCHITECTURE.md` §5。
- **本地时间 module 已落地**（[ADR-0004](docs/adr/0004-local-time-module.md)）：
  - `domain/LocalTime.kt`：`class LocalTime(zone, clock)` + `LocalTime.system()`；epoch ↔ 本地日期 / 月 / 时分、`atLocal`、`dayWindow` / `monthWindow` / `customWindow`（含首尾，日终 = 次日 00:00 - 1ms，跨 DST 正确）、`statsWindow`（6 种期间 + 当前 / 上一区间：逐月 = 上一自然月、逐年 = 上一自然年、自订 = 紧邻其前相同本地日数）、`dateToPickerMillis` / `pickerMillisToDate`；`StatsPeriod` / `TimeWindow` / `StatsWindow` 也在该 module；时钟经 `java.time.Clock` seam 注入（生产 `LocalTime.system()` 用系统时钟，测试 `Clock.fixed`）。
  - `di/TimeModule.kt` 提供生产 `LocalTime`（不缓存单例，每次注入取当前系统时区）；`CalendarViewModel` / `HistoryViewModel` / `StatisticsViewModel` / `AddRecordViewModel` 注入 `LocalTime`（直接构造测试可省略，默认 `LocalTime.system()`）；Compose UI 在组合时用 `LocalTime.system()`（与注入的 ViewModel 同一系统时区，假设进程内时区稳定）。
  - `StatisticsViewModel` 不再含 `range` / `previousRange`：`StatsQuery` 只存 `StatsPeriod` + 自订 `LocalDate` 起止；`StatsPeriod` 移到 `domain`，6 项中文标签与顺序留在 `StatisticsScreen`；`StatsRepository.load(..., time)`、`StatsReport.build(..., time)` 消费 `LocalTime`。
  - 日历 / 历史 / 统计 / 节奏 / 详情 / 相册 / 选择器均消费 `LocalTime`：日历用 `monthWindow` / `dayWindow`（删除固定 `DAY_MILLIS`）、历史与相册用 `localDate` / `localMonth`、选择器与统计自订范围用 `dateToPickerMillis` / `pickerMillisToDate`；`RhythmCalculator.compute`、`RecordRepository.rhythm` 接受 `LocalTime`。
  - `HH:mm` 与中文日期格式化留在 UI；新增 `ui/component/RecordTimeFormat.kt`；`RecordClock.kt` 与 `RecordClockTest` 已删除；`StatsReport` / `StatsRepository` / `RhythmCalculator` / `RecordRepository` 不再直接持有 `ZoneId`。
  - 行为口径：6 种期间与 UI 文案不变；自订比较上一区间改为相同本地日数（非 DST 与旧实现一致，跨 DST 修正旧等长毫秒导致的非零点起点）；日 / 月 / 自订边界本地化。
- **记录编辑器 module 已落地**（[ADR-0005](docs/adr/0005-record-editor-module.md)）：
  - `domain/RecordEditor.kt`：`FormField` 14 字段目录（枚举顺序 = 表单 / 详情顺序；`key` / `settingKey` = `form.field.<key>.visible`，前缀 `FormField.SETTING_PREFIX`）；`RecordForm` 表单草稿（含不落库的 `iconManual` 标记）；`RecordDraft` 写入 / 读取形状（从 `data/repo` 移入 domain）；`PartnerOption` / `DictionaryOption` / `EditorLink`；`RecordEditor` 纯规则：`defaultVisibility` / `visibilityFromSettings`（仅显式 `"false"` 隐藏）/ `visibleFields` / `setVisible`（≥2：显示永远允许，隐藏后不足 2 个拒绝）、`photoRoom`（每条记录最多 3 张）、`toForm` / `toDraft`（0 星与空备注归一化为 null）、`previewIcon` / `deriveAutoIcon` / `autoIcon` / `withIcon` / `withSatisfaction` / `withSexType`、`mergePartnerOptions` / `mergeDictionaryOptions`、`visiblePartnerOptions` / `visibleDictionaryOptions`。
  - `ui/record/RecordFieldUi.kt`：`FormField.labelRes` / `FormField.icon` / `FormField.title()` 唯一映射（按枚举穷举）；表单卡片、简化输入弹层、详情页共用。简化输入里的「记录图示」统一为「记录图标」；其余字段顺序 / 标签 / 简化输入说明文案不变。
  - `AddRecordScreen` 按 `RecordEditor.visibleFields` 顺序渲染字段（`when` 穷举输入控件），`RecordDetailScreen` 按 `FormField.entries` 顺序渲染（跳过 ICON）；`AddRecordViewModel` 退为 adapter（选项映射为 `PartnerOption` / `DictionaryOption`，操作委托 module）；`SettingsRepository` 委托可见性映射，且 `setFieldVisible` 在互斥区内按最新值再套用 `setVisible`（连续快速隐藏也不会落库为 <2，返回是否真正写入）；`SettingsBackup` 使用 `FormField.SETTING_PREFIX`；`RecordRepository` 使用 domain `RecordDraft`，`loadDraft.notes` 保留原始可空值（`toForm` 还原 `""`）。
  - 无 schema / 备份格式变化；字段顺序、14 个开关、≥2 规则、图标规则、幽灵项与已删 / 已归档选项展示、保存 / 加载语义保持。JVM 新增 `RecordEditorTest` 24 项（目录 / 可见性 / 表单 ↔ 草稿 / 图标 / 幽灵项 / 选项可见性 / 照片上限）；仪器 `SettingsRepositoryTest` 补「隐藏到 2 项后被拒」与「并发隐藏不会低于 2 项」。
- **备份媒体清单 module 已落地**（[ADR-0006](docs/adr/0006-backup-media-manifest.md)；用户确认按推荐默认口径全部实施）：
  - `domain/MediaManifest.kt`：`PhotoMediaRow`、`MediaPaths`（`innerUnder` / `photoInner` / `avatarInner` / `innerOrNull`：`images/`、`avatars/` 内、无空段 / `.` / `..`，并拒绝反斜杠 / `%` / `:` `?` `#` / 控制字符）、`MediaManifest(live, local, uploaded)` + `missing` / `pendingUpload` / `allUploaded`、`buildMediaManifest`、`SweepPlan`、`sweepCandidates`（非法远端路径不进删除候选）。
  - `data/media/MediaLedger.kt`：`MediaRowSource` / `RoomMediaRowSource`、`MediaFileStore` / `FilesDirMediaFileStore`、`SnapshotMediaReader`、`PendingMedia` / `MissingMedia`；`MediaLedger` 拥有 `manifest` / `liveCount` / `missingCount` / `localIndex` / `pendingUploads` / `missingTargets` / `liveLocalFiles`、`recordUploaded`、`sweepPlan`（空快照拒绝；任一 reader 失败抛异常；先读完全部引用再给删除计划；所有快照合法可读但确实不引用照片时引用并集为空、远端全部视为孤儿）。`di/MediaModule.kt` 提供共享单例 `BackupStateStore` 与 seam。
  - `BackupManager` 退为 adapter：上传只传 `pendingUploads`、`UpToDate` 门要求 `pendingUpload` 为空（索引丢失 / 大小不一致会补传，正常无变化只做状态目录探测、不 PUT / 不下载）；对账 / 缺失计数 / 本地索引 / 补图 / 清理全部消费 ledger；补图结束时只把本次成功写入的文件 `recordUploaded`（无缺图时不动索引，避免把「本机已有但未上传」的照片误标成已上传）；恢复后用 `localIndex` 重建索引；清理读者 = 下载 / 解密 / `BackupArchive.inspect` / 只读 SQLite 读在册 `rel_path`；`RestoreOutcome.photos` 用 `liveCount()`；`SnapshotBuilder` 的 `photos` = `liveCount()`、导出只传 `liveLocalFiles()`；`BackupArchive.pack` 改显式 `photoFiles`；`BackupStateStore.save` 在 Android / Linux 上原子改名替换。
  - 手动导出只带在册且本地存在的照片 + 头像（孤儿 / 已删残留 / 非法路径不进包；旧导出包仍可恢复）；`manifest.photos` = 校验通过的在册行数、`mediaFiles` 语义写明；头像不纳入清单；备份格式仍 `BACKUP_SCHEMA_VERSION = 3`、DB v8、远端布局与 `state.properties` 不变（v8 备份仍可恢复，v7 及更早仍 `TooOld`）。
  - 时间口径：`BackupManager` / `SnapshotBuilder` / `PhotoRepository` / `ExportManager` / `SyncWorker` / `SyncScheduler` 注入 `LocalTime`；`BackupRetention.toDelete` 的 `today` 改为必填；照片月份目录用同一 `now`（`images/yyyy-MM`）；文件名 / 时间戳格式不变；`PhotoRepository` 注释与 ARCHITECTURE 的 `yyyy-MM` 对齐。
  - 测试：JVM 新增 `MediaManifestTest`（路径守卫 / 在册 / 本地 / 缺失 / 待上传 / 清理候选与非法远端路径）、`MediaLedgerTest`（清单组装 / 上传索引 / 持久化 / `localIndex` / 旧快照保护 / reader 失败中止 / 空快照拒绝 / 空引用全部视为孤儿）、`BackupArchiveTest` 显式照片条目；仪器 `BackupFlowTest` 补索引丢失补传 / 有照片无变化仍 UpToDate / 清理 fail-closed（损坏快照 / 无快照 / 加密缺口令）/ 旧快照保护 / 部分补图失败重试 / 加密媒体补图 / 补图不把未备份照片标成已上传 / 导出范围与离线恢复 / 恢复照片数口径 / 固定时钟命名 / 非法路径忽略，`PhotoRepositoryTest` 补固定时钟月份与软删时间。
- **已验证**（2026-12-15）：JVM **228/228**（24 suites）、仪器 **142/142**（Pixel_10_Pro 模拟器 Android 17 / x86_64，`-PwithX86`）、`assembleDebug`、`assembleRelease`、`lintDebug`（0 errors / 39 warnings）；模拟器 UI 冒烟 + 真机 24129PN74C（Android 17）v2.0.0 清数据后验证 / 生物识别成功路径 / 真实 WebDAV 端到端通过（详情见 `CHANGELOG.md` 2.0.0 验证节与 §6）。
- 全部 5 个架构候选（历史真相 / 和谁选择 / 本地时间 / 记录编辑器 / 备份媒体）已落地并随 **v2.0.0 发布**：https://github.com/apiu0809/IntimateTracker/releases/tag/v2.0.0（tag `v2.0.0` → `cfc024f`）。

## 2. 不要破坏的不变量

1. **label 即真相**：关联行 `label` 是唯一展示名；写入记录 / 改名必须经 `HistoryTruth` 或 repository，读取不查父行当前名。绕过 module 直接改父行不会改写历史展示名。
2. 写既有行只用 `@Upsert` / `@Update`，**禁止 `INSERT OR REPLACE`**（会触发 `record` 级联，丢照片/关联）。
3. 关联表只对 `record` 级联，保留 `label`；伴侣 / 字典项被彻底删除不删关联、不写墓碑；字典彻底删除只释放名称。
4. **一个人** = 没有任何 partner 关联；不存 `record.is_solo`，列表 / 日历 / 统计统一从关联推导，不再按类型名判断。
5. **schema v8 是全新基线**：不再保留旧表 / 墓碑 / 兼容列；v8 之前不迁移；v8 发版后任何 schema 改动从 v8 起建立迁移链（`docs/DB_MIGRATION.md`）。v8 预发布期候选 02 删除了 `is_solo` 并重生成 `8.json`；此前生成的含 `is_solo` 的 v8 库不兼容。
6. **字典名称同类唯一**：在用 + 已删除都占名；`dictionaryNameKey = trim + lowercase(Locale.ROOT)`；DB 唯一索引 + 仓库事务查重；彻底删除物理删行才释放。
7. **默认项只由首次建库写入**：`DefaultDictionaryCallback` / `DefaultDictionarySeeder`；启动、重启、恢复、清空后都不 seed；恢复不补默认项。测试 / 临时库需要默认项时显式加回调。
8. **历史展示与统计**：字典项只显示 label（无「（已删除）」）；伴侣保留「（已删除）」，筛选另加「（已归档）」；统计按归一化名字合并、同一记录只计一次；分母不因删除缩水；伴侣人数 / 排行计入作用域内仍存在 `partner` 行的伴侣（含已删 / 已归档），彻底删除不计入；已删排行名带「（已删除）」，已归档不带。
9. **备份**：单设备、单向、整包替换；只接受当前 DB v8 基线备份；旧备份返回 `TooOld`；`DELETE_ORDER / INSERT_ORDER` 覆盖除 `settings` 外的 6 张表；恢复不 seed、不删本地媒体；备份格式仍 `BACKUP_SCHEMA_VERSION = 3`、远端布局与 `state.properties` 不变；手动导出只带在册且本地存在的照片 + 头像；头像不纳入媒体清单。
10. **Room 两个坑**：清空不要用 `RoomDatabase.clearAllTables()`，走 `ExportManager.clearAll()` 自删表；`DatabaseModule` 的 `setInMemoryTrackingMode(false)` 不要删。
11. 颜色只来自 `SeedScheme` / 主题角色；筛选槽位色只来自 `PartnerColors` 的 5 色板；仅简体中文。
12. **和谁选择**：日历 / 历史 / 统计共用 `WhoSelection`（一个人 + 可筛选伴侣；5 色槽位、最多 5 项；无选择 = 全部；多选 = OR）；彻底删除的伴侣由 ViewModel 用 `retainAvailable` 裁剪；`matchesWho` 是唯一匹配口径。
13. **本地时间**：epoch ↔ 本地日期、日 / 月 / 自订范围、统计期间 / 上一区间与 DatePicker UTC 桥接只由 `LocalTime` module 定义；日终按本地次日 00:00 - 1ms（跨 DST 正确）；自订上一区间按相同本地日数；各展示面不直接读 `LocalDate.now()` / `ZoneId.systemDefault()` 做记录时间换算，格式化留在 UI。
14. **记录编辑器**：14 字段目录 / 顺序 / 设置键只由 `domain/RecordEditor.kt` 的 `FormField` 定义；中文标签与卡片图标只在 `ui/record/RecordFieldUi.kt` 定义一次（表单 / 简化输入 / 详情共用）；草稿状态、可见性（≥2）、幽灵项合并、图标推导、照片上限、`RecordForm` ↔ `RecordDraft` 转换只由 `RecordEditor` 定义；页面与 ViewModel 只做 adapter，不再手写字段清单或标签。
15. **媒体清单**：照片在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被快照引用只由 `MediaManifest` + `MediaLedger` 定义；上传 / 对账 / 补图 / 清理 / 导出 / 快照计数不再各自过滤 `photoDao` 或自拼路径规则；清理引用 = 当前在册 ∪ 全部快照在册且 fail-closed（任一快照不可读 / 无快照 / 加密缺口令即中止；引用并集为空 = 远端全部视为孤儿）；补图只把本次成功写回的文件记入索引、无缺图不动索引；恢复用 `localIndex` 重建索引；非法 DB 路径与非法远端候选一律忽略；写状态文件只在 `BackupManager` 互斥区内。
16. **相册查看器 / 四档网格**：缩放 / 双击 / 平移 / 翻页阈值数学只在 `domain/PhotoZoom.kt`；四档进度 ↔ 列数 / 间距 / 分组、分组标题与分组 key 只在 `domain/AlbumTimeline.kt`；查看器是 AppNav 同窗口浮层（**不要改回 Dialog**，系统栏显隐 / hero / 返回依赖同窗口）；照片视口两种状态**固定整屏 `Fit`**（不要再按 UI inset 给照片留白 / re-fit，否则切换会抖动且与沉浸态不贴边）；常规态顶栏与日期是悬浮渐变蒙层（hero 层在 UI 层下面）；底部日期统一用**记录日期**；相册档位只存 `HistoryViewModel.albumZoomLevel`（本次运行内保持）；`PhotoViewerRequest.onPageSettled / onDismissed` 负责相册当前缩略图定位与清理。

## 3. 代码地图（改哪里）

| 需求 | 入口 |
|---|---|
| 历史真相 / label 规则 | `domain/HistoryTruth.kt`、`data/history/HistoryTruth.kt` |
| 和谁选择纯规则 / 槽位 / 上限 / 裁剪 | `domain/WhoSelection.kt`、`domain/WhoFilter.kt` |
| 共享筛选 UI（三页共用） | `ui/component/WhoFilterSection.kt`、`ui/theme/PartnerColors.kt` |
| 日历筛选 / 环色 | `ui/calendar/CalendarViewModel.kt`、`CalendarScreen.kt`、`RingColor.kt` |
| 历史筛选（日期 + 和谁） | `ui/history/HistoryViewModel.kt`、`HistoryScreen.kt` |
| 统计筛选 / 期间 / 数据流 | `ui/stats/StatisticsViewModel.kt`、`StatisticsScreen.kt` |
| 统计报告（纯计算） | `data/repo/StatsReport.kt` |
| 统计范围加载 | `data/db/StatsDao.kt`、`data/repo/StatsRepository.kt` |
| 本地时间 / 期间窗口 / 时钟 seam | `domain/LocalTime.kt`、`di/TimeModule.kt` |
| 记录时刻 UI 格式化 | `ui/component/RecordTimeFormat.kt` |
| 相册查看器（主题常规态 / 纯黑沉浸 / 缩放 / hero / 加载失败） | `ui/component/PhotoViewer.kt`、`domain/PhotoZoom.kt`、`ui/theme/Theme.kt`（`LocalAppDarkTheme`） |
| 相册四档网格（捏合 / 分组标题 / 锚点 / 档位） | `ui/history/AlbumGrid.kt`、`domain/AlbumTimeline.kt`、`ui/history/HistoryViewModel.kt` |
| 查看器浮层宿主 / 两入口 | `ui/navigation/AppNav.kt`、`ui/history/HistoryScreen.kt`、`ui/record/RecordDetailScreen.kt` |
| 记录字段目录 / 草稿 / 可见性 / 图标 / 幽灵项 / 表单 ↔ 草稿 | `domain/RecordEditor.kt`、`ui/record/RecordFieldUi.kt` |
| 记录表单 / 详情渲染 | `ui/record/AddRecordScreen.kt`、`RecordDetailScreen.kt`、`AddRecordViewModel.kt` |
| 记录保存 / 读取 / 详情 | `data/repo/RecordRepository.kt`、`ui/record/RecordDetailViewModel.kt` |
| 列表 / 日历展示名 + solo 推导 | `data/db/Daos.kt` 的 `RecordDao` 查询与 `RecordListRow` / `CalendarEntry` |
| 字典 / 伴侣改名同步 | `DictionaryRepository.kt`、`PartnerRepository.kt`（调 `HistoryTruth.sync*`；`observeFilterable` 是筛选选项唯一来源） |
| 数据库 | `data/db/{Entities,Daos,AppDatabase,Seed,StatsDao}.kt`、`app/schemas/.../8.json` |
| 媒体清单（在册 / 本地 / 已上传 / 缺失 / 待上传 / 引用 / 清理计划） | `domain/MediaManifest.kt`、`data/media/MediaLedger.kt`、`di/MediaModule.kt` |
| 备份 / 恢复（adapter） | `data/sync/BackupManager.kt`、`BackupModels.kt`、`BackupArchive.kt`、`SnapshotBuilder.kt`、`BackupStateStore.kt` |
| 自动备份 / 补图 | `data/sync/SyncScheduler.kt`、`SyncWorker.kt`、`MediaFillWorker.kt` |
| 照片导入 / 删除（月份目录 / 时间） | `data/repo/PhotoRepository.kt`（`LocalTime`） |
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

# 仪器测试：模拟器为 x86_64，必须带 -PwithX86；ANDROID_SERIAL 指向模拟器
$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat connectedDebugAndroidTest -PwithX86 --console=plain
```

- 本次结果（2026-12-18，v2.1.1 查看器修复）：JVM **304/304**（26 suites）、仪器 **142/142**（`connectedDebugAndroidTest -PwithX86`，Pixel_10_Pro Android 17 x86_64）、`assembleDebug`、`assembleRelease -PwithX86`（R8）、`lintDebug`（0 errors / 39 warnings，与基线一致）；x86_64 release 已装模拟器冒烟（冷启动、历史 → 相册空态、版本 2.1.1、内嵌更新日志 2.1.1）。切换抖动专项：9:16 图常规态 / 沉浸态照片区域 y=421–2511 逐像素一致，20fps 录屏切换中部帧差 0.00；v2.1.0 四档 / 手势验收见上。
- 模拟器如果装过 release 签名包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`：先 `adb -s emulator-5554 uninstall com.mysecret.intimatetracker`；**不要卸载真机 24129PN74C 上的 release 包**（会清数据）。
- 后续重新引入 schema 迁移时：必须补 `MigrationTest`、导出新 schema，并跑旧基线覆盖安装验证。

## 5. 当前风险 / 注意

| 类别 | 说明 |
|---|---|
| 全新基线 | DB v8 不迁移旧库，旧备份不恢复；旧安装必须清数据 / 重装。发版说明必须提示这一点。 |
| v8 基线历史变更 | v2.0.0 首次发布 v8；开发期内 `record.is_solo` 已删除并重生成 `8.json`；任何此前生成的含 `is_solo` 的 v8 库不兼容，需清除应用数据或重装。v8 发版后 schema 变化必须走 v9 迁移。 |
| 写入绕过 | 直接改父行（DAO / SQL）不会同步 label，历史展示保持旧 label；所有写入 / 改名必须走 repository / `HistoryTruth`。新增写入口时补测试。 |
| 统计口径变化 | 已删 / 已归档伴侣现在计入伴侣人数与排行（无筛选时也计入）；彻底删除不计入；多选只筛选记录，命中记录里关联的仍存在伴侣都计入。改统计 UI / 测试前先读 `ARCHITECTURE.md` §5。 |
| 本地时间 / DST | 记录时间一律走 `LocalTime`（日终 = 次日本地 00:00 - 1ms，不假设 24 小时）；自订比较上一区间按相同本地日数；不要再直接 `LocalDate.now()` / `ZoneId.systemDefault()` / 固定 `86_400_000` 做记录时间窗或 DatePicker 桥接。 |
| 记录编辑器 | 字段顺序 / 标签 / 图标走 `FormField` + `RecordFieldUi`（穷举 `when`），不要再在页面里手写字段清单或标签；表单规则走 `RecordEditor`；`SettingsRepository.setFieldVisible` 在互斥区内校验 ≥2；`RecordDraft` 在 `domain`（不再有 `data.repo.RecordDraft`）；`loadDraft.notes` 保留可空原值、`toForm` 还原 `""`。 |
| 备份媒体 | 照片在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 引用只走 `MediaManifest` + `MediaLedger`，不要再在 `BackupManager` / `SnapshotBuilder` 里直接 `photoDao` 过滤或自拼路径规则；`SnapshotMediaReader` 读不出必须抛异常（清理 fail-closed）；补图只对成功写入的文件 `recordUploaded`，不要整体 adopt 本机文件（否则未上传照片会被误标为已上传）；恢复用 `localIndex`；手动导出只传 `liveLocalFiles()`；`BackupArchive.pack` 只打包显式 `photoFiles`；`state.media` 写操作只在 `BackupManager` 互斥区内；头像不纳入清单。 |
| 备份 / 媒体时间 | 历史日戳 / 恢复前快照名 / 上次时间 / 保留「今天」/ 照片月份目录 / 导出文件名 / 同步节流走注入的 `LocalTime`，不要再新增 `SimpleDateFormat` / `YearMonth.now()` / `LocalDate.now()` / `System.currentTimeMillis()`；格式保持 `yyyyMMdd` / `yyyyMMdd-HHmmss` / `yyyyMMdd-HHmm` / `yyyy-MM`。 |
| 备份版本 | 恢复只接受 `user_version == 8`；旧备份 `TooOld`，更新备份 `TooNew`。v8 之后恢复迁移能力前不要放宽。 |
| 无迁移测试 | 当前没有 `MigrationTest`；未来第一次 v8→v9 改动前先恢复迁移链与测试。 |
| 模拟器 | 需 `-PwithX86`；release/debug 签名冲突见上。运行仪器测试前确认 `ANDROID_SERIAL=emulator-5554`。 |
| 真机 | release 签名包存在时 debug 测试包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；不要为跑测试卸载真机应用。 |
| 生物识别 | 成功路径无 instrumentation 覆盖；v2.0.0 已在真机 24129PN74C 指纹手测通过，后续版本仍需真机手测。 |
| 发版 | v2.1.1 已发布（tag `v2.1.1`、Release 与 APK 资产已上传）；下次发版重复「改版本号 → CHANGELOG → 验证 → commit/tag/push → publish」流程。 |
| 相册查看器 / 网格 | 查看器是 AppNav 同窗口浮层（不是 Dialog）：系统栏 / hero / 返回依赖它；照片视口两种状态固定整屏 `Fit`、不要按 UI inset 重排；常规态顶栏 / 日期的渐变蒙层是悬浮层，hero 在 UI 层下；缩放数学走 `PhotoZoom`、四档与标题走 `AlbumTimeline`；档位存 `HistoryViewModel`（本次运行内保持，重启回默认 4 列）；首次进入沉浸会弹一次 Android 标准全屏提示「知道了」（系统行为）。 |

## 6. 待办 / 后续

- [x] DB v8 全新基线：删除迁移链 / 旧 schema / `MigrationTest` / 旧备份迁移恢复；恢复只校验当前版本。
- [x] 历史真相 module：label 即真相、写入 / 改名同步、读取标记、统计直读 label、幽灵项与详情 adapter。
- [x] 和谁选择 / 统计报告：`WhoSelection` 统一三页筛选与裁剪；删除 `record.is_solo` 并重生成 v8 schema；`StatsDao` 3 条范围查询 + 纯 `StatsReport`；共享 `WhoFilterSection`；已删 / 已归档计入伴侣人数与排行。
- [x] 本地时间 module / 时钟 seam：`LocalTime` 统一 epoch ↔ 本地日期、日/月/自订范围、6 种期间与上一区间、DatePicker UTC 桥接；`StatisticsViewModel` 不再私藏时间窗；`RecordClock` 删除；各展示面与格式化迁移；`LocalTimeTest` / `RecordTimeFormatTest`；ADR-0004 + 文档同步。
- [x] 记录编辑器 module：`RecordEditor` 拥有字段目录 / `RecordForm` / `RecordDraft` / 可见性 ≥2 / 幽灵项合并 / 图标推导 / 双向转换；`RecordFieldUi` 收拢标签与图标；表单 / 简化输入 / 详情按目录渲染；`RecordEditorTest`；ADR-0005 + 文档同步。
- [x] 备份媒体清单 module：`MediaManifest` + `MediaLedger` 统一在册 / 本地 / 已上传 / 缺失 / 待上传 / 引用；`BackupManager` / `SnapshotBuilder` / `ExportManager` 退为 adapter；导出只含在册且本地存在照片；清理 fail-closed；备份 / 媒体时间接入 `LocalTime`；`MediaManifestTest` / `MediaLedgerTest` / `BackupFlowTest` 新用例 / `PhotoRepositoryTest`；ADR-0006 + 文档同步。
- [x] 全量验证（05 完成时）：JVM 228/228、仪器 142/142、`assembleDebug`、`lintDebug`；文档同步 ADR-0006 / ARCHITECTURE / GLOSSARY / README / HISTORY / 备份重构-实现说明。
- [x] 全部 5 个架构候选（01–05）已完成。
- [x] v2.0.0 发布准备：`versionCode 72` / `versionName 2.0.0`、`CHANGELOG.md` 2.0.0 节、`assembleRelease` 签名包、真机 24129PN74C 清数据后验证（DB v8 / 默认项 / 记录 / 统计 / 导出）、生物识别成功路径真机手测、真实 WebDAV 端到端（备份 / UpToDate / 恢复 / 补图 / 清理）、文档与历史状态同步。
- [x] 发版前检查（v2.0.0）：版本号、`CHANGELOG.md`、`docs/HISTORY.md` 架构转折、真机清数据后验证、生物识别成功路径、真实 WebDAV 端到端均已确认。
- [x] 发布产物：`releases/IntimateTracker-v2.0.0-arm64-v8a.apk`（3,753,017 B；SHA-256 `19E72F98ED3A92FA02348EECC077203C9C2CCE2504C2FDC756B56D81CC5156EC`；签名证书 SHA-256 `385b127e...`，与 v1.x 同证书）；最终 APK 已装真机验证冷启动、版本 2.0.0 与 About → 更新日志 2.0.0；真机保持全新安装状态。
- [x] 发布 v2.0.0：commit `cfc024f`、tag `v2.0.0`（`cb21447`）、`git push` 与 GitHub Release 已完成：https://github.com/apiu0809/IntimateTracker/releases/tag/v2.0.0（资产 `IntimateTracker-v2.0.0-arm64-v8a.apk`，3,753,017 B，SHA-256 `19E72F98...`）。
- [x] 生物识别成功路径真机验证（v2.0.0，24129PN74C，指纹触摸后成功解锁进入主界面）。
- [x] 相册优化（2026-12-18，v2.1.0）：同窗口全屏查看器（主题常规态 / 纯黑真沉浸 / 双击 2× / 双指 1–6× / 放大平移 + 边缘续拉 / 加载占位与重试 / hero 两入口）+ 四档双指网格（日 4 默认 / 日 5 / 月 8 / 年 16，分组标题吸顶、锚点、本次运行内档位保持、按压 / 占位淡入 / animateItem）；模型单测 +76；模拟器录屏验收（见 §1）；`CHANGELOG.md` 2.1.0、README / ARCHITECTURE / TASK_STATE 已同步。
- [x] 发布产物：`releases/IntimateTracker-v2.1.0-arm64-v8a.apk`（3,804,893 B；SHA-256 `95fdc38f677afe1494f15f817fd7bfa2e9c0e7f3d7d925f93332e048be9a0fb0`；签名证书 SHA-256 `385b127e...`，与 v1.x / v2.0.0 同证书）；x86_64 release 已装模拟器冒烟（冷启动 / 历史→相册空态 / 版本 2.1.0 / 更新日志 2.1.0）。
- [x] 发布 v2.1.0：commit `6aafdeb`、tag `v2.1.0`（`94821ea`）、`git push` 与 GitHub Release 已完成：https://github.com/apiu0809/IntimateTracker/releases/tag/v2.1.0（资产 `IntimateTracker-v2.1.0-arm64-v8a.apk`，3,804,893 B，SHA-256 `95fdc38f...`；GitHub digest 与本地一致）。
- [x] 查看器切换抖动修复（2026-12-18，v2.1.1）：照片常规 / 沉浸共用整屏 `Fit` 视口（切换不 re-fit）；常规态顶栏 / 日期改悬浮渐变蒙层，hero 移到 UI 层下；双击命中区随沉浸态；9:16 测试图逐像素对齐 + 20fps 录屏中部帧差 0；CHANGELOG / README / ARCHITECTURE / TASK_STATE 同步。
- [x] 发布产物（v2.1.1）：`releases/IntimateTracker-v2.1.1-arm64-v8a.apk`（3,805,437 B；SHA-256 `67042740315d4366a3857e4d6c6a8bb6f1abc15345d23a6f365068ac07611a8c`；签名证书 SHA-256 `385b127e...`，与 v1.x / v2.0.0 / v2.1.0 同证书）；x86_64 release 已装模拟器冒烟（冷启动、历史 → 相册空态、版本 2.1.1、内嵌更新日志 2.1.0 / 2.1.1）。
- [x] 发布 v2.1.1：commit `654f2a2`、tag `v2.1.1`（`a7f9307`）、`git push` 与 GitHub Release 已完成：https://github.com/apiu0809/IntimateTracker/releases/tag/v2.1.1（资产 `IntimateTracker-v2.1.1-arm64-v8a.apk`，3,805,437 B，SHA-256 `67042740...`；GitHub digest 与本地一致）。

## 7. 文档维护

- 历史真相 / label / 和谁选择 / 统计口径 / 记录编辑器 / 备份媒体 / 相册查看器与四档网格：`ARCHITECTURE.md`（§4.4）、`README.md`、`GLOSSARY.md`、`TASK_STATE.md`、`docs/备份重构-实现说明.md`。
- 不可逆决策：`docs/adr/`；新增 / 推翻 ADR 必须显式记录（0003 和谁选择 / 统计报告；0004 本地时间 / 时钟 seam；0005 记录编辑器 module；0006 备份媒体清单 module 与时间口径）。
- 数据库基线 / 后续迁移：`docs/DB_MIGRATION.md` + 导出 schema。
- 每个发布版本：`CHANGELOG.md`；重大版本 / 架构转折：`docs/HISTORY.md`。
