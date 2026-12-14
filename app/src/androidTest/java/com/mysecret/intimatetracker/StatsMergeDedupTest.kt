package com.mysecret.intimatetracker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.DictionaryEntity
import com.mysecret.intimatetracker.data.db.RecordDictionaryRef
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.repo.StatsRepository
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 统计按名字合并时，同一个名字的计数必须按「记录」去重。
 *
 * 复现路径：旧项有记录 → 彻底删除旧项 → 新建同名项 → 编辑旧记录时幽灵旧项仍选中、
 * 再勾上新项保存。此时一条记录同时关联旧/新两个 id；合并后的计数不能把同一条记录算两次，
 * 否则百分比会超过 100%。
 */
@RunWith(AndroidJUnit4::class)
class StatsMergeDedupTest {

    private lateinit var db: AppDatabase
    private lateinit var stats: StatsRepository
    private val base = 1_700_000_000_000L
    private val kind = DictionaryKind.SEX_TYPE

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stats = StatsRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun dict(id: String, name: String) = DictionaryEntity(
        kind = kind.key,
        id = id,
        name = name,
        nameKey = dictionaryNameKey(name),
        createdAt = base,
        updatedAt = base,
    )

    @Test
    fun one_record_linking_old_purged_and_new_same_name_counts_once() = runBlocking {
        val old = dict("old", "角色扮演")
        db.dictionaryDao().upsert(old)
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = base, createdAt = base, updatedAt = base))
        db.recordDao().upsert(RecordEntity(id = "r2", timestamp = base + 1, createdAt = base, updatedAt = base))
        db.recordDao().linkDictionary(RecordDictionaryRef("r1", kind.key, old.id, old.name))
        db.recordDao().linkDictionary(RecordDictionaryRef("r2", kind.key, old.id, old.name))

        // 彻底删除旧项，再建同名新项：旧记录 r1 同时保留旧 id 关联，并加上新 id 关联。
        db.dictionaryDao().hardDelete(kind.key, old.id)
        val new = dict("new", "角色扮演")
        db.dictionaryDao().upsert(new)
        db.recordDao().linkDictionary(RecordDictionaryRef("r1", kind.key, new.id, new.name))

        val snapshot = stats.load(0L, Long.MAX_VALUE, WhoSelection())
        assertEquals(2, snapshot.total)
        assertEquals(2, snapshot.filledTypes)
        val row = snapshot.types.single()
        assertEquals("角色扮演", row.name)
        assertTrue("统计不标已删除后缀", !row.name.contains("（已删除）"))
        assertEquals("同一条记录关联旧/新同名项时只计一次", 2, row.count)
        assertEquals("百分比不能超过 100%", 100.0, row.percent, 0.01)
    }
}
