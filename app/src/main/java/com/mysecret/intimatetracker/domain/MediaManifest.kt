package com.mysecret.intimatetracker.domain

/**
 * photo 表里与媒体清单相关的字段。
 *
 * [deletedAt] 非空表示软删：软删照片不进在册，但关联的历史快照仍可能引用它的文件。
 */
data class PhotoMediaRow(
    val relPath: String,
    val deletedAt: Long?,
)

/**
 * 媒体路径规则：数据库 `rel_path` ↔ 本机 `images/` ↔ 远端 `media/` ↔ 归档 `photos/`。
 *
 * 备份包里的数据库不可信，路径必须留在 `images/`（头像在 `avatars/`）之内：
 * 拒绝越界、绝对路径、空段与 `.` / `..` 段。远端与归档只使用同一段相对路径（inner）。
 */
object MediaPaths {
    const val IMAGES_DIR = "images"
    const val AVATARS_DIR = "avatars"

    /**
     * 只接受不含绝对路径 / 空段 / `.` / `..` 的相对路径（inner）；否则返回 null。
     *
     * 另外拒绝反斜杠、百分号（URL 二次解码）、`:` / `?` / `#` 与控制字符：
     * 合法照片路径只有 `yyyy-MM/<uuid>.jpg`，这些字符只可能来自畸形备份库或恶意远端文件名。
     */
    fun innerOrNull(inner: String): String? {
        if (inner.isEmpty() || inner.startsWith("/")) return null
        if (inner.any { it.code < 0x20 || it.code == 0x7F || it in "\\%:?#" }) return null
        if (inner.split('/').any { it.isEmpty() || it == ".." || it == "." }) return null
        return inner
    }

    /** `relPath` 在 `dirName/` 下的相对路径；不在该目录下或含越界段时返回 null。 */
    fun innerUnder(relPath: String, dirName: String): String? {
        if (!relPath.startsWith("$dirName/")) return null
        return innerOrNull(relPath.removePrefix("$dirName/"))
    }

    fun photoInner(relPath: String): String? = innerUnder(relPath, IMAGES_DIR)

    fun avatarInner(relPath: String): String? = innerUnder(relPath, AVATARS_DIR)
}

/**
 * 媒体清单（只含照片，头像不纳入）。
 *
 * 由 Room 行、本机文件与已上传索引一次算清：
 * - [live]：在册照片（`deletedAt == null`、路径合法、按 inner 去重）；
 * - [local]：在册且本机存在、非空的文件 → 字节数；
 * - [uploaded]：[local] 对应项里在已上传索引中记录的大小；
 * - [missing]：在册但本机缺文件（或空文件）→ 恢复后补图目标；
 * - [pendingUpload]：在册、本机存在、但索引缺失或大小不一致 → 下次备份要传的照片。
 */
data class MediaManifest(
    val live: List<String>,
    val local: Map<String, Long>,
    val uploaded: Map<String, Long>,
) {
    val liveCount: Int get() = live.size

    val missing: List<String> get() = live.filter { it !in local }

    val pendingUpload: List<String>
        get() = live.filter { inner -> local[inner]?.let { uploaded[inner] != it } == true }

    val allUploaded: Boolean get() = pendingUpload.isEmpty()
}

/** 清理计划：引用集 = 当前在册 ∪ 全部快照在册；删除候选 = 远端 `media/` 中未被引用的 inner。 */
data class SweepPlan(
    val referenced: Set<String>,
    val deletions: List<String>,
    val snapshots: Int,
)

/**
 * 组装媒体清单。
 *
 * @param rows photo 表全部行（含软删）；在册过滤、路径校验与去重由这里统一完成
 * @param localSizeOf inner → 本机文件字节数；缺失或空文件返回 null / 0
 * @param uploadedIndex `BackupStateStore.media`：inner → 已上传字节数
 */
fun buildMediaManifest(
    rows: List<PhotoMediaRow>,
    localSizeOf: (String) -> Long?,
    uploadedIndex: Map<String, Long>,
): MediaManifest {
    val live = rows.asSequence()
        .filter { it.deletedAt == null }
        .mapNotNull { MediaPaths.photoInner(it.relPath) }
        .distinct()
        .toList()
    val local = live.mapNotNull { inner ->
        localSizeOf(inner)?.takeIf { it > 0 }?.let { inner to it }
    }.toMap()
    // 只保留仍在册且本机可用的索引项；已删 / 缺失的旧索引不参与上传判断（恢复时由 localIndex 重建）。
    val uploaded = uploadedIndex.filterKeys { it in local }
    return MediaManifest(live = live, local = local, uploaded = uploaded)
}

/**
 * 远端清理候选：`remote` 中不被任何在册 / 快照引用的 inner（去重 + 排序，保证计划确定）。
 * 含越界段的远端路径不进入候选（绝不拼进 DELETE 路径）。
 */
fun sweepCandidates(remote: Collection<String>, referenced: Set<String>): List<String> =
    remote.asSequence()
        .filter { MediaPaths.innerOrNull(it) != null }
        .filterNot { it in referenced }
        .distinct()
        .sorted()
        .toList()
