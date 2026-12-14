package com.mysecret.intimatetracker.data.sync

import java.util.Properties

/** 当前备份包格式版本。恢复时版本更高的包直接拒绝。 */
const val BACKUP_SCHEMA_VERSION = 3

/**
 * 备份包里的 manifest。
 *
 * 备份是单向的：包只描述「这份快照里有什么」，不携带任何多设备合并所需的状态。
 * 字段全部写成字符串，用 [Properties] 编码，避免引入 JSON 依赖，也方便单测。
 */
data class SnapshotManifest(
    val schemaVersion: Int,
    val appVersion: String,
    val createdAt: Long,
    val records: Int,
    /** 在册照片行数（路径合法、去重；与本地文件是否齐全无关）。 */
    val photos: Int,
    /** 单独存放的媒体文件数：云端状态包 = 在册照片数；手动导出包 = 0（照片在包内 `photos/`）。 */
    val mediaFiles: Int,
    val dbBytes: Long,
    val dbSha256: String,
    val encrypted: Boolean,
) {

    fun toProperties(): Properties = Properties().apply {
        setProperty(KEY_SCHEMA, schemaVersion.toString())
        setProperty(KEY_APP_VERSION, appVersion)
        setProperty(KEY_CREATED_AT, createdAt.toString())
        setProperty(KEY_RECORDS, records.toString())
        setProperty(KEY_PHOTOS, photos.toString())
        setProperty(KEY_MEDIA_FILES, mediaFiles.toString())
        setProperty(KEY_DB_BYTES, dbBytes.toString())
        setProperty(KEY_DB_SHA256, dbSha256)
        setProperty(KEY_ENCRYPTED, encrypted.toString())
    }

    companion object {
        const val KEY_SCHEMA = "schemaVersion"
        const val KEY_APP_VERSION = "appVersion"
        const val KEY_CREATED_AT = "createdAt"
        const val KEY_RECORDS = "records"
        const val KEY_PHOTOS = "photos"
        const val KEY_MEDIA_FILES = "mediaFiles"
        const val KEY_DB_BYTES = "dbBytes"
        const val KEY_DB_SHA256 = "dbSha256"
        const val KEY_ENCRYPTED = "encrypted"

        fun from(properties: Properties): SnapshotManifest? {
            val schema = properties.getProperty(KEY_SCHEMA)?.toIntOrNull() ?: return null
            return SnapshotManifest(
                schemaVersion = schema,
                appVersion = properties.getProperty(KEY_APP_VERSION).orEmpty(),
                createdAt = properties.getProperty(KEY_CREATED_AT)?.toLongOrNull() ?: 0L,
                records = properties.getProperty(KEY_RECORDS)?.toIntOrNull() ?: 0,
                photos = properties.getProperty(KEY_PHOTOS)?.toIntOrNull() ?: 0,
                mediaFiles = properties.getProperty(KEY_MEDIA_FILES)?.toIntOrNull() ?: 0,
                dbBytes = properties.getProperty(KEY_DB_BYTES)?.toLongOrNull() ?: 0L,
                dbSha256 = properties.getProperty(KEY_DB_SHA256).orEmpty(),
                encrypted = properties.getProperty(KEY_ENCRYPTED)?.toBooleanStrictOrNull() ?: false,
            )
        }
    }
}

/** 一次备份的结果。 */
sealed interface BackupResult {
    /** 本地内容与上次上传的一致、且没有待上传照片；不产生上传 / 下载请求（只做状态目录探测）。 */
    data object UpToDate : BackupResult

    data class Success(
        /** 本次新上传的照片数（照片不可变，上传过就不再传）。 */
        val mediaUploaded: Int,
        /** 状态包大小。 */
        val bytes: Long,
    ) : BackupResult

    data class Failure(val code: String, val message: String) : BackupResult
}

/** 一次恢复的结果。恢复是「整包替换」，不是合并。 */
sealed interface RestoreOutcome {
    data class Replaced(
        val records: Int,
        val photos: Int,
        /** 备份里引用、但本机还没有的照片数量，由后台补图任务补齐。 */
        val missingMedia: Int,
        /** 恢复前自动留下的本地快照文件名（可据此回退）。 */
        val safetySnapshot: String?,
    ) : RestoreOutcome

    /** 选中的不是本应用的备份包（缺少数据库 / manifest 损坏）。 */
    data object InvalidArchive : RestoreOutcome

    /** 备份包是加密的，需要先填写备份密码。 */
    data object NeedPassphrase : RestoreOutcome

    /** 备份密码不正确。 */
    data object WrongPassphrase : RestoreOutcome

    /** 备份包的数据库版本比本机新，无法安全恢复。 */
    data class TooNew(val version: Int) : RestoreOutcome

    /** 备份来自已经不再支持的旧版本。 */
    data class TooOld(val version: Int) : RestoreOutcome

    data class Failure(val message: String) : RestoreOutcome
}

/** 云端某个可用来恢复的快照（主快照或历史日备）。 */
data class RemoteBackup(
    /** 相对 WebDAV 根目录的完整路径，例如 `IntimateTracker/state/current.zip`。 */
    val path: String,
    /** 展示用文件名。 */
    val name: String,
    val size: Long,
    /** 文件名里带的日期（yyyyMMdd）；`current.zip` 解析不出来时为 null。 */
    val day: String?,
)

/** 补图结果。 */
data class MediaFillOutcome(
    val filled: Int,
    val missing: Int,
    val failed: Int,
)

/** 清理云端未引用媒体的结果。 */
data class RemoteMediaSweepOutcome(
    val deleted: Int,
    val referenced: Int,
    /** 读过的快照数量（用于向用户展示清理依据）。 */
    val snapshots: Int,
)
