package com.mysecret.intimatetracker.ui.dictionary

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.repo.DefaultsResult
import com.mysecret.intimatetracker.data.repo.DictionaryItem
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.DictionaryWriteResult
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 编辑器内容；[item] 为空表示新增。状态放在 ViewModel 里，配置变更/异步查重都不丢输入。 */
data class DictionaryEditorState(
    val item: DictionaryItem? = null,
    val name: String = "",
    val note: String = "",
)

enum class DictionaryConflictKind {
    /** 新增命中同名在用项：可去编辑它。 */
    ADD_ACTIVE,

    /** 新增命中同名已删除项：可恢复它。 */
    ADD_DELETED,

    /** 编辑改名命中现存项：必须换名。 */
    EDIT,
}

data class DictionaryNameConflict(
    val existing: DictionaryItem,
    val kind: DictionaryConflictKind,
)

@HiltViewModel
class DictionaryViewModel @Inject constructor(
    private val repository: DictionaryRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val kind: DictionaryKind = DictionaryKind.fromRoute(savedStateHandle.get<String>("kind"))

    val items = repository.observe(kind)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 管理页「已删除」区。 */
    val deletedItems = repository.observeDeleted(kind)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var editor by mutableStateOf<DictionaryEditorState?>(null)
        private set

    var conflict by mutableStateOf<DictionaryNameConflict?>(null)
        private set

    var pendingDelete by mutableStateOf<DictionaryItem?>(null)
        private set

    var pendingPurge by mutableStateOf<DictionaryItem?>(null)
        private set

    /** 一次性提示文案（补默认项、写入失败等），由界面以 Toast 展示后清空。 */
    var notice by mutableStateOf<String?>(null)
        private set

    var busy by mutableStateOf(false)
        private set

    fun clearNotice() {
        notice = null
    }

    fun openAdd() {
        if (busy) return
        conflict = null
        pendingDelete = null
        pendingPurge = null
        editor = DictionaryEditorState()
    }

    fun openEdit(item: DictionaryItem) {
        if (busy) return
        conflict = null
        pendingDelete = null
        pendingPurge = null
        editor = DictionaryEditorState(item = item, name = item.name, note = item.note.orEmpty())
    }

    fun onEditorNameChange(value: String) {
        editor = editor?.copy(name = value)
    }

    fun onEditorNoteChange(value: String) {
        editor = editor?.copy(note = value)
    }

    fun dismissEditor() {
        if (busy || conflict != null || pendingDelete != null) return
        editor = null
    }

    fun dismissConflict() {
        conflict = null
    }

    /** 新增命中在用同名：切到已有项的编辑；这是用户显式选择，新增草稿不再保留。 */
    fun editExistingFromConflict() {
        val current = conflict ?: return
        if (current.kind != DictionaryConflictKind.ADD_ACTIVE) return
        conflict = null
        editor = DictionaryEditorState(
            item = current.existing,
            name = current.existing.name,
            note = current.existing.note.orEmpty(),
        )
    }

    /** 新增命中已删除同名：恢复旧 id；本次非空备注写回，留空保留旧备注。 */
    fun restoreFromConflict() {
        val currentConflict = conflict ?: return
        val currentEditor = editor ?: return
        if (currentConflict.kind != DictionaryConflictKind.ADD_DELETED || busy) return
        conflict = null
        busy = true
        viewModelScope.launch {
            try {
                when (
                    val result = repository.restoreAndUpdate(
                        kind = kind,
                        id = currentConflict.existing.id,
                        name = currentEditor.name,
                        note = currentEditor.note,
                    )
                ) {
                    is DictionaryWriteResult.Saved -> editor = null
                    is DictionaryWriteResult.NameTaken -> {
                        conflict = DictionaryNameConflict(
                            existing = result.existing,
                            kind = if (result.existing.deleted) {
                                DictionaryConflictKind.ADD_DELETED
                            } else {
                                DictionaryConflictKind.ADD_ACTIVE
                            },
                        )
                    }
                    DictionaryWriteResult.InvalidName -> notice = "名称不能为空"
                    DictionaryWriteResult.NotFound -> {
                        editor = null
                        notice = "该项已不存在"
                    }
                }
            } catch (e: Exception) {
                notice = "恢复失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun save() {
        val current = editor ?: return
        if (current.name.isBlank() || busy) return
        busy = true
        viewModelScope.launch {
            try {
                val result = if (current.item == null) {
                    repository.add(kind, current.name, current.note)
                } else {
                    repository.update(kind, current.item.id, current.name, current.note)
                }
                when (result) {
                    is DictionaryWriteResult.Saved -> {
                        editor = null
                        conflict = null
                    }
                    is DictionaryWriteResult.NameTaken -> {
                        conflict = DictionaryNameConflict(
                            existing = result.existing,
                            kind = when {
                                current.item != null -> DictionaryConflictKind.EDIT
                                result.existing.deleted -> DictionaryConflictKind.ADD_DELETED
                                else -> DictionaryConflictKind.ADD_ACTIVE
                            },
                        )
                    }
                    DictionaryWriteResult.InvalidName -> notice = "名称不能为空"
                    DictionaryWriteResult.NotFound -> {
                        editor = null
                        notice = "该项已不存在"
                    }
                }
            } catch (e: Exception) {
                notice = "保存失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun restore(item: DictionaryItem) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                when (val result = repository.restore(kind, item.id)) {
                    is DictionaryWriteResult.Saved -> Unit
                    is DictionaryWriteResult.NameTaken -> {
                        notice = "恢复失败：已有同名项「${result.existing.name}」"
                    }
                    DictionaryWriteResult.InvalidName -> Unit
                    DictionaryWriteResult.NotFound -> notice = "该项已不存在"
                }
            } catch (e: Exception) {
                notice = "恢复失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun restoreDefaults() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                notice = defaultsNotice(repository.restoreDefaults(kind))
            } catch (e: Exception) {
                notice = "恢复默认项失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    private fun defaultsNotice(result: DefaultsResult): String {
        val parts = buildList {
            if (result.added > 0) add("已补回 ${result.added} 项默认项")
            if (result.skippedDeleted > 0) {
                add("有 ${result.skippedDeleted} 项因同名已删除项未补回，可在「已删除」中恢复")
            }
        }
        return parts.joinToString("；").ifEmpty { "默认项已齐全" }
    }

    /** 删除确认使用；确认前不改编辑器，取消后还能继续编辑。 */
    fun askDelete(item: DictionaryItem) {
        pendingDelete = item
    }

    fun cancelDelete() {
        pendingDelete = null
    }

    fun confirmDelete() {
        val item = pendingDelete ?: return
        pendingDelete = null
        viewModelScope.launch {
            try {
                repository.delete(kind, item.id)
                if (editor?.item?.id == item.id) editor = null
            } catch (e: Exception) {
                notice = "删除失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun askPurge(item: DictionaryItem) {
        pendingPurge = item
    }

    fun cancelPurge() {
        pendingPurge = null
    }

    fun confirmPurge() {
        val item = pendingPurge ?: return
        pendingPurge = null
        viewModelScope.launch {
            try {
                repository.purge(kind, item.id)
            } catch (e: Exception) {
                notice = "彻底删除失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /**
     * 把 [item] 移到列表的 [targetIndex]（列表为平铺顺序，内置项与自建项混排）。
     * 落位后把完整展示顺序重写为 1..N。
     */
    fun move(item: DictionaryItem, targetIndex: Int) {
        val current = items.value
        val from = current.indexOfFirst { it.id == item.id }
        if (from < 0) return
        val to = targetIndex.coerceIn(0, current.lastIndex)
        if (to == from) return

        val reordered = current.toMutableList().apply { add(to, removeAt(from)) }
        viewModelScope.launch {
            try {
                repository.reorder(kind, reordered.map { it.id })
            } catch (e: Exception) {
                notice = "排序失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }
}
