package com.mysecret.intimatetracker

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.repo.SettingsRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.FormField
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = SettingsRepository(db.settingsDao(), SyncTrigger { })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun all_fields_visible_by_default() = runBlocking {
        val visibility = settings.observeFormVisibility().first()

        assertEquals(FormField.entries.size, visibility.size)
        assertTrue(visibility.values.all { it })
    }

    @Test
    fun hiding_field_persists_and_is_reflected_in_flow() = runBlocking {
        settings.setFieldVisible(FormField.ICON, false)

        val visibility = settings.observeFormVisibility().first()
        assertFalse(visibility.getValue(FormField.ICON))
        assertTrue(visibility.getValue(FormField.NOTES))
    }

    @Test
    fun visible_count_tracks_settings() = runBlocking {
        assertEquals(FormField.entries.size, settings.visibleCount())

        settings.setFieldVisible(FormField.TOY, false)
        settings.setFieldVisible(FormField.PHOTO, false)

        assertEquals(FormField.entries.size - 2, settings.visibleCount())
    }

    @Test
    fun hiding_is_rejected_once_two_fields_remain() = runBlocking {
        val fields = FormField.entries
        fields.dropLast(2).forEach { field ->
            assertTrue("隐藏 ${field.key} 应成功", settings.setFieldVisible(field, false))
        }
        assertEquals(2, settings.visibleCount())

        assertFalse("只剩 2 个可见时再隐藏必须拒绝", settings.setFieldVisible(fields.last(), false))

        val visibility = settings.observeFormVisibility().first()
        assertTrue(visibility.getValue(fields.last()))
        assertEquals(2, settings.visibleCount())
    }

    @Test
    fun concurrent_hides_cannot_drop_below_two_visible() = runBlocking {
        val fields = FormField.entries
        fields.take(fields.size - 3).forEach { settings.setFieldVisible(it, false) }
        assertEquals(3, settings.visibleCount())

        val results = coroutineScope {
            listOf(
                async { settings.setFieldVisible(fields[fields.size - 3], false) },
                async { settings.setFieldVisible(fields[fields.size - 2], false) },
            ).map { it.await() }
        }

        assertEquals("并发隐藏只应有一个成功", 1, results.count { it })
        assertEquals(2, settings.visibleCount())
    }
}
