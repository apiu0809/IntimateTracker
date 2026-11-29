# 当前实现规格（v1.15.1）

> 本文件是**当前版本唯一的开发规格**，替代已退役的 `prd.md` / `prd-v1.1.md`。
> 代码与测试是最终事实来源；本文只记录跨文件才能看出来的结构、口径与不变量。
> 历史版本与决策过程见 [`HISTORY.md`](HISTORY.md) 与 [`../CHANGELOG.md`](../CHANGELOG.md)。

## 1. 范围与产品决策

- Android 单机应用：本地优先，不引入账号体系、云服务、社交/商店/评分模块。
- 数据只存本机；可选的 WebDAV 备份是**单设备、单向备份**，不做多设备合并。
- 不存、不算、不显示卡路里。
- 仅简体中文：只有 `res/values/strings.xml`，不新增 `values-*`，不做应用内语言切换。
- 历史真相：删除伴侣/字典项不删除历史关联；关联行带名字快照，彻底删除后仍显示「（已删除）」。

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
├── data/db        Entity / DAO / AppDatabase / Migrations / Seed
├── data/repo      Record / Partner / Dictionary / Stats / Settings / Photo / Export
├── data/sync      BackupManager / SnapshotBuilder / BackupArchive / BackupCrypto /
│                  BackupRetention / SettingsBackup / SyncScheduler / SyncWorker
├── domain         枚举 / 节奏计算 / 图标规则 / 筛选口径 / 中文日历 / 主题偏好
├── ui             calendar / record / history / stats / partner / dictionary /
│                  more / prefs / lock / sync / theme / component / navigation
└── di             Hilt 模块
```

## 3. 数据模型（Room v6，14 张表）

9 张主表：`partner`、`sex_type`、`position`、`toy`、`location`、`record`、`photo`、`settings`、`tombstone`；
5 张关联表：`record_{partner,sex_type,position,toy,location}_cross_ref`。

关键不变量：

1. **主表软删**：`deleted_at != null` 即软删；业务查询默认过滤。彻底删除是物理删行 + 写 `tombstone`。
2. **关联表只对 `record` 级联**，不再对伴侣/字典挂外键；每行带 `label` 名字快照。改名时同事务刷新快照。
3. **禁止 `INSERT OR REPLACE` 写既有行**：SQLite 会先物理删行再插入，触发 `record` 级联，导致照片/关联丢失。统一用 Room `@Upsert` / `@Update`。
4. `record.is_solo = 1` 表示没有任何伴侣关联；一个人 = 没有伴侣，不再按类型名判断。
5. 软删/彻底删除的项在统计与历史中保留，名字标「（已删除）」；统计分母不因删除缩水。
6. `partner` 归档（`is_archived=1`）不等于删除：历史记录照常显示，筛选项保留并标「（已归档）」。
7. v6 已删除无业务入口的 `template`、`sync_meta`、`is_hidden` 与 `partner_orgasm_count`；不再保留“仅为兼容旧版”的 schema。

数据库版本与迁移：`AppDatabase.version = 6`，`Migrations.ALL` 覆盖 v1→v6，schema JSON 在 `app/schemas/`。
迁移规则见 [`DB_MIGRATION.md`](DB_MIGRATION.md)。

### 种子数据（首启与升级补齐）

| 字典 | 数量 | 规则 |
|---|---|---|
| 性爱类型 | 10 | 表为空时写入；新 id 幂等补齐；墓碑项不复活 |
| 地点 | 16 | 按 id 补齐缺失项；旧内置项软删；同名在用自建项跳过；不覆盖排序 |
| 姿势 | 12 | 同上；无「强度」字段 |

种子只增不覆盖：用户自建、同名、已软删、已彻底删除（墓碑）的项都不会被种子改写或复活。

## 4. 记录与筛选

### 4.1 记录表单（14 个可配字段）

字段顺序：记录图标 → 照片 → 伴侣 → 主动方 → 时长 → 满意度 → 类型 → 情趣用品 → 地点 → 姿势 → 防护措施 → 你的高潮 → 伴侣的高潮 → 备注。

- 时间：日期 + 时分在同一个弹窗选择（自绘 7 列月历 + 时/分滚轮；含农历、节气、节日），写入本地时间戳。
- 伴侣：多选；不选 = 一个人。编辑时保留已软删/已归档/已彻底删除的历史选项并标「（已删除）」。
- 图标：记录级 emoji 优先；否则类型 emoji；一个人且没选类型时兜底 🖐️。
- 照片：系统多选（每条记录最多 3 张），长边 ≤2048、JPEG 85，落 `filesDir/images/yyyy/MM/`，`photo` 行参与备份。
- 简化输入：表单内底部弹层，14 个开关；至少保留 2 个字段；设置键 `form.field.<key>.visible`。

### 4.2 日历与筛选

- 自绘月历，`HorizontalPager` 左右翻月；有记录的日期高亮并显示最多 2 个图标。
- 筛选维度只有「谁」：一个人 + 多选伴侣，组内 OR；面板顶部固定展示 5 个颜色参考块与「未筛选 / 已选 X/5」。颜色按勾选顺序分配槽位（勾选时取最小空闲槽，取消只释放自己那一格、其它不变，重选拿新空闲槽），5 色即上限：选满后未选项置灰，取消即恢复；「一个人」也占一个槽位。月历环色按槽位取，同一天命中多个已选项时先选的赢。
- 选中日列表跟随筛选；空态区分「这天没有记录」与「没有符合筛选的记录」。
- 节奏卡：距上次天数 / 上次记录 / 通常间隔 / 最长间隔 + 进度环；点击看星期分布与设置。
- 节奏设置 7 项：配色、中性上限、长间隔阈值、周单位、只算与伴侣、统计范围天数、显示最长间隔。

### 4.3 历史

- 左滑「活动 / 相册」：活动按月 → 日分组；相册 3 列网格 + 大图预览/删除。
- 筛选：开始/结束日期 + 谁（一个人/多选伴侣）；筛选按钮带已选数量角标；起止冲突自动清另一端；活动与相册共用同一筛选结果。

## 5. 统计

- 9 个页签：总览 / 性爱类型 / 地点 / 姿势 / 情趣用品 / 主动方 / 活动 / 高潮 / 时长。
- 范围三态：全部（含一个人）/ 一个人 / 某个伴侣。
- 期间：最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间；比较模式会取紧邻的等长上一区间，总览卡显示增减值。
- 总览 11 张卡：活动、伴侣人数、一个人、平均满意度、平均时长、总时长、防护措施、高潮、高潮（伴侣）、平均高潮次数、平均高潮次数（伴侣）。
- 百分比分母：类型 = 全部记录；地点/姿势/情趣用品 = 有该关联的记录数；主动方 = 已填主动方的记录；防护 = 有伴侣且填了「有/没有」的记录（「不确定」不进分母）。
- 伴侣人数与排行排除已删/已归档伴侣；记录里的归档伴侣照常显示。
- 统计口径固定在 `StatsRepository` / `StatsDao`，黄金用例在 `app/src/androidTest/.../StatsGoldenTest.kt`。

## 6. 伴侣与字典

- 伴侣：9 种关系（随性关系/配偶/女朋友/情人/朋友/前任/同事/陌生人/其他）、性别、备注、头像（512px）。
- 伴侣列表分「活跃 / 已归档 / 已删除」；恢复时自动取消归档；彻底删除只删伴侣本身，历史关联与名字快照保留。
- 字典四类（类型/地点/姿势/情趣用品）同一套页面：平铺卡片、行尾手柄拖动排序、新增/编辑/删除/恢复/彻底删除、重名检查（含已删除项）。
- 当前没有「显示/隐藏」和「姿势强度」；不要按旧文档恢复这两个功能。
- 种子清理只处理内置 id；用户数据不会被批量改写。

## 7. 备份与恢复（WebDAV）

设计细节见 [`备份重构-实现说明.md`](备份重构-实现说明.md)，这里只记结构与约束。

- 语义：**单向备份 + 整包替换恢复**；不做下载合并，不做多设备同步，不兼容旧备份布局。
- 远端：

  ```
  IntimateTracker/state/current.zip          # 最新状态包
  IntimateTracker/state/history/backup-*.zip # 7 日 + 4 周 + 3 月
  IntimateTracker/media/yyyy-MM/<uuid>.jpg   # 照片按文件增量，只增不改
  ```

- 状态包：`manifest.properties` + `tracker.db`（`VACUUM INTO` 一致快照，去墓碑/`settings`）+ `settings.properties`（白名单）+ `avatars/`。
- 恢复：校验哈希 → 本地 pre-restore 快照（保留 3 份）→ `ATTACH` + 单事务整表替换 → 写回白名单设置 → 补齐媒体。
- 加密（可选）：AES-256-GCM，PBKDF2-HMAC-SHA256 120k；口令只存本机 `SecureStore`，不进包。
- 自动备份：打开 App（15 分钟节流）/ 修改后防抖 2 分钟 / 周期（15 分钟–每天，默认 60 分钟）；可限制仅 Wi-Fi / 仅充电；只在已启用且填了地址时运行。
- 设置白名单：`theme.*`、`form.field.*`、`rhythm.*`、`sync.auto.*`、`lock.*`、`webdav.url`、`webdav.user` 进包；`webdav.password` 等 `SECRET` 永不进包；其余默认 `DEVICE_ONLY`。
- 媒体维护：恢复后缺图由 `MediaFillWorker` 后台补齐；云端孤儿照片只能手动清理。

## 8. 主题与安全

- 主题引擎：在 CIE LCh 中固定种子色相/彩度、沿 L* 取色调，推导整套 M3 配色（`ui/theme/SeedScheme.kt`）。
- 色源：8 个预设种子 / 色轮自选 / Android 12+ 跟随壁纸（主/次/第三三色）；部分 ROM 不提取壁纸色时，提供「选一张图片取色」兜底。
- 明暗：跟随系统 / 浅色 / 深色；纯黑（OLED）开关；Material 3 Expressive 形状与强调字体。
- 应用锁：`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`；后台超过 5 分钟重新上锁；开启时 `FLAG_SECURE`。
- 隐私：无埋点/广告 SDK；WEBDAV 密码用 `EncryptedSharedPreferences`；崩溃日志只写本机最多 5 份。

## 9. 测试与验证

- JVM 单测：`app/src/test/`，覆盖节奏算法、图标规则、筛选口径、中文日历、备份归档/加密/保留、设置白名单、主题取色、WebDAV URL 等。
- 仪器测试：`app/src/androidTest/`，覆盖 Room/迁移、仓库、统计黄金用例、筛选、历史真相、备份流程、WebDAV 客户端。
- 每次改动至少运行：

  ```powershell
  $env:JAVA_HOME = "E:\Program Files\Android\Android Studio\jbr"
  .\gradlew.bat testDebugUnitTest --console=plain
  .\gradlew.bat assembleDebug --console=plain
  ```

- 数据层改动必须另跑 `MigrationTest`；UI 改动建议真机/模拟器手动走一遍主路径。
- 仪器测试数量与类名会随版本变化，以 `app/src/androidTest` 实际文件为准，不在文档里硬编码用例数。

## 10. 文档维护约定

| 改动类型 | 必须更新 |
|---|---|
| 用户可见功能 / 数据模型 / 备份语义 | 本文件 + `README.md` 功能段 |
| 数据库 schema | 本文件 + `DB_MIGRATION.md` + 导出 schema |
| 备份/恢复流程 | 本文件 + `备份重构-实现说明.md` |
| 每个发布版本 | `CHANGELOG.md`（应用内更新日志与 Release notes 的唯一来源） |
| 重大版本 / 架构转折 | `HISTORY.md`（只追加，不逐条维护） |

日常开发只需读 `README.md` → 本文件 → `TASK_STATE.md`；`CHANGELOG.md` 只在查历史时读。
