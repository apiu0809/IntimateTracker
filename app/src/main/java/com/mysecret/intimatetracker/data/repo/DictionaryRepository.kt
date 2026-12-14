package com.mysecret.intimatetracker.data.repo

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DefaultDictionaries
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.history.HistoryTruth
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 字典项的统一视图。
 *
 * 四类字典共用一张表与一套「名称 + 备注」结构；名称在同类内唯一，
 * 且**软删行也占名**——新增/改名命中已删除项时由界面提示恢复，或者先彻底删除旧项。
 */
data class DictionaryItem(
    val id: String,
    val name: String,
    val note: String? = null,
    /** 已软删（管理页已删除区 / 编辑记录时展示历史选项）。 */
    val deleted: Boolean = false,
)

/** 新增 / 改名 / 恢复的写入结果；重名是正常结果，不是异常。 */
sealed interface DictionaryWriteResult {
    data class Saved(val id: String) : DictionaryWriteResult
    data class NameTaken(val existing: DictionaryItem) : DictionaryWriteResult
    data object InvalidName : DictionaryWriteResult
    data object NotFound : DictionaryWriteResult
}

/** 「恢复默认项」的结果：补了几项、因同名已删除项跳过几项。 */
data class DefaultsResult(
    val added: Int = 0,
    val skippedDeleted: Int = 0,
)

