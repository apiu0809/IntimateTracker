package com.mysecret.intimatetracker.data.media

import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.sync.BackupStateStore
import com.mysecret.intimatetracker.domain.MediaManifest
import com.mysecret.intimatetracker.domain.MediaPaths
import com.mysecret.intimatetracker.domain.PhotoMediaRow
import com.mysecret.intimatetracker.domain.SweepPlan
import com.mysecret.intimatetracker.domain.buildMediaManifest
import com.mysecret.intimatetracker.domain.sweepCandidates
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** 照片行来源：生产由 Room 提供全部 photo 行（含软删），在册 / 路径规则由媒体清单 module 统一套用。 */
fun interface MediaRowSource {
    suspend fun allPhotoRows(): List<PhotoMediaRow>
}

/** 本机照片文件存储：只回答「路径」与「可用字节数」；空文件视为缺失。 */
interface MediaFileStore {
    fun fileFor(inner: String): File
    fun sizeOf(inner: String): Long?
}

/** 生产 adapter：`filesDir/images/<inner>`。 */
class FilesDirMediaFileStore(private val filesDir: File) : MediaFileStore {
    override fun fileFor(inner: String): File = File(File(filesDir, MediaPaths.IMAGES_DIR), inner)

    override fun sizeOf(inner: String): Long? =
        fileFor(inner).let { file -> if (file.isFile && file.length() > 0) file.length() else null }
}

/** 生产 adapter：全部 `photo` 行 → 媒体清单行。 */
class RoomMediaRowSource(private val db: AppDatabase) : MediaRowSource {
    override suspend fun allPhotoRows(): List<PhotoMediaRow> =
        db.photoDao().allForSync().map { PhotoMediaRow(relPath = it.relPath, deletedAt = it.deletedAt) }
}

/**
 * 一份快照在册照片的 inner 集合（相对 `images/`）。
 *
 * 实现方读不出 / 校验失败必须抛异常（不能返回空集），清理流程才能 fail-closed。
 */
fun interface SnapshotMediaReader {
    suspend fun referencedMedia(): Set<String>
}

/** 待上传照片：远端 key 与本地文件一一对应。 */
data class PendingMedia(val inner: String, val file: File, val size: Long)

/** 缺失照片：补图时应写入的本地文件。 */
data class MissingMedia(val inner: String, val file: File)

/**
 * 媒体清单 owner：Room 行 + 本机文件 + 备份状态索引 → 同一份 [MediaManifest]。
 *
 * 负责：在册 / 本地可用 / 已上传 / 缺失 / 待上传的判定、上传与补图后的索引更新、
 * 以及基于快照引用的云端清理计划。不碰 WebDAV、不删本地文件；写状态文件的操作只应由
 * 持有 BackupManager 互斥区的调用方触发。
 */
@Singleton
class MediaLedger @Inject constructor(
    private val rows: MediaRowSource,
    private val files: MediaFileStore,
    private val stateStore: BackupStateStore,
) {

    suspend fun manifest(): MediaManifest {
        val uploadedIndex = stateStore.load().media
        return buildMediaManifest(rows.allPhotoRows(), files::sizeOf, uploadedIndex)
    }

    suspend fun liveCount(): Int = manifest().liveCount

    suspend fun missingCount(): Int = manifest().missing.size

    /** 本机现有在册可用照片：inner → 字节数。 */
    suspend fun localIndex(): Map<String, Long> = manifest().local

    /** 还需上传的照片（在册、本机存在、索引缺失或大小不一致）。 */
    suspend fun pendingUploads(): List<PendingMedia> {
        val manifest = manifest()
        return manifest.pendingUpload.map { inner ->
            PendingMedia(inner = inner, file = files.fileFor(inner), size = manifest.local.getValue(inner))
        }
    }

    /** 需要补齐的照片：在册但本机缺失 / 空文件。 */
    suspend fun missingTargets(): List<MissingMedia> =
        manifest().missing.map { MissingMedia(inner = it, file = files.fileFor(it)) }

    /** 供手动导出打包：在册且本机存在的照片（inner → 本地文件）。 */
    suspend fun liveLocalFiles(): List<Pair<String, File>> {
        val manifest = manifest()
        return manifest.live.mapNotNull { inner ->
            manifest.local[inner]?.let { inner to files.fileFor(inner) }
        }
    }

    /** 上传成功后把这一批 inner → 字节数 写入索引；其它状态字段保持不变。 */
    suspend fun recordUploaded(entries: Map<String, Long>) {
        if (entries.isEmpty()) return
        val state = stateStore.load()
        stateStore.save(state.copy(media = state.media + entries))
    }

    /**
     * 云端清理计划：引用 = 当前在册 ∪ 每一份快照在册。
     *
     * 任何一份快照读不出来都会抛异常并中止（不会返回部分计划）；没有快照时同样拒绝给出计划。
     */
    suspend fun sweepPlan(
        remoteMedia: Collection<String>,
        readers: List<SnapshotMediaReader>,
    ): SweepPlan {
        check(readers.isNotEmpty()) { "没有可读取的快照，无法判断哪些照片可以清理" }
        val manifest = manifest()
        val referenced = LinkedHashSet(manifest.live)
        readers.forEach { reader -> referenced += reader.referencedMedia() }
        return SweepPlan(
            referenced = referenced,
            deletions = sweepCandidates(remoteMedia, referenced),
            snapshots = readers.size,
        )
    }
}
