package com.mysecret.intimatetracker.data.sync

import java.io.File
import java.io.IOException
import java.util.Properties

/**
 * 本地备份状态（不上传、不参与恢复）。
 *
 * 只回答两个问题：
 *  - 上次成功上传的状态包哈希是什么（用来跳过没有变化的备份）；
 *  - 哪些照片已经传过（按「相对 images 的路径 → 字节数」记录，照片不可变，大小一致即视为已上传）。
 *
 * 存储格式是 properties：单测不依赖 Android，也能直接打开看。
 */
class BackupStateStore(private val file: File) {

    data class State(
        /** 上次成功备份的目标服务器（url + 账号的哈希），换服务器后不能复用跳过判断。 */
        val remoteKey: String = "",
        val stateHash: String = "",
        val stateBytes: Long = 0,
        val lastBackupAt: Long = 0,
        /** 最近一次写历史快照的日期（yyyyMMdd）。 */
        val lastHistoryDay: String = "",
        /** 已上传照片：相对 images 的路径 → 字节数。 */
        val media: Map<String, Long> = emptyMap(),
    )

    fun load(): State {
        if (!file.isFile || file.length() == 0L) return State()
        return runCatching {
            val properties = Properties()
            file.inputStream().buffered().use { properties.load(it) }
            val media = properties.stringPropertyNames()
                .asSequence()
                .filter { it.startsWith(MEDIA_PREFIX) }
                .associate { key ->
                    key.removePrefix(MEDIA_PREFIX) to
                        (properties.getProperty(key)?.toLongOrNull() ?: 0L)
                }
            State(
                remoteKey = properties.getProperty(KEY_REMOTE) ?: "",
                stateHash = properties.getProperty(KEY_HASH) ?: "",
                stateBytes = properties.getProperty(KEY_BYTES)?.toLongOrNull() ?: 0L,
                lastBackupAt = properties.getProperty(KEY_LAST_AT)?.toLongOrNull() ?: 0L,
                lastHistoryDay = properties.getProperty(KEY_HISTORY_DAY) ?: "",
                media = media,
            )
        }.getOrDefault(State())
    }

    fun save(state: State) {
        val properties = Properties().apply {
            setProperty(KEY_REMOTE, state.remoteKey)
            setProperty(KEY_HASH, state.stateHash)
            setProperty(KEY_BYTES, state.stateBytes.toString())
            setProperty(KEY_LAST_AT, state.lastBackupAt.toString())
            setProperty(KEY_HISTORY_DAY, state.lastHistoryDay)
            state.media.forEach { (path, size) -> setProperty(MEDIA_PREFIX + path, size.toString()) }
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.outputStream().buffered().use { properties.store(it, null) }
            // Android / Linux 上 rename 会原子替换旧文件，读者不会看到「文件先被删掉」的窗口；
            // Windows（JVM 单测）不允许 rename 覆盖，再退回先删后改名。
            if (!tmp.renameTo(file)) {
                if (file.exists() && !file.delete()) throw IOException("无法覆盖备份状态文件")
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        private const val KEY_REMOTE = "remoteKey"
        private const val KEY_HASH = "stateHash"
        private const val KEY_BYTES = "stateBytes"
        private const val KEY_LAST_AT = "lastBackupAt"
        private const val KEY_HISTORY_DAY = "lastHistoryDay"
        private const val MEDIA_PREFIX = "media."
    }
}
