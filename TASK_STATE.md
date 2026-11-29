# TASK_STATE — Intimate Tracker

> 快照时间：2026-11-30 00:00（Asia/Shanghai）
> 用途：上下文告急时的交接文件；恢复工作请先读本文件，再读 `prd-v1.1.md`。

## 1. 任务目标

按 `prd-v1.1.md` 实现 Android App「亲密记录 / Intimate Tracker」（Kotlin + Compose + Room + Hilt）。
4 个 Sprint 均已于 2026-10-22 交付：**S1 骨架+数据层+字典/伴侣 → S2 记录表单+日历+历史 → S3 统计 9 页签 → S4 同步 v2+应用锁+导出**；
当前版本 **v1.14.0**（versionCode 66，数据库 v5），2026-11-30 发布（tag `v1.14.0`）：主动方新增「自然发生」、内置 12 个姿势、地点精简为 16 项、移除姿势强度（§2.24–§2.25）。上一版 v1.13.0（versionCode 65，数据库 v4）2026-11-29 发布：筛选口径统一为「一个人」、统计新增一个人范围、移除节奏卡「排除只有自慰」、一个人无类型显示 🖐️（§2.23）。上一版 v1.12.1（versionCode 64）同日发布：时分滚轮改为惯性滑行 + 无限循环 + 3D 圆柱投影，年月弹层一屏 5 行（§2.22）。上一版 v1.12.0（versionCode 63）同日发布：记录时间精确到时分——日期与时间合并为一个弹窗（月历 + 时 / 分滚轮、农历 / 节气 / 节日、滑动翻月），记录行用「一个人」+ 副标题时刻替代写死的「时刻」（§2.21）。上一版 v1.11.1（versionCode 62）同日发布：清理 9 个历史 lint 错误（API 27 门禁、properties 转义、Compose 配置感知资源），无用户可见行为变化。再上一版 v1.11.0（versionCode 61）同日发布：WebDAV 从「多设备同步」重构为「单向备份 + 整包替换恢复」（§2.20）。再往前 v1.10.1（versionCode 60）：修复恢复旧备份会把已删照片的文件重新写回磁盘、留下孤儿文件的问题，并顺带回收历史孤儿媒体文件（§2.19）。v1.10.0（versionCode 59）：同步页新增「手动选择备份文件恢复」（§2.18）；v1.9.1（versionCode 58）2026-11-28 发布：修掉部分 ROM 上「跟随壁纸」完全不生效（§2.17）；v1.9.0（versionCode 57）同日发布：按 Material 3 Expressive 重构全部 UI 并把壁纸取色升级为主/次/第三三色驱动（§2.16）。当前 JVM 单测 124 项全绿；仪器测试 90 项全绿（含 v4→v5 迁移）。再往前 v1.8.2（versionCode 56）2026-10-30 发布，修掉日历筛选图例方块与下方选项脱节（§2.15）；v1.8.1（versionCode 55）2026-10-25 发布，修的是字典拖动的直角投影（§2.14）。

已确认的四项产品决策：
1. 范围裁剪：不做账号体系与增值模块，仅 WebDAV 文件同步
2. 删除卡路里（不存、不算、不显示；总览卡 12 → 11 张）
3. 备份单向、恢复替换（原「同步走 v2」已被 2026-11-29 重构取代）：单设备 WebDAV 备份，远端 `state/current.zip`（数据库 + 设置 + 头像）+ `media/`（照片按文件增量），恢复用 ATTACH 整表替换并自动留本地快照，详见 `docs/备份重构-实现说明.md`
4. 只做简体中文，不做 i18n（`values/` 即全部文案；v1.6.0 已删除 `values-en`）

## 2. 已完成事项

- [x] 评审 `prd.md`（v0），产出环境实测/依赖核查/PRD 缺陷/里程碑结论
- [x] 实测工具链：JDK 21（Android Studio JBR）、Gradle 9.4.1、AGP 9.2.1、Kotlin 2.2.10、compileSdk 37
- [x] 产出 `prd-v1.1.md`：16 表 DDL、种子数据、统计口径表、WebDAV v2 全流程、错误码、测试用例
- [x] git 仓库初始化 + 远端 `https://github.com/apiu0809/intimate-tracker`（main 分支）
- [x] **S1 全部交付**（commit `c0fcd1e`，已 push）：
  - Gradle 骨架（`gradle/libs.versions.toml`、`gradlew`）、`gradle.properties`（含 `android.disallowKotlinSourceSets=false`、`org.gradle.java.home`）
  - 深色主题 + 5 tab 底部导航（简体）
  - 16 张表 Entity/DAO/AppDatabase（5 张关联表 v4 起只对 record 级联 + label 快照、软删、索引、schema 导出到 `app/schemas/`）
  - 种子数据 10 类型 / 23 地点 / 0 内置姿势（幂等）
  - 字典管理（内置可隐藏、自建可删、姿势带强度）
  - 伴侣列表 / 新增 / 编辑 / 归档 / 软删
  - 测试：JVM 8 项 + 仪器 7 项，全部通过
  - 真机截图 8 张（`evidence/s1/`）+ README 更新
- [x] 模拟器验证：安装、启动、5 个 tab、字典新增、伴侣新增均可操作（截图留档）

## 2.1 S2 进度（2026-10-22 更新）

- [x] 记录数据层：RecordRepository（事务写记录 + 5 张交叉表、替换式更新、
hythm() 节奏统计）
- [x] DAO 查询：observeListBetween（GROUP_CONCAT 聚合类型/地点/姿势名）、observeCalendar（emoji 回退）、llTimestamps
- [x] 新增记录 UI：日期选择、记录图标（63 emoji 五分类）、伴侣多选、主动方、时长（预设+步进）、满意度、类型/地点/姿势多选、防护措施、双向高潮、备注
- [x] 日历 FAB 入口 + 路由 
ecord/new
- [x] 测试：RecordRepositoryTest 5 项（交叉表写入、重复保存替换、emoji 回退、节奏、空库）
- [x] 记录编辑：卡片点击进入编辑页，预填全部字段与关联（commit 见 git log）
- [x] 照片：多选 → 压缩(最长边 2048/JPEG85) → filesDir/images/yyyy/MM → photo 表；表单横向预览；相册网格
- [x] 简化输入：14 开关 + 设置页 + 表单按开关隐藏（至少保留 2 项）
- [x] 模板：保存为模板（JSON payload）+ 顶栏模板列表套用
- [x] 日历：自绘月历 + 真实节奏卡 + 当日记录列表（commit 980eb1f）
- [x] 历史页：活动列表（月 → 日两级分组 + 卡片）、相册空态（待照片功能）
## 2.2 S2 完成情况（2026-10-22）

S2 已全部交付：记录表单（14 字段 + 照片 + 模板 + 简化输入联动）、编辑、日历与节奏卡、历史（活动/相册）、照片导入与相册网格。
仪器测试 21 项全绿；commit 见 git log（9ef956d 之后）。

## 2.3 S3 进度（2026-10-22）

- [x] StatsDao：18 个聚合查询（总数/伴侣数/时长/满意度/高潮/防护/类型/地点/姿势/玩具/主动方/星期/月度/伴侣排行），统一支持时间范围 + 伴侣过滤
- [x] StatsRepository：口径常量落地（分母 = 该字段填写数），输出 StatsSnapshot
- [x] 黄金用例 StatsGoldenTest 6 项：17 条固定 fixture（17/4/10/4.3/15/215/100%/20/10/1.2/1.4；类型 59/41/35；地点 67/47；姿势 83/50；主动方 86/14）
- [x] 统计 UI：9 页签、11 张 StatCard、排行条、柱状图、星期分布、期间/伴侣筛选（commit 见 git log）
- [x] 月度图（活动/高潮/时长）与星期分布渲染
- 说明：图表为 Compose 自绘（未引入 Vico），与 PRD 的库选型不同，功能等价
## 2.4 S4 进度（2026-10-22）

- [x] OkHttp WebDAV 客户端（PROPFIND/MKCOL/PUT/GET/MOVE/DELETE，Basic 认证，错误码映射）
- [x] 备份包 BackupArchive：manifest.json + tracker.db + photos/ 打包/解包
- [x] SyncManager v2：ETag 比对 → 拉取→逐行 LWW 合并（伴侣/4 字典/记录+5 类关联）→ 推整包 → 存 ETag
- [x] WebDavClientFactory 可注入（便于假实现测试）
- [x] 同步测试修复：根因是 
unBlocking 尾表达式返回 Boolean/Long 导致 JUnit 报 should be void，加 : Unit + ssertEquals(5_000L, …) 后通过；SyncFlowTest 3 项覆盖 首次上传 / ETag 短路 / 远端较新合并
- [x] WebDAV 设置页：URL/账号/密码/测试连接/立即同步/状态与上次同步时间（密码暂存 settings 明文，待加密）
- [x] SyncFlowTest 4 项全绿（2026-10-24 真机复跑确认；此前 initializationError 已随类重写消失），同步内核已有自动测试
- [x] 应用锁：AppLockGate + BiometricPrompt(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)，More 页开关，默认关闭
- [x] 导出：zip（db+photos）写入 MediaStore 下载/IntimateTracker
- [x] 清空数据：clearAllTables + 删除 images/sync 缓存（二次确认弹窗）
- [x] 安全加固：启用锁时加 FLAG_SECURE；后台超 5 分钟 onStart 时 recreate 重新上锁
- [x] ~~英文 values-en~~：v1.6.0 起不做 i18n，`values-en` 已删除
## 2.5 S4 完成情况（2026-10-22）

