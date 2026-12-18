# 当前实现规格（DB v8 全新基线 · 历史真相 label 即真相 · 统一和谁选择 · 本地时间统一 · 记录编辑器目录 · 备份媒体清单）

> 本文件是**当前版本唯一的开发规格**，替代已退役的 `prd.md` / `prd-v1.1.md`。
> 代码与测试是最终事实来源；本文只记录跨文件才能看出来的结构、口径与不变量。
> 历史版本与决策过程见 [`HISTORY.md`](HISTORY.md) 与 [`../CHANGELOG.md`](../CHANGELOG.md)；关键转折见 [`adr/`](adr/)。

## 1. 范围与产品决策

- Android 单机应用：本地优先，不引入账号体系、云服务、社交/商店/评分模块。
- 数据只存本机；可选的 WebDAV 备份是**单设备、单向备份**，不做多设备合并。
- **全新安装基线**：DB v8 起不保留旧库迁移链，旧版本（DB v7 及更早）与旧备份不再兼容；升级前必须清除应用数据或重装。见 [ADR-0001](adr/0001-fresh-install-baseline.md)。
- 不存、不算、不显示卡路里。
- 仅简体中文：只有 `res/values/strings.xml`，不新增 `values-*`，不做应用内语言切换。
- 历史真相：删除伴侣/字典项不删除历史关联；关联行的 `label` 就是历史展示名（写入 / 改名时由 `HistoryTruth` module 维护）。字典项在记录 / 日历 / 详情 / 统计中只显示名字（不再标「（已删除）」）；伴侣仍保留「（已删除）」标记，筛选面板另标「（已归档）」。**字典/伴侣的「彻底删除」只是物理删行（字典名称随之释放），不再写墓碑。** 见 [ADR-0002](adr/0002-history-truth-label-authority.md)。
- 和谁选择：日历 / 历史 / 统计共用 `WhoSelection` 多选模型（一个人 + 所有可筛选伴侣；5 色槽位、最多 5 项；无选择 = 全部；多选 = OR；一个人可与伴侣同选）；选项含已删 / 已归档伴侣，彻底删除的从选项与已选中剔除。统计的伴侣人数 / 排行计入作用域内仍有 `partner` 行的伴侣（含已删 / 已归档），彻底删除不计入。见 [ADR-0003](adr/0003-unified-who-selection.md)。
- 一个人：记录没有任何伴侣关联；由关联推导，不再存 `record.is_solo`。
- 本地时间：记录时间本质是「本地日期 + 时 + 分」；epoch ↔ 本地日期、日 / 月 / 自订范围、统计期间与上一区间、DatePicker UTC 桥接统一由 `LocalTime` module 拥有；时钟经 `Clock` seam 注入（系统时钟 / 测试固定时钟）。见 [ADR-0004](adr/0004-local-time-module.md)。
- 记录编辑器：14 个字段目录、表单草稿 / 写入形状、`RecordForm` ↔ `RecordDraft` 转换、简化输入可见性（至少保留 2 项）、幽灵项合并与图标推导统一由 `RecordEditor` module 拥有；字段标签与图标只在 UI 映射表定义一次，表单 / 简化输入 / 详情按目录渲染。见 [ADR-0005](adr/0005-record-editor-module.md)。
- 备份媒体：照片的「在册 / 本机可用 / 已上传 / 缺失 / 待上传 / 被快照引用」统一由媒体清单 module（`domain/MediaManifest.kt` + `data/media/MediaLedger.kt`）定义；上传、对账、补图、清理、导出与快照计数都消费它；手动导出只带在册且本机存在的照片；备份格式与 DB 基线不变。见 [ADR-0006](adr/0006-backup-media-manifest.md)。

## 2. 技术栈与模块

| 项 | 版本/说明 |
|---|---|
| AGP / Gradle / Kotlin | 9.2.1 / 9.4.1 / 2.2.10（AGP 9 内建 Kotlin） |
| Compose BOM / material3 | 2026.09.00 / 1.5.0 |
| Room / KSP | 2.8.5 / 2.2.10-2.0.2 |
| Hilt / WorkManager | 2.60.1 / 2.10.0 |
| compileSdk / targetSdk / minSdk | 37 / 36 / 26 |
| JDK | 21（`gradle.properties` 的 `org.gradle.java.home`） |

包结构（单模块 `app`）：

```
com.mysecret.intimatetracker
├── data/db        Entity / DAO / AppDatabase / Seed（默认项与建库回调；当前无迁移链）
├── data/history   HistoryTruth（label 真相 / 写入同步 / 改名同步 / 读取标记）
├── data/media     MediaLedger（媒体清单 owner）+ MediaRowSource / MediaFileStore / SnapshotMediaReader seam
├── data/repo      Record / Partner / Dictionary / Stats / StatsReport / Settings / Photo / Export
├── data/sync      BackupManager（adapter）/ SnapshotBuilder / BackupArchive / BackupCrypto /
│                  BackupRetention / SettingsBackup / SyncScheduler / SyncWorker
├── domain         枚举 / 历史真相规则 / 和谁选择（WhoSelection） / 本地时间（LocalTime / StatsPeriod / TimeWindow） / 记录编辑器（RecordEditor / FormField / RecordForm / RecordDraft / 编辑选项与关联） / 媒体清单（MediaManifest / MediaPaths / SweepPlan） / 字典名称归一化 / 节奏计算 / 图标规则 / 筛选口径 / 中文日历 / 主题偏好
├── ui             calendar / record（含 RecordFieldUi 字段标签与图标映射） / history / stats / partner / dictionary /
│                  more / prefs / lock / sync / theme / component（含 WhoFilterSection / RecordTimeFormat） / navigation
└── di             Hilt 模块（DatabaseModule（含 SyncModule）/ TimeModule / MediaModule）
```

