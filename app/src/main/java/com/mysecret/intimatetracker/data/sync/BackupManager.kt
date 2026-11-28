package com.mysecret.intimatetracker.data.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.withTransaction
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.Migrations
import com.mysecret.intimatetracker.data.db.SettingEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 单设备备份：只写不读、幂等、恢复整包替换。
 *
 * 远端布局：
 * ```
 * IntimateTracker/
 *   state/current.zip           最新状态包（manifest + tracker.db + settings + avatars）
 *   state/history/backup-*.zip  历史状态包（7 日 + 4 周 + 3 月）
 *   media/2026-11/<uuid>.jpg    照片按文件存，只增不改
 * ```
 *
 * 备份流程没有「先下载再合并」：照片按 UUID 文件名增量上传，最后上传状态包作为提交点。
 * 恢复流程没有 LWW：先把备份包里的数据库校验、迁移到临时库，整表替换当前库，再按
 * 白名单恢复设置、补齐头像/照片；恢复前自动留一份本地快照。
 */
@Singleton
class BackupManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val clientFactory: WebDavClientFactory,
    private val snapshotBuilder: SnapshotBuilder,
    private val secureStore: SecureStore,
) {

    private val mutex = Mutex()
    private val knownDirs = mutableSetOf<String>()

    val isBusy: Boolean get() = mutex.isLocked

    private val workDir: File get() = File(context.cacheDir, "backup").apply { mkdirs() }
    private val stateFile: File get() = File(context.filesDir, "backup/state.properties")
    private val stateStore: BackupStateStore get() = BackupStateStore(stateFile)
    private val imagesDir: File get() = File(context.filesDir, IMAGES_DIR)
    private val avatarsDir: File get() = File(context.filesDir, AVATARS_DIR)
    private val safetyDir: File get() = File(context.filesDir, "backup/pre-restore").apply { mkdirs() }

    suspend fun testConnection(config: WebDavConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = clientFactory.create(config)
            if (client.propfind(REMOTE_ROOT).isEmpty()) client.mkcol(REMOTE_ROOT)
        }
    }

    // ---------------------------------------------------------------------
    // 备份
    // ---------------------------------------------------------------------

    suspend fun backup(config: WebDavConfig): BackupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            knownDirs.clear()
            val client = clientFactory.create(config)
            try {
                ensureDir(client, REMOTE_ROOT)
                ensureDir(client, STATE_DIR)

                val encryptionRequested = db.settingsDao().get(KEY_BACKUP_ENCRYPT) == "true"
                val passphrase = backupPassphrase()
                if (encryptionRequested && passphrase == null) {
                    // 绝不能因为口令丢了就悄悄退回明文上传。
                    return@withLock BackupResult.Failure("E_PASS", "备份加密已开启，但本机没有备份密码")
                }
                val built = snapshotBuilder.build(includePhotos = false, encrypted = passphrase != null)
                try {
                    // 内容指纹必须是确定的：zip 条目时间戳和加密随机数每次都会变，
                    // 直接哈希包体会导致「什么都没改也每次重传」。
                    val fingerprint = fingerprint(built)
                    val state = stateStore.load()
                    val key = remoteKey(config)
                    // 服务器/账号变了（或本机不知道上次传到了哪）：旧的媒体索引不再可信，
                    // 远端可能根本没有这些文件；清空后按本机文件重新上传。
                    if (state.remoteKey != key) {
                        stateStore.save(state.copy(remoteKey = "", stateHash = "", stateBytes = 0, media = emptyMap()))
                    }
                    val remote = findCurrent(client)
                    if (state.remoteKey == key &&
                        state.stateHash == fingerprint &&
                        remote != null &&
                        (remote.size <= 0L || remote.size == state.stateBytes)
                    ) {
                        rememberResult("ok")
                        return@withLock BackupResult.UpToDate
                    }

                    val mediaUploaded = uploadNewMedia(client, passphrase)

                    // 状态包最后上传：它是提交点，保证远端永远不引用还没上传的照片。
                    val toUpload = if (passphrase != null) {
                        File(workDir, "state-${UUID.randomUUID()}.enc").also {
                            BackupCrypto.encrypt(built.zip, it, passphrase)
                        }
                    } else {
                        built.zip
                    }
                    try {
                        putState(client, toUpload)
                        val after = stateStore.load()
                        stateStore.save(
                            after.copy(
                                remoteKey = key,
                                stateHash = fingerprint,
                                stateBytes = toUpload.length(),
                                lastBackupAt = System.currentTimeMillis(),
                            ),
                        )
                        runCatching { keepDailyHistory(client, toUpload) }
                    } finally {
                        if (toUpload !== built.zip) toUpload.delete()
                    }

                    runCatching { pruneHistory(client) }
                    rememberResult("ok")
                    BackupResult.Success(mediaUploaded = mediaUploaded, bytes = built.zip.length())
                } finally {
                    built.zip.delete()
                }
            } catch (e: SyncException) {
                android.util.Log.w(TAG, "backup failed ${e.code}: ${e.message}")
                BackupResult.Failure(e.code, e.message.orEmpty())
            } catch (e: Exception) {
                android.util.Log.w(TAG, "backup failed", e)
                BackupResult.Failure("E_BACKUP", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** 只上传还没传过的照片。照片文件名是 UUID 且写一次就不改，所以 size 一致即可跳过。 */
    private suspend fun uploadNewMedia(
        client: WebDavClient,
        passphrase: String?,
    ): Int {
        val photos = db.photoDao().allForSync().filter { it.deletedAt == null }
        if (photos.isEmpty()) return 0
        ensureDir(client, MEDIA_DIR)
        val pending = photos.mapNotNull { photo ->
            val inner = relativeUnder(photo.relPath, IMAGES_DIR) ?: return@mapNotNull null
            val local = File(imagesDir, inner)
            if (!local.isFile || local.length() == 0L) null else inner to local
        }
        if (pending.isEmpty()) return 0

        val index = stateStore.load().media.toMutableMap()
        var uploaded = 0
        pending.forEach { (inner, local) ->
            if (index[inner] == local.length()) return@forEach
            val parent = inner.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) ensureDir(client, "$MEDIA_DIR/$parent")
            val source = if (passphrase != null) {
                File(workDir, "media-${UUID.randomUUID()}.enc").also {
                    BackupCrypto.encrypt(local, it, passphrase)
                }
            } else {
                local
            }
            try {
                client.put("$MEDIA_DIR/$inner", source)
            } finally {
                if (source !== local) source.delete()
            }
            index[inner] = local.length()
            uploaded++
            // 每 10 张落一次索引：中断后不用从头再传，也不至于每张都重写整份索引。
            if (uploaded % 10 == 0) stateStore.save(stateStore.load().copy(media = index))
        }
        stateStore.save(stateStore.load().copy(media = index))
        return uploaded
    }

    private suspend fun putState(client: WebDavClient, file: File) {
        val tmp = "$STATE_DIR/$CURRENT_NAME.tmp"
        val current = "$STATE_DIR/$CURRENT_NAME"
        client.put(tmp, file)
        try {
            client.move(tmp, current)
            return
        } catch (_: SyncException) {
            // 有的服务不允许 MOVE 覆盖已有文件。不要先删 current：万一是网络抖动，
            // 删掉旧快照后就什么都不剩了；直接 PUT 覆盖，失败时旧 current 仍在。
            client.put(current, file)
            runCatching { client.delete(tmp) }
        }
    }

    private suspend fun keepDailyHistory(client: WebDavClient, file: File) {
        val today = dayStamp()
        if (stateStore.load().lastHistoryDay == today) return
        ensureDir(client, HISTORY_DIR)
        client.put("$HISTORY_DIR/backup-$today.zip", file)
        stateStore.save(stateStore.load().copy(lastHistoryDay = today))
    }

    private suspend fun pruneHistory(client: WebDavClient) {
        val entries = runCatching { client.propfind(HISTORY_DIR) }.getOrDefault(emptyList())
        val snapshots = entries.filter { !it.isDirectory && it.path.endsWith(".zip") }
            .mapNotNull { BackupRetention.parse(it.path) }
        BackupRetention.toDelete(snapshots).forEach { name ->
            runCatching { client.delete("$HISTORY_DIR/$name") }
        }
    }

    // ---------------------------------------------------------------------
    // 云端快照列表
    // ---------------------------------------------------------------------

    suspend fun listRemoteBackups(config: WebDavConfig): Result<List<RemoteBackup>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = clientFactory.create(config)
                val state = client.propfind(STATE_DIR)
                if (state.isEmpty()) {
                    runCatching { client.mkcol(REMOTE_ROOT) }
                    runCatching { client.mkcol(STATE_DIR) }
                }
                val current = state.firstOrNull { !it.isDirectory && it.path == CURRENT_NAME }
                val history = runCatching { client.propfind(HISTORY_DIR) }.getOrDefault(emptyList())
                buildList {
                    current?.let {
                        add(RemoteBackup("$STATE_DIR/${it.path}", it.path, it.size, dayOf(it.path)))
                    }
                    history.filter { !it.isDirectory && it.path.endsWith(".zip") }
                        .sortedByDescending { it.path }
                        .forEach {
                            add(
                                RemoteBackup(
                                    path = "$HISTORY_DIR/${it.path}",
                                    name = it.path,
                                    size = it.size,
                                    day = dayOf(it.path),
                                ),
                            )
                        }
                }
            }
        }

    // ---------------------------------------------------------------------
    // 恢复
    // ---------------------------------------------------------------------

    suspend fun restoreFromRemote(
        config: WebDavConfig,
        backup: RemoteBackup,
        passphrase: String? = null,
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            knownDirs.clear()
            val client = clientFactory.create(config)
            val download = File(workDir, "restore-${UUID.randomUUID()}.download")
            try {
                client.get(backup.path, download)
                restorePackage(download, passphrase, fromRemote = true)
            } catch (e: SyncException) {
                RestoreOutcome.Failure(e.message.orEmpty().ifBlank { e.code })
            } catch (e: Exception) {
                android.util.Log.w(TAG, "restore from remote failed", e)
                RestoreOutcome.Failure(e.message ?: e.javaClass.simpleName)
            } finally {
                download.delete()
            }
        }
    }

    suspend fun restoreFromLocalFile(archive: File, passphrase: String? = null): RestoreOutcome =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                knownDirs.clear()
                try {
                    restorePackage(archive, passphrase, fromRemote = false)
                } catch (e: Exception) {
                    android.util.Log.w(TAG, "restore from file failed", e)
                    RestoreOutcome.Failure(e.message ?: e.javaClass.simpleName)
                }
            }
        }

    private suspend fun restorePackage(
        source: File,
        enteredPassphrase: String?,
        fromRemote: Boolean,
    ): RestoreOutcome {
        if (!source.isFile || source.length() == 0L) return RestoreOutcome.InvalidArchive

        var plain = source
        var decrypted: File? = null
        var restoredPassphrase: String? = null
        if (BackupCrypto.isEncrypted(source)) {
            val passphrase = enteredPassphrase?.takeIf { it.isNotBlank() } ?: storedPassphrase()
                ?: return RestoreOutcome.NeedPassphrase
            val target = File(workDir, "restore-${UUID.randomUUID()}.zip")
            try {
                BackupCrypto.decrypt(source, target, passphrase)
            } catch (e: BackupCrypto.WrongPassphraseException) {
                target.delete()
                return RestoreOutcome.WrongPassphrase
            }
            decrypted = target
            plain = target
            restoredPassphrase = passphrase
        }

        val workName = "restore-${UUID.randomUUID()}.db"
        val workDb = context.getDatabasePath(workName)
        val cleanDb = File(workDir, "clean-${UUID.randomUUID()}.db")
        try {
            workDb.parentFile?.mkdirs()
            val inspection = BackupArchive.inspect(plain, workDb) ?: return RestoreOutcome.InvalidArchive
            if (inspection.manifest.schemaVersion > BACKUP_SCHEMA_VERSION) {
                return RestoreOutcome.TooNew(inspection.manifest.schemaVersion)
            }

            val counts = migrateRestoredDb(workName, cleanDb) ?: return RestoreOutcome.InvalidArchive

            // 恢复前先留一份本地快照：替换不可逆，至少给用户一个回退点。
            val safety = createSafetySnapshot()
                ?: return RestoreOutcome.Failure("无法创建恢复前的本地快照（存储空间不足？）")

            replaceAllTables(cleanDb)
            applySettings(inspection.settings)
            // 恢复的是加密备份：本机也要保持加密，否则下次备份会悄悄变回明文，
            // 后台补图也会因为「本机没开加密」而拿不到口令。
            restoredPassphrase?.let { pass ->
                db.settingsDao().put(SettingEntity(KEY_BACKUP_ENCRYPT, "true"))
                secureStore.setBackupPassphrase(pass)
            }
            runCatching { reconcileMedia(plain) }
            resetStateAfterRestore(fromRemote)
            val missing = missingMediaCountInternal()
            rememberResult("restored")
            return RestoreOutcome.Replaced(
                records = counts.records,
                photos = counts.photos,
                missingMedia = missing,
                safetySnapshot = safety,
            )
        } catch (e: BackupCrypto.WrongPassphraseException) {
            return RestoreOutcome.WrongPassphrase
        } catch (e: Exception) {
            android.util.Log.w(TAG, "restore failed", e)
            return RestoreOutcome.Failure(e.message ?: e.javaClass.simpleName)
        } finally {
            decrypted?.delete()
            cleanupRestoreDb(workName)
            cleanDb.delete()
        }
    }

    private data class RestoreCounts(val records: Int, val photos: Int)

    /**
     * 用 Room 打开备份里的数据库（顺带跑迁移），再复制成单文件快照。
     * 之后用 ATTACH + INSERT SELECT 整表替换，避免逐行映射和字段遗漏。
     */
    private fun migrateRestoredDb(workName: String, cleanDb: File): RestoreCounts? {
        // 只清 journal：inspect 已经把数据库写到 getDatabasePath(workName) 了。
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            context.getDatabasePath(workName + suffix).delete()
        }
        val temp = Room.databaseBuilder(context, AppDatabase::class.java, workName)
            .addMigrations(*Migrations.ALL)
            .build()
        try {
            temp.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
        } catch (e: Exception) {
            android.util.Log.w(TAG, "restored db is not usable", e)
            return null
        } finally {
            runCatching { temp.close() }
        }
        val dbFile = context.getDatabasePath(workName)
        runCatching { dbFile.copyTo(cleanDb, overwrite = true) }.getOrElse { return null }
        return runCatching {
            val sqlite = SQLiteDatabase.openDatabase(cleanDb.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            try {
                RestoreCounts(
                    records = count(sqlite, "record"),
                    photos = count(sqlite, "photo"),
                )
            } finally {
                sqlite.close()
            }
        }.getOrNull()
    }

    private fun count(sqlite: SQLiteDatabase, table: String): Int =
        sqlite.rawQuery("SELECT COUNT(*) FROM $table WHERE deleted_at IS NULL", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    /**
     * 整表替换。顺序满足外键：先删子表、再删父表；先插父表、再插子表。
     * settings 表不参与替换：它由白名单文件单独恢复，避免把同步状态 / 密码搬回来。
     */
    private fun replaceAllTables(cleanDb: File) {
        val writable = db.openHelper.writableDatabase
        writable.execSQL("ATTACH DATABASE ? AS restored", arrayOf<Any?>(cleanDb.absolutePath))
        try {
            writable.beginTransaction()
            try {
                DELETE_ORDER.forEach { writable.execSQL("DELETE FROM main.$it") }
                INSERT_ORDER.forEach { writable.execSQL("INSERT INTO main.$it SELECT * FROM restored.$it") }
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        } finally {
            runCatching { writable.execSQL("DETACH DATABASE restored") }
        }
    }

    private suspend fun applySettings(values: Map<String, String>) {
        val databaseValues = values.filterKeys { !it.startsWith("theme.wallpaper.") }
        db.withTransaction {
            val current = db.settingsDao().all()
            current.filter { SettingsBackup.classify(it.key) == SettingsBackup.Kind.USER_PREF }
                .forEach { db.settingsDao().delete(it.key) }
            databaseValues.forEach { (key, value) -> db.settingsDao().put(SettingEntity(key, value)) }
        }
        applyWallpaperSettings(values)
    }

    /** 壁纸取色：备份里没有就清空，保证「替换」语义一致。 */
    private fun applyWallpaperSettings(values: Map<String, String>) {
        val prefs = context.getSharedPreferences(SettingsBackup.WALLPAPER_PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().clear()
        values[SettingsBackup.WALLPAPER_PRIMARY]?.toIntOrNull()
            ?.let { editor.putInt(SettingsBackup.WALLPAPER_PREF_PRIMARY, it) }
        values[SettingsBackup.WALLPAPER_SECONDARY]?.toIntOrNull()
            ?.let { editor.putInt(SettingsBackup.WALLPAPER_PREF_SECONDARY, it) }
        values[SettingsBackup.WALLPAPER_TERTIARY]?.toIntOrNull()
            ?.let { editor.putInt(SettingsBackup.WALLPAPER_PREF_TERTIARY, it) }
        if (values[SettingsBackup.WALLPAPER_FROM_IMAGE] == "true") {
            editor.putBoolean(SettingsBackup.WALLPAPER_PREF_FROM_IMAGE, true)
        }
        editor.apply()
    }

    /**
     * 按恢复后的行补文件：头像随状态包走；手动导出包里可能带 photos/，也一并补。
     * 云端状态包不带照片，剩下的缺图交给 [fillMissingMedia]。
     */
    private suspend fun reconcileMedia(archive: File): Int {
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
        return BackupArchive.extract(archive, targets)
    }

    private suspend fun resetStateAfterRestore(fromRemote: Boolean) {
        val localMedia = localMediaIndex()
        val state = stateStore.load()
        // 本地文件恢复不知道远端有没有这些照片：清掉服务器标识，下次备份全量补传媒体。
        // 云端恢复则可以复用同服务器的媒体索引，避免重复上传。
        stateStore.save(
            state.copy(
                remoteKey = if (fromRemote) state.remoteKey else "",
                stateHash = "",
                stateBytes = 0,
                media = localMedia,
            ),
        )
        val missing = missingMediaCountInternal()
        updateMediaStatus(missing, missing)
    }

    private suspend fun createSafetySnapshot(): String? {
        val built = runCatching { snapshotBuilder.build(includePhotos = false) }.getOrNull() ?: return null
        return try {
            val name = "pre-restore-${fileStamp()}.zip"
            built.zip.copyTo(File(safetyDir, name), overwrite = true)
            pruneSafetySnapshots()
            name
        } catch (e: Exception) {
            null
        } finally {
            built.zip.delete()
        }
    }

    private fun pruneSafetySnapshots() {
        val files = safetyDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(SAFETY_KEEP).forEach { it.delete() }
    }

    /** 先写同目录临时文件再改名：进程被杀也不会留下半张照片被当成「已补齐」。 */
    private fun atomicReplace(source: File, target: File) {
        val tmp = File(target.parentFile, target.name + ".part")
        try {
            source.copyTo(tmp, overwrite = true)
            if (target.exists() && !target.delete()) error("无法覆盖旧照片")
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    private suspend fun missingMediaCountInternal(): Int =
        db.photoDao().allForSync().count { photo ->
            if (photo.deletedAt != null) return@count false
            val inner = relativeUnder(photo.relPath, IMAGES_DIR) ?: return@count false
            val file = File(imagesDir, inner)
            !file.isFile || file.length() == 0L
        }

    /** 本机现有照片的索引：相对 images 的路径 → 字节数。 */
    private suspend fun localMediaIndex(): Map<String, Long> =
        db.photoDao().allForSync()
            .filter { it.deletedAt == null }
            .mapNotNull { photo ->
                val inner = relativeUnder(photo.relPath, IMAGES_DIR) ?: return@mapNotNull null
                val file = File(imagesDir, inner)
                if (file.isFile && file.length() > 0) inner to file.length() else null
            }
            .toMap()

    // ---------------------------------------------------------------------
    // 补图 / 清理
    // ---------------------------------------------------------------------

    suspend fun missingMediaCount(): Int = withContext(Dispatchers.IO) { missingMediaCountInternal() }

    /**
     * 恢复后补齐本机缺失的照片。只拉缺失文件、不覆盖已有文件，失败不会影响已恢复的数据。
     */
    suspend fun fillMissingMedia(
        config: WebDavConfig,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): MediaFillOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            val client = clientFactory.create(config)
            val passphrase = storedPassphrase()
            val missing = db.photoDao().allForSync()
                .filter { it.deletedAt == null }
                .mapNotNull { photo ->
                    val inner = relativeUnder(photo.relPath, IMAGES_DIR) ?: return@mapNotNull null
                    val file = File(imagesDir, inner)
                    if (file.isFile && file.length() > 0) null else inner
                }
            if (missing.isEmpty()) {
                updateMediaStatus(0, 0)
                stateStore.save(stateStore.load().copy(media = localMediaIndex()))
                return@withLock MediaFillOutcome(filled = 0, missing = 0, failed = 0)
            }

            updateMediaStatus(missing.size, missing.size)
            db.settingsDao().put(SettingEntity(KEY_MEDIA_FILLING, "true"))
            var filled = 0
            var failed = 0
            try {
                for ((index, inner) in missing.withIndex()) {
                    val target = File(imagesDir, inner)
                    val temp = File(workDir, "media-${UUID.randomUUID()}.download")
                    try {
                        client.get("$MEDIA_DIR/$inner", temp)
                        target.parentFile?.mkdirs()
                        if (BackupCrypto.isEncrypted(temp)) {
                            val pass = passphrase
                                ?: throw SyncException("E_PASS", "备份已加密，请先填写备份密码")
                            val plain = File(workDir, "media-${UUID.randomUUID()}.jpg")
                            try {
                                BackupCrypto.decrypt(temp, plain, pass)
                                atomicReplace(plain, target)
                            } finally {
                                plain.delete()
                            }
                        } else {
                            atomicReplace(temp, target)
                        }
                        filled++
                    } catch (e: SyncException) {
                        if (e.code == "E_NOT_FOUND") {
                            failed++
                        } else {
                            throw e
                        }
                    } catch (e: BackupCrypto.WrongPassphraseException) {
                        throw SyncException("E_PASS", "备份密码不正确")
                    } finally {
                        temp.delete()
                    }
                    updateMediaStatus(missing.size - filled - failed)
                    onProgress?.invoke(index + 1, missing.size)
                }
            } finally {
                db.settingsDao().put(SettingEntity(KEY_MEDIA_FILLING, "false"))
            }
            // 补回来的照片纳入媒体索引，否则下次备份会把它们当新文件再传一遍。
            stateStore.save(stateStore.load().copy(media = localMediaIndex()))
            MediaFillOutcome(filled = filled, missing = missing.size - filled, failed = failed)
        }
    }

    /**
     * 删除云端没有任何快照引用的照片文件。
     *
     * 删除前会把本机 + 所有历史快照引用的照片并集算出来；任何一个快照读不出来就中止，
     * 宁可少清，不可误删。照片文件名不可变，所以清理不会影响已有快照的完整性。
     */
    suspend fun sweepRemoteMedia(config: WebDavConfig): RemoteMediaSweepOutcome =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val client = clientFactory.create(config)
                val passphrase = storedPassphrase()
                val snapshots = buildList {
                    findCurrent(client)?.let { add("$STATE_DIR/${it.path}") }
                    // 历史目录读失败必须中止清理：漏读一份快照就可能把仍被它引用的照片删掉。
                    client.propfind(HISTORY_DIR)
                        .filter { !it.isDirectory && it.path.endsWith(".zip") }
                        .forEach { add("$HISTORY_DIR/${it.path}") }
                }
                if (snapshots.isEmpty()) {
                    throw SyncException("E_NOT_FOUND", "云端还没有备份，无法判断哪些照片可以清理")
                }

                val referenced = activePhotoInnerPaths().toMutableSet()
                for (path in snapshots) {
                    val download = File(workDir, "sweep-${UUID.randomUUID()}.bin")
                    val plain = File(workDir, "sweep-${UUID.randomUUID()}.zip")
                    val dbFile = context.getDatabasePath("sweep-${UUID.randomUUID()}.db")
                    try {
                        client.get(path, download)
                        val source = if (BackupCrypto.isEncrypted(download)) {
                            val pass = passphrase
                                ?: throw SyncException("E_PASS", "备份已加密，请先填写备份密码")
                            BackupCrypto.decrypt(download, plain, pass)
                            plain
                        } else {
                            download
                        }
                        BackupArchive.inspect(source, dbFile)
                            ?: throw SyncException("E_VERIFY", "快照校验失败，已取消清理")
                        referenced += photoInnerPathsFromDb(dbFile)
                    } finally {
                        download.delete()
                        plain.delete()
                        dbFile.delete()
                        File(dbFile.parentFile, dbFile.name + "-wal").delete()
                        File(dbFile.parentFile, dbFile.name + "-shm").delete()
                    }
                }

                var deleted = 0
                listRemoteMedia(client).forEach { inner ->
                    if (inner !in referenced) {
                        runCatching { client.delete("$MEDIA_DIR/$inner") }.onSuccess { deleted++ }
                    }
                }
                RemoteMediaSweepOutcome(deleted = deleted, referenced = referenced.size, snapshots = snapshots.size)
            }
        }

    private suspend fun activePhotoInnerPaths(): Set<String> =
        db.photoDao().allForSync()
            .filter { it.deletedAt == null }
            .mapNotNull { relativeUnder(it.relPath, IMAGES_DIR) }
            .toSet()

    private fun photoInnerPathsFromDb(file: File): Set<String> = runCatching {
        val sqlite = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            sqlite.rawQuery("SELECT rel_path FROM photo WHERE deleted_at IS NULL", null).use { cursor ->
                buildSet {
                    while (cursor.moveToNext()) {
                        relativeUnder(cursor.getString(0), IMAGES_DIR)?.let(::add)
                    }
                }
            }
        } finally {
            sqlite.close()
        }
    }.getOrElse { throw SyncException("E_VERIFY", "快照数据库不可读，已取消清理") }

    /** 递归列出云端 media/ 下的文件（相对 media/ 的路径）。 */
    private suspend fun listRemoteMedia(client: WebDavClient): List<String> {
        val result = mutableListOf<String>()

        suspend fun walk(path: String, prefix: String, depth: Int) {
            val entries = runCatching { client.propfind(path) }.getOrDefault(emptyList())
            val self = path.substringAfterLast('/')
            entries.forEach { entry ->
                val name = entry.path
                if (name.isBlank() || name == self) return@forEach
                val child = if (prefix.isEmpty()) name else "$prefix/$name"
                if (entry.isDirectory) {
                    if (depth < 4) walk("$path/$name", child, depth + 1)
                } else {
                    result += child
                }
            }
        }
        walk(MEDIA_DIR, "", 0)
        return result
    }

    // ---------------------------------------------------------------------
    // 基础件
    // ---------------------------------------------------------------------

    suspend fun lastBackupAt(): Long = withContext(Dispatchers.IO) {
        db.settingsDao().get(KEY_LAST_SYNC)?.toLongOrNull() ?: 0L
    }

    private fun storedPassphrase(): String? =
        secureStore.getBackupPassphrase().takeIf { it.isNotBlank() }

    private suspend fun backupPassphrase(): String? {
        if (db.settingsDao().get(KEY_BACKUP_ENCRYPT) != "true") return null
        return storedPassphrase()
    }

    private suspend fun rememberResult(result: String) {
        db.settingsDao().put(SettingEntity(KEY_LAST_RESULT, result))
        if (result == "ok" || result == "restored") {
            db.settingsDao().put(SettingEntity(KEY_LAST_SYNC, System.currentTimeMillis().toString()))
        }
    }

    private suspend fun updateMediaStatus(missing: Int, total: Int? = null) {
        db.settingsDao().put(SettingEntity(KEY_MEDIA_MISSING, missing.toString()))
        if (total != null) db.settingsDao().put(SettingEntity(KEY_MEDIA_TOTAL, total.toString()))
        db.settingsDao().put(SettingEntity(KEY_MEDIA_AT, System.currentTimeMillis().toString()))
    }

    private suspend fun ensureDir(client: WebDavClient, path: String) {
        if (path in knownDirs) return
        if (client.propfind(path).isEmpty()) runCatching { client.mkcol(path) }
        knownDirs += path
    }

    private suspend fun findCurrent(client: WebDavClient): RemoteEntry? =
        client.propfind(STATE_DIR).firstOrNull { !it.isDirectory && it.path == CURRENT_NAME }

    private fun deleteDbFiles(name: String) {
        listOf("", "-wal", "-shm", "-journal").forEach {
            context.getDatabasePath(name + it).delete()
        }
    }

    private fun cleanupRestoreDb(name: String) = deleteDbFiles(name)

    private fun remoteKey(config: WebDavConfig): String =
        sha256((normalizeDavUrl(config.url).lowercase() + "\n" + config.user).toByteArray())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * 内容指纹：数据库哈希 + 设置 + 头像文件清单。
     * 与 zip 的时间戳、加密随机数无关，用来判断「备份内容有没有变」。
     */
    private fun fingerprint(built: SnapshotBuilder.Built): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun put(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        put(built.manifest.dbSha256)
        put(built.manifest.encrypted.toString())
        built.settings.toSortedMap().forEach { (key, value) ->
            put(key)
            put(value)
        }
        avatarsDir.listFiles()?.sortedBy { it.name }?.forEach { file ->
            put(file.name)
            put(file.length().toString())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun dayOf(name: String): String? = Regex("""(\d{8})""").find(name)?.groupValues?.get(1)

    private fun dayStamp(): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    private fun fileStamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /**
     * 把数据库里的媒体相对路径落到对应子目录的相对路径。
     * 备份包里的数据库不可信，别让它把文件写到 filesDir 外面去。
     */
    private fun relativeUnder(relPath: String, dirName: String): String? {
        if (!relPath.startsWith("$dirName/")) return null
        val inner = relPath.removePrefix("$dirName/")
        if (inner.isEmpty() || inner.startsWith("/")) return null
        if (inner.split('/').any { it.isEmpty() || it == ".." || it == "." }) return null
        return inner
    }

    companion object {
        const val TAG = "BackupManager"

        const val REMOTE_ROOT = "IntimateTracker"
        const val STATE_DIR = "$REMOTE_ROOT/state"
        const val HISTORY_DIR = "$STATE_DIR/history"
        const val MEDIA_DIR = "$REMOTE_ROOT/media"

        const val CURRENT_NAME = "current.zip"
        const val IMAGES_DIR = "images"
        const val AVATARS_DIR = "avatars"

        const val KEY_LAST_SYNC = "sync.last_at"
        const val KEY_LAST_RESULT = "sync.last_result"
        const val KEY_LAST_ATTEMPT = "sync.last_attempt"
        const val KEY_BACKUP_ENCRYPT = "backup.encrypt"
        const val KEY_MEDIA_MISSING = "backup.media.missing"
        const val KEY_MEDIA_TOTAL = "backup.media.total"
        const val KEY_MEDIA_FILLING = "backup.media.filling"
        const val KEY_MEDIA_AT = "backup.media.at"

        const val SAFETY_KEEP = 3

        val DELETE_ORDER = listOf(
            "record_partner_cross_ref",
            "record_sex_type_cross_ref",
            "record_position_cross_ref",
            "record_toy_cross_ref",
            "record_location_cross_ref",
            "photo",
            "record",
            "partner",
            "sex_type",
            "position",
            "toy",
            "location",
            "template",
            "tombstone",
            "sync_meta",
        )

        val INSERT_ORDER = listOf(
            "partner",
            "sex_type",
            "position",
            "toy",
            "location",
            "record",
            "record_partner_cross_ref",
            "record_sex_type_cross_ref",
            "record_position_cross_ref",
            "record_toy_cross_ref",
            "record_location_cross_ref",
            "photo",
            "template",
        )
    }
}
