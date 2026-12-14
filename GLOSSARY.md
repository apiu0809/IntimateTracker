# GLOSSARY — 领域词汇与 module 边界

> 本文件给历史真相、筛选、时间、记录表单、备份媒体等概念一个稳定的名字。
> 架构评审与后续重构以这里的词为准；新增 module 或改变语义时同步更新。

## 记录与关联

- **记录（record）**：一次发生的事实。可软删；彻底删除记录会级联清掉它的照片与关联。
- **关联行（link row）**：`record_partner_cross_ref` / `record_dictionary_ref` 中的一行，把记录连到伴侣或字典项。只对 `record` 挂外键。
- **规范 label（canonical label）**：关联行上的 `label`，是这条历史关联的展示名。写入 / 改名时由历史真相 module 维护，读取时直接使用。
- **幽灵项（ghost option）**：父行已被彻底删除、但当前记录仍关联着的选项；编辑表单保留它，展示名取关联 label。由记录编辑器 module 的 `mergePartnerOptions` / `mergeDictionaryOptions` 用 `EditorLink` 补出，并标 `deleted = true` / `ghost = true`。
- **历史真相（history truth）**：删除父行不删除历史关联；字典项只显示名字，伴侣保留「（已删除）」标记；统计按归一化名称合并同名项。
- **一个人（solo）**：记录没有任何伴侣关联；与类型名无关。由关联推导，不再存 `record.is_solo`。
- **和谁（who）**：日历 / 历史 / 统计里按「一个人 + 伴侣」筛选的口径；无选择 = 全部，多选 = OR，一个人可与伴侣同选。
- **可筛选伴侣（filterable partner）**：筛选面板的选项来源（`PartnerRepository.observeFilterable()`），含已删 / 已归档；彻底删除的伴侣不在选项里。
- **本地日期 / 本地时刻**：记录的时刻本质是「本地日期 + 时 + 分」；由 `LocalTime` 按设备时区换算，不经过 UTC 零点。日终 = 次日 00:00 - 1ms，跨 DST 的 23 / 25 小时日子也正确。
- **统计时间窗（stats window）**：`LocalTime.statsWindow` 计算的当前区间 + 上一对比区间。6 种期间：最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间；自订比较的上一区间是紧邻其前、相同本地日数的区间。
- **在册照片（live media）**：`photo.deleted_at IS NULL`、路径通过 `MediaPaths` 守卫（在 `images/` 内、无空段 / `.` / `..`）、按 inner 去重的照片；只含照片，不含头像。
- **本地可用（local media）**：在册且 `filesDir/images/<inner>` 存在且非空的照片（空文件视为缺失）。
- **已上传索引（uploaded index）**：`filesDir/backup/state.properties` 里的 `media.<inner>=<size>`；照片不可变，大小与本地一致即视为已上传。
- **缺失（missing）/ 待上传（pendingUpload）**：缺失 = 在册 − 本地可用（补图目标）；待上传 = 在册 ∩ 本地可用且索引缺失或大小不一致（下次备份要传的照片）。
- **被引用（referenced）**：当前在册 ∪ 所有快照在册（`current.zip` + 保留的历史 `backup-*.zip`）；云端清理只删远端 `media/` 中不被引用的合法 inner，任一快照读不出 / 无快照 / 加密缺口令就中止；所有快照都可读但确实不引用照片时，引用并集为空、远端全部视为孤儿。

## 模块（module）与接缝（seam）