## 3. 数据模型（Room v8，7 张表）

| 表 | 作用 | 主键 / 关键约束 |
|---|---|---|
| `partner` | 伴侣 | PK `id`；`deleted_at` 软删、`is_archived` 归档 |
| `dictionary_item` | 四类字典统一表（`kind` = `sex_type` / `position` / `toy` / `location`） | PK `(kind, id)`；UNIQUE `(kind, name_key)`；索引 `(kind, deleted_at, sort_order)` |
| `record` | 记录 | PK `id`；索引 `timestamp`、`updated_at`；不存伴侣 / 一个人标记，均由 partner 关联推导 |
| `photo` | 记录照片 | PK `id`；FK `record_id → record.id` CASCADE；索引 `record_id` |
| `settings` | 键值设置 | PK `key` |
| `record_partner_cross_ref` | 记录↔伴侣关联 + 规范 label | PK `(record_id, partner_id)`；FK `record_id → record.id` CASCADE；索引 `record_id`、`partner_id` |
| `record_dictionary_ref` | 记录↔字典项关联 + 规范 label | PK `(record_id, kind, item_id)`；FK `record_id → record.id` CASCADE；索引 `record_id`、`(kind, item_id)` |

- `dictionary_item` 字段：`kind`、`id`、`name`、`name_key`、`notes`、`sort_order`、`created_at`、`updated_at`、`deleted_at`。没有 `is_builtin` / `emoji`；默认项与自建项完全同构。
- `record_dictionary_ref` 字段：`record_id`、`kind`、`item_id`、`label`（`NOT NULL`）。`kind` 与 `item_id` 一起定位字典行；**不挂指向 `dictionary_item` 的外键**，所以字典项被彻底删除不会级联掉历史关联。
- `record_partner_cross_ref` 字段：`record_id`、`partner_id`、`label`（`NOT NULL`）；同样不挂指向 `partner` 的外键。
- 两张关联表的 `label` 是历史展示名的唯一真相；写入 / 改名时由 `HistoryTruth` module 同步，读取时直接使用。

关键不变量：

1. **主表软删**：`deleted_at != null` 即软删，业务查询默认过滤。彻底删除是物理删行；没有 `tombstone` 表，彻底删除不再写墓碑。
2. **关联表只对 `record` 级联**：删记录才级联清关联；伴侣/字典项被彻底删除时，关联行与 `label` 保留。读取直接使用 `label`，不再回查父行当前名；伴侣标记由父行状态决定。
3. **禁止 `INSERT OR REPLACE` 写既有行**：SQLite 会先物理删行再插入，触发 `record` 级联，导致照片/关联丢失。统一用 Room `@Upsert` / `@Update`。
4. 一个人 = 没有任何 partner 关联；不存 `is_solo`，列表 / 日历 / 统计统一从关联推导，不再按类型名判断。
5. **历史展示与统计**：字典项在记录列表 / 日历 / 详情 / 统计中只显示 label，**不加「（已删除）」后缀**；软删与彻底删除都保留关联与 `label`。写入 / 改名时同步 label（保存记录：父行当前名 > 旧 label > 丢弃；改名：同一事务刷新全部关联）。统计直接按 label、按归一化名字合并同名项（旧项 + 同名新项算一行），分母不因删除缩水。伴侣仍保留「（已删除）」标记，筛选面板另加「（已归档）」；统计的伴侣人数 / 排行计入作用域内仍存在 partner 行的伴侣（含已删 / 已归档），彻底删除不计入；已删排行名带「（已删除）」，已归档不带（§5、§6）。
6. **字典名称同类唯一**：覆盖在用 + 已删除；归一化为 `dictionaryNameKey(name) = name.trim().lowercase(Locale.ROOT)`，由 DB 唯一索引 `(kind, name_key)` 与仓库事务查重双重保证；彻底删除物理删行后才释放名称。不同 `kind` 之间允许同名，甚至允许相同 `id`（主键含 `kind`）。
7. `partner` 归档（`is_archived=1`）不等于删除：历史记录照常显示，筛选项保留并标「（已归档）」。
8. **v8 全新基线**：只保留当前 7 张业务表；旧表 / 墓碑 / 兼容列不再存在。旧版本迁移链与旧备份恢复路径已删除（ADR-0001）；不再往 schema 里加“仅兼容旧版”的表或列。
9. **和谁选择**：日历 / 历史 / 统计共用 `WhoSelection`（一个人 + 可筛选伴侣；5 色槽位、最多 5 项；无选择 = 全部；多选 = OR）；彻底删除的伴侣由各 ViewModel 用 `retainAvailable` 裁剪。

数据库版本与迁移：`APP_DB_VERSION = 8`；当前没有 `Migrations` 链，schema JSON 只导出 `app/schemas/.../8.json`。`DatabaseModule.provideDatabase` 固定配置 `.addCallback(DefaultDictionaryCallback)` 与 `.setInMemoryTrackingMode(false)`，两者都不要删；v8 之后重新修改 schema 时再按 [`DB_MIGRATION.md`](DB_MIGRATION.md) 恢复迁移链与 `MigrationTest`。

