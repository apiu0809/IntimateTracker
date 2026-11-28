package com.mysecret.intimatetracker.data.sync

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 备份包结构：manifest.json + tracker.db + photos/ + avatars/ */
object BackupArchive {

    const val DB_ENTRY = "tracker.db"
    const val MANIFEST_ENTRY = "manifest.json"
    const val PHOTOS_PREFIX = "photos/"
    const val AVATARS_PREFIX = "avatars/"

    fun pack(
        dbFile: File,
        imagesDir: File,
        manifestJson: String,
        target: File,
        avatarsDir: File? = null,
    ) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifestJson.toByteArray())
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(DB_ENTRY))
            dbFile.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()

            packDir(zip, imagesDir, PHOTOS_PREFIX)
            packDir(zip, avatarsDir, AVATARS_PREFIX)
        }
    }

    /**
     * 这个文件是不是本应用的备份包（只扫条目名，不解压）。
     *
     * 手动恢复要先给用户一个明确的「选错文件了」提示，而不是解到一半才发现没有
     * tracker.db、最后报「合并了 0 条」让人以为备份是空的。
     */
    fun containsDb(zip: File): Boolean = runCatching {
        if (!zip.isFile || zip.length() == 0L) return@runCatching false
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            var entry: ZipEntry? = input.nextEntry
            while (entry != null) {
                if (entry.name == DB_ENTRY) return@use true
                input.closeEntry()
                entry = input.nextEntry
            }
            false
        }
    }.getOrDefault(false)

    /**
     * 只解出数据库快照。
     *
     * 恢复 / 同步不再整包解压媒体文件：图片与头像在行合并完之后由 [extract] 按需解出。
     * 旧做法「先把整包图片解到正式目录、再逐行合并」会把本地已删除照片的文件重新写回
     * 磁盘 —— 数据库行按 LWW 仍是删除态，文件却没人再引用，成了孤儿。
     *
     * @return 包里确实有 `tracker.db` 并解出时返回 true
     */
    fun unpackDb(zip: File, dbTarget: File): Boolean {
        if (!zip.isFile || zip.length() == 0L) return false
        dbTarget.parentFile?.mkdirs()
        return ZipInputStream(zip.inputStream().buffered()).use { input ->
            var entry: ZipEntry? = input.nextEntry
            while (entry != null) {
                if (entry.name == DB_ENTRY) {
                    dbTarget.outputStream().use { input.copyTo(it) }
                    return@use true
                }
                input.closeEntry()
                entry = input.nextEntry
            }
            false
        }
    }

    /**
     * 按需从备份包里解出指定条目（只用于媒体文件）。
     *
     * @param targets 条目名 → 目标文件，例如 `photos/2026-11/x.jpg` → `filesDir/images/2026-11/x.jpg`
     * @return 实际写入的文件数；条目不存在、或目标已存在且大小一致（照片文件不可变）时跳过
     */
    fun extract(zip: File, targets: Map<String, File>): Int {
        if (targets.isEmpty() || !zip.isFile) return 0
        var written = 0
        ZipFile(zip).use { zipFile ->
            targets.forEach { (name, target) ->
                val entry = zipFile.getEntry(name) ?: return@forEach
                if (entry.isDirectory) return@forEach
                if (target.isFile && target.length() == entry.size) return@forEach
                target.parentFile?.mkdirs()
                zipFile.getInputStream(entry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                written++
            }
        }
        return written
    }

    private fun packDir(zip: ZipOutputStream, dir: File?, prefix: String) {
        if (dir == null || !dir.exists()) return
        dir.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = file.relativeTo(dir).path.replace('\\', '/')
            zip.putNextEntry(ZipEntry(prefix + relative))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}