S4 已交付：WebDAV v2 同步（客户端/合并/设置页/测试）、应用锁（生物识别+设备凭据）、导出/清空、FLAG_SECURE、5 分钟重新上锁、密码加密存储（当时的英文资源已于 v1.6.0 移除）。
仪器测试 30 项全绿；构建通过（APK 约 20MB）。

## 2.6 真机复跑（2026-10-24 22:45，v1.5.9）

- 设备：**24129PN74C**（Xiaomi，Android 17，adb 序列 `f2c6e979`），真实机型（非模拟器）
- `.\gradlew.bat connectedDebugAndroidTest` → **38 项全绿**，`BUILD SUCCESSFUL in 12s`（用例执行 2.35s）
  - DatabaseTest 7 / PhotoRepositoryTest 3 / RecordRepositoryTest 6 / RhythmSettingsPersistenceTest 3 /
    SettingsAndTemplateTest 5 / StatsGoldenTest 6 / SyncFlowTest 4 / WebDavClientTest 4
  - 报告：`app/build/reports/androidTests/connected/debug/index.html`
- 修正 2 处**过期断言**（实现已演进、测试未跟，非产品缺陷）：
  - `DatabaseTest`：内置类型 **9 → 10**（与 JVM `SeedDataTest` 对齐，新增「乳交」），方法名改为 `seed_writes_10_types_23_locations_0_positions`
  - `SyncFlowTest.first_sync_uploads_archive`：改断言同步 v2 布局 `IntimateTracker/current.zip` + `IntimateTracker/history/backup-<yyyyMMdd>.zip`，原断言在找旧根目录 `backup-*.zip`
- 结论：`SyncFlowTest` 的 initializationError 已消失（4/4 通过），§2.4 遗留条目已勾掉
- 真机环境坑（复跑前必看）：
  1. **MIUI 每次 ADB 安装弹「USB 安装提示」**，10 秒内不点「继续安装」自动拒绝 → UTP 报 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`；跑测试时要盯手机点确认，或用脚本轮询 `mCurrentFocus` 命中 `AdbInstallActivity` 后 `input tap`
  2. 设备残留**旧签名包** → `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先 `adb uninstall com.mysecret.intimatetracker`（`.test` 同理）
  3. `adb` 不在 PATH，统一用 `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`

## 2.7 字典管理重做（2026-10-24，v1.6.0）

- [x] 数据层：`sex_type` / `location` 增加 `notes`；DB v2 → v3（`Migrations.MIGRATION_2_3`），schema 导出 `3.json`
- [x] DAO：四类字典 `observeAll` 改为 `ORDER BY sort_order, name`（平铺排序，不再强制内置在前）
- [x] 仓库：`DictionaryItem` 带 `note` / `intensity`（不再暴露 `isBuiltin`，四类同等对待）；新增 `update()`（名称 / 备注 / 强度，保留排序与隐藏标记）；`add()` 默认强度 `VERY_LOW`
- [x] UI：`DictionaryScreen` 重写为平铺卡片列表 + 行尾手柄拖动排序（无需长按，拖动中其余行实时让位）；点整行进入编辑（v1.7 起移除「显示 / 隐藏」眼睛图标）
- [x] 弹窗：四类共用一套下划线输入框（名称 / 备注 / 强度下拉）+ 胶囊「保存」；弹窗不再有「取消」，点弹窗外关闭；编辑态左下是红色「删除」（二次确认后软删），内置项与自建项完全同等
- [x] 种子：`Seeder` 改为「表为空（含软删）才写入」，用户删掉的内置项不会被再种回来
- [x] 测试：新增 `MigrationTest`（1→3、2→3）+ `DictionaryRepositoryTest` 15 项；真机 `am instrument` 共 67 项全绿（38 + 3 + 15 + 5 + 6）
- [x] 软删口径（历史真相，全端统一）：`domain/DeletedLabels.kt` 提供「（已删除）」后缀工具；`StatsRepository` 与 `RecordDetailViewModel` 用含软删的 `all()` 取名并加标记；`RecordDao` 两处查询的 `GROUP_CONCAT` 对已删项加同一后缀、玩具数含已删；`RecordIcons` / 日历与历史的自慰筛选按去后缀后的名字匹配
- [x] 编辑记录同样按历史展示：`DictionaryRepository.observeIncludingDeleted` / `PartnerRepository.observeAllHistory` 提供含软删的选项，表单只额外保留「已被本记录选中」的已删项并标「（已删除）」，保存照常写回关联
- [x] 伴侣统计口径：`partnerCount` 与伴侣排行都排除已删除与已归档（`pt.is_archived = 0`），记录里归档伴侣照常显示
- [x] 筛选自动清理：统计页选中伴侣被删后回到「全部伴侣」；日历 / 历史在伴侣被删或归档后剔除该筛选项
- [x] 测试：新增 `DeletedItemsConsistencyTest` 4 项（伴侣删除、类型删除、地点删除、玩具删除）+ `FilterPruneTest` 2 项（日历删除 / 历史归档）
- [x] 重名与恢复：新增 / 改名做重名检查（**含已删除项**，排除自己），字典命中未删项可「去编辑它」、命中已删项可「恢复它」，伴侣同理；字典页与伴侣列表新增「已删除（N）」区 + 恢复（清 `deleted_at`，id 与关联不变）
- [x] 彻底删除：`tombstone` 表 + 物理删；同步合并墓碑优先、关联回填过滤悬空 id、`dataVersion` 纳入墓碑时间；`TombstoneDao` 已注册进 `AppDatabase`
- [x] 去掉 i18n：删除 `res/values-en/`，PRD §9 改为「只做简体中文」，文档里「英文资源」相关描述同步
- [x] 依赖：`kotlinx-serialization` 统一强制 1.8.1（`room-testing` 读 schema 需要；否则 `MigrationTestHelper` 抛 `AbstractMethodError`）
- 截图：`evidence/v160-*.png`（姿势列表 / 编辑弹窗 / 新增弹窗 / 隐藏 / 拖动排序 / 情趣用品 / 地点 / 性爱类型 / 记录表单）

## 2.8 伴侣 / 字典 / UI 收口（2026-10-25，随 v1.6.0 发布）