### 默认项与「恢复默认项」

| 字典 | 首次建库写入 | 字典页「恢复默认项」 |
|---|---|---|
| 性爱类型 | 10 项 | 有入口 |
| 地点 | 16 项 | 有入口 |
| 姿势 | 12 项 | 有入口 |
| 情趣用品 | 0 项 | 无入口（没有默认项） |

- **只在首次建库写入**：`DefaultDictionaryCallback.onCreate` 调用 `DefaultDictionarySeeder.seed`，在数据库文件第一次创建时写入上表默认项；id 用新 UUID，无 `is_builtin`，备注为空，序号 1..N。启动、升级、重启、恢复备份、清空数据后都不会再自动 seed；旧的启动 `Seeder` 与旧内置清理逻辑已全部删除。
- **v8 全新基线不搬运旧内置**：旧库（DB v7 及更早）不迁移；v8 之后升级仍不自动补默认项，也不清理用户字典。需要补齐时只用字典页「恢复默认项」。
- **清空所有数据后字典为空**：`ExportManager.clearAll()` 清空全部业务表但不删除数据库文件，Room `onCreate` 不会重新触发；重启后仍为空。只有卸载重装 / 清除应用数据 / 删除数据库文件后重新建库，才会再次写入默认项。
- **恢复默认项**：字典页右上角入口（仅 `DefaultDictionaries.hasDefaults(kind)` 为真的类型 / 地点 / 姿势显示）。`DictionaryRepository.restoreDefaults` 在事务中补齐**缺失且名称未被占用**的默认名：
  - 用新 UUID id 创建，不复活旧 id、不重连旧记录；
  - 追加到当前列表末尾（取最大 `sort_order` 递增），不覆盖已有项与排序；
  - 同名在用项视为已占用（静默跳过）；同名**已软删**项也占名，跳过并计入 `DefaultsResult.skippedDeleted`，界面提示可在「已删除」中恢复；
  - 已改名的默认项保留改后的名字；其原默认名若已不存在，视为缺失并补一项新 id 的默认项；
  - 返回 `DefaultsResult(added, skippedDeleted)`；提示文案为「已补回 N 项默认项」「有 N 项因同名已删除项未补回，可在「已删除」中恢复」「默认项已齐全」。
- 测试/临时库若需要默认项，必须显式加 `.addCallback(DefaultDictionaryCallback)`；`BackupManager` 恢复时只校验备份库版本，不打开 Room 建库回调，所以恢复不会补默认项。

## 4. 记录与筛选

### 4.1 记录表单（14 个可配字段）

字段目录与顺序由 `domain/RecordEditor.kt` 的 `FormField` 定义：记录图标 → 照片 → 伴侣 → 主动方 → 时长 → 满意度 → 类型 → 情趣用品 → 地点 → 姿势 → 防护措施 → 你的高潮 → 伴侣的高潮 → 备注。字段的中文标签与卡片图标只在 `ui/record/RecordFieldUi.kt` 定义一次；表单卡片、简化输入弹层、详情页都按目录顺序渲染（新增字段时编译器穷举 `when` 会强制补齐标签 / 图标 / 输入控件）。见 [ADR-0005](adr/0005-record-editor-module.md)。

- 表单状态与规则：`domain/RecordEditor` 拥有 `RecordForm`（表单内存态；`iconManual` 只标记本次编辑是否手动选过图标，不落库）、`RecordDraft`（写入 / 读取形状，已从 `data/repo` 移入 domain）与 `RecordForm` ↔ `RecordDraft` 双向转换（0 星与空备注归一化为 null；`loadDraft.notes` 保留原始可空值，`toForm` 还原为 `""`）。`AddRecordViewModel` 只做 adapter：加载记录 / 选项、转发操作、保存与照片副作用。
- 时间：日期 + 时分在同一个弹窗选择（自绘 7 列月历 + 时/分滚轮；含农历、节气、节日），写入本地时间戳。换算统一走 `LocalTime`（`localDate` / `timeParts` / `atLocal`）；`HH:mm` 与中文日期格式化留在 UI（`RecordTimeFormat.kt` 等），不再有 `RecordClock`。
- 伴侣：多选；不选 = 一个人。选项来自 `RecordEditor.mergePartnerOptions`（含已删 / 已归档；本记录已选中、但父行已彻底删除的用关联 `label` 补成幽灵项）与 `visiblePartnerOptions`（新建只列在用；编辑额外保留已选中的已删 / 已归档 / 幽灵项）。已删除（含幽灵项）标「（已删除）」，已归档只保留选项、不加标记。
- 字典项：类型 / 情趣用品 / 地点 / 姿势。选项来自 `RecordEditor.mergeDictionaryOptions`（按 kind 合并已删项与幽灵项）与 `visibleDictionaryOptions`（新建只列在用；编辑额外保留已选中的已删 / 幽灵项）。已选中的已删 / 幽灵字典项只显示名字，不加「（已删除）」后缀；取消勾选并保存才会解除关联，保存本身保留旧 id 与 `label`，不丢关联。
- 图标：记录级自定义图标优先；否则按类型名映射图标（`RecordIcons.TYPE_ICONS`，如 自慰 / 指交 / BDSM / 口交）；一个人且没选类型时兜底 🖐️。推导规则（`RecordEditor.previewIcon` / `deriveAutoIcon` / `withSatisfaction` / `withSexType` / `withIcon`）：按选择顺序取第一个有映射的类型图标，否则 5 / 4 星，否则保持原图标；手动选过图标后不再被自动覆盖。类型表不再存 emoji；已删 / 已彻底删除的类型按关联 `label` 名字照常映射图标。
- 照片：系统多选（每条记录最多 3 张，`RecordEditor.MAX_PHOTOS` / `photoRoom`），长边 ≤2048、JPEG 85，落 `filesDir/images/yyyy-MM/`，`photo` 行参与备份。
- 简化输入：表单内底部弹层，14 个开关（标签同样来自字段目录）；至少保留 2 个字段（`RecordEditor.setVisible`：显示永远允许；隐藏后不足 2 个可见则拒绝；`SettingsRepository.setFieldVisible` 在互斥区内按最新值再校验一次，连续快速隐藏也不会落库为少于 2 项）；设置键 `form.field.<key>.visible`（`FormField.SETTING_PREFIX`，`SettingsBackup` 按该前缀归类）。

