package com.mysecret.intimatetracker.data.sync

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份包结构：
 *
 * ```
 * manifest.properties   这份快照的元信息（版本 / 数量 / 数据库哈希）
 * settings.properties   用户偏好（白名单，见 [SettingsBackup]）
 * tracker.db            数据库快照
 * photos/…              仅手动导出时包含（云端备份的照片在 media/ 目录按文件存）
 * avatars/…             伴侣头像（很小，随状态包走）
 * ```
 *
 * 备份包永远是自洽的：manifest 里的 `dbSha256` 能在解包时校验，截断 / 损坏的包不会
 * 被当成「空备份」恢复。旧版本 `manifest.json` 不再读取（不做向后兼容）。
 */
object BackupArchive {

    const val DB_ENTRY = "tracker.db"
    const val MANIFEST_ENTRY = "manifest.properties"
    const val SETTINGS_ENTRY = "settings.properties"
    const val PHOTOS_PREFIX = "photos/"
    const val AVATARS_PREFIX = "avatars/"

    /** 数据库快照上限：正常只有几 MB，超过这个量级说明包被构造过。 */
    private const val MAX_DB_BYTES = 512L * 1024 * 1024

    /** 文本条目上限（manifest / settings）。 */
    private const val MAX_TEXT_BYTES = 8L * 1024 * 1024

    /** 单个媒体条目上限，避免恶意 zip 撑爆磁盘。 */
    private const val MAX_MEDIA_BYTES = 256L * 1024 * 1024

    data class Inspection(
        val manifest: SnapshotManifest,
        val settings: Map<String, String>,
        val dbSha256: String,
        val dbBytes: Long,
        /** 包里是否带 photos/ 条目（手动导出有，云端状态包没有）。 */
        val photoEntries: Int,
    )

    fun pack(
        dbFile: File,
        manifest: SnapshotManifest,
        settings: Map<String, String>,
        target: File,
        avatarsDir: File? = null,
        photosDir: File? = null,
    ) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            manifest.toProperties().store(zip, null)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(SETTINGS_ENTRY))
            SettingsBackup.toProperties(settings).store(zip, null)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(DB_ENTRY))
            dbFile.inputStream().buffered().use { it.copyTo(zip) }
            zip.closeEntry()

            packDir(zip, photosDir, PHOTOS_PREFIX)
            packDir(zip, avatarsDir, AVATARS_PREFIX)
        }
    }

    /**
     * 这个文件是不是本应用的备份包（只扫条目名，不解压）。
     *
     * 手动恢复要先给用户一个明确的「选错文件了」提示，而不是解到一半才发现没有
     * tracker.db。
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
     * 校验并解出数据库。
     *
     * @param dbTarget 为 null 时只校验、不落盘
     * @return 校验通过返回快照信息；缺 manifest、哈希不符、条目超限、zip 损坏都返回 null
     */
    fun inspect(zip: File, dbTarget: File? = null): Inspection? {
        if (!zip.isFile || zip.length() == 0L) return null
        var manifest: SnapshotManifest? = null
        var settings: Map<String, String> = emptyMap()
        var dbSha256 = ""
        var dbBytes = 0L
        var photoEntries = 0
        try {
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                var entry: ZipEntry? = input.nextEntry
                while (entry != null) {
                    when {
                        entry.name == MANIFEST_ENTRY -> {
                            val text = readLimited(input, MAX_TEXT_BYTES)
                            manifest = SnapshotManifest.from(Properties().apply { load(text.reader()) })
                        }
                        entry.name == SETTINGS_ENTRY -> {
                            val text = readLimited(input, MAX_TEXT_BYTES)
                            settings = SettingsBackup.fromProperties(Properties().apply { load(text.reader()) })
                        }
                        entry.name == DB_ENTRY -> {
                            if (entry.size > MAX_DB_BYTES) throw IOException("数据库条目过大")
                            val digest = MessageDigest.getInstance("SHA-256")
                            val output = dbTarget?.let { target ->
                                target.parentFile?.mkdirs()
                                target.outputStream().buffered()
                            }
                            try {
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    digest.update(buffer, 0, read)
                                    output?.write(buffer, 0, read)
                                    dbBytes += read
                                    if (dbBytes > MAX_DB_BYTES) throw IOException("数据库条目过大")
                                }
                            } finally {
                                output?.close()
                            }
                            dbSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                        }
                        entry.name.startsWith(PHOTOS_PREFIX) && !entry.isDirectory -> photoEntries++
                    }
                    input.closeEntry()
                    entry = input.nextEntry
                }
            }
            val parsed = manifest ?: run {
                dbTarget?.delete()
                return null
            }
            if (dbSha256.isBlank()) {
                dbTarget?.delete()
                return null
            }
            if (parsed.dbSha256.isNotBlank() && !parsed.dbSha256.equals(dbSha256, ignoreCase = true)) {
                dbTarget?.delete()
                return null
            }
            if (parsed.dbBytes > 0 && parsed.dbBytes != dbBytes) {
                dbTarget?.delete()
                return null
            }
            return Inspection(parsed, settings, dbSha256, dbBytes, photoEntries)
        } catch (e: Exception) {
            dbTarget?.delete()
            return null
        }
    }

    /** 只读 manifest，用来在恢复前给用户看摘要（不读数据库）。 */
    fun readManifest(zip: File): SnapshotManifest? = runCatching {
        ZipFile(zip).use { zipFile ->
            val entry = zipFile.getEntry(MANIFEST_ENTRY) ?: return null
            val text = zipFile.getInputStream(entry).buffered().use { it.readBytes().decodeToString() }
            SnapshotManifest.from(Properties().apply { load(text.reader()) })
        }
    }.getOrNull()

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
                if (entry.isDirectory || entry.size > MAX_MEDIA_BYTES) return@forEach
                if (target.isFile && target.length() == entry.size) return@forEach
                target.parentFile?.mkdirs()
                zipFile.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                written++
            }
        }
        return written
    }

    /** 解出数据库快照（只解 DB）。 */
    fun unpackDb(zip: File, dbTarget: File): Boolean {
        if (!zip.isFile || zip.length() == 0L) return false
        dbTarget.parentFile?.mkdirs()
        return ZipInputStream(zip.inputStream().buffered()).use { input ->
            var entry: ZipEntry? = input.nextEntry
            while (entry != null) {
                if (entry.name == DB_ENTRY) {
                    dbTarget.outputStream().use { output -> input.copyTo(output) }
                    return@use true
                }
                input.closeEntry()
                entry = input.nextEntry
            }
            false
        }
    }

    private fun readLimited(input: InputStream, limit: Long): String {
        // 不用 InputStream.readNBytes：它是 Java 9 / Android 33 才有的 API，
        // minSdk 26 上会直接 NoSuchMethodError。
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw IOException("文本条目过大")
            output.write(buffer, 0, read)
        }
        return output.toByteArray().decodeToString()
    }

    private fun packDir(zip: ZipOutputStream, dir: File?, prefix: String) {
        if (dir == null || !dir.exists()) return
        dir.walkTopDown().filter { it.isFile }.forEach { file ->
            val relative = file.relativeTo(dir).path.replace('\\', '/')
            zip.putNextEntry(ZipEntry(prefix + relative))
            file.inputStream().buffered().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}