- [x] 种子尊重墓碑：`Seeder.seed` 读取 `tombstone` 并跳过其中的 id，彻底删除的内置类型 / 地点不会被下次启动重新种回（此前会让「重启复活 + 墓碑让同步永久忽略」多端永久分叉）
- [x] 字典空态：在用项全删光时不再整页空态，列表 + 底部「已删除」区照常展示，并给出提示文案 `dict_empty_active`
- [x] 恢复语义统一：`restore` 清 `deleted_at` 并把 `sort_order` 追加到末尾（落点可预期）；伴侣恢复同时取消归档；重名「恢复它」改走 `restoreAndUpdate`，把表单刚填的名称 / 备注 / 强度（伴侣还有性别 / 关系 / 头像）写回，不再丢输入
- [x] 记录保存兜底：`RecordRepository.save` 先把 partner / 4 字典 id 过滤为「本地仍存在的行」，避免选中项被彻底删除后写交叉表撞外键；`AddRecordViewModel.save` 加 try/catch + 失败弹窗
- [x] 移除「显示 / 隐藏」：`DictionaryItem.isHidden`、`DictionaryRepository.setHidden`、`DictionaryViewModel.toggleHidden`、4 个 DAO 的 `setHidden`、`dict_show` / `dict_hide` 文案、行尾眼睛图标与删除线样式全部删除；实体 `is_hidden` 列保留只为免迁移（PRD §5.6 已注明）
- [x] **修复级联删除（真机复现后修的）**：6 个「有子表的外键父表」`upsert` 从 `@Insert(onConflict = REPLACE)` 改为 Room `@Upsert`。`INSERT OR REPLACE` 会先物理删旧行，触发 `ON DELETE CASCADE`：编辑一次记录照片全没、改名一次伴侣 / 字典项的历史关联全没（真机断言 `expected:<1> but was:<0>` 已确认）
- [x] 测试：新增 9 项（seeder 墓碑 2 / 恢复写回与排序 1 / 字典编辑+恢复保关联 1 / 伴侣恢复取消归档与写回 2 / 伴侣改名+恢复保关联 1 / 记录悬空 id 1 / 编辑记录保照片 1），删除原隐藏用例 1 项
- [x] 涟漪圆角修复（2026-10-25）：伴侣/记录卡片、节奏卡改用可点击 `Card(onClick=...)` 重载（涟漪随 Card shape 裁剪）；其余「圆角背景 + `clickable`」控件补 `clip(shape)`（日历筛选胶囊、统计筛选框、月份选择格、添加照片框、未使用的 Segmented/PresetChip）
- [x] 动效优化（2026-10-25，8 个方向）：①列表 `animateItem`（伴侣/历史/照片）；②导航 tab fade-through + 二级页右侧滑入滑出、编辑页保上滑、底栏进出 + zIndex 防止盖住新页；③空态/列表、日历日内容 Crossfade；④字典「已删除」展开收起 + 箭头旋转；⑤月份标题方向滑动、选中圆缩放/颜色过渡；⑥统计数字翻转、排行条与柱状图生长；⑦predictive back + `rememberAnimationsEnabled`；⑧卡片/FAB 按压缩放 + 伴侣头像 `SharedTransitionLayout` 共享元素
- [x] 日历样式（2026-10-25）：点击日期时的按压高亮（涟漪 / state layer）用 `clip(RoundedCornerShape(16.dp))` 裁成圆角，选中态保持原 28dp 圆形；有记录的日期数字 `FontWeight.Bold`（`MonthGrid` 传 `hasRecords = style != null`）
- [x] UI 统一第二批（2026-10-25，对应审查项 1/2/3/4/7）：记录表单的输入 / 选择 / 备注改用 `FormTextField` / `FormSelectField`（删除旧 `SelectionField`）；记录新增 / 详情页改用 `ScreenScaffold` 紧凑标题栏（新增记录带可点日期副标题 + 关闭 ×，移除 M3 `TopAppBar`）；删除 / 清空确认按钮统一 `colorScheme.error`；字典 FAB 改用共享 `AppFab`（日历 / 伴侣同步复用）；新增 `AppBottomSheet` 统一日历筛选 / 历史筛选 / 简化输入 / 节奏详情的标题、底色与右上操作位
- [x] UI 统一（2026-10-25）：全应用删除按钮图标统一为编辑伴侣页的 `Icons.Outlined.Delete` + `colorScheme.error` 红色 tint（字典彻底删除、记录详情 / 编辑记录删除、关于页「清空所有数据」；伴侣「已删除」区的彻底删除同步改为红色，原先两处彻底删除都是灰色 `onSurfaceVariant`）；记录照片上的删除图标保持白色以保证压在照片上的对比度；隐私政策卡片的 `DeleteSweep` 属说明性图标，未改
- [x] UI 统一（2026-10-25）：四类字典新增 / 编辑弹窗的输入框、下拉选项框改为与「新增伴侣」同一套外框组件（`ui/component/FormControls.kt` 的 `FormTextField` / `FormSelectField`：8dp 圆角、18sp 正文、浮动标签），伴侣页同步改用同一组件；省略旧的下划线输入框 / 强度下划线下拉
- 验证：`testDebugUnitTest` 57 项全绿；真机 24129PN74C `connectedDebugAndroidTest` 75 项全绿（DictionaryRepositoryTest 18 / FilterPruneTest 9 / RecordRepositoryTest 8）

## 2.9 历史真相强化：彻底删除也不移除关联（2026-10-25，v1.7.0，DB v4）

- [x] 数据层：5 张关联表新增 `label` 名字快照，并**去掉指向 `partner` / 4 张字典表的外键**（只保留 `record` 级联）；`AppDatabase.version = 4`，`Migrations.MIGRATION_3_4` 重建表并用父表当前名字回填，schema 导出 `4.json`
- [x] 写入口径：`RecordRepository.save` 对每个关联 id 先取父行当前名字（含软删行），父行已被物理删除则沿用该记录原有快照；改名（`PartnerRepository.save` / `DictionaryRepository.update` / `restoreAndUpdate`）同事务刷新所有历史关联的 `label`
- [x] 展示口径：`RecordDao` 列表 / 日历改 `LEFT JOIN` + `COALESCE(父行名, label)`，父行不存在或软删都标「（已删除）」；详情页改用 5 条 `*LinkNames` 查询；统计用 `*HistoryLabels` 给已彻底删除项补名，排行与分母不缩水
- [x] 编辑记录：`RecordDao.observeLinkRows`（UNION ALL）+ `AddRecordViewModel.combine`，父行已彻底删除的选中项以「（已删除）」幽灵选项出现，可取消，保存不丢关联
- [x] 同步：`SyncManager.copyLinks` 整行搬运关联（含 label），删除 `LinkIds` 悬空过滤；墓碑只删父行，不再连带关联
- [x] 文案：`purge_confirm_dict` / `purge_confirm_partner` 改为「历史关联按历史真相保留」
- [x] 测试：新增 `HistoryTruthPurgeTest` 6 项（伴侣 / 类型 / 地点+姿势+玩具 / 编辑回写 / 改名刷新 / 幽灵选项）；`MigrationTest` 增 3→4 回填与去外键用例、1→4 全链路；`DatabaseTest` 硬删伴侣断言由「级联清空」改为「保留 + 标记」
- 验证：JVM 57 项全绿；`connectedDebugAndroidTest` 在**真机 24129PN74C（Android 17）**与模拟器 Pixel_10_Pro 上各 **82 项全绿**（0 failure / 0 error，用时 3.7s / 5.1s）

## 2.10 主题引擎重做：移植 LSPatch 的取色逻辑（2026-10-25）

- 参考对象：`https://github.com/JingMatrix/LSPatch` 及其共享 UI 库 `JingMatrix/Vector` 的 `manager-ui`
  （`org.matrix.vector.ui.theme.SeedScheme` / `ThemeMode` / `AmoledScheme`、`ui.appearance.AppearanceSheet`、`ui.ColorWheel`）
- [x] 取色逻辑：`ui/theme/SeedScheme.kt` —— 在 **CIE LCh**（思路同 Google HCT）里固定种子的色相与彩度、只沿 L* 取色调，
      每个色调二分查找 sRGB 色域内最大彩度（12 次迭代），一次推导出整套 M3 配色；不引入新依赖
- [x] 参数取舍：强调色梯子彩度下限用 Material tonal spot 的 **36**（上游 Vector 用 48，会把品牌薄荷 `#6FB6A6`（C\\*=26）推成霓虹青）；
      secondary 16 / tertiary 24（+60°）/ neutral 4 / variant 8 与上游一致；error 恒为红（色相 25、彩度 84）
- [x] 方案生成：`SeedScheme.of(seed, dark)` + `toAmoled()`（`AmoledScheme.kt` 同源实现，并入 `SeedScheme.kt`）；
      浅色下 `surfaceContainer` 取 tone 100（纯白）而非 M3 默认 94，否则卡片会比页面暗
- [x] 取色来源：跟随壁纸（`dynamicColorScheme`，仅 API 31+）/ 8 个预设种子 / 色轮（角度=色相、半径=彩度，320² 离屏渲染 + 缓存）
- [x] 外观界面：`ui/prefs/PreferencesScreen.kt` 重写 —— 明暗三段、色源圆点（FlowRow 两行铺满）、色轮、十级色调预览、纯黑开关；
      上架 LSPatch 的 `AppearanceSheet` 布局意图，保留本项目的设置行排版
- [x] 偏好与迁移：`ThemePrefs` 增 `amoled` / `dynamicColor`，`seedArgb` 复用老键 `theme.accent_argb`（老用户存下的强调色直接成为种子色）
- [x] 退役手写色板：删掉 `Background` / `Surface` / `SurfaceAlt` / `SurfaceHigh` / `SurfaceVariant` / `AccentPill` / `AccentSoft` /
      `TextPrimary|Secondary|Tertiary` / `Outline` / `Divider` / `Danger` / `StarColor` / `AmbientColors`，全应用改读 Material 角色；
      卡片/面板/底部面板改用 `surfaceContainer` / `surfaceContainerHigh`，装饰性描边改用 `outlineVariant`（`outline` 只留给输入框等交互件）
- [x] 观感收口：系统栏图标跟随明暗、字体加负字距、圆角整体放大一档、`Switch` 的选中拇指色改 `onPrimary`、FAB 图标改 `onPrimaryContainer`、
      启动窗口底色对齐生成的深色背景（`#0C1513`）
- 已知限制：material3 **1.4.0** 的 `MaterialExpressiveTheme` / `MotionScheme` 仍是 `internal`，无法直接使用（Vector 用的是更新版本），
  因此这次只换色板与形状，没有引入表达式动效方案
- 验证：debug/release 均构建通过；真机 24129PN74C 上逐一截图确认（浅色/深色/纯黑、预设色、色轮拖动、跟随壁纸、底部面板、记录表单），
  并用 Pillow 采样确认卡片底色 `#101010`、描边 `#3C4946` 等实际像素值

## 2.11 节奏卡圆环：轨道 + 进度弧（2026-10-25）