### 4.2 日历与筛选

- 自绘月历，`HorizontalPager` 左右翻月；有记录的日期高亮并显示最多 2 个图标。
- 筛选维度只有「和谁」：一个人 + 多选伴侣，组内 OR；日历 / 历史 / 统计共用 `WhoSelection` 与共享 `WhoFilterSection`（5 色参考块、「未筛选 / 已选 X/5」、彩色 chip）。颜色按勾选顺序分配槽位（勾选时取最小空闲槽，取消只释放自己那一格、其它不变，重选拿新空闲槽），5 色即上限：选满后未选项置灰，取消即恢复；「一个人」也占一个槽位。月历环色按槽位取，同一天命中多个已选项时先选的赢。
- 选项来源统一为 `PartnerRepository.observeFilterable()`：保留已删除 / 已归档伴侣（软删标「（已删除）」、归档标「（已归档）」）；彻底删除的伴侣从选项与已选中剔除（各 ViewModel 用 `retainAvailable` 裁剪）。无选择 = 全部；多选 = OR；一个人可与伴侣同选。
- 选中日列表跟随筛选；空态区分「这天没有记录」与「没有符合筛选的记录」。列表里的字典名字只显示名字，伴侣仍带「（已删除）」标记。
- 日 / 月查询边界由 `LocalTime.dayWindow` / `monthWindow` 按本地日界计算（日终 = 次日 00:00 - 1ms，跨 DST 也正确），不再用固定 24 小时；日期分组 / 节奏计算同样消费 `LocalTime`。
- 节奏卡：距上次天数 / 上次记录 / 通常间隔 / 最长间隔 + 进度环；点击看星期分布与设置。
- 节奏设置 7 项：配色、中性上限、长间隔阈值、周单位、只算与伴侣、统计范围天数、显示最长间隔。

### 4.3 历史

- 左滑「活动 / 相册」：活动按月 → 日分组；相册为四档双指网格（见 §4.4），点开为全屏查看器（两处入口共用）；记录详情页可删除单张照片。
- 筛选：开始/结束日期 + 和谁（`WhoSelection`，与日历 / 统计共用 5 色槽位模型）；筛选按钮带已选数量角标（日期范围算 1 项 + 和谁已选数）；起止冲突自动清另一端；活动与相册共用同一筛选结果。底部面板同时展示共享的 5 色参考块与「已选 X/5」。
- 日期分组、相册分组（日 / 月 / 年）与两个日期选择器的 UTC 桥接统一消费 `LocalTime`（`localDate` / `localMonth` / `dateToPickerMillis` / `pickerMillisToDate`）；查看器底部日期统一用关联记录的日期（不用 `photo.created_at`）。
- 记录行 / 详情 / 日历的字典名字走历史真相规则（§3 不变量 5）：直接使用关联 `label`，只显示名字、不加「（已删除）」；彻底删除后重建的同名旧项与新项在统计里合并。

### 4.4 相册查看器与四档网格

