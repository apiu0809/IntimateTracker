package com.mysecret.intimatetracker.data.repo

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SnapshotBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val snapshotBuilder: SnapshotBuilder,
    private val secureStore: SecureStore,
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
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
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

    /** 清空：数据库全部表 + 本地照片 + 伴侣头像 + 备份缓存/索引/恢复前快照。 */
    suspend fun clearAll(): Unit = withContext(Dispatchers.IO) {
        db.clearAllTables()
        File(context.filesDir, "images").deleteRecursively()
        File(context.filesDir, "avatars").deleteRecursively()
        File(context.filesDir, "backup").deleteRecursively()
        File(context.cacheDir, "backup").deleteRecursively()
        File(context.cacheDir, "sync").deleteRecursively()
        File(context.cacheDir, "export.zip").delete()
        // 清空数据也包括凭据：WebDAV 密码与备份加密口令不应留在设备上。
        secureStore.clear()
        Unit
    }

    fun supportsDownloads() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
}