- 问题：原来是「58dp 圆 + 5dp 整圈描边」，三档配色 `onSurfaceVariant / primary / error`，即**整圈永远满、状态全靠色相**。种子色与壁纸取色上线后，暖色种子（珊瑚 `#E0603A` → 主色 `#AC3313`）会与错误色 `#BF0031` 撞成一片红；无数据时还画一整圈灰环，读起来像「100%」
- [x] 形状：`Canvas` 画轨道（`surfaceContainerHighest`，M3 进度轨道的标准角色）+ 进度弧（4dp，圆头，12 点起顺时针），弧长 = `RhythmCalculator.arcFraction(days, longGapDays)`；满格端点取 `longGapDays`，与 `RhythmBand.ALERT` 边界重合
- [x] 纯函数 `arcFraction`：null（无记录）→ 0；0 天 → `MIN_ARC_FRACTION`(0.06) 表示「刚刚」；`longGapDays<=0` 兜底为 1；超过阈值封顶 1，不再绕第二圈。新增 3 条单测
- [x] 颜色：`rhythmRingColor(settings, band)` —— 常态 `primary`、偏长 `tertiary`、超期 `error`，`colorize=false` 一律 `primary`。**tertiary 是该方案的关键**：tonal spot 配方里它恒为主色 +60°，任何种子下都与主色不同色相；error 恒为红（色相 25 / 彩度 84）
- [x] 冗余编码：弧长（形状）→ 数字与单位（文字）→ 色相（只加强）；`clearAndSetSemantics` 给整块一句「距上次活动 17天，已超过你设定的长间隔」，避免读屏念零散数字
- [x] 顺带：`displayUnit` 之前定义了但全项目没人调用，现在把「天 / 周」显示在数字右下；`animateColorAsState` + spring 弧长，`rememberAnimationsEnabled()` 为 false 时用 `snap()`
- 验证：真机三档实测（17 天全红 / 10 天 tertiary 71% / 3 天 primary 21%）、深色 + 纯黑的轨道可见性、清空后空态；JVM 单测 60 项全绿
- 证据：`evidence/ring-design-proposal.png`（离线方案图）、`evidence/ring-01..05*.png`（真机）

## 2.12 节奏卡 1:1 复刻参考截图（2026-10-25）

- 目标：按用户提供的参考截图（另一应用 `centertable.ad`）**逐像素**复刻节奏卡的版面，**颜色仍由本项目的种子方案决定**
- 方法：参考图 1200×2670 / density 3.25；用 PIL 扫描亮度跳变定位卡片边框、圆环、文字墨迹框与分隔线，÷3.25 换算成 dp；实现后再对真机截图跑同一套量测脚本（`%TEMP%\measure_card.py`），逐项比 delta，迭代 4 轮收敛
- 量到的参数（dp）：卡片 337 宽 / 136 高、圆角 12、边框 1；圆环 60 外径 / 6 环宽、左内距 16；环与文字 16；文字列内距 16/12/14；标题→列 8、标签→值 5、列→分隔线 9、分隔线→底行 10；字号 标题 15 / 列标签 11 / 列值 15 / 底行 12 / 环内数字 24（= `headlineMedium` 原值）；信息图标 18dp 且比标题行中线低 5dp
- 收敛结果（真机 vs 参考，px）：卡宽 0、卡高 +1；标题 dx0/dy-1、列标签 dy-1、列值 dy-1、底行 dy0/+1、图标 dy-1 —— 全部 ≤1px（0.3dp）
- 残留差异只来自字体：数字与拉丁字符用 Plus Jakarta（参考图用系统字体），因此 `10月22日` 比 `10月19日` 宽 15px；繁体 `數` 比简体 `数` 宽 6px。这是字形差异，不是版面差异
- 副作用：环内不再显示「天/周」（参考稿没有），单位只在 `contentDescription` 里出现
- 证据：`evidence/ring-06-ref-card.png`（参考）、`ring-07-layout-dark.png`、`ring-08-layout-light.png`

## 2.13 修复「跟随壁纸」不生效（2026-10-25）

- 现象：切换多张壁纸，应用配色不变
- 诊断（真机 24129PN74C / Android 17 / API 37）：
  1. `cmd overlay list android` 显示壁纸配色覆盖层 `com.miui.wallpaper.overlay.customize` 是 **禁用**的；框架层 `android:color/system_accent*` 因此是 AOSP 默认值
  2. 实测：壁纸是洋红（`WallpaperManager.getWallpaperColors()` 返回 `#E86088`），而 `dynamicDarkColorScheme` 给的是蓝紫，`#BEC7D9` 与 AOSP 默认 secondary `#BEC6DC` 基本一致 → **这台机器上系统动态配色根本不跟壁纸**
  3. 另有本项目自己的 bug：`remember(seed, darkTheme, amoled, dynamicColor)` 里没有任何会随壁纸变化 key，即便配色调了也不会重算
  4. `WallpaperManager.getDrawable()` 需要 `READ_EXTERNAL_STORAGE`（实测 SecurityException）；`getWallpaperColors()` 不需要任何权限，且会触发系统现场提取
- [x] 取色改成：`getWallpaperColors(FLAG_SYSTEM).primaryColor` → 当作种子交给 `SeedScheme` 推导整套配色；取不到才回落到 `dynamicColorScheme`（API 31+）/ 品牌种子
- [x] 失效信号：`OnColorsChangedListener` + `ON_RESUME` 计数器 → 作为 `remember` 的 key；壁纸色缓存进 SharedPreferences（`theme` 文件），冷启动首帧即用，不闪
- [x] 顺带：偏好设置里的「色调预览」跟随壁纸时展示壁纸种子的梯子（不再混排方案角色）；壁纸圆点的读屏文案修正为 `prefs_color_wallpaper`
- 验证：真机实测 —— 深色 `#181113` / 浅色 `#FEF8F9` 均带壁纸的粉色；「恢复默认」回到薄荷（`#F3FCF9`），再点「跟随壁纸」回到粉色（`#FEF8F9`）；启动日志显示解析在首帧与 `ON_RESUME` 各跑一次
- 限制：MIUI 的换壁纸入口没有可用的 launcher activity，`am start` 打不开（`ACTION_CHANGE_WALLPAPER` / `SET_WALLPAPER` 都无法解析），所以「换完壁纸立即刷新」这一步只能靠 `ON_RESUME` 计数器的日志证据 + 代码路径确认，未做换壁纸的实拍对比
- 证据：`evidence/wallpaper-01-dark.png`、`wallpaper-02-light.png`

## 2.14 修复字典拖动时的「直角阴影」（2026-10-25）

- 现象：四个字典管理页（姿势 / 地点 / 性爱类型 / 情趣用品）按住行尾手柄拖动时，浮起卡片背后多出一个**直角矩形**灰边，还会压暗下一张卡片的上沿
- 根因：`DictionaryRow` 把 `shadowElevation` 加在**整行**的 `graphicsLayer` 上（行 = 卡片 + 左右各 16dp / 上下各 5dp 内边距），而 `graphicsLayer` 只在 `clip = true` 时才把 `shape` 写进 RenderNode 的 outline；`clip` 为 false 时投影用的是行边界的**直角矩形**。行内透明区域又透出这层投影，于是卡片四周露出一圈方角灰边
- [x] 修法：`graphicsLayer` 只留 `translationY`；投影改用 `Modifier.shadow(12.dp, cardShape)` 加在**卡片自身**（`padding` 之后、`clip` 之前），`shadow` 默认 `clip = true`，投影随 18dp 圆角
- 验证：真机 24129PN74C（1200×2670 / 520dpi）同一手势（`input motionevent` 按住第 7 行手柄下移 60px）新旧包对比 —— 旧包卡片外有直角灰框且压暗下一行，新包只有贴合圆角的柔和投影；拖动换位落点照常写库（自慰 ↔ 指交 对调后重新进页仍是新顺序），点击整行仍进编辑弹窗
- 回归：`assembleDebug` / `assembleRelease` 通过，`testDebugUnitTest` 全绿（本次只动 UI 层，未新增仪器用例）
- 证据：`evidence/dict-drag-shadow-before.png`、`dict-drag-shadow-after.png`、`dict-drag-shadow-compare.png`
- 发布：随 **v1.8.1**（versionCode 55，tag `v1.8.1`）发布；`CHANGELOG.md` / `更新日志.md` 已同步

## 2.15 修复日历筛选「图例方块 ↔ 下方选项」脱节（2026-10-30）

- 现象（用户真机截图 1200×2670）：筛选面板「已选 2/3」只画 1 枚紫色方块；「已选 3/3」画 2 枚一模一样的紫色方块；下方「自慰」没有颜色圆点，而伴侣 3 / 4 的圆点是紫 / 红。方块数量既不等于已选数，颜色也不跟选项走
- 根因（`CalendarScreen.kt` 的 `FilterSheet`）三处：
  1. 伴侣那枚方块恒取 `PartnerColors.palette.first()`，与已选几个、选了谁无关 → 选 2 个伴侣也只有 1 枚、且颜色跟选项无关
  2. 「自慰」把 `""` 传给 `forPartner`：`forPartner` 只判 `id == null`，空串走 `hashCode() % 5 == 0` → 取到 `palette[0]` 紫色；而月历里无伴侣记录画的是 `forPartner(null)` 的中性灰，两处不同色
  3. 伴侣选项圆点调用 `forPartner(id)` 没传 `lightTheme`，浅色主题下与环色不同源