- **查看器**：`ui/component/PhotoViewer.kt` 的 `PhotoViewerOverlay` 由 `ui/navigation/AppNav.kt` 持有并渲染（`PhotoViewerRequest`；相册 / 记录详情两处入口构造请求）。**同窗口全屏浮层，不是 Dialog**。照片视口**两种状态都固定整屏**（`HorizontalPager` `fillMaxSize`，`Fit` 始终相对整屏计算）：常规态 / 沉浸态共用同一照片矩形与缩放，单击只切换背景色（主题背景 ↔ 纯黑）并淡入 / 淡出上层 UI，**不 re-fit、不位移**（v2.1.1 修复切换抖动，两种状态一样贴边）。常规态的上层 UI = 顶部**悬浮渐变蒙层**（主题背景；状态栏下 60dp 工具栏对齐 `ScreenScaffold`；向下 44dp 淡出）+ 底部**悬浮渐变托底** + 日期（安全区 + 24dp）；两者盖在照片上面一层、不占照片布局，随 `chromeAlpha` 显隐。单击 ≈300ms（与双击消歧）后进纯黑沉浸态：隐藏 App UI + `statusBars` + `navigationBars`，照片位置不变；再单击恢复。返回在任何状态直接关闭，不先退出沉浸。切回常规态时系统栏图标明暗由 `LocalAppDarkTheme` 恢复。双击命中区：常规态 = 顶栏下沿..日期区上沿，沉浸态 = 整屏。
- **缩放 / 翻页数学**（`domain/PhotoZoom.kt`）：1× 为 `ContentScale.Fit`；`fitRect` 给出适配矩形；`transformByZoom` 以双指焦点锚定并叠加质心位移；`pan` 按「缩放后图片不露出视口」夹紧并返回越界量（负 X = 想翻下一张）；`doubleTapTarget`：>1.01× 一律回 1×，否则 2× 以点击处为锚点；`MAX_SCALE = 6f`。查看器手势：双指 / 放大后的平移在 `awaitEachGesture` 内按上式计算；单指 1× 不消费（交给 `HorizontalPager`）；放大后到边续拉累计 72dp 触发 `animateScrollToPage` 并复位 1×；切页落定复位缩放、显隐状态跨页保持；1× 翻页带轻微缩放 / 透明度视差。
- **图片加载**：查看器不用 Coil 渲染页，自解码（最长边 ≤3072，`ViewerImageDecoder`）并缓存当前页 ±1；占位按 `ViewerPhoto.width/height` 比例 + 淡入；失败显示「照片无法加载 / 重试」（`ViewerImageState`）。`ViewerPhoto.timestamp` 必须是**记录时间戳**（两入口统一）。
- **hero**：`HeroPhotoLayer` 在根坐标里把缩略图 `sourceBounds` 矩形（相册 0 圆角 / 记录详情 26dp）连续过渡到整屏 `Fit` 照片矩形：位置线性插值、图片矩阵从 cover 到 fit 线性插值、圆角过渡；hero 层画在悬浮 UI 层**下面**（飞行中不盖住工具栏 / 蒙层）。`PhotoViewerRequest.sourceBounds(id)` 读取当前缩略图 bounds；`onPageSettled` 通知相册把当前张滚到可见（相册用 `scrollToItem(targetIndex, …)` 居中）；`onDismissed` 清理定位目标。
- **四档网格**：`domain/AlbumTimeline.kt` 定义 `AlbumZoomLevel`（`DAY_4` 默认 / `DAY_5` / `MONTH_8` / `YEAR_16`；`gapDp` 2/2/1/0.75）、`AlbumZoom`（连续进度 0..3 ↔ 列数 4→5→8→16、间距、分组阈值 1.5/2.5、`snapProgress` / `snapLevel`）与 `AlbumTimeline.sections`（按 `LocalTime` 本地日期分组；照片按记录时间戳倒序、稳定排序；key 为 `day-…` / `month-…` / `year-…`；标题：今天 / 昨天 / `M月d日 EEEE`（跨年带年）/ `yyyy年M月` / `yyyy年`，无后缀）。`HistoryViewModel.albumZoomLevel` 存当前档位（本次运行内保持；ViewModel 重建回默认）。
- **`ui/history/AlbumGrid.kt`**：连续进度 `progress`；捏合时 `columns = AlbumZoom.columnsForProgress`、`gapDp`、`grouping` 实时重算 → `AlbumTimeline.sections` 重建 → `LazyVerticalGrid`（`stickyHeader` 吸顶标题 + `items`，key `p:<id>` / `h:<section>`）；`PointerEventPass.Initial` 的 `awaitEachGesture` 识别双指捏合：第二指落下后按 `-ln(zoom)×1.9` 累加进度（clamp 0..3），松手 `snapProgress` + 240ms tween 吸附并回写 `onLevelChange`；`pinching` 期间消费多指事件、禁用父 `HorizontalPager` 的 `userScrollEnabled` 与 `animateItem`；锚点 = 首帧双指质心下的照片（落在标题 / 缝隙取最近），换档时保持视口位置；只有 `scrollTargetPhotoId`（查看器翻页落定）指向的照片不在视口时才滚到居中。缩略图 `AsyncImage` 1:1 `Crop`、按压反馈、占位淡入、`animateItem`。
- 相册 / 查看器不触碰 DB、备份、筛选口径与活动 tab。

## 5. 统计

