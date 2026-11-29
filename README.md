# Intimate Tracker · 亲密记录

个人私密行为记录 App（Android / Kotlin / Jetpack Compose）。本地优先，数据只存本机；可选 WebDAV 加密备份。

> 本项目为个人作品；仓库内不含任何真实照片、伴侣昵称、账号、设备标识或签名密钥。

## 当前版本

**v1.15.2**（versionCode 69，数据库 v6，2026-11-30）。

文档按用途拆开，日常开发只需要前 3 行：

| 文档 | 用途 | 何时读 |
|---|---|---|
| [`README.md`](README.md) | 项目概览、构建、发布 | 每次 |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | **当前实现规格**（数据不变量、统计口径、备份语义） | 改功能/数据前 |
| [`TASK_STATE.md`](TASK_STATE.md) | 当前交接状态、验证命令、风险 | 接手/继续工作 |
| [`docs/HISTORY.md`](docs/HISTORY.md) | 重大版本与架构转折 | 查「为什么这样」 |
| [`CHANGELOG.md`](CHANGELOG.md) | 逐版本完整历史（同时是应用内更新日志） | 发版/查旧版本 |
| [`docs/DB_MIGRATION.md`](docs/DB_MIGRATION.md) | 改 schema 的操作手册 | 改数据库 |
| [`docs/备份重构-实现说明.md`](docs/备份重构-实现说明.md) | 备份/恢复设计与验收 | 改备份 |

> 早期 `prd.md` / `prd-v1.1.md` 已退役（内容含大量已移除功能），原文在 git 历史提交 `e806f8f`。

## 已实现功能

- **日历**：月历左右滑动翻月；筛选「一个人 + 伴侣」（组内 OR，5 色色板按勾选顺序上色、最多选 5 项）；日期按记录图标高亮（最多 2 个），点击查看当日记录
- **节奏卡**：距上次天数 / 上次记录 / 通常间隔 / 最长间隔，进度环按长间隔阈值着色；点开看星期分布；7 项自定义（配色、中性上限、长间隔、周单位、只算与伴侣、统计范围、显示最长间隔）
- **记录**：14 字段表单；日期 + 时分在同一个弹窗选择（自绘月历 + 滚轮，含农历/节气/节日）；照片多选压缩；自定义图标；简化输入底部面板（至少保留 2 项）；只读详情 + 修改 / 删除
- **历史**：按月/日分组的活动列表 + 相册网格（左右滑动切换）；日期范围 + 「一个人/伴侣」筛选同时作用于活动和相册，按钮带已选数量角标
- **统计**：9 页签；期间 6 种（最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间）；范围三态（全部 / 一个人 / 某个伴侣）；11 张总览卡、排行、月度柱图、星期分布
- **伴侣**：9 种关系类型、性别、备注、头像；归档；软删与恢复；彻底删除只删伴侣本身，历史关联与名字快照保留（标「（已删除）」）
- **字典**：类型 / 地点 / 姿势 / 情趣用品；平铺卡片 + 行尾手柄拖拽排序；四类都可新增、编辑、软删、恢复、彻底删除；重名检查含已删除项；**没有**「显示/隐藏」与「姿势强度」
- **备份**：WebDAV 单设备单向备份 + 整包替换恢复。状态包（数据库 + 设置 + 头像）+ 照片按文件增量；内容没变时零网络请求；历史保留 7 日 + 4 周 + 3 月；恢复前自动留本地快照（3 份）；可选 AES-GCM 加密；自动备份（打开 App / 15 分钟–每天定时 / 修改后防抖），可限制仅 Wi-Fi / 仅充电
- **安全**：生物识别 / 设备凭据应用锁、`FLAG_SECURE`、后台 5 分钟重新上锁、WebDAV 密码加密存储
- **外观**：黑灰底白色日历+心形图标；一个种子色推导整套 Material 3 配色（8 个预设 + 色轮 + Android 12+ 跟随壁纸/图片取色）；深色 / 浅色 / 跟随系统；纯黑（OLED）开关
- **数据**：导出 zip 到下载目录（Android 10+）、详情页删除单张照片；关于页清空全部数据；WebDAV 云端孤儿照片手动清理
- **关于**：数据与隐私说明、按版本折叠的更新日志、开源许可、GitHub 检查更新、崩溃日志查看 / 复制 / 清空
- **语言**：仅简体中文，不做多语言