- [x] 修法：新增 `FilterLegendSwatch` + `CalendarFilter.legendSwatches(partners, lightTheme)`，按「自慰 → 伴侣列表顺序」逐项生成（条数恒等于 `activeCount`），颜色统一走 `PartnerColors.forPartner`；`FilterSheet` 用 `FlowChips` 渲染图例（项多自动换行，不再固定 `Row`）；「自慰」选项补中性灰圆点、伴侣圆点补 `lightTheme`
- 验证：模拟器 Pixel_10_Pro（1280×2856 / 480dpi / API 37）建 3 个伴侣（3/4/5）实测 —— 选「4 + 5」→ 2 枚方块（金 / 品红）；再选「自慰」→ 3 枚（灰 / 金 / 品红），与选项圆点、月历环色逐项一致
- 回归：新增 `CalendarFilterLegendTest` 5 项（方块数 = 已选数、各伴侣独立取色、自慰为中性灰且不落入伴侣色板、顺序为自慰在前、深浅主题各取各的色板）；`testDebugUnitTest` 65 项全绿，`assembleDebug` 通过
- 证据：`evidence/filter-legend/filter-legend-after.png`（含 `filter-legend-2-selected.png` / `filter-legend-3-selected.png`）
- 已知同类现象（本次未改）：伴侣色由 `id.hashCode() % 5` 决定，5 色色板下不同伴侣可能撞同一颜色（本次模拟器里 3 和 4 都是金色）；改成按列表顺序取色会让颜色随排序 / 删除漂移，故暂不动
- 发布：随 **v1.8.2**（versionCode 56，tag `v1.8.2`）发布；`CHANGELOG.md` / `更新日志.md` 已同步

## 2.16 Material 3 Expressive 重构 + 壁纸三色取色（2026-11-28，v1.9.0）

- 依赖：compose-bom `2025.12.00 → 2026.09.00`（Compose 1.12.1）、`material3 1.4.0 → 1.5.0`。**坑**：BOM 2026.11.01 → Compose 1.13.0 要求 `compileSdk 37.1`，本机只有 37.0，会卡在 `assembleDebug` 的 aar-metadata 校验（`compileDebugKotlin` 不报），所以停在 2026.09.00
- 1.5.0 里 `MaterialExpressiveTheme` / `MotionScheme` / `MaterialShapes` / `Shape.morph` 都是公开 API；但 **`MaterialExpressiveTheme` 只注入 colorScheme + motionScheme**，shapes/typography 仍是基线默认（源码注释还留着 TODO），所以 expressive 的形状/字体必须自己补
- [x] 主题：`MaterialExpressiveTheme(scheme, MotionScheme.expressive(), shapes = AppShapes, typography = AppTypography)`；`Shapes` 补 `largeIncreased/extraLargeIncreased/extraExtraLarge` 并整体放大（8/12/18/26/32/22/40/48dp）；`Typography` 派生 15 组 `...Emphasized`
- [x] 颜色：`SeedScheme` 补齐 12 个 fixed 角色；`WallpaperSeed.kt` 升级为 `WallpaperPalette(primary, secondary, tertiary)`，secondary/tertiary 只借壁纸给出的色相（彩度仍 16/24），缓存仍写 SharedPreferences
- [x] 导航：顶角 32dp 浮起容器（`surfaceContainerHigh` + 1dp outline + tonal 3dp），条目用 `NavigationBar`。**踩坑**：`ShortNavigationBar` 在 1.5.0 上只渲染选中项（uiautomator 证实只有 1 个节点），换回 `NavigationBar` 解决；容器改为延伸到手势区，`navigationBarsPadding` 放在内层 `NavigationBar` 上
- [x] 组件层（6 个文件）：`SectionCard` 32dp + 可按压形变、`PresetChip` 选中长胶囊、`SettingSegmented` 改相连 `FilledTonalToggleButton`、`FormTextField/FormSelectField` 用 `shapes.large`、`Stepper` 用 `FilledTonalIconButton`、`StarRating` 弹跳、`RecordRowItem` 圆角 + 弹入、`AppBottomSheet` 顶部 `shapes.extraLarge` + 新 `rememberBottomSheetState`、`ColorWheel` 外发光
- [x] 共享骨架（`Common.kt`，本轮由主代理改）：`ScreenScaffold` 60dp 标题栏 + 强调体；`AppFab` 60dp、按下圆角 30→22dp + 弹簧 + 浅投影；`EmptyState` 重做为「圆底图标 + 强调文字 + 弹入」；`pressScale` 走 `fastSpatialSpec`
- [x] 日历：卡片圆角 `shapes.extraLarge`、选中格「方圆形」形变、筛选胶囊改 `secondaryContainer` 选中态、翻月过渡走 motionScheme
- [x] 记录/历史/统计/伴侣/字典/更多/偏好/锁屏/同步：由 3 个子代理分范围重构（详见 CHANGELOG 1.9.0 条目）
- 协作经验：3 个代理共用同一个 `app/build` 并发跑 Gradle 会互相破坏 KSP 缓存（`Storage corrupted` / `NoSuchFileException _Factory.java`）。有效做法是让代理只改代码、由主代理统一编译；代理若必须编译，先 `Remove-Item -Recurse -Force app/build/kspCaches` 再单次重试
- 验证：`assembleRelease` + 65 项 JVM 单测 + `compileDebugAndroidTestKotlin` 全绿；真机 24129PN74C 逐屏截图（浅/深色、日历/统计/伴侣空态/偏好/新增记录），截图存 `evidence/m3-expressive/`
- **安装踩坑**：设备上是 release 签名的 v1.8.2，`adb install` 调试包会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 且输出被过滤时容易漏看；本轮前半段的截图其实全是旧版。之后统一用 `assembleRelease` + 安装 release 包验证

## 2.17 修复「跟随壁纸」在部分 ROM 上完全不生色（2026-11-28，v1.9.1）

- 现象：真机换上红色主调的壁纸，应用颜色一点没变（仍是蓝紫）。
- 定位（三条证据）：
  1. `adb shell dumpsys wallpaper` → `isColorExtracted=false`（系统壁纸状态与 fallback 都是），`Lock wallpaper state` 为空 —— 这台 HyperOS 的 `WallpaperManagerService` 根本不提取壁纸配色；
  2. `settings get secure theme_customization_overlay_packages` → `color_source=home_wallpaper` 但 `_applied_timestamp` 停在一个月前，且 `com.miui.wallpaper.overlay.customize` 处于禁用（`[ ]`）—— 颜色提取被交给了 MIUI 主题管线，而那层覆盖包被关掉了；
  3. 应用日志 `WallpaperSeed: 系统未提供壁纸配色（ROM 未做颜色提取），沿用缓存 #90A8C8` —— `getWallpaperColors()` 恒为 null，代码静默回落到系统动态配色（固定蓝紫）。
- 修复思路：自动跟随在这种 ROM 上无解（读壁纸文件要 `READ_EXTERNAL_STORAGE`，为一个配色去要相册权限不可接受），所以给一条显式兜底：
  - `WallpaperSeed.systemWallpaperColorsAvailable(context)` 探测本机是否给壁纸配色；设置页据此显示原因 + 入口
  - `WallpaperSeed.importWallpaperPalette(context, uri)`：系统照片选择器（`ActivityResultContracts.PickVisualMedia`，**不需要任何权限**）选一张壁纸图片 → 解码（按 2 的幂降采样到长边 ≈512px）→ `SeedScheme.dominantPalette(pixels)` 抽色 → 存 prefs 并标记 `wallpaper_from_image`
  - `resolveWallpaperPalette` 优先返回图片取色的缓存，系统配色不再覆盖它
  - `wallpaperPaletteVersion`（Compose 全局 `mutableIntStateOf`）：照片选择器返回时不触发 `ON_RESUME`，靠它通知主题重读缓存
- `SeedScheme.dominantPalette`：LCh 里 24 个色相桶、以彩度为权重投票，跳过 L<12/94 与彩度<8 的像素；主色取票数最高桶，次/第三色再挑与已有色相隔 ≥35° 的桶；彩色像素少于 0.5% 返回 null（灰阶图不硬猜）
- 验证：5 项新单测（纯红→红、三色图次色隔开、灰阶→null、全透明→null、大面积色胜出）；真机端到端 —— 选红色图片后日志 `图片取色 P=#C81E28`，紧接着整个界面变红（日历/设置/导航全部换色），点「恢复自动」回落
- 坑：用 adb 点系统照片选择器时，`screencap` 生成的截图会被媒体库索引并排到最前，于是每次都选中了「自己截的图」（日志里能看出解码尺寸 150×333 = 1200×2670 降采样 8 倍）；调试时把截图写到 `/data/local/tmp` 而不是 `/sdcard`

## 2.18 同步页新增「备份文件恢复」：点按=本地、长按=云端（2026-11-29，v1.10.0）

