package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.db.DefaultDictionaries
import com.mysecret.intimatetracker.domain.dictionaryNameKey
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 默认字典项（v7：`DefaultDictionaries`）的产品口径回归。
 *
 * v7 起默认项只在首次建库时写入 `dictionary_item`，与自建项完全等价：
 * 没有 `is_builtin`、没有 emoji、也没有独立的内置 id；这里只锁「默认有哪些名字」。
 */
class SeedDataTest {

    private fun names(kind: DictionaryKind): List<String> = DefaultDictionaries.names(kind)

    @Test
    fun `defaults cover exactly the four dictionary kinds`() {
        assertEquals(DictionaryKind.entries.toSet(), DefaultDictionaries.byKind.keys)
    }

    @Test
    fun `default counts match spec`() {
        assertEquals("性爱类型默认 10 项", 10, names(DictionaryKind.SEX_TYPE).size)
        assertEquals("地点默认 16 项", 16, names(DictionaryKind.LOCATION).size)
        assertEquals("姿势默认 12 项", 12, names(DictionaryKind.POSITION).size)
        assertEquals("情趣用品默认 0 项", 0, names(DictionaryKind.TOY).size)
        assertEquals("默认项共 38 项", 38, DefaultDictionaries.byKind.values.sumOf { it.size })
    }

    @Test
    fun `only kinds with defaults are flagged`() {
        assertTrue(DefaultDictionaries.hasDefaults(DictionaryKind.SEX_TYPE))
        assertTrue(DefaultDictionaries.hasDefaults(DictionaryKind.LOCATION))
        assertTrue(DefaultDictionaries.hasDefaults(DictionaryKind.POSITION))
        assertFalse("玩具没有默认项，恢复默认按钮也不应出现", DefaultDictionaries.hasDefaults(DictionaryKind.TOY))
    }

    @Test
    fun `sex type names match spec`() {
        assertEquals(
            listOf("阴道性交", "口交", "手交", "自慰", "指交", "情趣用品", "肛交", "多人性爱", "BDSM", "乳交"),
            names(DictionaryKind.SEX_TYPE),
        )
    }

    @Test
    fun `location names match spec and drop the rare ones`() {
        val locations = names(DictionaryKind.LOCATION)
        assertEquals(
            listOf(
                "卧室", "客厅", "沙发", "厨房", "浴室", "厕所", "阳台", "书房",
                "酒店", "车上", "办公室", "电影院", "酒吧", "海滩", "泳池", "公共场所",
            ),
            locations,
        )
        assertTrue(
            "不常见 / 敏感场景不应再作为默认项",
            locations.none {
                it in setOf(
                    "淋浴间", "车库", "后院", "屋顶", "按摩浴缸", "家", "饭店",
                    "剧院", "学校", "博物馆", "飞机", "火车", "船上",
                )
            },
        )
    }

    @Test
    fun `position names match spec`() {
        assertEquals(
            listOf(
                "传教士", "正面女上位", "背身女上位", "跪姿后入", "侧卧后入", "面对面侧卧",
                "坐姿面对面", "站立面对面", "站立后入", "双腿抬高", "69式", "推车式",
            ),
            names(DictionaryKind.POSITION),
        )
    }

    @Test
    fun `names are unique inside each kind ignoring case and surrounding spaces`() {
        DictionaryKind.entries.forEach { kind ->
            val list = names(kind)
            val keys = list.map(::dictionaryNameKey)
            assertEquals(
                "$kind 的默认名称不能有 trim/大小写归一后重复的项（会撞 DB 唯一索引）",
                list.size,
                keys.distinct().size,
            )
        }
    }

    @Test
    fun `default names are plain labels without emoji or padding`() {
        DefaultDictionaries.byKind.forEach { (kind, list) ->
            list.forEach { name ->
                assertEquals("$kind 默认名称不应带首尾空格：[$name]", name, name.trim())
                assertTrue("$kind 默认名称不应为空", name.isNotEmpty())
                assertFalse(
                    "$kind 默认名称不再带 emoji：$name",
                    name.any { it.isEmojiCodePoint() },
                )
            }
        }
    }

    @Test
    fun `spec anchor names are present`() {
        val sexTypes = names(DictionaryKind.SEX_TYPE).toSet()
        assertTrue(sexTypes.containsAll(setOf("阴道性交", "口交", "自慰", "BDSM")))
        val locations = names(DictionaryKind.LOCATION).toSet()
        assertTrue(locations.containsAll(setOf("卧室", "厕所", "公共场所")))
        val positions = names(DictionaryKind.POSITION).toSet()
        assertTrue(positions.containsAll(setOf("传教士", "69式", "推车式")))
    }

    /** 默认名称里不允许出现 emoji 码点（旧版 sex_type.emoji 已删除，名称只做纯文本标签）。 */
    private fun Char.isEmojiCodePoint(): Boolean {
        val code = code
        return code in 0x1F000..0x1FAFF ||
            code in 0x2600..0x27BF ||
            code in 0x2B00..0x2BFF ||
            code == 0xFE0F ||
            code == 0x200D
    }
}
