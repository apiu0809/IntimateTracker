package com.mysecret.intimatetracker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mysecret.intimatetracker.data.db.AppDatabase
import com.mysecret.intimatetracker.data.db.RecordEntity
import com.mysecret.intimatetracker.data.repo.PhotoRepository
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class PhotoRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: PhotoRepository
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PhotoRepository(context, db, SyncTrigger { })
        val now = System.currentTimeMillis()
        db.recordDao().upsert(RecordEntity(id = "r1", timestamp = now, createdAt = now, updatedAt = now))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sourceImage(width: Int, height: Int): Uri {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.RED)
        val file = File(context.cacheDir, "source-${System.nanoTime()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return Uri.fromFile(file)
    }

    private fun rotatedImage(width: Int, height: Int, orientation: Int): Uri {
        val uri = sourceImage(width, height)
        ExifInterface(requireNotNull(uri.path)).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return uri
    }

    @Test
    fun import_applies_exif_orientation() = runBlocking {
        val photos = repository.import(
            "r1",
            listOf(rotatedImage(100, 200, ExifInterface.ORIENTATION_ROTATE_90)),
        )

        assertEquals(200, photos.first().width)
        assertEquals(100, photos.first().height)
    }

    @Test
    fun import_copies_compresses_and_persists_photo() = runBlocking {
        val photos = repository.import("r1", listOf(sourceImage(3000, 2000)))

        assertEquals(1, photos.size)
        val photo = photos.first()
        val file = repository.fileFor(photo.relPath)
        assertTrue(file.exists())
        assertTrue(photo.width!! <= 2048)
        assertTrue(photo.height!! <= 2048)
        assertTrue(photo.relPath.startsWith("images/"))
        assertEquals(1, repository.photosFor("r1").size)
    }

    @Test
    fun multiple_uris_are_imported_in_order() = runBlocking {
        val photos = repository.import("r1", listOf(sourceImage(400, 300), sourceImage(500, 500)))

        assertEquals(2, photos.size)
        assertEquals(2, repository.photosFor("r1").size)
        assertEquals(2, repository.observeAll().first().size)
    }

    @Test
    fun delete_soft_deletes_row_and_removes_file() = runBlocking {
        val photo = repository.import("r1", listOf(sourceImage(300, 300))).first()

        repository.delete(photo)

        assertTrue(repository.photosFor("r1").isEmpty())
        assertTrue(!repository.fileFor(photo.relPath).exists())
    }

    @Test
    fun import_and_delete_use_injected_local_time_and_month_directory() = runBlocking {
        val zone = ZoneId.of("Asia/Shanghai")
        val instant = Instant.parse("2026-11-30T16:30:00Z") // 本地 2026-12-01 00:30
        val fixed = LocalTime(zone, Clock.fixed(instant, zone))
        val repository = PhotoRepository(context, db, SyncTrigger { }, fixed)

        val photo = repository.import("r1", listOf(sourceImage(200, 200))).first()
        try {
            assertTrue(
                "照片目录按注入时钟的本地月份：${photo.relPath}",
                photo.relPath.startsWith("images/2026-12/"),
            )
            assertEquals(instant.toEpochMilli(), photo.createdAt)
            assertEquals(instant.toEpochMilli(), photo.updatedAt)
        } finally {
            repository.delete(photo)
        }

        val deleted = db.photoDao().allForSync().first { it.id == photo.id }
        assertEquals("软删时间也走注入时钟", instant.toEpochMilli(), deleted.deletedAt)
        assertTrue(!repository.fileFor(photo.relPath).exists())
    }
}