- 需求：以前只能靠 WebDAV 自动拉取恢复，本地已有的备份 zip（导出的、或手动从云端下载的）在应用里没有入口；后来又明确成「点按选本地文件、长按从云端选」。
- 实现：
  - `WebDavSettingsScreen`：「从备份文件恢复」区块，入口是一个 `Surface + combinedClickable`（**不能用 OutlinedButton，按钮内部会吞掉长按手势**）
    - `onClick` → `ActivityResultContracts.OpenDocument(arrayOf("*/*"))`，SAF 选本地文件，不需要存储权限
    - `onLongClick` → `viewModel.loadRemoteBackups()` + 弹出 `RemoteBackupDialog`
  - `RemoteBackupDialog`：`LazyColumn` 列出云端备份（`current.zip` 在前 + `history/backup-*.zip` 按日期倒序），带日期与大小；底部「刷新 / 取消」；空/错误/加载三态
  - `WebDavSettingsViewModel`：`restoreFromFile(uri)`（读流复制到 `cacheDir/restore-pick.zip`，查 `OpenableColumns.DISPLAY_NAME` 做文案，`finally` 删临时文件）、`loadRemoteBackups()`、`restoreFromCloud(backup)`
  - `SyncManager.listRemoteBackups(config)`：一次 propfind 拿 `current.zip` + `history/` 目录；`restoreFromRemote(config, backup)`：下载到 `cacheDir/sync/restore-remote.zip` → 同一个 `mergeFromArchive`
  - 全部恢复路径与 `sync()` 共用 `mutex`，内部复用 `mergeFromArchive()`（逐行 LWW + 墓碑），**不清空数据**
  - `RestoreResult`：`Merged(changed)` / `InvalidArchive` / `Failure`；`BackupArchive.containsDb(file)` 只扫条目名，选错文件立刻提示
- 验证：
  - 单测：`containsDb` 四种输入；其它恢复语义由既有同步测试覆盖
  - 真机（本地）：`pm clear` 后恢复 → 「恢复并合并 12 项」，历史页记录全部回来
  - 真机（云端）：PC 上起最小 WebDAV 服务（`%TEMP%\dav_server.py`，支持 PROPFIND/GET/PUT/MKCOL/DELETE/MOVE）+ `adb reverse tcp:8765 tcp:8765`，URL 填 `http://127.0.0.1:8765/` → 长按弹出云端列表（current.zip / backup-20261128.zip / backup-20261127.zip）→ 选中恢复成功
- 踩坑（adb 验证专用）：
  - `input text` 遇到中文输入法会把 `:` `.` 转成全角（`：` `。`），URL 打不对；临时 `ime disable` 三个输入法、用硬件键盘输入，测完 `ime enable` + `ime set` 还原
  - `pm clear` 会连带清掉 `SecureStore` 里的 WebDAV 密码（不在备份包里），恢复备份后地址/账号回来了但密码必须重填
  - 备份包只含数据库 + 照片/头像，**不含**主题偏好（`theme` SharedPreferences）与 WebDAV 密码

## 2.19 恢复旧备份不再复活已删照片的文件（孤儿媒体文件，2026-11-29，v1.10.1）

