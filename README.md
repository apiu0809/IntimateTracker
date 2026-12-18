# Intimate Tracker · 亲密记录

个人私密行为记录 App（Android / Kotlin / Jetpack Compose）。本地优先，数据只存本机；可选 WebDAV 加密备份。

> 本项目为个人作品；仓库内不含任何真实照片、伴侣昵称、账号、设备标识或签名密钥。

## 当前版本

**v2.1.1**（versionCode 74，数据库 v8，2026-12-18）。上一发布：**v2.1.0**（versionCode 73，数据库 v8，2026-12-18）。

v2.0.0 为**架构改造版本**：数据库 **v8 全新安装基线**；历史真相改为「label 即真相」；日历 / 历史 / 统计统一「和谁」多选模型（`WhoSelection`），统计改为一次范围加载 + 纯 `StatsReport`；本地日期换算、日/月/自订范围、统计期间与上一区间、DatePicker UTC 桥接统一为 `LocalTime` module（时钟经 `Clock` seam 注入）；记录表单的 14 字段目录、草稿、可见性、幽灵项、图标推导与表单 ↔ 草稿转换统一为 `RecordEditor` module（标签 / 图标只在 `RecordFieldUi` 定义一次）；照片的在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被引用统一为媒体清单 module（`MediaManifest` + `MediaLedger`），备份与媒体时间也接入 `LocalTime`；`record.is_solo` 已删除，一个人由伴侣关联推导。**这是破坏性基线变更**：旧库（DB v7 及更早）不迁移、旧备份不恢复，安装前必须清除应用数据或重装。决策见 [`docs/adr/`](docs/adr/)，术语见 [`GLOSSARY.md`](GLOSSARY.md)。

v2.1.0 为**相册体验版本**：全屏照片查看器改为与页面同窗口的浮层——常规态跟随主题背景并与状态栏融为一体，单击进入纯黑沉浸态；支持双击 1×↔2×（点击处锚点）、双指 1–6×、放大平移、边缘续拉翻页，以及相册 / 记录详情两处 hero 进出场。相册网格改为四档双指捏合（日视图 4 列默认 / 日视图 5 列 / 月视图 8 列 / 年视图 16 列），分组标题吸顶、锚点、本次运行内档位保持、按压 / 占位淡入 / 筛选过渡。数据库仍为 v8 基线、备份格式不变，可从 v2.0.0 直接覆盖升级。

v2.1.1 为**查看器体验修复**：照片在常规态与沉浸态共用同一个整屏 `Fit` 视口（单击切换不再缩放 / 位移 / 抖动，两种状态一样贴边）；顶部 / 底部 UI 改为悬浮在照片上一层的渐变蒙层（状态栏下 60dp 工具栏 + 底部渐变托底 + 日期），hero 层位于 UI 层下方。

文档按用途拆开，日常开发只需要前 3 行：

| 文档 | 用途 | 何时读 |
|---|---|---|
| [`README.md`](README.md) | 项目概览、构建、发布 | 每次 |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | **当前实现规格**（数据不变量、统计口径、备份语义） | 改功能/数据前 |
| [`TASK_STATE.md`](TASK_STATE.md) | 当前交接状态、验证命令、风险 | 接手/继续工作 |
| [`GLOSSARY.md`](GLOSSARY.md) | 领域术语与 module 边界 | 改历史真相 / 筛选 / 表单 / 备份前 |
| [`docs/adr/`](docs/adr/) | 不可逆架构决策 | 想推翻既有设计前 |
| [`docs/HISTORY.md`](docs/HISTORY.md) | 重大版本与架构转折 | 查「为什么这样」 |
| [`CHANGELOG.md`](CHANGELOG.md) | 逐版本完整历史（同时是应用内更新日志） | 发版/查旧版本 |
| [`docs/DB_MIGRATION.md`](docs/DB_MIGRATION.md) | 改 schema 的操作手册 | 改数据库 |
| [`docs/备份重构-实现说明.md`](docs/备份重构-实现说明.md) | 备份/恢复设计与验收 | 改备份 |

> 早期 `prd.md` / `prd-v1.1.md` 已退役（内容含大量已移除功能），原文在 git 历史提交 `e806f8f`。

## 已实现功能

