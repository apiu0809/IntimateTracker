package com.mysecret.intimatetracker

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.repo.DictionaryRepository
import com.mysecret.intimatetracker.data.repo.DictionaryWriteResult
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.ui.dictionary.DictionaryConflictKind
import com.mysecret.intimatetracker.ui.dictionary.DictionaryViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 字典编辑器的状态机回归：
 * - 重名确认/取消/删除确认期间不关闭编辑器、不丢输入；
 * - 新增命中在用同名只能切去编辑；命中已删同名只能恢复，恢复时空白备注不覆盖旧备注；
 * - 改名命中现存项阻止保存，编辑器保留。
 */
@RunWith(AndroidJUnit4::class)
class DictionaryViewModelTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: DictionaryRepository
    private val viewModels = mutableListOf<DictionaryViewModel>()
    private val kind = DictionaryKind.POSITION

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DictionaryRepository(db, SyncTrigger { })
    }

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        db.close()
    }

    private fun newViewModel(): DictionaryViewModel {
        val vm = DictionaryViewModel(
            repository = repository,
            savedStateHandle = SavedStateHandle(mapOf("kind" to kind.route)),
        )
        viewModels += vm
        return vm
    }

    private fun add(name: String, note: String? = null): String = runBlocking {
        when (val result = repository.add(kind, name, note)) {
            is DictionaryWriteResult.Saved -> result.id
            else -> error("add failed: $result")
        }
    }

    private fun awaitUntil(message: String, timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        error(message)
    }

    @Test
    fun add_active_duplicate_keeps_editor_on_cancel() {
        add("传教士", "旧备注")
        val vm = newViewModel()
        vm.openAdd()
        vm.onEditorNameChange("传教士")
        vm.onEditorNoteChange("新备注")
        vm.save()

        awaitUntil("应命中在用同名") { vm.conflict != null }
        assertEquals(DictionaryConflictKind.ADD_ACTIVE, vm.conflict?.kind)
        assertEquals("新备注", vm.editor?.note)

        vm.dismissConflict()
        assertEquals("取消重名后编辑器必须保留刚输入的备注", "新备注", vm.editor?.note)
        assertTrue("取消后不应写入第二项", runBlocking { repository.observe(kind).first().size == 1 })
    }

    @Test
    fun add_active_duplicate_can_switch_to_existing_item() {
        val id = add("传教士", "旧备注")
        val vm = newViewModel()
        vm.openAdd()
        vm.onEditorNameChange("传教士")
        vm.onEditorNoteChange("新备注")
        vm.save()

        awaitUntil("应命中在用同名") { vm.conflict != null }
        vm.editExistingFromConflict()

        assertEquals("应切到已有项编辑", id, vm.editor?.item?.id)
        assertEquals("传教士", vm.editor?.name)
        assertEquals("旧备注", vm.editor?.note)
        assertNull(vm.conflict)
    }

    @Test
    fun add_deleted_duplicate_only_restores_and_keeps_old_note_when_blank() = runBlocking {
        val id = add("传教士", "旧备注")
        repository.delete(kind, id)

        val vm = newViewModel()
        vm.openAdd()
        vm.onEditorNameChange("传教士")
        vm.onEditorNoteChange("")
        vm.save()

        awaitUntil("应命中已删除同名") { vm.conflict != null }
        assertEquals(DictionaryConflictKind.ADD_DELETED, vm.conflict?.kind)

        vm.restoreFromConflict()
        awaitUntil("恢复后编辑器应关闭") { vm.editor == null && vm.conflict == null }

        val items = repository.observe(kind).first()
        assertEquals(1, items.size)
        assertEquals(id, items.single().id)
        assertEquals("恢复时备注留空应保留旧备注", "旧备注", items.single().note)
        assertTrue(runBlocking { repository.observeDeleted(kind).first().isEmpty() })
    }

    @Test
    fun add_deleted_duplicate_applies_non_blank_note() = runBlocking {
        val id = add("传教士", "旧备注")
        repository.delete(kind, id)

        val vm = newViewModel()
        vm.openAdd()
        vm.onEditorNameChange("传教士")
        vm.onEditorNoteChange("新写的备注")
        vm.save()

        awaitUntil("应命中已删除同名") { vm.conflict != null }
        vm.restoreFromConflict()
        awaitUntil("恢复后编辑器应关闭") { vm.editor == null }

        val restored = repository.observe(kind).first().single()
        assertEquals(id, restored.id)
        assertEquals("新写的备注", restored.note)
    }

    @Test
    fun edit_rename_conflict_blocks_and_keeps_editor() {
        val first = add("传教士")
        add("侧入")
        val vm = newViewModel()
        vm.openEdit(runBlocking { repository.observe(kind).first().first { it.id == first } })
        vm.onEditorNameChange("侧入")
        vm.onEditorNoteChange("改个备注")
        vm.save()

        awaitUntil("改名应命中同名") { vm.conflict != null }
        assertEquals(DictionaryConflictKind.EDIT, vm.conflict?.kind)
        assertEquals("侧入", vm.editor?.name)
        assertEquals("改个备注", vm.editor?.note)

        vm.dismissConflict()
        assertEquals("侧入", vm.editor?.name)
        assertEquals("改个备注", vm.editor?.note)
        assertEquals(
            "冲突未解决时不能写入",
            "传教士",
            runBlocking { repository.observe(kind).first().first { it.id == first }.name },
        )
    }

    @Test
    fun cancel_delete_keeps_editor_and_unsaved_input() {
        val id = add("传教士", "旧备注")
        val vm = newViewModel()
        vm.openEdit(runBlocking { repository.observe(kind).first().single { it.id == id } })
        vm.onEditorNoteChange("还没保存的备注")
        vm.askDelete(runBlocking { repository.observe(kind).first().single { it.id == id } })

        assertNotNull(vm.pendingDelete)
        vm.cancelDelete()
        assertNull(vm.pendingDelete)
        assertNotNull("取消删除确认后编辑器应保留", vm.editor)
        assertEquals("还没保存的备注", vm.editor?.note)
    }
}
