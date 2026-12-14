# ADR-0006：备份媒体清单 module 与备份/媒体时间口径

- 状态：已采纳
- 日期：2026-12-15
- 相关：[ADR-0001](0001-fresh-install-baseline.md)、[ADR-0004](0004-local-time-module.md)、[ARCHITECTURE](../ARCHITECTURE.md)、[GLOSSARY](../../GLOSSARY.md)、[备份重构-实现说明](../备份重构-实现说明.md)

## 背景

「一张照片算不算在册 / 本机可用 / 已上传 / 缺失 / 被快照引用」的规则分散在多个工作流里，各自推导：

- 上传、对账解包、缺失计数、本地索引、补图、云端清理各自过滤 `photo.deletedAt == null`、校验 `images/` 路径、判断本地文件存在且非空、比较上传索引大小；
- 清理处刻意不要求本地文件存在（否则会误删「本机缺图但旧快照仍引用」的云端照片），其它处要求存在且非空；`SnapshotBuilder` 计数不校验路径；手动导出直接打包整个 `images/` 目录（孤儿 / 已删残留会进包）；
- 上传索引的读写散落在 `BackupManager`，没有单一 owner；`state.media` 只是 `BackupStateStore` 里的一个 map；
- 备份 / 媒体相关代码仍直接读系统时间：`BackupManager` 的 `SimpleDateFormat` / `System.currentTimeMillis()`、`BackupRetention.toDelete` 的 `LocalDate.now()`、`PhotoRepository` 的 `YearMonth.now()`、`ExportManager` 的 `SimpleDateFormat`、`SyncWorker` / `SyncScheduler` 的 `System.currentTimeMillis()`（见 ADR-0004 与 handoff §6）；
- 媒体相关测试只有端到端两条（缺图→补齐、清理 happy path）；清理 fail-closed、旧快照引用保护、部分补图失败、导出范围、固定时钟都没有覆盖。

用户已确认候选 05 按推荐默认口径实施：不改备份格式与 DB 基线；保持单设备 / 单向 / 整包替换 / 恢复不删本地媒体 / 恢复不 seed；媒体清单 module 化；手动导出只带在册且本地存在的照片；清理保持手动 + 全部快照引用 + fail-closed；保留策略不变；备份 / 媒体时间接入 `LocalTime`；头像不纳入清单。

## 决定

### 1. 新增媒体清单 module

**`domain/MediaManifest.kt`（纯规则与类型）**

- `PhotoMediaRow(relPath, deletedAt)`：photo 行里与媒体清单相关的字段。
- `MediaPaths`：`innerUnder(relPath, dirName)` / `photoInner` / `avatarInner` / `innerOrNull`——只接受目录内、无空段、无 `.` / `..` 段的相对路径（inner），并拒绝反斜杠、`%`（URL 二次解码）、`:` / `?` / `#`、控制字符；DB 行与远端候选共用同一守卫（合法照片路径只有 `yyyy-MM/<uuid>.jpg`）。
- `MediaManifest(live, local, uploaded)`：
  - `live`：在册照片 inner（`deletedAt == null`、路径合法、去重、保持行顺序）；
  - `local`：在册且本机存在、非空的文件 → 字节数；
  - `uploaded`：`local` 对应项里已上传索引记录的大小；
  - 派生 `missing`（在册但本机缺失 / 空文件）、`pendingUpload`（在册、本机存在、索引缺失或大小不一致）、`allUploaded`。
- `buildMediaManifest(rows, localSizeOf, uploadedIndex)`：一次算清上述清单。
- `SweepPlan(referenced, deletions, snapshots)` 与 `sweepCandidates(remote, referenced)`：删除候选 = 远端 `media/` 中不在「当前在册 ∪ 快照在册」里的合法 inner，去重排序；非法远端路径永不进入候选。

**`data/media/MediaLedger.kt`（清单 owner + seam）**

