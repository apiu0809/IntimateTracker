package com.mysecret.intimatetracker.data.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.annotation.VisibleForTesting
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.media.FilesDirMediaFileStore
import com.mysecret.intimatetracker.data.media.MediaLedger
import com.mysecret.intimatetracker.data.media.RoomMediaRowSource
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.MediaPaths
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 生成一份自洽、可恢复的状态快照。
 *
 * 快照里只保留「恢复需要的东西」：
 *  - 数据库去掉 settings 表（设置单独走白名单文件）；
 *  - 用户偏好写进 `settings.properties`；
 *  - 头像随包走（512px，很小）；照片默认不进包，云端按文件增量存。
 */
@Singleton
class SnapshotBuilder @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val mediaLedger: MediaLedger,
    private val time: LocalTime,
) {

    /** 测试 / 旧调用方的便捷构造：自己组装媒体清单（真实文件 + `filesDir/backup/state.properties`）。 */
    @VisibleForTesting
    constructor(context: Context, db: AppDatabase) : this(
        context = context,
        db = db,
        mediaLedger = MediaLedger(
            rows = RoomMediaRowSource(db),
            files = FilesDirMediaFileStore(context.filesDir),
            stateStore = BackupStateStore(File(context.filesDir, "backup/state.properties")),
        ),
        time = LocalTime.system(),
    )

    data class Built(
        val zip: File,
        val manifest: SnapshotManifest,
        val settings: Map<String, String>,
    )

    suspend fun build(includePhotos: Boolean, encrypted: Boolean = false): Built =
        withContext(Dispatchers.IO) {
            val work = File(context.cacheDir, "backup").apply { mkdirs() }
            val snapshot = File(work, "snapshot-${UUID.randomUUID()}.db")
            val zip = File(work, "state-${UUID.randomUUID()}.zip")
            try {
                snapshotDb(snapshot)
                cleanSnapshot(snapshot)
                val settings = collectUserSettings()
                val photos = mediaLedger.liveCount()
                // 手动导出只打包在册且本机存在的照片；孤儿 / 已删残留不进包。
                val photoFiles = if (includePhotos) mediaLedger.liveLocalFiles().toMap() else emptyMap()
                val manifest = SnapshotManifest(
                    schemaVersion = BACKUP_SCHEMA_VERSION,
                    appVersion = appVersion(),
                    createdAt = time.now(),
                    records = db.recordDao().countActive(),
                    photos = photos,
                    mediaFiles = if (includePhotos) 0 else photos,
                    dbBytes = snapshot.length(),
                    dbSha256 = sha256(snapshot),
                    encrypted = encrypted,
                )
                BackupArchive.pack(
                    dbFile = snapshot,
                    manifest = manifest,
                    settings = settings,
                    target = zip,
                    avatarsDir = File(context.filesDir, MediaPaths.AVATARS_DIR),
                    photoFiles = photoFiles,
                )
                Built(zip, manifest, settings)
            } catch (e: Exception) {
                zip.delete()
                throw e
            } finally {
                snapshot.delete()
            }
        }

    suspend fun collectUserSettings(): Map<String, String> {
        val values = db.settingsDao().observeAll().first()
            .filter { SettingsBackup.classify(it.key) == SettingsBackup.Kind.USER_PREF }
            .associate { it.key to it.value }
            .toMutableMap()

        // 壁纸取色在 SharedPreferences 里，但同样是「用户设置」，一起进白名单。
        val prefs = context.getSharedPreferences(SettingsBackup.WALLPAPER_PREFS, Context.MODE_PRIVATE)
        fun int(key: String) = prefs.getInt(key, 0).takeIf { it != 0 }?.toString()
        int(SettingsBackup.WALLPAPER_PREF_PRIMARY)?.let { values[SettingsBackup.WALLPAPER_PRIMARY] = it }
        int(SettingsBackup.WALLPAPER_PREF_SECONDARY)?.let { values[SettingsBackup.WALLPAPER_SECONDARY] = it }
        int(SettingsBackup.WALLPAPER_PREF_TERTIARY)?.let { values[SettingsBackup.WALLPAPER_TERTIARY] = it }
        if (prefs.getBoolean(SettingsBackup.WALLPAPER_PREF_FROM_IMAGE, false)) {
            values[SettingsBackup.WALLPAPER_FROM_IMAGE] = "true"
        }
        return values
    }

    fun appVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    /**
     * Android 10+ 用 VACUUM INTO 生成一致的快照；旧系统回退到 checkpoint + 复制。
     */
    private fun snapshotDb(target: File) {
        if (target.exists()) target.delete()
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
    }

    /** 快照里不保留 settings 表（设置以白名单文件为准）。 */
    private fun cleanSnapshot(file: File) {
        val database = SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        try {
            database.execSQL("DELETE FROM settings")
            // 删除行只是进 freelist，页面里仍可能残留旧值；重建文件避免设置/同步状态被「挖」出来。
            database.execSQL("VACUUM")
        } finally {
            database.close()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