- **日历**：月历左右滑动翻月；筛选「和谁」（一个人 + 多选可筛选伴侣，含已删 / 已归档；组内 OR；与历史 / 统计共用 5 色槽位、最多 5 项模型）；日期按记录图标高亮（最多 2 个），点击查看当日记录
- **节奏卡**：距上次天数 / 上次记录 / 通常间隔 / 最长间隔，进度环按长间隔阈值着色；点开看星期分布；7 项自定义（配色、中性上限、长间隔、周单位、只算与伴侣、统计范围、显示最长间隔）
- **记录**：14 字段表单（字段目录、草稿、可见性、幽灵项、图标推导与表单 ↔ 草稿转换由 `RecordEditor` module 拥有，表单 / 简化输入 / 详情共用同一份标签与图标映射）；日期 + 时分在同一个弹窗选择（自绘月历 + 滚轮，含农历/节气/节日）；照片多选压缩；自定义图标；简化输入底部面板（至少保留 2 项）；只读详情 + 修改 / 删除；编辑时保留已删 / 已彻底删除的历史已选项（幽灵），保存不丢关联
- **历史**：按月/日分组的活动列表 + 四档双指相册（日 4 默认 / 日 5 / 月 8 / 年 16，分组标题吸顶，缩略图按压 / 占位淡入 / 筛选过渡；点开为全屏查看器：照片整屏 Fit，顶部渐变蒙层 + 工具栏 / 底部渐变托底 + 日期悬浮在照片上；单击纯黑沉浸 / 双击 2× / 双指 1–6× / 放大平移与边缘续拉 / hero 进出）；日期范围 + 和谁（`WhoSelection`，与日历 / 统计共用 5 色槽位模型）筛选同时作用于活动和相册，按钮带已选数量角标（日期范围算 1 项 + 和谁已选数）；记录 / 日历 / 详情里的字典项只显示名字（不再标「（已删除）」）
- **统计**：9 页签；期间 6 种（最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间），期间与上一区间由 `LocalTime.statsWindow` 按本地日界计算（自订对比取紧邻其前、相同本地日数）；和谁多选（一个人 + 可筛选伴侣；无选择 = 全部；与日历 / 历史共用 5 色槽位模型）；11 张总览卡、排行、月度柱图、星期分布；字典排行按归一化名字合并同名项（旧项 + 同名新项一行；同一条记录只计一次），分母口径不变（类型 = 全部记录，地点 / 姿势 / 情趣用品 = 有该关联的记录数）；伴侣人数 / 排行计入作用域内仍有 partner 行的伴侣（含已删 / 已归档；已删带「（已删除）」、已归档不带），彻底删除不计入；实现为 3 条范围加载 + 纯 `StatsReport`
- **伴侣**：9 种关系类型、性别、备注、头像；归档；软删与恢复；彻底删除只删伴侣本身，历史关联与 label 保留（记录 / 详情里标「（已删除）」，筛选面板标「（已删除）/（已归档）」）；不再写墓碑
- **字典**：性爱类型 / 地点 / 姿势 / 情趣用品统一管理；平铺卡片 + 行尾手柄拖拽排序；新增、编辑、软删、恢复、彻底删除。同类内名称唯一（在用 + 已删除都占名，彻底删除后才释放）；新增命中在用同名只能「去编辑它 / 取消」，命中已删除同名只能「恢复它 / 取消」；编辑改名重名只能返回修改；不提供「仍要新建 / 仍然保存」。彻底删除后重建同名项（新 id）不会串到旧记录
- **默认项**：首次安装写入 10 个类型、16 个地点、12 个姿势、0 个玩具；启动、升级、恢复备份都不再自动补种或清理旧内置；清空所有数据后字典为空、重启仍为空。字典页「恢复默认项」手动补齐缺失且名称未被占用的默认名（新 id、不复活旧 id、不覆盖已有项、已删同名跳过并提示可恢复；改过名的默认项按新名保留，原默认名按缺失补回新 id）
- **备份**：WebDAV 单设备单向备份 + 整包替换恢复（= 还原备份那一刻：删除后的新备份不带回，删除前的旧备份可带回；恢复后不自动补默认项；只恢复当前 DB v8 基线备份，旧版本备份拒绝恢复）。状态包（数据库 + 设置 + 头像；数据库已无墓碑表）+ 照片按文件增量（媒体清单 module 统一在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被引用；索引丢失时自动补传；补图只把真正补回的文件记入索引）；内容没变时零上传（仅状态目录探测）；历史保留 7 日 + 4 周 + 3 月；恢复前自动留本地快照（3 份）；缺图后台 / 手动补齐；云端孤儿照片仅手动清理（读全部快照引用，任一不可读 / 无快照 / 加密缺口令即中止）；手动导出只带在册且本机存在的照片 + 头像；可选 AES-GCM 加密；自动备份（打开 App / 15 分钟–每天定时 / 修改后防抖），可限制仅 Wi-Fi / 仅充电
- **安全**：生物识别 / 设备凭据应用锁、`FLAG_SECURE`、后台 5 分钟重新上锁、WebDAV 密码加密存储
- **外观**：黑灰底白色日历+心形图标；一个种子色推导整套 Material 3 配色（8 个预设 + 色轮 + Android 12+ 跟随壁纸/图片取色）；深色 / 浅色 / 跟随系统；纯黑（OLED）开关
- **数据**：导出 zip 到下载目录（Android 10+）、详情页删除单张照片；关于页清空全部数据（清空后字典保持为空）；WebDAV 云端孤儿照片手动清理
- **关于**：数据与隐私说明、按版本折叠的更新日志、开源许可、GitHub 检查更新、崩溃日志查看 / 复制 / 清空
- **语言**：仅简体中文，不做多语言

