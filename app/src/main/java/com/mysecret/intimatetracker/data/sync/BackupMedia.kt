package com.mysecret.intimatetracker.data.sync

import java.io.File

/**
 * 本地媒体文件的孤儿清理。
 *
 * 备份恢复 / 同步合并结束后调用：`filesDir/images` 与 `filesDir/avatars` 里没有任何
 * 数据库行引用的文件都算垃圾 —— 旧版本从旧备份「复活」的已删照片、换头像后没人删的
 * 旧头像、彻底删除伴侣后留下的头像，都会在这里被扫掉。
 */
object BackupMedia {

    /**
     * 删除 [liveDir] 下没有被引用的文件。
     *
     * @param referenced 相对 [liveDir] 的文件路径集合（如 `2026-11/x.jpg`）
     * @param before 只删这个时间点之前就存在的文件：恢复 / 同步进行中用户可能正在导入
     *   新照片（文件先落盘、行随后插入），这批新文件留给下一轮清理，避免误删
     * @return 删除的文件数
     */
    fun sweep(liveDir: File, referenced: Set<String>, before: Long): Int {
        if (!liveDir.isDirectory) return 0
        var removed = 0
        liveDir.walkTopDown()
            .filter { it.isFile && it.lastModified() < before }
            .forEach { file ->
                val relPath = file.relativeTo(liveDir).path.replace('\\', '/')
                if (relPath !in referenced && runCatching { file.delete() }.getOrDefault(false)) {
                    removed++
                }
            }
        return removed
    }
}
