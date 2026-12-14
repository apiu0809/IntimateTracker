package com.mysecret.intimatetracker.data.repo

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import com.mysecret.intimatetracker.domain.LocalTime
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** 清空的结果。失败只回传文案，不让异常逃出协程变成未捕获崩溃。 */
sealed interface ClearOutcome {
    data object Cleared : ClearOutcome
    data class Failed(val message: String) : ClearOutcome
}

@Singleton
class ExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val snapshotBuilder: SnapshotBuilder,
    private val secureStore: SecureStore,
    private val time: LocalTime = LocalTime.system(),
) {

    /**
     * 导出整包（数据库 + 设置 + 头像 + 照片）到 系统下载/IntimateTracker。
     *
     * 手动导出与云端备份共用同一份快照格式，区别只在照片：导出包是自包含的，
     * 云端备份的照片按文件增量存。
     */
    suspend fun exportZip(): String? = withContext(Dispatchers.IO) {
        // MediaStore.Downloads 是 API 29+；低版本没有存储权限，直接返回失败让 UI 提示。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext null
        val built = snapshotBuilder.build(includePhotos = true)
        try {
            val archive: File = built.zip
            val stamp = time.localDateTime(time.now()).format(EXPORT_STAMP)
            val fileName = "IntimateTracker-$stamp.zip"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/IntimateTracker")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri == null) return@withContext null
            resolver.openOutputStream(uri)?.use { output ->
                archive.inputStream().use { it.copyTo(output) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            fileName
        } finally {
            built.zip.delete()
        }
    }

    /**
     * 清空：数据库全部表 + 本地照片 + 伴侣头像 + 备份缓存/索引/恢复前快照。
     *
     * 刻意不用 [androidx.room.RoomDatabase.clearAllTables]：Room 2.8 的 `performClear`
     * 删数据前会先 `invalidationTracker.sync()` 往失效追踪表插一条记录，而那张表默认是
     * **每个 SQLite 连接各一份的 TEMP 表**。本项目用系统 SQLite 驱动（底层 `SQLiteDatabase`
     * 有连接池），这条 INSERT 会落到没有 TEMP 表的连接上，抛
     * `no such table: room_table_modification_log` —— 这就是「清空所有数据」崩溃的原因。
     * 这里改成自己删表，行为等价，且不依赖 Room 的内部实现。
     */
    suspend fun clearAll(): ClearOutcome = withContext(Dispatchers.IO) {
        runCatching {
            wipeDatabase()
            File(context.filesDir, "images").deleteRecursively()
            File(context.filesDir, "avatars").deleteRecursively()
            File(context.filesDir, "backup").deleteRecursively()
            File(context.cacheDir, "backup").deleteRecursively()
            File(context.cacheDir, "sync").deleteRecursively()
            File(context.cacheDir, "export.zip").delete()
            // 清空数据也包括凭据：WebDAV 密码与备份加密口令不应留在设备上。
            secureStore.clear()
        }.fold(
            onSuccess = { ClearOutcome.Cleared },
            onFailure = { e ->
                // 协程被取消时原样抛出，别把 CancellationException 吞成「清空失败」。
                if (e is CancellationException) throw e
                ClearOutcome.Failed(e.message ?: e.javaClass.simpleName)
            },
        )
    }

    /**
     * 事务内删光所有业务表。表名从 `sqlite_master` 动态取，以后新增实体不会漏删。
     * 删除顺序不保证子表在前，所以把外键检查推迟到 commit：那时所有表都空了，
     * 不会有悬空引用（`defer_foreign_keys` 在 commit/rollback 后自动失效）。
     */
    private fun wipeDatabase() {
        val writable = db.openHelper.writableDatabase
        writable.beginTransactionNonExclusive()
        try {
            writable.execSQL("PRAGMA defer_foreign_keys = ON")
            val tables = writable.query(BUSINESS_TABLES_SQL).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            tables.forEach { writable.execSQL("DELETE FROM \"$it\"") }
            // AUTOINCREMENT 计数器一起清掉，清空后 id 从 1 重新开始。
            runCatching { writable.execSQL("DELETE FROM sqlite_sequence") }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        // 记录多的时候文件不会自己缩回来。
        runCatching { writable.execSQL("VACUUM") }
    }

    private companion object {
        val EXPORT_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.US)

        /** 业务表：排除 SQLite 内部表、`android_metadata` 与 Room 自己的 `room_*` 表。 */
        const val BUSINESS_TABLES_SQL = """
            SELECT name FROM sqlite_master
            WHERE type = 'table'
              AND name NOT LIKE 'sqlite_%'
              AND name NOT LIKE 'room_%'
              AND name != 'android_metadata'
        """
    }
}
