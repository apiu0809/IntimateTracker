package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.partnerDisplayName
import com.mysecret.intimatetracker.domain.partnerFilterLabel
import com.mysecret.intimatetracker.domain.partnerNamesFromCsv
import com.mysecret.intimatetracker.domain.resolveLinkLabels
import org.junit.Assert.assertEquals
import org.junit.Test

/** 历史真相 module 的纯规则：写入时 label 选择 + 读取时标记渲染。 */
class HistoryTruthRulesTest {

    @Test
    fun `current parent name wins over the previous label`() {
        val links = resolveLinkLabels(
            selectedIds = listOf("p1"),
            currentNames = mapOf("p1" to "新伴侣"),
            previousLabels = mapOf("p1" to "旧伴侣"),
        )

        assertEquals("新伴侣", links.single().label)
    }

    @Test
    fun `missing parent falls back to the previous label for ghosts`() {
        val links = resolveLinkLabels(
            selectedIds = listOf("p1"),
            currentNames = mapOf("p1" to null),
            previousLabels = mapOf("p1" to "旧伴侣"),
        )

        assertEquals("旧伴侣", links.single().label)
    }

    @Test
    fun `dangling id with no current name and no previous label is dropped`() {
        val links = resolveLinkLabels(
            selectedIds = listOf("missing"),
            currentNames = mapOf("missing" to null),
            previousLabels = emptyMap(),
        )

        assertEquals(emptyList<String>(), links.map { it.id })
    }

    @Test
    fun `selection order is preserved and duplicates collapse`() {
        val links = resolveLinkLabels(
            selectedIds = listOf("b", "a", "b"),
            currentNames = mapOf("a" to "甲", "b" to "乙"),
            previousLabels = emptyMap(),
        )

        assertEquals(listOf("b", "a"), links.map { it.id })
        assertEquals(listOf("乙", "甲"), links.map { it.label })
    }

    @Test
    fun `blank current name falls back to the previous label`() {
        val links = resolveLinkLabels(
            selectedIds = listOf("p1"),
            currentNames = mapOf("p1" to "   "),
            previousLabels = mapOf("p1" to "旧伴侣"),
        )

        assertEquals("旧伴侣", links.single().label)
    }

    @Test
    fun `partner display names use the deleted bits positionally`() {
        assertEquals(
            listOf("甲", "乙（已删除）", "丙"),
            partnerNamesFromCsv("甲|乙|丙", "0|1|0"),
        )
        assertEquals(emptyList<String>(), partnerNamesFromCsv(null, null))
    }

    @Test
    fun `filter label prioritizes deleted over archived`() {
        assertEquals("伴侣（已删除）", partnerFilterLabel("伴侣", deleted = true, archived = true))
        assertEquals("伴侣（已归档）", partnerFilterLabel("伴侣", deleted = false, archived = true))
        assertEquals("伴侣", partnerFilterLabel("伴侣", deleted = false, archived = false))
    }

    @Test
    fun `deleted marker is only appended when deleted`() {
        assertEquals("伴侣", partnerDisplayName("伴侣", deleted = false))
        assertEquals("伴侣（已删除）", partnerDisplayName("伴侣", deleted = true))
    }
}