## 关键决策

1. **范围裁剪**：只做本地记录与 WebDAV 备份，不引入账号体系、云服务与任何增值模块
2. **不存卡路里**：不存、不算、不显示
3. **备份单向、恢复替换**：单设备备份，不做多设备合并。远端 `state/current.zip`（数据库 + 设置 + 头像）+ `media/`（照片按文件增量）；恢复用 ATTACH 整表替换并自动留本地快照，详见 [`docs/备份重构-实现说明.md`](docs/备份重构-实现说明.md)
4. **只做简体中文**，不做 i18n（v1.6.0 起移除英文资源）
5. **历史真相**：删除词条（伴侣 / 字典项）不删除历史关联——关联行的 `label` 就是历史展示名，由 `HistoryTruth` module 在写入 / 改名时维护，读取直接使用、不再回查父行当前名；彻底删除父行也不 CASCADE。字典项在记录 / 日历 / 详情 / 统计中只显示名字（不再标「（已删除）」），统计按归一化名称合并同名项；伴侣仍保留「已删除」标记，筛选面板另标「已归档」。彻底删除只释放字典名称、不写墓碑；备份是整包快照，删除后的新备份不带回、删除前的旧备份可带回。见 [ADR-0002](docs/adr/0002-history-truth-label-authority.md)
6. **字典统一与名称唯一**：四类字典共用 `dictionary_item`，四张字典关联合并为 `record_dictionary_ref`；名称同类唯一（在用 + 已删除都占名，彻底删除释放）；默认项只在首次建库写入，想补回由字典页「恢复默认项」手动触发，不再启动补种
7. **和谁选择统一**：日历 / 历史 / 统计共用 `WhoSelection`（一个人 + 可筛选伴侣；5 色槽位、最多 5 项；无选择 = 全部；多选 = OR）；`record.is_solo` 删除，一个人由伴侣关联推导；统计改为 3 条范围加载 + 纯 `StatsReport`，已删 / 已归档伴侣计入伴侣人数与排行（已删带标记、已归档不带），彻底删除不计入。见 [ADR-0003](docs/adr/0003-unified-who-selection.md)
8. **本地时间统一**：`RecordClock` 深化为 `LocalTime` module；epoch ↔ 本地日期、日/月/自订范围、6 种统计期间与上一区间、DatePicker UTC 桥接只由它定义；日终按次日本地 00:00 - 1ms（跨 DST 正确），系统时钟藏在 `Clock` seam 后（测试注入固定时钟）；格式化留在 UI。见 [ADR-0004](docs/adr/0004-local-time-module.md)
9. **记录编辑器统一**：14 字段目录、`RecordForm` 草稿、`RecordDraft` 写入形状、可见性 ≥2、幽灵项合并、图标推导与双向转换收拢为 `RecordEditor` module；字段标签与图标只在 `RecordFieldUi` 定义一次，表单 / 简化输入 / 详情按目录渲染；简化输入里的「记录图示」统一为「记录图标」。见 [ADR-0005](docs/adr/0005-record-editor-module.md)
10. **备份媒体清单统一**：照片在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被快照引用收拢为 `MediaManifest` + `MediaLedger` module；`BackupManager` / `SnapshotBuilder` / `ExportManager` 退为 adapter；手动导出只带在册且本机存在的照片；清理按「当前在册 ∪ 全部快照在册」fail-closed；备份格式（format 3 / DB v8）不变；备份 / 媒体命名与时间戳接入 `LocalTime`。见 [ADR-0006](docs/adr/0006-backup-media-manifest.md)
11. **相册查看器与四档网格**：缩放 / 双击 / 平移 / 翻页边界数学只在 `domain/PhotoZoom.kt`；四档进度 ↔ 列数 / 间距 / 分组与中文标题只在 `domain/AlbumTimeline.kt`；查看器是 `AppNav` 持有的同窗口全屏浮层（非 Dialog），相册与记录详情两处入口共用；照片视口两种状态都固定整屏 `Fit`（不按 UI 高度重排），顶栏 / 日期为悬浮渐变层、hero 在 UI 层下方；底部日期统一用记录日期；相册档位存 `HistoryViewModel`（本次运行内保持，重启回默认 4 列）。

