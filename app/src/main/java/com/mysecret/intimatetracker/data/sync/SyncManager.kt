package com.mysecret.intimatetracker.data.sync

import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.room.withTransaction
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.Migrations
import com.mysecret.intimatetracker.data.db.TombstoneEntity
import com.mysecret.intimatetracker.data.db.SettingEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class WebDavConfig(val url: String, val user: String, val password: String)

interface WebDavClientFactory {
    fun create(config: WebDavConfig): WebDavClient
}

@Singleton
class OkHttpWebDavFactory @Inject constructor() : WebDavClientFactory {
    override fun create(config: WebDavConfig): WebDavClient =
        OkHttpWebDavClient(config.url, config.user, config.password)
}

sealed interface SyncResult {
    data object NoChange : SyncResult
    data class Pulled(val mergedRecords: Int) : SyncResult
    data class Success(val mergedRecords: Int, val uploadedName: String) : SyncResult
    data class Failure(val code: String, val message: String) : SyncResult
}

/** 手动从本地备份包恢复的结果。 */
sealed interface RestoreResult {
    /** 合并完成；changed 是实际写入 / 删除的行数，0 表示备份里没有比本地更新的内容。 */
    data class Merged(val changed: Int) : RestoreResult

    /** 选中的不是本应用的备份包（缺少 tracker.db）。 */
    data object InvalidArchive : RestoreResult

    data class Failure(val message: String) : RestoreResult
}

/** 云端某个可用来恢复的备份（主快照或历史日备）。 */
data class RemoteBackup(
    /** 相对 WebDAV 根目录的完整路径，例如 `IntimateTracker/history/backup-20261128.zip`。 */
    val path: String,
    /** 展示用文件名。 */
    val name: String,
    val size: Long,
    /** 文件名里带的日期（yyyyMMdd）；`current.zip` 解析不出来时为 null。 */
    val day: String?,
)

/**
 * v3 同步：
 * - 远端只维护一份 `current.zip`（先上传 `.tmp` 再 MOVE，避免半截文件）
 * - 每天首次成功同步额外留一份 `history/backup-yyyyMMdd.zip`，共保留 14 份历史
 * - 下载 current.zip → 逐行 LWW 合并（伴侣 / 字典 / 记录关联 / 照片）→ 仅在本地有新改动时上传
 * - 兼容旧版根目录下的 backup-*.zip：首次升级会以最新一份为源，合并后生成 current.zip
 */