- seam：`MediaRowSource` / `RoomMediaRowSource`（全部 photo 行）、`MediaFileStore` / `FilesDirMediaFileStore`（`filesDir/images/<inner>` 的路径与可用大小）、`SnapshotMediaReader`（一份快照在册 inner；读不出必须抛异常）。
- `MediaLedger`（`@Singleton`）：`manifest` / `liveCount` / `missingCount` / `localIndex` / `pendingUploads` / `missingTargets` / `liveLocalFiles`；状态更新 `recordUploaded(batch)`（只把明确成功的条目合并进索引、保留其它字段）；`sweepPlan(remoteMedia, readers)`（先读完全部 reader 再给删除计划；任一失败抛异常；空快照集合直接拒绝；所有快照都合法可读但确实不引用任何照片时，引用并集为空，远端全部视为孤儿）。
- 不碰 WebDAV、不删本地文件；写状态文件的操作只由持有 `BackupManager` 互斥区的调用方触发。

**`di/MediaModule.kt`**：提供共享单例 `BackupStateStore`（`filesDir/backup/state.properties`）、`MediaRowSource`、`MediaFileStore`；`MediaLedger` 构造注入。

### 2. 工作流改为 adapter

- **上传**：`BackupManager.uploadNewMedia` 只消费 `pendingUploads()`，每 10 张 `recordUploaded(batch)`，结束时再落一次。
- **备份 UpToDate 门**：在原有「指纹一致 + 远端 current 存在且大小一致」之外增加 `pendingUploads().isEmpty()`。正常无变化时只做状态目录探测（不 PUT / 不下载）；本地索引丢失 / 大小不一致时会补传照片并重传状态包。
- **对账 / 缺失计数 / 本地索引**：`reconcileMedia` 用 `missingTargets()` 生成 `photos/` 目标（头像仍留在 `BackupManager`，用 `MediaPaths.avatarInner` 守卫）；`restorePackage` / `resetStateAfterRestore` 用 `missingCount()` / `localIndex()`（恢复后用本机在册可用文件重建媒体索引）。
- **补图**：`fillMissingMedia` 用 `missingTargets()`；`E_NOT_FOUND` 仍计 failed 不中断；结束后**只把本次成功写入的文件** `recordUploaded` 进索引，不再把全部本机文件当成已上传——否则「本机已有但还没上传的照片」会被误标成已上传，下次备份跳过它们，状态包却引用远端不存在的照片。没有缺图时也不改索引。
- **清理**：`sweepRemoteMedia` 为每份快照构造 `SnapshotMediaReader`（下载 / 解密 / `BackupArchive.inspect` / 只读 SQLite 读在册 `rel_path`），交给 `sweepPlan`；任何一个快照不可读、无快照或历史目录读失败都会中止，不删任何文件；只删计划里的 `deletions`。
- **`SnapshotBuilder`**：`photos = liveCount()`；`includePhotos = true`（手动导出）只把 `liveLocalFiles()` 交给 `BackupArchive.pack`；`createdAt` 走注入的 `LocalTime`。
- **`BackupArchive.pack`**：`photosDir` 参数改为显式 `photoFiles: Map<String, File>`（inner → 本地文件），不再自动整目录打包；缺文件忽略。`extract` / `inspect` 语义不变。
- **时间**：`BackupManager` / `SnapshotBuilder` / `PhotoRepository` / `ExportManager` / `SyncWorker` / `SyncScheduler` 注入 `LocalTime`；`BackupRetention.toDelete` 改为必填 `today`，由 `BackupManager` 传 `time.today()`；`PhotoRepository` 用同一 `now` 取本地月份目录（`images/yyyy-MM`）；文件名 / 时间戳格式保持不变（`yyyyMMdd`、`yyyyMMdd-HHmmss`、`yyyyMMdd-HHmm`、`yyyy-MM`）。
- **头像**：不纳入媒体清单；继续随状态包整体打包 / 解包，仍不进清理范围。

### 3. 行为口径