- 9 个页签：总览 / 性爱类型 / 地点 / 姿势 / 情趣用品 / 主动方 / 活动 / 高潮 / 时长。
- **和谁**：多选（一个人 + 可筛选伴侣；无选择 = 全部；多选 OR；一个人可与伴侣同选），与日历 / 历史共用 `WhoSelection` 与 `WhoFilterSection`；选项含已删 / 已归档伴侣，彻底删除的剔除；统计页用底部面板选择并可清除。已删 / 已归档伴侣也计入伴侣人数与排行（无筛选时同样计入）；彻底删除的伴侣不计入。
- 期间：最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间；由 `LocalTime.statsWindow` 统一计算当前区间与上一区间（逐月 = 上一个完整自然月，逐年 = 上一个完整自然年，自订 = 紧邻其前、相同本地日数；全部 / 最近 7 / 30 天无对比），总览卡显示增减值。UI 标签与 6 项顺序留在 `StatisticsScreen`。
- 总览 11 张卡：活动、伴侣人数、一个人、平均满意度、平均时长、总时长、防护措施、高潮、高潮（伴侣）、平均高潮次数、平均高潮次数（伴侣）。
- **一个人 / 有伴侣**：一个人 = 没有任何伴侣关联（`partnerRefs` 为空），由关联推导；平均高潮次数（伴侣）分母 = 有伴侣记录数（`total - solo`）。
- 百分比分母：类型 = 全部记录；地点/姿势/情趣用品 = 有该关联的记录数；主动方 = 已填主动方的记录；防护 = 有伴侣且填了「有/没有」的记录（「不确定」不进分母）。
- **实现**：`StatsDao` 只做 3 条范围加载（`recordsBetween` / `dictionaryRefsBetween` / `partnerRefsBetween`，`deleted_at IS NULL` + `timestamp BETWEEN`）；`StatsReport.build(records, dictionaryRefs, partnerRefs, partners, who, time)` 纯函数完成 who 过滤与全部指标；`StatsRepository.load(from, to, who, time)` 加载后交给它，不再保留 15 条重复 scope 的聚合 SQL。`StatisticsViewModel` 只把用户选择（`StatsPeriod` + 自订 `LocalDate` 起止）交给 `LocalTime.statsWindow`，不再私藏期间 / 上一区间计算。
- **字典排行**：直接使用 `record_dictionary_ref.label`（label 即展示名），不读 `dictionary_item` 全表或 `dictionaryHistoryLabels`。按 `dictionaryNameKey` 归一化名字合并，并按 `(recordId, nameKey)` 对**记录**去重（同一条记录同时关联旧已删同名项与新建同名项只计 1 条）；空白 label 不计入排行但计入该 kind 的 filled。类型百分比分母 = 全部记录；地点/姿势/玩具 = 有该 kind 关联的记录数（同一批 `dictionaryRefs` 按 `recordId` 去重，不另发查询）；`filledTypes` 只表示「有类型关联的记录数」，供类型页页头展示，不参与百分比分母。彻底删除旧项后重建同名新项合并为一行；若新项之后改名，旧项 label 与新项 label 按各自归一化名分别成行。
- **伴侣人数与排行**：作用域内被记录关联、且 `partner` 表仍存在该行的伴侣都计入（含已删 / 已归档，无筛选时同样计入）；彻底删除（物理删行）的伴侣不计入。排行名 = 关联 `label` + `partnerDisplayName(label, deleted)`：已删带「（已删除）」，已归档不带；百分比分母沿用 `total`，按次数降序、名字升序；`partnerCount` 与排行条目数一致。多选只筛选记录，命中记录里关联的仍存在伴侣都计入。
- **主动方**：仅非空 `initiator`；分母 = 填写了主动方的记录数；标签与顺序由 `INITIATOR_LABELS` 定义；`InitiatorLabelsTest` 兜底枚举齐全。
- **星期 / 月度**：按传入 `LocalTime` 的本地日期计算；星期顺序周一..周日；月度按 `yyyy-MM` 升序，有记录的月份都会出现（时长 / 高潮为 0 也给点）。
- 统计口径固定在 `StatsReport` / `StatsRepository`，黄金用例在 `app/src/androidTest/.../StatsGoldenTest.kt`。

## 6. 伴侣与字典

### 6.1 伴侣

- 9 种关系（随性关系/配偶/女朋友/情人/朋友/前任/同事/陌生人/其他）、性别、备注、头像（512px）。
- 伴侣列表分「活跃 / 已归档 / 已删除」；恢复时自动取消归档；彻底删除只物理删伴侣本身（不再写墓碑），历史关联与 label 保留，历史记录 / 详情里仍标「（已删除）」。
- 重名确认保留既有流程：新增命中在用同名可「仍要新建」、编辑命中同名可「仍然保存」、命中已删除同名可「恢复它」；「仍要新建 / 仍然保存」只用于伴侣，不再用于字典。

### 6.2 字典（四类统一）

- 四类（性爱类型 / 地点 / 姿势 / 情趣用品）同一套页面与仓库：平铺卡片、行尾手柄拖动排序、新增 / 编辑 / 软删 / 恢复 / 彻底删除；底部「已删除」折叠区列出软删项（可恢复 / 彻底删除）；在用项为空但已删除区非空时仍显示「已删除」区。
- 排序：`reorder` 把当前在用列表重写为 1..N；软删项保留旧序号；恢复（含「恢复它」）把序号追加到末尾，位置可预期。
- 名称与备注：名称必填（trim 后为空不可保存）；备注空白存 `null`。
- 名称规则：
  - 同类内唯一，覆盖**在用 + 已删除**；归一化 `dictionaryNameKey` = trim + lowercase（`Locale.ROOT`）；DB 唯一索引 `(kind, name_key)` 兜底，仓库在 `withTransaction` 内查重，并把唯一约束异常翻译为 `NameTaken`。
  - 不同类之间允许同名（如「情趣用品」可同时是类型与玩具分类名），也允许不同 kind 使用相同 id；关联表主键含 `kind`，不会串类。
  - **软删不释放名称**；彻底删除物理删行后才释放，之后可新建同名项（新 id）。
  - 新增命中同名：
    - 在用项：弹窗「已有「X」，是否改为编辑它？」，只有「去编辑它」/「取消」，不提供「仍要新建」；选「去编辑它」会切到已有项的编辑（本次新增草稿不再保留）；
    - 已删除项：弹窗提示该名称仍被已删除项占用，只有「恢复它」/「取消」。选择「恢复它」复用旧 id、清软删并追加到末尾，把本次输入的非空备注写回，留空则保留旧备注；名称可更新为同一归一化 key 下的显示写法（大小写 / 首尾空格）。
  - 编辑改名：`name_key` 未变（只改备注，或只改大小写/首尾空格）不查重；`name_key` 变化时查重，命中任何现存项（在用或已删除）都阻止保存——命中在用提示换名、命中已删除提示先恢复或彻底删除它，只提供「返回修改」；不再提供「仍然保存」。
  - 「改名只在显示名变化时刷新 `label`」：字典改名（含「恢复它」时显示名改变）经 `HistoryTruth.syncDictionaryName` 在同一事务里刷新该 id 所有 `record_dictionary_ref.label`；只改备注不刷新。保存记录时由 `HistoryTruth` 解析当前名 / 旧 label 并写回。
