package com.mysecret.intimatetracker.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.PhotoEntity
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.MediaPaths
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.YearMonth
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class PhotoRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val syncScheduler: SyncTrigger,
    private val time: LocalTime = LocalTime.system(),
) {

    fun fileFor(relPath: String): File = File(context.filesDir, relPath)

    fun observeAll(): Flow<List<PhotoEntity>> = db.photoDao().observeAll()

    fun observeAlbum(): Flow<List<com.mysecret.intimatetracker.data.db.PhotoWithRecord>> =
        db.photoDao().observeAllWithRecord()

    suspend fun photosFor(recordId: String): List<PhotoEntity> = db.photoDao().byRecord(recordId)

    /** 把系统相册的 Uri 复制压缩到 filesDir/images/yyyy-MM/<uuid>.jpg，并写入 photo 表。 */
    suspend fun import(recordId: String, uris: List<Uri>): List<PhotoEntity> = withContext(Dispatchers.IO) {
        val now = time.now()
        val month = time.localMonth(now)
        val imported = uris.mapNotNull { uri ->
            runCatching { copyToPrivate(uri, month) }.getOrNull()?.let { (relPath, width, height, size) ->
                val entity = PhotoEntity(
                    id = UUID.randomUUID().toString(),
                    recordId = recordId,
                    relPath = relPath,
                    width = width,
                    height = height,
                    sizeBytes = size,
                    createdAt = now,
                    updatedAt = now,
                )
                db.photoDao().insert(entity)
                entity
            }
        }
        if (imported.isNotEmpty()) syncScheduler.onLocalChange()
        imported
    }

    suspend fun delete(photo: PhotoEntity) {
        db.photoDao().softDelete(photo.id, time.now())
        runCatching { fileFor(photo.relPath).delete() }
        syncScheduler.onLocalChange()
    }

    private fun copyToPrivate(uri: Uri, month: YearMonth): PhotoFile {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE) sample *= 2

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
            ?: error("无法解码图片")
        // 相册里很多照片的像素是横的，方向写在 EXIF 里；重新编码会丢 EXIF，必须先把像素转正。
        val bitmap = applyExifOrientation(uri, decoded)
        if (bitmap !== decoded) decoded.recycle()

        val scaled = scaleDown(bitmap)
        val width = scaled.width
        val height = scaled.height
        val monthDir = File(context.filesDir, "${MediaPaths.IMAGES_DIR}/$month").apply { mkdirs() }
        val file = File(monthDir, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 85, out) }
        if (scaled !== bitmap) bitmap.recycle()
        scaled.recycle()

        return PhotoFile(
            relPath = file.relativeTo(context.filesDir).path,
            width = width,
            height = height,
            size = file.length(),
        )
    }

    /** 头像：中心裁成正方形，缩到 512px 存到 filesDir/avatars/，返回相对路径。 */
    suspend fun importAvatar(uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("无法读取图片")

        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("无法解码图片")
        val bitmap = applyExifOrientation(uri, decoded)
        if (bitmap !== decoded) decoded.recycle()

        val side = min(bitmap.width, bitmap.height)
        val left = (bitmap.width - side) / 2
        val top = (bitmap.height - side) / 2
        val square = Bitmap.createBitmap(bitmap, left, top, side, side)
        val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
        if (square !== bitmap) bitmap.recycle()
        if (scaled !== square) square.recycle()

        val dir = File(context.filesDir, MediaPaths.AVATARS_DIR).apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 88, out) }
        scaled.recycle()
        file.relativeTo(context.filesDir).path
    }
    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE) return bitmap
        val ratio = MAX_EDGE.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * 按 EXIF 方向把像素转正。
     *
     * 保存前会重新编码成 JPEG，EXIF 不会跟着走；如果不先转正，竖拍照片会永久横躺。
     * 读不到 EXIF 时原样返回，不让方向信息成为导入失败的理由。
     */
    private fun applyExifOrientation(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private data class PhotoFile(val relPath: String, val width: Int, val height: Int, val size: Long)

    companion object {
        private const val MAX_EDGE = 2048
    }
}