@Singleton
class DictionaryRepository @Inject constructor(
    private val db: AppDatabase,
    private val syncScheduler: SyncTrigger,
    private val history: HistoryTruth,
) {

    /** 测试 / 旧调用方的便捷构造；生产由 Hilt 注入 HistoryTruth。 */
    constructor(db: AppDatabase, syncScheduler: SyncTrigger) : this(db, syncScheduler, HistoryTruth(db))

    private val dao get() = db.dictionaryDao()

    fun observe(kind: DictionaryKind): Flow<List<DictionaryItem>> =
        dao.observeActive(kind.key).map { list -> list.map { it.toItem() } }

    /**
     * 含软删的全量列表：仅供「编辑记录」把已删选项也展示出来（历史真相），
     * 管理页与新建记录仍用 [observe]（只看未删项）。
     */
    fun observeIncludingDeleted(kind: DictionaryKind): Flow<List<DictionaryItem>> =
        dao.observeAllIncludingDeleted(kind.key).map { list -> list.map { it.toItem() } }

    /** 管理页「已删除」区：只列软删项，用于恢复。 */
    fun observeDeleted(kind: DictionaryKind): Flow<List<DictionaryItem>> =
        dao.observeDeleted(kind.key).map { list -> list.map { it.toItem() } }

    /**
     * 按名称查找（含已删除）；名称唯一覆盖在用 + 已删，所以最多命中一行。
     * [excludeId] 用于编辑时排除自己。
     */
    suspend fun findByName(
        kind: DictionaryKind,
        name: String,
        excludeId: String? = null,
    ): DictionaryItem? {
        val key = dictionaryNameKey(name)
        if (key.isEmpty()) return null
        val match = dao.byNameKey(kind.key, key) ?: return null
        if (match.id == excludeId) return null
        return match.toItem()
    }

    suspend fun add(
        kind: DictionaryKind,
        name: String,
        note: String? = null,
    ): DictionaryWriteResult {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return DictionaryWriteResult.InvalidName
        val key = dictionaryNameKey(trimmed)
        val notes = note.normalized()
        val result = withNameConflictGuard(kind, key) {
            db.withTransaction {
                val existing = dao.byNameKey(kind.key, key)
                if (existing != null) {
                    return@withTransaction DictionaryWriteResult.NameTaken(existing.toItem())
                }
                val now = System.currentTimeMillis()
                val entity = DictionaryEntity(
                    kind = kind.key,
                    id = UUID.randomUUID().toString(),
                    name = trimmed,
                    nameKey = key,
                    notes = notes,
                    sortOrder = dao.maxSortOrder(kind.key) + 1,
                    createdAt = now,
                    updatedAt = now,
                )
                dao.insert(entity)
                DictionaryWriteResult.Saved(entity.id)
            }
        }
        if (result is DictionaryWriteResult.Saved) syncScheduler.onLocalChange()
        return result
    }

    /**
     * 改写名称 / 备注。
     *
     * - 名称的 `name_key` 未变（只改备注或只改大小写/首尾空格）：不查重，直接保存；
     * - 改名命中任何现存项（在用或已删除）：返回 [DictionaryWriteResult.NameTaken]；
     * - 只在显示名真的变化时刷新历史关联的 label。
     */
    suspend fun update(
        kind: DictionaryKind,
        id: String,
        name: String,
        note: String? = null,
    ): DictionaryWriteResult {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return DictionaryWriteResult.InvalidName
        val key = dictionaryNameKey(trimmed)
        val notes = note.normalized()
        val result = withNameConflictGuard(kind, key) {
            db.withTransaction {
                val existing = dao.byId(kind.key, id)
                    ?: return@withTransaction DictionaryWriteResult.NotFound
                val now = System.currentTimeMillis()
                if (key != existing.nameKey) {
                    val other = dao.byNameKey(kind.key, key)
                    if (other != null && other.id != id) {
                        return@withTransaction DictionaryWriteResult.NameTaken(other.toItem())
                    }
                }
                val updated = existing.copy(
                    name = trimmed,
                    nameKey = key,
                    notes = notes,
                    updatedAt = now,
                )
                if (dao.update(updated) == 0) {
                    return@withTransaction DictionaryWriteResult.NotFound
                }
                if (existing.name != trimmed) {
                    history.syncDictionaryName(kind, id, trimmed)
                }
                DictionaryWriteResult.Saved(id)
            }
        }
        if (result is DictionaryWriteResult.Saved) syncScheduler.onLocalChange()
        return result
    }

    suspend fun delete(kind: DictionaryKind, id: String): Boolean {
        val changed = dao.softDelete(kind.key, id, System.currentTimeMillis()) > 0
        if (changed) syncScheduler.onLocalChange()
        return changed
    }

    /**
     * 彻底删除：物理删行。关联行与 label 仍在，历史记录/统计仍显示最后已知名字；
     * 名称随删行释放，之后可以重建同名项（新 id）。
     */
    suspend fun purge(kind: DictionaryKind, id: String): Boolean {
        val changed = db.withTransaction { dao.hardDelete(kind.key, id) } > 0
        if (changed) syncScheduler.onLocalChange()
        return changed
    }

    /** 恢复软删项（管理页「已删除」区）：清 deleted_at，并把序号追加到列表末尾。 */
    suspend fun restore(kind: DictionaryKind, id: String): DictionaryWriteResult =
        restoreInternal(kind, id, nameOverride = null, noteOverride = null)

    /**
     * 重名时「恢复它」：恢复旧 id，同时写回本次输入。
     *
     * 备注留空时保留旧备注，避免用户没填备注却静默清掉旧数据；
     * 名称的归一化 key 若发生变化，同样要过唯一性检查（命中在用/已删同名返回 NameTaken）。
     */
    suspend fun restoreAndUpdate(
        kind: DictionaryKind,
        id: String,
        name: String,
        note: String? = null,
    ): DictionaryWriteResult = restoreInternal(kind, id, nameOverride = name, noteOverride = note)

    private suspend fun restoreInternal(
        kind: DictionaryKind,
        id: String,
        nameOverride: String?,
        noteOverride: String?,
    ): DictionaryWriteResult {
        val targetName = nameOverride?.trim()?.takeIf { it.isNotEmpty() }
        val targetKey = targetName?.let(::dictionaryNameKey)
        val noteInput = noteOverride?.trim()?.takeIf { it.isNotEmpty() }
        val block: suspend () -> DictionaryWriteResult = {
            db.withTransaction {
                val existing = dao.byIdIncludingDeleted(kind.key, id)
                    ?: return@withTransaction DictionaryWriteResult.NotFound
                val now = System.currentTimeMillis()
                val finalName = targetName ?: existing.name
                val finalKey = targetKey ?: existing.nameKey
                if (finalKey != existing.nameKey) {
                    val other = dao.byNameKey(kind.key, finalKey)
                    if (other != null && other.id != id) {
                        return@withTransaction DictionaryWriteResult.NameTaken(other.toItem())
                    }
                }
                val wasDeleted = existing.deletedAt != null
                val updated = existing.copy(
                    name = finalName,
                    nameKey = finalKey,
                    notes = noteInput ?: existing.notes,
                    sortOrder = if (wasDeleted) dao.maxSortOrder(kind.key) + 1 else existing.sortOrder,
                    deletedAt = null,
                    updatedAt = now,
                )
                if (updated == existing) {
                    return@withTransaction DictionaryWriteResult.Saved(id)
                }
                if (dao.update(updated) == 0) {
                    return@withTransaction DictionaryWriteResult.NotFound
                }
                if (existing.name != finalName) {
                    history.syncDictionaryName(kind, id, finalName)
                }
                DictionaryWriteResult.Saved(id)
            }
        }
        val result = if (targetKey != null && targetKey != dao.byIdIncludingDeleted(kind.key, id)?.nameKey) {
            withNameConflictGuard(kind, targetKey, block)
        } else {
            block()
        }
        if (result is DictionaryWriteResult.Saved) syncScheduler.onLocalChange()
        return result
    }

    /**
     * 手动补回默认项：只补当前缺失且名称未被占用的默认名称。
     *
     * - 使用新 id 创建，不会重连被彻底删除的旧 item id / 旧记录；
     * - 已有或已软删的同名项都算占用，跳过并计入 [DefaultsResult.skippedDeleted]（软删）；
     * - 不覆盖、不排序已有项。
     */
    suspend fun restoreDefaults(kind: DictionaryKind): DefaultsResult {
        val names = DefaultDictionaries.names(kind)
        if (names.isEmpty()) return DefaultsResult()
        var added = 0
        var skippedDeleted = 0
        db.withTransaction {
            val existing = dao.allIncludingDeleted(kind.key)
            val existingByKey = existing.associateBy { it.nameKey }
            var sort = dao.maxSortOrder(kind.key)
            val now = System.currentTimeMillis()
            names.forEach { name ->
                val key = dictionaryNameKey(name)
                val occupied = existingByKey[key]
                if (occupied != null) {
                    if (occupied.deletedAt != null) skippedDeleted++
                } else {
                    sort += 1
                    dao.insert(
                        DictionaryEntity(
                            kind = kind.key,
                            id = UUID.randomUUID().toString(),
                            name = name,
                            nameKey = key,
                            notes = null,
                            sortOrder = sort,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    added++
                }
            }
        }
        if (added > 0) syncScheduler.onLocalChange()
        return DefaultsResult(added = added, skippedDeleted = skippedDeleted)
    }

    /**
     * 按 [orderedIds] 的顺序重排字典项：传入的列表就是完整展示顺序，
     * 依次写为 1..N，保证序号连续且不重复。软删项不在列表里，保留旧序号。
     */
    suspend fun reorder(kind: DictionaryKind, orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        val now = System.currentTimeMillis()
        db.withTransaction {
            orderedIds.forEachIndexed { index, id ->
                dao.setSortOrder(kind.key, id, index + 1, now)
            }
        }
        syncScheduler.onLocalChange()
    }

    /**
     * 唯一索引兜底：交易内查重之后仍可能被并发/其他入口撞上唯一约束，
     * 这里把它翻译成「同名」结果，界面不会因为数据库异常崩溃。
     */
    private suspend fun withNameConflictGuard(
        kind: DictionaryKind,
        nameKey: String,
        block: suspend () -> DictionaryWriteResult,
    ): DictionaryWriteResult = try {
        block()
    } catch (e: SQLiteConstraintException) {
        val existing = dao.byNameKey(kind.key, nameKey)
        if (existing != null) {
            DictionaryWriteResult.NameTaken(existing.toItem())
        } else {
            throw e
        }
    }

    /** 空字符串一律存 null，避免管理页出现没有内容的「说明」行。 */
    private fun String?.normalized(): String? =
        this?.trim()?.takeIf { it.isNotEmpty() }

    private fun DictionaryEntity.toItem(): DictionaryItem =
        DictionaryItem(id = id, name = name, note = notes, deleted = deletedAt != null)
}