- 删除 / 恢复 / 彻底删除：
  - 编辑弹窗里的「删除」是软删：`deleted_at` 置位，仍在「已删除」区，占名；记录关联与 label 保留。
  - 「已删除」区的「彻底删除」是物理删行：不再写墓碑；关联行与 `label` 保留（历史记录 / 详情 / 统计仍显示最后已知名字）；名称释放。
  - 仓库 `DictionaryRepository.purge` 对在用项同样生效（按 `kind + id` 物理删行）；界面只在「已删除」区提供入口。
  - 「已删除」区的「恢复」清 `deleted_at` 并把序号追加到末尾；直接恢复不会改名称与备注（旧备注保留）。
  - 彻底删除后重建同名新 id 时，旧记录仍指向旧 id、显示旧 label；新项与旧记录不会串。统计按归一化名字把两者合并为一行（§5）。
- 编辑交互：编辑器状态（名称 / 备注 / 当前项）放在 ViewModel；保存请求、重名检查、删除确认期间弹窗不关闭，取消重名或取消删除后输入仍在，只有保存成功才关闭。危险操作（软删 / 彻底删除）都有二次确认。

## 7. 备份与恢复（WebDAV）

设计细节见 [`备份重构-实现说明.md`](备份重构-实现说明.md)，这里只记结构与约束。

- 语义：**单向备份 + 整包替换恢复**；不做下载合并，不做多设备同步；**只恢复当前数据库基线（v8）的备份**，旧版本备份一律拒绝（ADR-0001）。
  - 整包恢复 = 还原备份那一刻：删除/彻底删除之后生成的新备份里没有该项，恢复新备份不会带回；删除之前生成的旧备份仍包含该项，可以整体还原。
  - 备份与恢复都不使用墓碑；恢复后不自动补默认项，也不清理旧内置项；备份里字典是什么就恢复成什么（空就是空）。
- 远端：

  ```
  IntimateTracker/state/current.zip          # 最新状态包
  IntimateTracker/state/history/backup-*.zip # 7 日 + 4 周 + 3 月
  IntimateTracker/media/yyyy-MM/<uuid>.jpg   # 照片按文件增量，只增不改
  ```

- 状态包：`manifest.properties` + `tracker.db`（`VACUUM INTO` 一致快照，仅清空 `settings` 表并 `VACUUM`；不再有墓碑表）+ `settings.properties`（白名单）+ `avatars/`。`manifest.properties` 的 `photos` = 校验通过的在册照片行数，`mediaFiles` = 单独存放的媒体数（云端 = 在册数、导出 = 0）。
- 恢复：校验哈希 → 校验备份包格式与数据库 `user_version == 8`（更旧 → `TooOld`，更新 → `TooNew`）→ 复制为单文件快照 → 本地 pre-restore 快照（保留 3 份）→ `ATTACH` + 单事务整表替换业务表（`DELETE_ORDER / INSERT_ORDER` 覆盖除 `settings` 外的 6 张表；`settings` 由白名单单独恢复）→ 写回白名单设置 → 补齐媒体。旧版本备份不再迁移、不再恢复。`RestoreOutcome.photos` 用校验后的在册数（`liveCount`），`records` 为在册记录数。
- 加密（可选）：AES-256-GCM，PBKDF2-HMAC-SHA256 120k；口令只存本机 `SecureStore`，不进包。
- 自动备份：打开 App（15 分钟节流）/ 修改后防抖 2 分钟 / 周期（15 分钟–每天，默认 60 分钟）；可限制仅 Wi-Fi / 仅充电；只在已启用且填了地址时运行。
- 设置白名单：`theme.*`、`form.field.*`、`rhythm.*`、`sync.auto.*`、`lock.*`、`webdav.url`、`webdav.user` 进包；`webdav.password` 等 `SECRET` 永不进包；其余默认 `DEVICE_ONLY`。
- 媒体清单（`domain/MediaManifest.kt` + `data/media/MediaLedger.kt` + `di/MediaModule.kt`，见 [ADR-0006](adr/0006-backup-media-manifest.md)）：
  - `live` = 在册照片（`deleted_at IS NULL`、路径合法、按 inner 去重）；`local` = 在册且本机存在非空；`uploaded` = 本机可用项里已上传索引大小一致；`missing` = 在册但本机缺失 / 空文件；`pendingUpload` = 在册、本机存在、索引缺失或大小不一致。
  - 上传只传 `pendingUpload`，成功后批量写 `state.media`；`UpToDate` 门要求 `pendingUpload` 为空（正常无变化只做状态目录探测、不 PUT / 不下载；索引丢失 / 大小不一致时会补传）；换服务器 / 账号清空媒体索引。
  - 恢复后用本机在册可用文件重建索引（`localIndex`）；`fillMissingMedia` 只拉 `missing`，`E_NOT_FOUND` 计 failed 不中断，加密媒体逐文件解密后原子替换；补图结束时**只把本次成功写入的文件** `recordUploaded`，无缺图时不改索引——不能把「本机已有但未上传」的照片误标成已上传（否则下次备份跳过它们，状态包却引用远端不存在的照片）。
  - 手动导出只打包 `live ∩ local` 的照片 + 头像（`BackupArchive.pack` 的显式 `photoFiles` 参数）；孤儿 / 已删残留 / 非法路径不进包。
  - 清理仅手动：引用 = 当前在册 ∪ 所有 `current.zip` 与保留历史快照在册；任一快照读不出 / 历史目录读失败 / 无快照 / 加密缺口令 → 中止，不删任何文件；所有快照都可读但确实不引用照片时引用并集为空，远端全部视为孤儿；只删远端 `media/` 中未被引用的合法 inner（拒绝反斜杠 / `%` / `:` `?` `#` / 控制字符等畸形路径）；不删本地媒体。
  - 备份 / 媒体时间（`lastBackupAt`、日戳、恢复前快照名、保留「今天」、照片月份目录、导出文件名、同步节流）统一注入 `LocalTime`，格式不变；`BackupRetention.toDelete` 的 `today` 由调用方传入。