@Singleton
class SyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val clientFactory: WebDavClientFactory,
) {

    private val remoteDir = "IntimateTracker"
    private val workDir: File get() = File(context.cacheDir, "sync").apply { mkdirs() }
    private val remoteDbName = "sync-remote.db"
    private val mutex = Mutex()

    val isSyncing: Boolean get() = mutex.isLocked

    suspend fun testConnection(config: WebDavConfig): Result<Unit> = runCatching {
        val client = clientFactory.create(config)
        val entries = client.propfind(remoteDir)
        if (entries.isEmpty()) client.mkcol(remoteDir)
    }

    suspend fun sync(config: WebDavConfig): SyncResult = withContext(Dispatchers.IO) {
        mutex.withLock { runSync(config) }
    }

    /**
     * 从用户手动选中的本地备份包恢复（zip：manifest + tracker.db + photos/ + avatars/）。
     *
     * 走的是**和同步完全同一条**逐行合并路径（LWW + 墓碑），不清空当前数据：
     *  - 重装 / 新设备上空库恢复 ≈ 整份导入；
     *  - 恢复到旧备份时，本地更新的行不会被旧数据覆盖，只补回缺的部分。
     *
     * 与 [sync] 共用同一把锁：恢复期间不会和后台同步同时改库。
     */
    suspend fun restoreFromArchive(archive: File): RestoreResult = withContext(Dispatchers.IO) {
        if (!BackupArchive.containsDb(archive)) return@withContext RestoreResult.InvalidArchive
        mutex.withLock {
            try {
                RestoreResult.Merged(mergeFromArchive(archive))
            } catch (e: Exception) {
                android.util.Log.w("SyncManager", "restore from archive failed", e)
                RestoreResult.Failure(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * 列出云端可用来恢复的备份：主快照 `current.zip` 在前，历史日备按日期从新到旧。
     *
     * 只做一次 propfind，不下载任何内容 —— 对话框打开时调一次即可。
     */
    suspend fun listRemoteBackups(config: WebDavConfig): Result<List<RemoteBackup>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = clientFactory.create(config)
                val root = client.propfind(remoteDir)
                if (root.isEmpty()) runCatching { client.mkcol(remoteDir) }
                val current = root.firstOrNull { !it.isDirectory && it.path == CURRENT_NAME }
                val history = runCatching { client.propfind("$remoteDir/$HISTORY_DIR") }
                    .getOrDefault(emptyList())
                buildList {
                    current?.let {
                        add(RemoteBackup("$remoteDir/${it.path}", it.path, it.size, dayOf(it.path)))
                    }
                    history.filter { !it.isDirectory && it.path.endsWith(".zip") }
                        .sortedByDescending { it.path }
                        .forEach {
                            add(
                                RemoteBackup(
                                    path = "$remoteDir/$HISTORY_DIR/${it.path}",
                                    name = it.path,
                                    size = it.size,
                                    day = dayOf(it.path),
                                ),
                            )
                        }
                }
            }
        }

    /**
     * 从指定的云端备份恢复（长按入口）。
     *
     * 下载到缓存后走和本地恢复、自动同步完全相同的合并路径；与 [sync] 共用锁，
     * 避免「恢复中途后台同步又拉了一份」。
     */
    suspend fun restoreFromRemote(config: WebDavConfig, backup: RemoteBackup): RestoreResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val target = File(workDir, "restore-remote.zip").apply {
                    parentFile?.mkdirs()
                    if (exists()) delete()
                }
                try {
                    clientFactory.create(config).get(backup.path, target)
                    if (!BackupArchive.containsDb(target)) {
                        RestoreResult.InvalidArchive
                    } else {
                        RestoreResult.Merged(mergeFromArchive(target))
                    }
                } catch (e: Exception) {
                    android.util.Log.w("SyncManager", "restore from remote failed", e)
                    RestoreResult.Failure(e.message ?: e.javaClass.simpleName)
                } finally {
                    target.delete()
                }
            }
        }

    /** 从 `backup-20261128.zip` 里取日期段，给对话框显示用。 */
    private fun dayOf(name: String): String? =
        Regex("""(\d{8})""").find(name)?.groupValues?.get(1)

    private suspend fun runSync(config: WebDavConfig): SyncResult {
        // 每次同步都顺手回收孤儿媒体文件：NoChange、首次上传等不经过合并的路径也会清。
        sweepOrphanMedia(System.currentTimeMillis())
        val client = clientFactory.create(config)
        return try {
            if (client.propfind(remoteDir).isEmpty()) client.mkcol(remoteDir)

            val current = findCurrent(client)
            val legacy = if (current == null) latestLegacy(client) else null
            val source = current ?: legacy

            val localVersion = db.recordDao().dataVersion() ?: 0L
            val syncedVersion = setting(KEY_LOCAL_VERSION)?.toLongOrNull() ?: -1L
            val localCount = db.recordDao().countActive()
            val localUnchanged = localVersion <= syncedVersion

            val remoteSame = current != null && when {
                !current.etag.isNullOrBlank() -> {
                    val localEtag = setting(KEY_ETAG).orEmpty()
                    localEtag.isNotBlank() && current.etag == localEtag
                }
                else -> {
                    val localSize = setting(KEY_REMOTE_SIZE)?.toLongOrNull() ?: -1L
                    localSize >= 0 && current.size == localSize
                }
            }
            if (localUnchanged && remoteSame && localCount > 0) {
                return SyncResult.NoChange
            }

            var merged = 0
            if (source != null) {
                val archive = File(workDir, "download.zip")
                download(client, source, archive)
                merged = mergeFromArchive(archive)
                archive.delete()
            }

            val afterVersion = db.recordDao().dataVersion() ?: 0L
            // 本地没有新改动、且远端本来就有 current.zip：拉取即可，不必再回传一份
            val mustPush = !localUnchanged || source == null || current == null

            if (!mustPush) {
                rememberRemote(client, afterVersion, "ok")
                pruneHistory(client)
                return SyncResult.Pulled(merged)
            }

            val uploaded = push(client, afterVersion)
            rememberUploaded(uploaded, afterVersion)
            pruneHistory(client)
            SyncResult.Success(mergedRecords = merged, uploadedName = CURRENT_NAME)
        } catch (e: SyncException) {
            android.util.Log.w("SyncManager", "sync failed ${e.code}: ${e.message}")
            SyncResult.Failure(e.code, e.message.orEmpty())
        } catch (e: Exception) {
            android.util.Log.w("SyncManager", "sync failed", e)
            SyncResult.Failure("E_SYNC", e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun setting(key: String): String? = db.settingsDao().get(key)

    private suspend fun putSetting(key: String, value: String) {
        db.settingsDao().put(SettingEntity(key, value))
    }

    private suspend fun findCurrent(client: WebDavClient): RemoteEntry? =
        client.propfind(remoteDir).firstOrNull { !it.isDirectory && it.path == CURRENT_NAME }

    private suspend fun latestLegacy(client: WebDavClient): RemoteEntry? =
        client.propfind(remoteDir)
            .filter { !it.isDirectory && isBackup(it.path) }
            .maxByOrNull { it.path }

    /** 下载 current.zip；失败时回退到最近几份日备，避免坏包卡死。 */
    private suspend fun download(client: WebDavClient, source: RemoteEntry, target: File) {
        val candidates = mutableListOf("$remoteDir/${source.path}")
        if (source.path == CURRENT_NAME) {
            runCatching { client.propfind("$remoteDir/$HISTORY_DIR") }
                .getOrDefault(emptyList())
                .filter { !it.isDirectory && it.path.endsWith(".zip") }
                .sortedByDescending { it.path }
                .take(3)
                .forEach { candidates += "$remoteDir/$HISTORY_DIR/${it.path}" }
        }
        var last: Exception? = null
        for (path in candidates) {
            try {
                client.get(path, target)
                return
            } catch (e: Exception) {
                last = e
                target.delete()
            }
        }
        throw last ?: SyncException("E_NOT_FOUND", "远端备份不存在")
    }

    private suspend fun mergeFromArchive(archive: File): Int {
        // 记录合并开始前的时刻：媒体对账只清理这之前就存在的孤儿文件，
        // 恢复过程中用户新导入的照片（文件先落盘、行后插入）不会被误删。
        val startedAt = System.currentTimeMillis()
        val remoteDbFile = context.getDatabasePath(remoteDbName).apply {
            parentFile?.mkdirs()
            if (exists()) delete()
        }
        if (!BackupArchive.unpackDb(archive, remoteDbFile)) return 0

        val remote = Room.databaseBuilder(context, AppDatabase::class.java, remoteDbName)
            .addMigrations(*Migrations.ALL)
            .build()
        var changed = 0
        try {
            val remoteTombs = remote.tombstoneDao().all()
            val localTombKeys = db.tombstoneDao().all().mapTo(HashSet()) { it.tableName to it.rowId }

            // 伴侣：跳过本地已「彻底删除」的 id，并执行远端墓碑
            remote.partnerDao().allForSync().forEach { partner ->
                if (("partner" to partner.id) in localTombKeys) return@forEach
                val local = db.partnerDao().findIncludingDeleted(partner.id)
                if (local == null || partner.updatedAt > local.updatedAt) {
                    db.partnerDao().upsert(partner)
                    changed++
                }
            }
            remoteTombs.filter { it.tableName == "partner" }.forEach { tomb ->
                if (("partner" to tomb.rowId) !in localTombKeys) {
                    db.partnerDao().hardDelete(tomb.rowId)
                    db.tombstoneDao().put(tomb)
                    changed++
                }
            }

            changed += mergeDictionaries(remote, localTombKeys, remoteTombs)

            // 关联表整行搬运（含 label 快照）：伴侣 / 字典项即使已被彻底删除，
            // 记录与它的历史关联也要跟着同步包一起走，不再按「本地是否还有父行」过滤。
            changed += mergeRecords(remote)
            changed += mergePhotos(remote)

            // 行合并完之后再按「本地仍有效的行」对账媒体文件：先补缺，再清孤儿。
            reconcileMedia(archive)
            sweepOrphanMedia(startedAt)
        } finally {
            remote.close()
            context.getDatabasePath(remoteDbName).delete()
        }
        return changed
    }

    /**
     * 合并完成后补文件（替代过去「先把整包图片解到正式目录」的做法）。
     *
     * 数据库里仍有效（`deleted_at IS NULL`）的照片、仍被伴侣行引用的头像，本地缺文件时
     * 从备份包里按需解出 —— 上次恢复中途中断留下的缺失，也会在下一轮同步自愈。
     *
     * 关键点：**先合并行、再决定写哪些文件**。旧实现先解文件再合并行，本地删除的照片
     * 会被旧备份把文件写回来，而行按 LWW 仍是删除态，文件就成了永远没人清理的孤儿。
     */
    private suspend fun reconcileMedia(archive: File) {
        val filesRoot = context.filesDir
        val imagesDir = File(filesRoot, IMAGES_DIR)
        val avatarsDir = File(filesRoot, AVATARS_DIR)

        val targets = LinkedHashMap<String, File>()
        db.photoDao().allForSync()
            .filter { it.deletedAt == null }
            .forEach { photo ->
                val inner = relativeUnder(photo.relPath, IMAGES_DIR) ?: return@forEach
                val live = File(imagesDir, inner)
                if (!live.isFile || live.length() == 0L) {
                    targets[BackupArchive.PHOTOS_PREFIX + inner] = live
                }
            }
        db.partnerDao().allForSync().forEach { partner ->
            val path = partner.avatarPath ?: return@forEach
            val inner = relativeUnder(path, AVATARS_DIR) ?: return@forEach
            val live = File(avatarsDir, inner)
            if (!live.isFile || live.length() == 0L) {
                targets[BackupArchive.AVATARS_PREFIX + inner] = live
            }
        }

        val restored = BackupArchive.extract(archive, targets)
        if (restored > 0) {
            android.util.Log.i("SyncManager", "媒体对账：补回 $restored 个文件")
        }
    }

    /**
     * 删掉 `filesDir/images`、`filesDir/avatars` 里没有任何数据库行引用的文件。
     *
     * 孤儿来源：旧版本从旧备份「复活」的已删照片、换头像后没人删的旧头像、彻底删除伴侣
     * 后留下的头像。每次同步开始与每次合并之后各跑一遍；NoChange、首次上传这类不经过
     * 合并的同步路径也能清掉历史垃圾。
     *
     * 只清理 [before] 之前 [ORPHAN_MIN_AGE_MS] 就存在的文件：照片导入是「文件先落盘、
     * 行随后插入」，正在导入的新文件留给下一轮，避免把还没有行引用的新照片误删。
     */
    private suspend fun sweepOrphanMedia(before: Long) {
        val cutoff = before - ORPHAN_MIN_AGE_MS
        val filesRoot = context.filesDir
        val photos = db.photoDao().allForSync()
        val partners = db.partnerDao().allForSync()

        val photoRefs = photos.filter { it.deletedAt == null }
            .mapNotNull { relativeUnder(it.relPath, IMAGES_DIR) }
            .toHashSet()
        var removed = BackupMedia.sweep(File(filesRoot, IMAGES_DIR), photoRefs, cutoff)

        // 头像按「路径后缀」匹配：旧版本如果存的是绝对路径，也能按文件名保住文件。
        val avatarRefs = partners.mapNotNull { it.avatarPath }
            .flatMap { path ->
                listOfNotNull(
                    relativeUnder(path, AVATARS_DIR),
                    File(path).name.takeIf { it.isNotEmpty() },
                )
            }
            .toHashSet()
        removed += BackupMedia.sweep(File(filesRoot, AVATARS_DIR), avatarRefs, cutoff)

        if (removed > 0) {
            android.util.Log.i("SyncManager", "媒体对账：清理 $removed 个孤儿文件")
        }
    }

    /**
     * 把数据库里的媒体相对路径落到对应子目录的相对路径。
     *
     * `images/2026-11/x.jpg` + `images` → `2026-11/x.jpg`；前缀不符、空名或含 `..`
     * 时返回 null —— 备份包里的数据库不可信，别让它把文件写到 filesDir 外面去。
     */
    private fun relativeUnder(relPath: String, dirName: String): String? {
        if (!relPath.startsWith("$dirName/")) return null
        val inner = relPath.removePrefix("$dirName/")
        if (inner.isEmpty() || inner.startsWith("/")) return null
        if (inner.split('/').any { it.isEmpty() || it == ".." || it == "." }) return null
        return inner
    }

    /**
     * 字典合并：逐行 LWW（含软删行，避免「本地软删、远端旧行」把删除覆盖掉）+ 墓碑。
     *
     * 规则：
     * - 本地有墓碑的 id：忽略远端任何版本（彻底删除优先）；
     * - 远端有墓碑的 id：本地物理删除并记下墓碑；
     * - 其余按 `updated_at` 新者胜。
     */
    private suspend fun mergeDictionaries(
        remote: AppDatabase,
        localTombKeys: Set<Pair<String, String>>,
        remoteTombs: List<TombstoneEntity>,
    ): Int {
        suspend fun <T> mergeTable(
            table: String,
            remoteRows: List<T>,
            localRow: suspend (String) -> T?,
            upsert: suspend (T) -> Unit,
            hardDelete: suspend (String) -> Unit,
            id: (T) -> String,
            updatedAt: (T) -> Long,
        ): Int {
            var count = 0
            remoteRows.forEach { row ->
                val rowId = id(row)
                if ((table to rowId) in localTombKeys) return@forEach
                val local = localRow(rowId)
                if (local == null || updatedAt(row) > updatedAt(local)) {
                    upsert(row)
                    count++
                }
            }
            remoteTombs.filter { it.tableName == table }.forEach { tomb ->
                if ((table to tomb.rowId) !in localTombKeys) {
                    hardDelete(tomb.rowId)
                    db.tombstoneDao().put(tomb)
                    count++
                }
            }
            return count
        }

        var changed = 0
        changed += mergeTable(
            table = "sex_type",
            remoteRows = remote.sexTypeDao().all(),
            localRow = { db.sexTypeDao().byIdIncludingDeleted(it) },
            upsert = { db.sexTypeDao().upsert(it) },
            hardDelete = { db.sexTypeDao().hardDelete(it) },
            id = { it.id },
            updatedAt = { it.updatedAt },
        )
        changed += mergeTable(
            table = "position",
            remoteRows = remote.positionDao().all(),
            localRow = { db.positionDao().byIdIncludingDeleted(it) },
            upsert = { db.positionDao().upsert(it) },
            hardDelete = { db.positionDao().hardDelete(it) },
            id = { it.id },
            updatedAt = { it.updatedAt },
        )
        changed += mergeTable(
            table = "toy",
            remoteRows = remote.toyDao().all(),
            localRow = { db.toyDao().byIdIncludingDeleted(it) },
            upsert = { db.toyDao().upsert(it) },
            hardDelete = { db.toyDao().hardDelete(it) },
            id = { it.id },
            updatedAt = { it.updatedAt },
        )
        changed += mergeTable(
            table = "location",
            remoteRows = remote.locationDao().all(),
            localRow = { db.locationDao().byIdIncludingDeleted(it) },
            upsert = { db.locationDao().upsert(it) },
            hardDelete = { db.locationDao().hardDelete(it) },
            id = { it.id },
            updatedAt = { it.updatedAt },
        )
        return changed
    }

    private suspend fun mergeRecords(remote: AppDatabase): Int {
        var changed = 0
        remote.recordDao().allForSync().forEach { record ->
            val local = db.recordDao().findIncludingDeleted(record.id)
            if (local == null || record.updatedAt > local.updatedAt) {
                // 记录与关联必须一起落库：否则中断后会留下「记录在、关联没搬过来」的中间态
                db.withTransaction {
                    db.recordDao().upsert(record)
                    copyLinks(remote, record.id)
                }
                changed++
            }
        }
        return changed
    }

    /**
     * 照片行按 updated_at LWW 合并；远端软删胜出时同时删掉本地文件。
     *
     * 文件不在这里落盘：所有行合并完由 [reconcileMedia] 按「本地仍有效的行」从包里
     * 按需解出 —— 本地已删除的照片不会被旧备份把文件重新写回来。
     */
    private suspend fun mergePhotos(remote: AppDatabase): Int {
        var changed = 0
        remote.photoDao().allForSync().forEach { photo ->
            val local = db.photoDao().byId(photo.id)
            if (local == null || photo.updatedAt > local.updatedAt) {
                db.photoDao().insert(photo)
                if (photo.deletedAt != null) {
                    relativeUnder(photo.relPath, IMAGES_DIR)?.let { inner ->
                        runCatching { File(context.filesDir, "$IMAGES_DIR/$inner").delete() }
                    }
                }
                changed++
            }
        }
        return changed
    }

    /**
     * 整行搬运关联（含 label 快照），不按父行是否存在过滤：
     * 父行已在另一端被彻底删除时，历史关联与名字仍然要落库。
     */
    private suspend fun copyLinks(remote: AppDatabase, recordId: String) {
        val dao = db.recordDao()
        dao.clearPartners(recordId)
        dao.clearSexTypes(recordId)
        dao.clearPositions(recordId)
        dao.clearToys(recordId)
        dao.clearLocations(recordId)
        remote.recordDao().partnerLinkRows(recordId).forEach { dao.linkPartner(it.copy(recordId = recordId)) }
        remote.recordDao().sexTypeLinkRows(recordId).forEach { dao.linkSexType(it.copy(recordId = recordId)) }
        remote.recordDao().positionLinkRows(recordId).forEach { dao.linkPosition(it.copy(recordId = recordId)) }
        remote.recordDao().toyLinkRows(recordId).forEach { dao.linkToy(it.copy(recordId = recordId)) }
        remote.recordDao().locationLinkRows(recordId).forEach { dao.linkLocation(it.copy(recordId = recordId)) }
    }

    private suspend fun push(client: WebDavClient, localVersion: Long): RemoteEntry {
        val snapshot = snapshotDb()
        val deviceId = setting(KEY_DEVICE_ID) ?: UUID.randomUUID().toString().also {
            putSetting(KEY_DEVICE_ID, it)
        }
        val manifest = JSONObject()
            .put("schemaVersion", 2)
            .put("deviceId", deviceId)
            .put("exportedAt", System.currentTimeMillis())
            .put("records", db.recordDao().countActive())
            .put("dataVersion", localVersion)
            .toString()

        val archive = File(workDir, "current-upload.zip")
        try {
            BackupArchive.pack(
                snapshot,
                File(context.filesDir, "images"),
                manifest,
                archive,
                File(context.filesDir, "avatars"),
            )
        } finally {
            snapshot.delete()
        }

        val tmpPath = "$remoteDir/$CURRENT_NAME.tmp"
        client.put(tmpPath, archive)
        try {
            client.move(tmpPath, "$remoteDir/$CURRENT_NAME")
        } catch (e: SyncException) {
            // 部分 WebDAV 服务不允许 MOVE 覆盖已有文件：先删旧文件再移动
            client.delete("$remoteDir/$CURRENT_NAME")
            client.move(tmpPath, "$remoteDir/$CURRENT_NAME")
        }

        // 每天首次成功同步留一份历史，避免每次同步都产生整包照片副本
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (setting(KEY_LAST_HISTORY) != day) {
            runCatching {
                client.mkcol("$remoteDir/$HISTORY_DIR")
                client.put("$remoteDir/$HISTORY_DIR/$HISTORY_PREFIX$day.zip", archive)
                putSetting(KEY_LAST_HISTORY, day)
            }
        }
        archive.delete()

        return findCurrent(client)
            ?: RemoteEntry(CURRENT_NAME, null, 0, isDirectory = false)
    }

    /**
     * 生成一致的数据库快照：Android 10+ 用 VACUUM INTO，旧系统回退到 checkpoint + 复制。
     */
    private fun snapshotDb(): File {
        val target = File(workDir, "snapshot.db").apply { if (exists()) delete() }
        val writable = db.openHelper.writableDatabase
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val path = target.absolutePath.replace("'", "''")
                writable.execSQL("VACUUM INTO '$path'")
            }.onFailure {
                target.delete()
                writable.query("PRAGMA wal_checkpoint(FULL)").close()
                context.getDatabasePath(AppDatabase.NAME).copyTo(target, overwrite = true)
            }
        } else {
            writable.query("PRAGMA wal_checkpoint(FULL)").close()
            context.getDatabasePath(AppDatabase.NAME).copyTo(target, overwrite = true)
        }
        return target
    }

    private suspend fun rememberUploaded(uploaded: RemoteEntry, version: Long) {
        rememberRemote(client = null, version = version, result = "ok", uploaded = uploaded)
    }

    private suspend fun rememberRemote(
        client: WebDavClient?,
        version: Long,
        result: String,
        uploaded: RemoteEntry? = null,
    ) {
        val current = uploaded ?: client?.let { findCurrent(it) }
        putSetting(KEY_ETAG, current?.etag.orEmpty())
        putSetting(KEY_REMOTE_SIZE, (current?.size ?: 0L).toString())
        putSetting(KEY_LAST_BACKUP, if (current != null) CURRENT_NAME else "")
        putSetting(KEY_LOCAL_VERSION, version.toString())
        putSetting(KEY_LAST_SYNC, System.currentTimeMillis().toString())
        putSetting(KEY_LAST_RESULT, result)
    }

    private suspend fun pruneHistory(client: WebDavClient) {
        val root = runCatching { client.propfind(remoteDir) }.getOrDefault(emptyList())
        val history = runCatching { client.propfind("$remoteDir/$HISTORY_DIR") }.getOrDefault(emptyList())
        val backups = buildList {
            root.filter { !it.isDirectory && isBackup(it.path) }
                .forEach { add("$remoteDir/${it.path}" to it.path) }
            history.filter { !it.isDirectory && it.path.endsWith(".zip") }
                .forEach { add("$remoteDir/$HISTORY_DIR/${it.path}" to it.path) }
        }
        backups.sortedByDescending { it.second }
            .drop(MAX_BACKUPS)
            .forEach { (path, _) -> runCatching { client.delete(path) } }
    }

    private fun isBackup(name: String): Boolean =
        name.endsWith(".zip") && (name.startsWith(BACKUP_PREFIX) || name == "backup.zip")

    companion object {
        const val KEY_ETAG = "sync.etag"
        const val KEY_LAST_SYNC = "sync.last_at"
        const val KEY_DEVICE_ID = "sync.device_id"
        const val KEY_LAST_BACKUP = "sync.last_backup"
        const val KEY_LOCAL_VERSION = "sync.local_version"
        const val KEY_REMOTE_SIZE = "sync.remote_size"
        const val KEY_LAST_HISTORY = "sync.last_history_day"
        const val KEY_LAST_RESULT = "sync.last_result"
        const val KEY_LAST_ATTEMPT = "sync.last_attempt"

        const val CURRENT_NAME = "current.zip"
        const val HISTORY_DIR = "history"
        const val HISTORY_PREFIX = "backup-"
        const val BACKUP_PREFIX = "backup-"
        const val MAX_BACKUPS = 14

        /** 媒体目录名（相对 filesDir）；备份包里的前缀见 [BackupArchive]。 */
        const val IMAGES_DIR = "images"
        const val AVATARS_DIR = "avatars"

        /** 孤儿文件至少要「安静」这么久才清理，避开正在导入（文件先落盘、行后插入）的照片。 */
        private const val ORPHAN_MIN_AGE_MS = 10 * 60 * 1000L
    }
}