- **备份格式不变**：`BACKUP_SCHEMA_VERSION = 3`、DB `v8`、远端布局（`state/current.zip`、`state/history/backup-*.zip`、`media/<inner>`）、`state.properties` 结构均不变；现有 v8 备份（云端状态包、手动导出包）继续可恢复；v7 及更早仍返回 `TooOld`。
- **手动导出**：只打包在册且本机存在的照片（`live ∩ local`）+ 头像；孤儿文件、已删照片残留、非法路径行不进包。旧导出包仍可恢复（恢复按 DB 在册行解 `photos/<inner>`）。
- **清单计数**：`manifest.photos = liveCount()`（路径合法、去重后的在册行数；正常数据与旧计数一致）；`manifest.mediaFiles` 语义写明：云端状态包 = 在册数、手动导出包 = 0。
- **非法路径**：DB 中越界 / 错前缀 / 空段 / 反斜杠 / 百分号 / 控制字符 / `:` `?` `#` 的路径在清单、上传、缺失计数、补图、对账、导出与快照引用解析中统一忽略；非法远端候选不进入清理删除列表。
- **恢复 / 清理 / 保留**：单设备、单向、整包替换；恢复不删本地媒体、不 seed；缺图先恢复数据库 + 计数，由 `MediaFillWorker` 后台补 / 手动补；清理仅手动、引用 = 当前在册 ∪ 全部快照在册、fail-closed（快照不可读 / 无快照 / 加密缺口令即中止）；保留仍为历史 7 日 + 4 周 + 3 月、恢复前 3 份、照片不按时间自动删。`RestoreOutcome.photos` 用 `liveCount()`（校验后的在册行数，与 `manifest.photos` 一致）；`records` 仍为数据库在册记录数。
- **时间假设**：与 ADR-0004 一致——`@Singleton` 持有的 `LocalTime` 时区在进程存活期内固定；运行中改系统时区后备份日戳 / 照片目录需重启进程才反映。

### 4. 测试

- JVM：`MediaManifestTest`（路径守卫 / 在册去重 / 本地可用 / 缺失 / 待上传 / 清理候选与非法远端路径）、`MediaLedgerTest`（清单组装、批量上传索引、索引持久化、`localIndex`、清理引用并集、旧快照引用保护、reader 失败中止、空快照拒绝、空引用全部视为孤儿）、`BackupArchiveTest`（显式照片条目才进包）。
- 仪器：`BackupFlowTest` 新增覆盖 Index 丢失补传、有照片无变化仍 `UpToDate`、清理损坏快照 / 无快照 / 加密缺口令中止、旧快照引用保护、部分补图失败与重试、加密媒体补图、补图不把未备份照片标成已上传、导出只含在册照片且可离线恢复、恢复结果照片数按校验后口径、固定时钟下的历史快照名 / 恢复前快照名 / 时间戳 / 索引、非法路径不进入清单；`PhotoRepositoryTest` 新增固定时钟下的本地月份目录与软删时间；原有 `BackupFlowTest` 用例继续通过。
- 无 schema 变化、无 `MigrationTest`。

## 后果

- **一个主人**：在册 / 本地可用 / 已上传 / 缺失 / 待上传 / 被引用只在媒体清单 module 定义；六个工作流、`SnapshotBuilder` 与导出只消费它。
- **可测试**：清理 fail-closed、旧快照保护、部分补图、导出范围、时间命名都可在不接 WebDAV 的 JVM 测试或 `FakeDav` 仪器测试中锁定。
- **导出更干净**：手动导出不再带孤儿 / 已删残留；旧包仍可恢复；备份格式与 v8 兼容性不变。
- **时间可注入**：备份 / 媒体命名、保留「今天」、照片月份目录与时间戳走 `LocalTime`，格式不变；`BackupRetention.toDelete` 不再内部读系统时钟。
- **接口变化**：新增 `domain/MediaManifest.kt`、`data/media/MediaLedger.kt`、`di/MediaModule.kt`；`BackupManager` 构造增加 `MediaLedger` / `BackupStateStore` / `LocalTime`；`SnapshotBuilder` / `PhotoRepository` / `ExportManager` / `SyncWorker` / `SyncScheduler` 增加 `LocalTime`；`BackupArchive.pack` 改显式 `photoFiles`；`BackupRetention.toDelete` 的 `today` 改为必填；`BackupManager` 删除内联媒体规则与 `relativeUnder`；`BackupStateStore` 由 `MediaModule` 提供单例。
- **文档**：`ARCHITECTURE.md`、`GLOSSARY.md`、`备份重构-实现说明.md`、`README.md`、`TASK_STATE.md`、`HISTORY.md` 同步更新。