## 8. 主题与安全

- 主题引擎：在 CIE LCh 中固定种子色相/彩度、沿 L* 取色调，推导整套 M3 配色（`ui/theme/SeedScheme.kt`）。
- 色源：8 个预设种子 / 色轮自选 / Android 12+ 跟随壁纸（主/次/第三三色）；部分 ROM 不提取壁纸色时，提供「选一张图片取色」兜底。
- 明暗：跟随系统 / 浅色 / 深色；纯黑（OLED）开关；Material 3 Expressive 形状与强调字体。
- 应用锁：`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`；后台超过 5 分钟重新上锁；开启时 `FLAG_SECURE`。
- 隐私：无埋点/广告 SDK；WEBDAV 密码用 `EncryptedSharedPreferences`；崩溃日志只写本机最多 5 份。

## 9. 测试与验证

- JVM 单测：`app/src/test/`，覆盖历史真相纯规则（`HistoryTruthRulesTest`）、和谁选择纯规则（`WhoSelectionTest`）、本地时间 module（`LocalTimeTest`：epoch ↔ 本地日期、DST 日/月边界、6 种期间与固定时钟、DatePicker 桥接）、记录编辑器 module（`RecordEditorTest`：字段目录 / 可见性 ≥2 / 表单 ↔ 草稿 / 图标推导 / 幽灵项）、媒体清单 module（`MediaManifestTest`：路径守卫 / 在册 / 本地可用 / 缺失 / 待上传 / 清理候选；`MediaLedgerTest`：清单组装 / 上传索引 / 恢复与补图后重建索引 / 旧快照引用保护 / reader 失败中止）、相册时间线与四档映射（`AlbumTimelineTest`）、查看器缩放 / 双击 / 平移数学（`PhotoZoomTest`）、记录时刻 UI 格式化（`RecordTimeFormatTest`）、统计报告（`StatsReportTest`）、节奏算法、图标规则、筛选口径、中文日历、字典名称归一化（`DictionaryNamesTest`）、默认项数量/名称、备份归档/加密/保留、设置白名单、主题取色、WebDAV URL 等。
- 仪器测试：`app/src/androidTest/`，覆盖 Room 基线（无迁移链、无 `is_solo`）、历史真相写入 / 改名同步 / 标记 / 幽灵项（`HistoryTruthModuleTest`）、字典/记录仓库与编辑器冲突交互（`DictionaryViewModelTest`）、设置可见性规则与并发隐藏（`SettingsRepositoryTest`）、统计黄金用例（多选 / 一个人+伴侣 / 已删 / 已归档 / 同名合并）、清空、备份流程（当前基线恢复 / 旧版本拒绝 / 不补默认项 / 索引丢失补传 / 清理 fail-closed 与旧快照引用保护 / 部分补图失败 / 加密媒体补图 / 导出只含在册照片 / 固定时钟命名）、照片仓库（固定时钟本地月份目录与软删时间）、筛选、WebDAV 客户端。
- 每次改动至少运行：

  ```powershell
  $env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"
  .\gradlew.bat testDebugUnitTest --console=plain
  .\gradlew.bat assembleDebug --console=plain
  .\gradlew.bat lintDebug --console=plain
  .\gradlew.bat connectedDebugAndroidTest --console=plain   # 需设备/模拟器
  ```

- 当前无迁移用例；后续重新建立 v8→vN 迁移时，数据层改动必须补 `MigrationTest` 并覆盖旧基线升级。UI 改动建议真机/模拟器手动走一遍主路径。
- 测试类与用例数量会随版本变化，以实际运行为准，不在文档里硬编码用例数。

## 10. 文档维护约定

| 改动类型 | 必须更新 |
|---|---|
| 用户可见功能 / 数据模型 / 备份语义 | 本文件 + `README.md` 功能段 |
| 字典默认项 / 名称规则 / 历史展示 / 统计口径 | 本文件 + `README.md` + `TASK_STATE.md` 不变量 |
| 数据库 schema | 本文件 + `DB_MIGRATION.md` + 导出 schema |
| 备份/恢复流程 | 本文件 + `备份重构-实现说明.md` |
| 领域术语 / module 边界 | `GLOSSARY.md`；不可逆决策写 `docs/adr/` |
| 每个发布版本 | `CHANGELOG.md`（应用内更新日志与 Release notes 的唯一来源） |
| 重大版本 / 架构转折 | `HISTORY.md`（只追加，不逐条维护） |

日常开发只需读 `README.md` → 本文件 → `TASK_STATE.md`；`CHANGELOG.md` 只在查历史时读。