## 技术栈

| 项 | 版本 |
|---|---|
| AGP | 9.2.1 |
| Gradle | 9.4.1 |
| Kotlin | 2.2.10（AGP 9 内建，勿再加 `kotlin-android` 插件） |
| Compose BOM / material3 | 2026.09.00 / 1.5.0 |
| Room | 2.8.5（KSP 2.2.10-2.0.2） |
| Hilt / WorkManager | 2.60.1 / 2.10.0 |
| Coil / OkHttp / Biometric / ExifInterface | 3.3.0 / 4.12.0 / 1.1.0 / 1.4.1 |
| compileSdk / targetSdk / minSdk | 37 / 36 / 26 |

## 本地构建与测试

```powershell
$env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"   # JDK 21
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest          # JVM 单测
.\gradlew.bat lintDebug
.\gradlew.bat connectedDebugAndroidTest  # 仪器测试（需模拟器/真机）
.\gradlew.bat assembleRelease            # 签名包，见下
```

当前无迁移用例；v8 之后若重新引入 schema 迁移，再按 `docs/DB_MIGRATION.md` 补 `MigrationTest`。测试类与用例数量随版本变化，以 `app/src/test`、`app/src/androidTest` 实际文件为准，本文不硬编码。

`gradle.properties` 必需项（KSP 与 AGP 9 内建 Kotlin 共存）：

```properties
android.disallowKotlinSourceSets=false
```

release 签名读取根目录 `keystore.properties`（不入库）：

```properties
storeFile=keystore/release.jks
storePassword=******
keyAlias=intimatetracker
keyPassword=******
```

## 发布 Release

```powershell
powershell -ExecutionPolicy Bypass -File tools\publish_release.ps1 -Version v2.0.0
```

（示例为当前版本；发版时替换为当次版本号。）脚本会从 `CHANGELOG.md` 提取对应小节生成 notes，创建或更新 Release，并上传 `releases/IntimateTracker-vX.Y.Z-arm64-v8a.apk`。加 `-Draft` 建草稿，加 `-SkipAsset` 只改说明。

每次发版固定为：改 `versionCode` / `versionName` → 更新 `CHANGELOG.md` → 单测 → `assembleRelease` → `git commit` + `tag` + `push` → 发布 Release。

## 目录

```
.
├── app/                     # Android 应用（Compose + Room + Hilt）
├── gradle/                  # 版本目录与 wrapper
├── tools/                   # publish_release.ps1 / generate_icon.py / test_webdav.py
├── docs/                    # ARCHITECTURE / HISTORY / DB_MIGRATION / 备份重构
├── icon-design/             # 图标源图与最终预览（可重跑 tools/generate_icon.py）
├── CHANGELOG.md             # 完整技术变更记录（打包进 APK）
├── TASK_STATE.md            # 当前交接状态
├── releases/                # 本地 release APK（不入库）
└── evidence/                # 历史版本验证截图
```

## 数据

**7 张表**（Room v8 全新基线；当前无迁移链，schema 导出至 `app/schemas/.../8.json`）：