- **历史真相 module**：`domain/HistoryTruth.kt`（纯规则与类型）+ `data/history/HistoryTruth.kt`（写入、改名同步、读取解析）。写侧维护规范 label，读侧只负责伴侣标记与归一化 key；调用方不传名字、不拼后缀。
- **和谁选择 module**：`domain/WhoSelection.kt`（已选槽位、一个人标记、5 项上限、匹配、失效裁剪）+ 共享 `ui/component/WhoFilterSection.kt`。日历 / 历史 / 统计是它的 adapter：日期范围输入、环色仍留在各自展示面；选项来源统一为 `PartnerRepository.observeFilterable()`。
- **统计报告 module**：`data/repo/StatsReport.kt`（纯函数：who 过滤 + 全部指标）+ `data/db/StatsDao.kt`（3 条范围加载查询）+ `data/repo/StatsRepository.kt`（加载与组装）。统计不再用 SQL 聚合，也不再有 `StatsTarget` / `is_solo`。
- **本地时间 module**：`domain/LocalTime.kt`（epoch ↔ 本地日期 / 月份 / 时分、`atLocal`、日 / 月 / 自订范围、6 种统计期间与上一区间、Material3 DatePicker UTC 桥接）+ `di/TimeModule.kt`（生产 `LocalTime.system()`）。时钟藏在 `java.time.Clock` seam 之后（系统时钟 / 测试固定时钟）；统计、节奏、日历、历史、详情、相册、选择器都是 adapter；`HH:mm` 与中文日期格式化留在 UI（`ui/component/RecordTimeFormat.kt` 等），`RecordClock` 已删除。
- **记录编辑器 module**：`domain/RecordEditor.kt`（14 字段目录 `FormField`、表单草稿 `RecordForm`、写入形状 `RecordDraft`、编辑选项 `PartnerOption` / `DictionaryOption` 与幽灵项合并、可见性 ≥2、图标推导、照片上限、`RecordForm` ↔ `RecordDraft` 转换）+ `ui/record/RecordFieldUi.kt`（字段标签与卡片图标唯一映射）。表单页、详情页、简化输入、设置可见性是 adapter；`AddRecordViewModel` 只做数据流与副作用；`SettingsRepository.setFieldVisible` 在互斥区内校验 ≥2 后落库。
- **备份媒体清单 module**：`domain/MediaManifest.kt`（`MediaPaths`、`MediaManifest`、`SweepPlan`、`buildMediaManifest`、`sweepCandidates`）+ `data/media/MediaLedger.kt`（Room 行 / 本地文件 / `BackupStateStore` / 快照 reader seam + 清单组装与索引更新）+ `di/MediaModule.kt`。`BackupManager` 的上传 / 对账 / 补图 / 清理、`SnapshotBuilder` 的计数与导出、`ExportManager` 都是 adapter；module 不碰 WebDAV、不删本地文件；写状态只在 `BackupManager` 互斥区内。
- **数据接缝（data seam）**：Room / DAO 是历史真相 module 的实现；列表、日历、详情、统计、编辑表单、筛选标签是它的 adapter。

## 不变量

1. 关联行的 `label` 是历史展示名的唯一真相；读取不再回查父行当前名。
2. 写入记录、保存字典 / 伴侣改名时，必须经过历史真相 module 同步 label；绕过它改名不会自动改写历史展示名。
3. 字典项在记录 / 日历 / 详情 / 统计里只显示名字，不加「（已删除）」；伴侣仍保留「（已删除）」标记；筛选面板另加「（已归档）」。
4. 统计按 `dictionaryNameKey` 归一化名称合并，同一记录只计一次；分母口径不变；伴侣人数 / 排行计入作用域内仍有 `partner` 行的伴侣（含已删 / 已归档），彻底删除的不计入（已删排行名带「（已删除）」，已归档不带）。
5. 数据库从 v8 起为全新安装基线；旧库不迁移，旧备份不恢复。
6. 一个人 = 没有任何伴侣关联；日历 / 历史 / 统计的「和谁」共用 `WhoSelection` 与 `matchesWho`，选项统一为「一个人 + 可筛选伴侣」。
7. 记录时间的 epoch ↔ 本地日期、日 / 月 / 自订范围、统计期间 / 上一区间与 DatePicker UTC 桥接只由 `LocalTime` module 定义；各展示面不再直接读 `LocalDate.now()` / `ZoneId.systemDefault()` 做记录时间换算，格式化留在 UI。
8. 记录字段目录、顺序、标签与图标、表单草稿、可见性（至少保留 2 项；`SettingsRepository.setFieldVisible` 互斥区内再校验）、幽灵项合并、图标推导、照片上限与表单 ↔ 草稿转换只由记录编辑器 module 与 `RecordFieldUi` 定义；表单 / 简化输入 / 详情不再各自手写字段清单或标签。
9. 照片的在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被快照引用只由媒体清单 module 定义；清理必须按「当前在册 ∪ 全部快照在册」且 fail-closed；补图只把本次成功写回的文件记入索引（无缺图不动索引）、恢复用 `localIndex` 重建索引；恢复不删本地媒体、不 seed；手动导出只带 `live ∩ local` 的照片 + 头像；备份格式（format 3 / DB v8）与远端布局不变；头像不纳入清单。
10. 备份 / 媒体的时间口径（`lastBackupAt`、历史日戳、恢复前快照名、保留「今天」、照片月份目录、导出文件名、同步节流）走 `LocalTime`，格式不变（`yyyyMMdd` / `yyyyMMdd-HHmmss` / `yyyyMMdd-HHmm` / `yyyy-MM`）；展示格式化留在 UI。
