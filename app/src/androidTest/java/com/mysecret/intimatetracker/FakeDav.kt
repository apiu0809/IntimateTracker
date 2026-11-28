package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.RemoteEntry
import com.mysecret.intimatetracker.data.sync.SyncException
import com.mysecret.intimatetracker.data.sync.WebDavClient
import java.io.File

/** 内存版 WebDAV，供备份测试使用（行为贴近真实服务：PROPFIND 只返回直接子项）。 */
class FakeDav : WebDavClient {

    val dirs = mutableSetOf<String>()
    val files = mutableMapOf<String, ByteArray>()
    val etags = mutableMapOf<String, String>()
    var putCount = 0
        private set
    private var counter = 0

    override suspend fun propfind(path: String): List<RemoteEntry> {
        val result = mutableListOf<RemoteEntry>()
        if (path in dirs) {
            result += RemoteEntry(path.substringAfterLast('/'), null, 0, true)
        }
        val prefix = "$path/"
        dirs.filter { it.startsWith(prefix) && !it.removePrefix(prefix).contains('/') }
            .forEach { result += RemoteEntry(it.substringAfterLast('/'), null, 0, true) }
        files.filterKeys { key ->
            key.startsWith(prefix) && !key.removePrefix(prefix).contains('/')
        }.forEach { (key, bytes) ->
            result += RemoteEntry(key.substringAfterLast('/'), etags[key], bytes.size.toLong(), false)
        }
        return result
    }

    override suspend fun mkcol(path: String) {
        dirs += path
    }

    override suspend fun put(path: String, file: File, ifMatch: String?): String? {
        files[path] = file.readBytes()
        putCount += 1
        counter += 1
        val etag = "\"etag-$counter\""
        etags[path] = etag
        return etag
    }

    override suspend fun get(path: String, target: File): String? {
        val bytes = files[path] ?: throw SyncException("E_NOT_FOUND", "missing $path")
        target.writeBytes(bytes)
        return etags[path]
    }

    override suspend fun move(from: String, to: String) {
        files[to] = files.remove(from)
            ?: throw SyncException("E_NOT_FOUND", "missing $from")
        etags[to] = etags.remove(from).orEmpty()
    }

    override suspend fun delete(path: String) {
        files.remove(path)
        etags.remove(path)
    }
}