## 关键决策

1. **范围裁剪**：只做本地记录与 WebDAV 备份，不引入账号体系、云服务与任何增值模块
2. **不存卡路里**：不存、不算、不显示
3. **备份单向、恢复替换**：单设备备份，不做多设备合并。远端 `state/current.zip`（数据库 + 设置 + 头像）+ `media/`（照片按文件增量）；恢复用 ATTACH 整表替换并自动留本地快照，详见 [`docs/备份重构-实现说明.md`](docs/备份重构-实现说明.md)
4. **只做简体中文**，不做 i18n（v1.6.0 起移除英文资源）
5. **历史真相**：删除词条（伴侣 / 字典项）不删除历史关联——关联行自带名字快照，彻底删除父行也不 CASCADE，展示时标「（已删除）」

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
.\gradlew.bat testDebugUnitTest          # JVM 单测（v1.15.2：125 项）
.\gradlew.bat connectedDebugAndroidTest  # 仪器测试（需模拟器/真机；v1.15.2：92 项）
.\gradlew.bat assembleRelease            # 签名包，见下
```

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
powershell -ExecutionPolicy Bypass -File tools\publish_release.ps1 -Version v1.15.2
```

脚本会从 `CHANGELOG.md` 提取对应小节生成 notes，创建或更新 Release，并上传 `releases/IntimateTracker-vX.Y.Z-arm64-v8a.apk`。加 `-Draft` 建草稿，加 `-SkipAsset` 只改说明。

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

**14 张表**（Room v6，迁移见 `Migrations.kt`，schema 导出至 `app/schemas/`）：伴侣、类型、姿势、情趣用品、地点、记录、照片、设置、墓碑 + 5 张关联表。

- 照片行含 `updated_at` 并参与备份；业务数据软删除，5 张关联表只对 `record` 级联
- 关联行带 `label` 名字快照，伴侣 / 字典项被彻底删除后历史关联与名字仍保留
- 内置字典：10 个类型、16 个地点、12 个姿势；关系类型、性别、主动方、防护均为枚举
- v6 已删除无业务入口的 `template`、`sync_meta`、`is_hidden` 与 `partner_orgasm_count`，不再保留旧版兼容包袱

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

- 仅提供 `arm64-v8a`（调试可用 `-PwithX86` 额外出 x86_64 包）；release 已开启 R8 代码/资源裁剪，但关闭混淆（APK 3.59MB，崩溃堆栈可读）
- 升级迁移只保留正向路径（v1 → v5，见 `Migrations.kt`），不支持降级；旧备份布局不再读取
- 备份是单设备语义，不做多设备合并/冲突解决
- 导出到系统下载目录要求 Android 10+
- 「跟随壁纸」取色依赖 ROM 是否提供壁纸代表色；不提供时可在偏好设置里选图片取色
- 生物识别成功路径无自动化覆盖（instrumentation 不触达 `BiometricPrompt`），需真机手测

## 隐私

- 仓库内**不含**任何真实照片、伴侣昵称、账号邮箱
- 所有示例数据均为自造数据，不含真实记录
- 应用数据仅存本机；WebDAV 备份为用户自建服务器，密码经 EncryptedSharedPreferences 加密
- 无埋点、无广告、无统计 SDK

## 许可证

本项目以 [GNU AGPL-3.0](LICENSE) 发布，Copyright (C) 2026 apiu0809。

你可以自由使用、修改、再分发；但**分发修改版（含编译出的 APK）或以修改版对外提供网络服务时，必须以同一许可证公开完整源代码**。若需在闭源产品或闭源服务中使用，需另行取得作者授权。