- 问题：恢复 / 同步旧备份时，`BackupArchive.unpack()` 先把整包图片 / 头像解到 `filesDir`，再逐行 LWW 合并。本地已删除的照片行更新、不会被旧数据覆盖，但文件已经被写回磁盘 —— 没有任何行引用的孤儿 JPEG，页面上看不到却一直占空间；恢复期间 `filesDir` 还会短暂出现整包副本。
- 修复思路：**先合并数据库行，再按合并结果对账媒体文件**（不再整包解压）
  - `BackupArchive.unpackDb(zip, dbTarget)` 只解 `tracker.db`；`BackupArchive.extract(zip, targets)` 用 `ZipFile` 按条目名取需要的图片 / 头像，目标已存在且大小一致时跳过
  - `SyncManager.mergeFromArchive()` 合并完行后调 `reconcileMedia(archive, startedAt)`
    - 补：`deleted_at IS NULL` 的照片、仍被伴侣行引用的头像，本地缺文件时从包里解出（含「行在、文件丢」的中断自愈）
    - 删：`filesDir/images` / `filesDir/avatars` 里没有行引用的文件；每次同步开始 + 每次合并后各跑一遍（`NoChange` 路径也能清）；只删 10 分钟前就存在的文件，恢复 / 同步期间正在导入的新照片（文件先落盘、行后插入）不会被误删
  - `BackupMedia.sweep()` 承载纯文件清理逻辑（`\` → `/` 归一化、mtime 保护），JVM 可测
  - `SyncManager.relativeUnder()` 校验 `images/` `avatars/` 前缀并挡 `..`：备份包里的数据库不可信，别让媒体路径写出 `filesDir`
- 验证：
  - JVM 单测 76 项全绿（新增 `BackupMediaTest` 3 项；`BackupArchiveTest` 4 项含 `unpackDb` / `extract`）
  - 模拟器 Pixel_10_Pro（Android 17）`am instrument` **88 项全绿**：`SyncFlowTest` 11 项，新增 6 项——旧备份不复活已删照片文件 / 新照片与头像照常落盘 / 缺文件自愈 / 孤儿清理不误删新文件 / 彻底删除伴侣的头像不复活 / `NoChange` 同步也能回收孤儿文件
  - 真机 24129PN74C 装的是发布签名包，与 debug 测试包签名冲突，**没有**卸载重装（会清掉真机数据），仪器测试改在模拟器执行
- 坑：
  - `connectedDebugAndroidTest` 在真机上直接报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；测试包签名与已装发布包不同，别为了跑测试 uninstall 真机应用
  - 模拟器要加 `-PwithX86` 才产出 x86_64 debug 包；`am instrument -e class ...` 可只跑单个测试类，迭代快
  - 测试里换 `filesDir` 用 `ContextWrapper` 覆盖 `getFilesDir()`（数据库仍走真实路径），否则媒体对账会拿真机照片目录做实验
  - `archiveWith` 造远端库时 Room 懒打开，seed 为空也要读一次库，否则 db 文件不存在、打包报 `FileNotFoundException`

## 2.20 WebDAV 备份重构：单向备份 + 整包替换恢复（2026-11-29，v1.11.0，P0–P3）

- 背景：原实现是「多设备双向同步」（先下载整包 → 逐行 LWW → 再上传，墓碑 / ETag / 14 份全量快照）。在单设备备份场景下，它既没恢复设置（`settings` 表从未参与合并），也无法从旧备份找回已删记录（本地墓碑优先），还每次重传整个图库。
- 新语义：备份只写不读；恢复是显式、破坏性、可回滚的整包替换。UI 文案改为「备份 / 恢复」。
- 远端布局：`state/current.zip`（manifest + tracker.db + settings.properties + avatars/）+ `state/history/backup-*.zip` + `media/2026-11/<uuid>.jpg`。照片按文件增量上传，状态包最后上传作为提交点。
- 关键实现：
  - `BackupManager`：`backup()`（内容指纹跳过、照片增量、加密、原子 PUT+MOVE、历史保留）/ `restoreFromRemote()` / `restoreFromLocalFile()` / `fillMissingMedia()` / `sweepRemoteMedia()`
  - `SnapshotBuilder`：`VACUUM INTO` 一致快照；去掉墓碑 / `sync_meta` / `settings` 表；`settings.properties` 白名单；头像随包
  - `SettingsBackup`：`USER_PREF` / `DEVICE_ONLY` / `SECRET` 三分类，`sync.*` 状态与 `webdav.password` 永不进包；壁纸取色也纳入
  - 恢复：`BackupArchive.inspect()` 校验 `dbSha256` / `dbBytes` → Room 打开临时库并迁移 → 本地 pre-restore 快照（保留 3 份）→ `ATTACH` + 单事务整表替换 → 白名单设置替换 → 补头像 / 照片
  - `BackupCrypto`：AES-256-GCM + PBKDF2-HMAC-SHA256（120k），口令只在本机 `SecureStore`；解密手动 `update/doFinal`，避免 Android `CipherInputStream` 吞掉 tag 校验失败
  - `SyncScheduler` / `SyncWorker` / `MediaFillWorker`：自动备份沿用原触发（打开 / 定时 / 防抖），恢复后按需后台补图
  - `SettingsRepository` / 应用锁 / 模板仓库接 `SyncTrigger`：只改设置也会备份
- 删除：`SyncManager`、LWW 合并、墓碑依赖、ETag / If-Match、`dataVersion`、`Pulled` / `NoChange` 双结果、14 份全量快照、旧 `SyncFlowTest`
- 兼容性：按要求不做旧备份包兼容；旧的 `IntimateTracker/current.zip`、`history/*` 不再读取，也不自动删除
- 验证：
  - JVM 单测 86 项全绿（新增 `BackupArchiveTest` / `SettingsBackupTest` / `BackupStateStoreTest` / `BackupRetentionTest` / `BackupCryptoTest`）
  - 真机 24129PN74C 上全量仪器测试 **84 项全绿**；其中新增 `BackupFlowTest` 7 项：状态包与照片分开上传 / 无变化零 PUT / 只改设置也备份 / 替换恢复（软删行恢复、备份后新增行消失、设置回滚）/ 加密错误口令拒绝且恢复后保持加密 / 恢复后缺图补齐 / 只清无引用媒体
  - 真机端到端（本地 WebDAV，模拟 MOVE 覆盖返回 409、另起无 ETag 服务）：明文备份→新增记录→历史快照恢复（2→1）；加密备份（`ITB1`）→`pm clear`→同口令恢复成功且保持加密；无 ETag 服务备份→恢复（2→1）；空密码 WebDAV 可列出并恢复（截图 `evidence/v1.11-e2e-*.webp`）
- 文档：`docs/备份重构-实现说明.md`（设计、流程、安全、取舍、手工验收清单）

## 2.21 记录行标题与时刻（2026-11-29）

- 背景：无伴侣记录的标题是写死的「时刻」，既不是时间、也不提供任何信息；全 App 只有日期没有时分，同一天多条记录无法区分先后。
- 变更：
  - `RecordRowItem`：标题只回答「和谁」——伴侣名（多人用「、」连接）或「一个人」（`R.string.record_solo_title`）；副标题第一项改为 `HH:mm`，再接时长 / 地点 / 首个类型
  - 新增 `domain/RecordClock.kt`：`clock()` 展示、`localDate()` / `timeParts()` 取初始值、`atLocal()` 把「本地日期 + 时分」直接合成 timestamp（不再经过 UTC 零点）
  - 新增 `ui/component/DateTimePickerDialog.kt`：日期与时间合并成一个弹窗——自绘 7 列等宽月历（Material3 `DatePicker` 最小宽度 360dp，在 369dp 窄屏上会裁掉最后一列）+「设置时间」时 / 分 `VerticalPager` 滚轮（一屏 5 条、行高 34dp，甩动最多 3 格/次并逐格轻反馈）；年月直接做标题、点开是年 / 月滚轮弹层；月历用 `HorizontalPager` 左右滑动翻月（无箭头）；每格第二行显示节日 > 除夕 > 节气 > 农历日 / 月名
  - 新增 `domain/ChineseCalendar.kt`：节气用「寿星公式」+ 个别年份修正（C 值与修正表来自 MIT 的 chinese-days），农历用系统 ICU `ChineseCalendar`
  - `AddRecordScreen`：标题栏副标题显示「日期 · 时刻」，点整行打开合并弹窗；`RecordDetailScreen` 标题下补时刻
- 不做旧数据兼容：历史上被日期选择器写成 08:00 的记录不回填、不迁移（按本轮要求不考虑旧版本兼容）
- 验证：JVM 单测 105 项全绿（`RecordClockTest` 9 项 + `ChineseCalendarTest` 10 项，覆盖 2026 全年 24 个节气与 2026 雨水修正）；模拟器实测 11 / 12 / 1 月的农历、节气、节日均正确（`evidence/s31-datetime-picker.png`、年月弹层 `s31-month-picker.png`）；真机 24129PN74C（369dp 宽）7 列 + 农历行无裁切、滑动翻月与年月弹层正常
## 2.22 滚轮惯性 / 循环 / 3D（2026-11-29，v1.12.1）

- 背景：v1.12.0 的时分滚轮用 `VerticalPager`，松手后是「算目标页 → 弹过去」，快速短甩没有继续滑动的手感。
- 变更：`WheelColumn` 改为 `LazyColumn` + `snapFlingBehavior(SnapLayoutInfoProvider(state, Center), exponentialDecay(frictionMultiplier = 1.1f), spring(StiffnessMediumLow))`；选中项取离视口中心最近的一格，停稳后才回写并触发轻反馈。
- 为什么不用 `rememberSnapFlingBehavior` 直接用默认值：默认衰减（spline）在模拟器上一次短甩能冲到列表尽头，1.1 的指数衰减更接近「再走几格就停」。
- 验证：模拟器上同一手势的中间帧与最终帧不同（确实在松手后继续滚动），初始选中项仍居中；JVM 单测 105 项全绿；真机已装同版本测试包（未发新版本号）。
- 追加（同日）：时 / 分滚轮用 `Int.MAX_VALUE` 虚拟长度 + 取模做无限循环（23→00、59→00）；每格按离中心距离做 `rotationX` / `cameraDistance` / 缩放淡出的 3D 圆柱投影，时 / 分与年 / 月滚轮都是一屏 5 条（行高 34dp，首尾两行被透视压小）；年 / 月不循环、只上 3D。
- 已随 v1.12.1 发布。

## 2.23 筛选口径统一：一个人 = 自慰（2026-11-29，v1.13.0）

- 背景：日历 / 历史的「自慰」筛选与节奏卡的「排除只有自慰」都按字典类型名匹配，而统计卡按 `is_solo`。同一概念两套口径：没选类型的一人记录筛不出来，有伴侣但类型勾了自慰的记录反而被算进去，类型改名后筛选直接失效。
- 口径：`domain/WhoFilter.kt` 的 `matchesWho(partnerIds, onlySolo, recordPartnerIds)` 成为唯一判定——一个人 = 没有任何伴侣关联；日历 / 历史组内 OR（选一个人不再清掉伴侣）。`RecordListRow` / `CalendarEntry` 增加 `solo` 计算属性，筛选与图标共用。
- 筛选：日历 / 历史 chip「自慰」→「一个人」；筛选面板改用 `PartnerRepository.observeFilterable()`（含软删 / 归档、活着的排前面，标注「（已删除）」「（已归档）」），彻底删除的仍会从筛选剔除；日历选中日列表跟随筛选，空态区分「这天没有记录 / 没有符合筛选的记录」；命中日环色按图例选项顺序取第一个命中色（一个人在前）。
- 统计：`StatsTarget` 三态（全部 / 一个人 / 某个伴侣），`StatsDao` 21 条查询统一加 `:soloOnly`；「和谁的活动」排行在没有伴侣记录时也显示一个人；文案「所有伴侣」→「全部」、卡片 / 排行「自慰」→「一个人」。
- 节奏卡：删除「排除只有自慰的日子」（与「只算与伴侣」等价），`RhythmSettings.excludeSolo` / `KEY_EXCLUDE_SOLO` 及读写、UI、测试一并移除；老库孤儿键忽略，不做迁移（用户确认不考虑旧版兼容）。
- 图标：`RecordIcons.derive(..., solo)`，一个人且没选类型时 🖐️ 放第一位（自定义图标优先）；表单预览走 `AddRecordViewModel.previewIcon`，保存前后一致。
- 历史：筛选按钮加已选数量角标；`HistoryFilter.withStart/withEnd` 在区间反向时自动清掉另一端。
- 验证：JVM 单测 122 项全绿；`assembleDebug` / `assembleDebugAndroidTest` / `lintDebug` 通过。仪器测试改动：`StatsGoldenTest` 新增一个人筛选用例、`FilterPruneTest` 改为「软删 / 归档保留、彻底删除剔除」、`RhythmSettingsPersistenceTest` 移除 excludeSolo。
- 未做：已彻底删除伴侣的幽灵 chip（父行已物理删行，筛选面板不显示）；统计下拉仍只列活跃伴侣。
- 已随 v1.13.0 发布。

## 2.24 主动方新增「自然发生」（2026-11-30，v1.14.0）

- 背景：主动方原本只有 我 / 伴侣 / 双方，遇到「没有明确的发起方、顺其自然」的记录只能留空，和「没填」混在一起。
- 变更：`Initiator` 增加 `NATURAL`（自然发生）；记录表单下拉、详情页、统计「主动方」页签与标签同步；统计页环形图补第 4 个颜色。
- 兼容：枚举按名字存 TEXT，无数据库迁移；旧记录 / 旧模板不受影响；旧版本 App 读到 `NATURAL` 会崩（按「不考虑旧版兼容」处理）。
- 测试：新增 `InitiatorLabelsTest`，锁住「枚举值 ↔ 统计标签」一一对应，避免新增值从主动方统计里静默消失。
- 验证：JVM 单测 124 项全绿；仪器测试 90 项全绿；已随 v1.14.0 发布。

## 2.25 内置姿势 / 精简地点 / 移除强度（2026-11-30，v1.14.0，DB v5）

- 背景：姿势字典一直为空、地点列表偏长且含不少罕见场景；姿势强度是用户不需要的字段。本次恢复 12 个默认姿势、把地点精简到 16 个常见场景、删掉强度。
- 数据：`SeedData.positions` 12 项（id `pos_101…pos_112`，无强度）；`SeedData.locations` 16 项（稳定 id：保留项沿用 `loc_001…loc_023`，新增项 `loc_024…loc_029`）。
- 种子：`Seeder` 对地点 / 姿势改为「按 id 补齐缺失项」；`cleanupLegacyBuiltins` 软删不在当前列表里的旧内置地点 / 姿势，保护新默认项不被误删；用户自建、同名（未删）、已删、墓碑项都不覆盖 / 不复活；新项排序追加到现有列表末尾。
- 强度移除：`PositionEntity.intensity`、`DictionaryItem.intensity`、字典编辑弹窗 / 列表副标题 / 表单强度 UI、`Intensity` 枚举与文案全部删除；DB v4 → v5 用 `MIGRATION_4_5` 重建 `position` 表（SQLite API 26 不支持 DROP COLUMN），旧强度值直接丢弃。
- 兼容：按「不考虑旧版兼容」处理——旧 App 读不了 `NATURAL`，旧备份里的 `position.intensity` 不做转换；当前数据库通过迁移保留其余字段与关联。
- 测试：`SeedDataTest` 断言 10/16/12、名称唯一、id 唯一；`DatabaseTest` 断言首启 10/16/12、幂等、旧内置地点 / 姿势软删且新种子保留；`DictionaryRepositoryTest` 断言删掉的内置不重种、同名自建优先；`MigrationTest` 新增 4→5（行 / 备注保留、intensity 列消失）。
- 验证：JVM 单测 124 项全绿；仪器测试 90 项全绿（含 v4→v5 迁移）；已随 v1.14.0 发布。

## 3. 剩余事项（2026-10-24 按代码核对后重写）
> 旧版本节停留在 S1 阶段。核对后确认已落地、可从待办移除的：S2/S3/S4 全部功能、伴侣头像（导入/中心裁切 512px/更换/移除）、
> 简化输入（已改为记录表单内 `SimplifiedInputSheet`）、偏好设置、应用锁、WebDAV、导出/清空、Room v2 迁移、应用图标。
>
> 2026-10-24 已修文档：`prd-v1.1.md` 表数 13 → **16**、种子 11/23/6 → **10/23/0**、§4.1 类型清单（去「主动/被动」、补「乳交」）、
> §5.8 简化输入形态（表单内弹层）；`README.md`「已知限制」按实际重写（删 Room v1 / 头像 / 删照片三条过期项）。
>
> 下表只保留**尚未处理**的项。

| 事项 | 现状 / 依据 |
|---|---|
| ~~应用内语言切换~~ | **不做多语言**（v1.6.0 决定），从待办移除 |
| 产物 / 包体配置 | 仅 `arm64-v8a`（`splits.abi`，可 `-PwithX86` 额外出 x86_64）；未开 R8/minify |
| 生物识别成功路径 | 仍缺真机验证记录（instrumentation 不覆盖 BiometricPrompt） |
| 未引用文案 | `more_simplified` / `simplified_hint` / `simplified_min` 仅定义未被引用（grep 确认）→ 可选清理 |

## 4. 关键文件路径

```
<repo-root>\
├── prd.md                      # 原始需求 v0（保留追溯，不再作为开发依据）
├── prd-v1.1.md                 # ★ 当前开发规格（唯一事实来源）
├── 可行性分析.md                 # 环境/依赖/口径/风险分析
├── README.md                   # 项目状态、技术栈、构建方式、隐私声明
├── TASK_STATE.md               # 本文件
├── settings.gradle.kts / build.gradle.kts / gradle.properties / local.properties
├── gradle/libs.versions.toml   # 版本锁定
├── app/build.gradle.kts        # compileSdk 37 / minSdk 26 / targetSdk 36
├── app/schemas/.../1.json      # Room schema（迁移基线，勿删）
├── app/src/main/java/com/mysecret/intimatetracker/
│   ├── MainActivity.kt / TrackerApp.kt
│   ├── domain/model/Enums.kt
│   ├── data/db/{Entities,Daos,AppDatabase,Seed}.kt
│   ├── data/repo/{PartnerRepository,DictionaryRepository}.kt
│   ├── di/DatabaseModule.kt
│   └── ui/{theme,navigation,component,calendar,history,stats,partner,dictionary,more}/
├── app/src/test/.../SeedDataTest.kt
├── app/src/androidTest/.../DatabaseTest.kt
└── evidence/{probe-run-api37.png, s1/*.png}
```

## 5. 已修改 / 新增文件（S1 范围）

- 新增：`settings.gradle.kts`、`build.gradle.kts`、`gradle.properties`、`gradle/libs.versions.toml`、`gradlew(.bat)`、`gradle/wrapper/*`
- 新增：`app/build.gradle.kts`、`app/src/main/AndroidManifest.xml`、`app/src/main/res/values/{strings,colors,themes}.xml`
- 新增：Kotlin 源码 18 个（见上目录树）、`app/schemas/…/1.json`
- 新增：`app/src/test/.../SeedDataTest.kt`、`app/src/androidTest/.../DatabaseTest.kt`
- 新增：`evidence/s1/*.png`（8 张）、`README.md`、`TASK_STATE.md`
- 修改：`.gitignore`（排除 `build/`、`local.properties`、`*.apk`）、`.gitattributes`
- 注意：`local.properties` 含本机 SDK 路径，**不入库**

## 6. 验证命令（Windows / PowerShell）

```powershell
# 环境（每次新会话先设）
$env:JAVA_HOME="E:\Program Files\Android\Android Studio\jbr"

# 构建
.\gradlew.bat assembleDebug --console=plain
# 产物：app/build/outputs/apk/debug/app-debug.apk（约 18.9MB）

# JVM 单测（57 项）
.\gradlew.bat testDebugUnitTest --console=plain

# 仪器测试（82 项：DatabaseTest 7 + PhotoRepositoryTest 3 + RecordRepositoryTest 8 + RhythmSettingsPersistenceTest 3 + SettingsAndTemplateTest 5 + StatsGoldenTest 6 + SyncFlowTest 5 + WebDavClientTest 4 + DictionaryRepositoryTest 18 + DeletedItemsConsistencyTest 5 + FilterPruneTest 9 + MigrationTest 3 + HistoryTruthPurgeTest 6）
# 真机：先 adb devices 确认在线；MIUI 会弹「USB 安装提示」，须在 10 秒内点「继续安装」，否则安装阶段失败
# 模拟器：
$sdk="$env:LOCALAPPDATA\Android\Sdk"
Start-Process "$sdk\emulator\emulator.exe" -ArgumentList "-avd","Pixel_10_Pro","-no-window","-no-audio","-no-snapshot","-no-boot-anim","-gpu","swiftshader_indirect"
& "$sdk\platform-tools\adb.exe" wait-for-device
.\gradlew.bat connectedDebugAndroidTest --console=plain

# 装机 + 截图
& "$sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
& "$sdk\platform-tools\adb.exe" shell am start -n com.mysecret.intimatetracker/.MainActivity
& "$sdk\platform-tools\adb.exe" exec-out screencap -p > evidence\shot.png

# UI 元素定位（拿准确坐标用）
& "$sdk\platform-tools\adb.exe" shell uiautomator dump /sdcard/ui.xml
& "$sdk\platform-tools\adb.exe" pull /sdcard/ui.xml ui.xml

# 推送
git add -A; git commit -m "..."; git push
```

## 7. 当前错误 / 风险

| 类别 | 说明 |
|---|---|
| 环境 | `C:\Program Files\Java\jdk-17.0.5` 是空壳（无 bin），必须用 `E:\...\Android Studio\jbr`；`gradle.properties` 已固定 |
| 环境 | 本机默认沙箱会拦截 git 的 schannel 和 Gradle 写盘；当前会话已是 danger-full-access，新会话若回退需重新申请 |
| 编译告警 | `hiltViewModel` 提示迁移到 `androidx.hilt.lifecycle.viewmodel.compose`（未处理，不影响构建）；`TabRow` 已换 `PrimaryTabRow` |
| 外观 | `material3 1.4.0` 的 `MaterialExpressiveTheme` / `MotionScheme` 仍是 `internal`，不能直接用；想要表达式动效得先升 Compose BOM（Vector 用的是更新版本）。当前只换色板 / 形状 / 字距 |
| 外观 | 跟随壁纸取色需 API 31+（`minSdk 26`），低于此版本自动回落到种子色；`dynamic*ColorScheme` 已用就地 `Build.VERSION.SDK_INT` 守卫（lint 友好） |
| 数据 | 关联表只对 `record` 级联；伴侣 / 字典行被物理删除后**关联与名字快照保留**（v4 历史真相，`HistoryTruthPurgeTest` 锁定）；软删同样保留 |
| 迁移 | DB version=5，迁移集中在 `Migrations.kt`（`Migrations.ALL`），schema 已导出 `1.json` ~ `5.json`；再加列必须补 Migration 并导出 schema |
| 测试 | 2026-10-25 真机 24129PN74C（Android 17）+ 模拟器 Pixel_10_Pro：`connectedDebugAndroidTest` 各 82 项全绿（0 failure）；JVM 57 项全绿 |
| 测试（真机） | MIUI 每次 ADB 安装弹「USB 安装提示」，10 秒内不点「继续安装」即 `INSTALL_FAILED_USER_RESTRICTED`；跑 `connectedDebugAndroidTest` 需盯手机确认 |
| 数据 | pm clear 后旧记录仍可能出现（WAL/文件残留），验证前用 **卸载重装** 才是干净状态 |
| 隐私 | 真实记录、昵称与照片**禁止入库** |

## 8. 下一步建议

1. **回归口径**：改动后跑 `.\gradlew.bat testDebugUnitTest`（57 项）+ 仪器测试（82 项；真机注意 MIUI 安装弹框，模拟器可用 `am instrument`）；数据层改动务必跑 `MigrationTest`
2. **保持文档同步**：功能或数据模型再变时同步 `prd-v1.1.md` / `README.md` / 本文件（2026-10-25 已按 DB v4 同步一轮）
3. **发版**：`powershell -ExecutionPolicy Bypass -File tools\publish_release.ps1 -Version vX.Y.Z`，同步更新 `CHANGELOG.md` / `更新日志.md` 并打 `vX.Y.Z` tag
4. **可选增强**：开 R8 + 体积优化、补 x86_64 包、语言切换接系统 API、生物识别真机验证、清理未引用文案