- 主表：`partner`、`dictionary_item`、`record`、`photo`、`settings`；关联表：`record_partner_cross_ref`、`record_dictionary_ref`
- 四类字典统一在 `dictionary_item`（`kind` 区分类型 / 姿势 / 情趣用品 / 地点），名称同类唯一（DB 唯一索引 `(kind, name_key)`，在用 + 已删除都占名，彻底删除后释放）
- 关联表只对 `record` 级联，关联行带 `label`（历史展示名，写入 / 改名时同步）；`record` 不存 `is_solo`，一个人由 partner 关联推导；照片行含 `updated_at` 并参与备份；业务数据软删除
- 默认项只在首次建库写入（10 类型 / 16 地点 / 12 姿势 / 0 玩具），之后启动、升级、恢复都不再自动补齐或清理；「恢复默认项」由字典页手动触发
- v8 全新基线只保留当前 7 张表；旧表 / 墓碑 / 兼容列不再存在。旧版本迁移链与旧备份恢复路径已删除，不再保留旧版兼容包袱
- 关系类型、性别、主动方、防护均为枚举

## 版本与提交约定

| 场景 | 做法 |
|---|---|
| 完成一处可运行的改动 | 立即 commit，不攒着 |
| 提交信息 | `type(scope): 中文摘要`，type ∈ feat / fix / docs / build / refactor / test |
| 发版 | 版本号 + `git tag -a vX.Y.Z` + release APK + 更新 CHANGELOG |
| 推送 | `git push`；偶发 `RPC failed` 时用 `git -c http.version=HTTP/1.1 push` 重试 |
| 文档 | 功能/数据/备份语义变更时同步 `docs/ARCHITECTURE.md`，重大转折写入 `docs/HISTORY.md` |

### 不入库

`.gitignore` 已排除：`keystore/`、`keystore.properties`、`*.apk`、`local.properties`、`build/`、`.gradle/`、`*.log`。

⚠️ **`keystore/release.jks` + `keystore.properties` 必须单独备份**，丢失将无法发布覆盖升级的版本。

## 已知限制

- 仅提供 `arm64-v8a`（调试可用 `-PwithX86` 额外出 x86_64 包）；release 已开启 R8 代码/资源裁剪，但关闭混淆（崩溃堆栈可读；APK 体积随版本变化）
- **全新安装基线**：DB v8 不迁移旧库（DB v7 及更早），旧安装需清除应用数据或重装；旧版本备份不再恢复，只接受当前 DB v8 基线备份。v2.0.0 首次发布 v8 基线；开发期内删除了 `record.is_solo`，此前生成的含 `is_solo` 的 v8 库同样不兼容，需清除应用数据或重装
- v8 之后重新修改 schema 时，从 v8 起恢复“显式迁移 + `MigrationTest`”的流程，规则见 [`docs/DB_MIGRATION.md`](docs/DB_MIGRATION.md)
- 备份是单设备语义，不做多设备合并/冲突解决
- 导出到系统下载目录要求 Android 10+
- 「跟随壁纸」取色依赖 ROM 是否提供壁纸代表色；不提供时可在偏好设置里选图片取色
- 生物识别成功路径无自动化覆盖（instrumentation 不触达 `BiometricPrompt`）；v2.0.0 已在真机手测通过，后续版本仍需真机手测
- 全屏查看器首次进入沉浸态会弹一次 Android 系统「全屏模式」确认提示（点「知道了」后不再出现）；v2.1.0 / v2.1.1 的相册手势 / hero 验收在模拟器完成，真机仍建议手测一次

## 隐私

- 仓库内**不含**任何真实照片、伴侣昵称、账号邮箱
- 所有示例数据均为自造数据，不含真实记录
- 应用数据仅存本机；WebDAV 备份为用户自建服务器，密码经 EncryptedSharedPreferences 加密
- 无埋点、无广告、无统计 SDK

## 许可证

本项目以 [GNU AGPL-3.0](LICENSE) 发布，Copyright (C) 2026 apiu0809。

你可以自由使用、修改、再分发；但**分发修改版（含编译出的 APK）或以修改版对外提供网络服务时，必须以同一许可证公开完整源代码**。若需在闭源产品或闭源服务中使用，需另行取得作者授权。
