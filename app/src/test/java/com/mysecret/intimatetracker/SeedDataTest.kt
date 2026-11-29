package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.SeedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeedDataTest {

    @Test
    fun `sex types count matches spec`() {
        assertEquals(10, SeedData.sexTypes.size)
    }

    @Test
    fun `locations count matches spec`() {
        assertEquals(16, SeedData.locations.size)
    }

    @Test
    fun `positions count matches spec`() {
        assertEquals(12, SeedData.positions.size)
    }

    @Test
    fun `locations cover the common set and drop the rare ones`() {
        val names = SeedData.locations.map { it.name }.toSet()

        assertTrue(names.containsAll(setOf("卧室", "客厅", "厨房", "厕所", "沙发", "浴室", "酒店", "办公室")))
        assertTrue(
            "不常见 / 敏感场景不应再作为内置项",
            names.none { it in setOf("淋浴间", "车库", "后院", "屋顶", "按摩浴缸", "家", "饭店", "剧院", "学校", "博物馆", "飞机", "火车", "船上") },
        )
    }

    @Test
    fun `ids are unique across all dictionaries`() {
        val ids = SeedData.sexTypes.map { it.id } +
            SeedData.locations.map { it.id } +
            SeedData.positions.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `names are unique inside each dictionary`() {
        assertEquals(10, SeedData.sexTypes.map { it.name }.distinct().size)
        assertEquals(16, SeedData.locations.map { it.name }.distinct().size)
        assertEquals(12, SeedData.positions.map { it.name }.distinct().size)
    }

    @Test
    fun `sex types no longer carry icons`() {
        assertTrue(SeedData.sexTypes.all { it.emoji.isBlank() })
    }

    @Test
    fun `spec seed names include the screenshot anchors`() {
        val names = SeedData.sexTypes.map { it.name }.toSet()
        assertTrue(names.containsAll(setOf("阴道性交", "口交", "自慰", "BDSM")))
        val locations = SeedData.locations.map { it.name }.toSet()
        assertTrue(locations.containsAll(setOf("卧室", "厕所", "公共场所")))
    }
}
