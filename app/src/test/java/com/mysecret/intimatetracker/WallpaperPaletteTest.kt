package com.mysecret.intimatetracker

import androidx.compose.ui.graphics.Color
import com.mysecret.intimatetracker.ui.theme.SeedScheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 从图片像素抽壁纸配色（`SeedScheme.dominantPalette`）。
 *
 * 这是「系统不提供壁纸配色」的 ROM 上唯一的取色路径：用户挑一张壁纸图片，应用自己算主色。
 * 所以这里要盯住两件事 —— 主色确实是图片里那个颜色，以及灰阶图不会被硬猜成一个色。
 */
class WallpaperPaletteTest {

    private fun solid(argb: Int, size: Int = 32): IntArray = IntArray(size * size) { argb }

    @Test
    fun `red image gives a red primary`() {
        val palette = SeedScheme.dominantPalette(solid(0xFFFF2020.toInt()))

        assertNotNull("纯红图必须能抽出主色", palette)
        val primary = Color(palette!!.primary)
        assertTrue("主色应该偏红：$primary", primary.red > 0.5f)
        assertTrue("红色图片不该抽出绿主色：$primary", primary.green < primary.red)
        assertTrue("红色图片不该抽出蓝主色：$primary", primary.blue < primary.red)
    }

    @Test
    fun `secondary and tertiary stay away from the primary hue`() {
        // 红 + 蓝 + 绿三等分：除主色外应该还能各抽到一个辅色。
        val pixels = IntArray(3 * 64) { i ->
            when (i % 3) {
                0 -> 0xFFE02020.toInt()
                1 -> 0xFF2040E0.toInt()
                else -> 0xFF20B040.toInt()
            }
        }

        val palette = SeedScheme.dominantPalette(pixels)

        assertNotNull(palette)
        val primary = Color(palette!!.primary)
        palette.secondary?.let { s ->
            val secondary = Color(s)
            val distinct = kotlin.math.abs(secondary.red - primary.red) +
                kotlin.math.abs(secondary.green - primary.green) +
                kotlin.math.abs(secondary.blue - primary.blue)
            assertTrue("次色应该明显区别于主色：$primary vs $secondary", distinct > 0.15f)
        }
        palette.tertiary?.let { t ->
            val tertiary = Color(t)
            val distinct = kotlin.math.abs(tertiary.red - primary.red) +
                kotlin.math.abs(tertiary.green - primary.green) +
                kotlin.math.abs(tertiary.blue - primary.blue)
            assertTrue("第三色应该明显区别于主色：$primary vs $tertiary", distinct > 0.15f)
        }
    }

    @Test
    fun `gray image yields no palette instead of guessing`() {
        val gray = solid(0xFF808080.toInt()) + solid(0xFF202020.toInt()) + solid(0xFFE0E0E0.toInt())
        assertNull("灰阶图没有彩色可抽，应该回落品牌色", SeedScheme.dominantPalette(gray))
    }

    @Test
    fun `fully transparent pixels are ignored`() {
        assertNull(SeedScheme.dominantPalette(solid(0x00FF0000)))
    }

    @Test
    fun `blended image picks the larger color area`() {
        // 3/4 红 + 1/4 蓝：主色必须是红。
        val pixels = IntArray(400) { i -> if (i < 300) 0xFFE01010.toInt() else 0xFF1020E0.toInt() }

        val palette = SeedScheme.dominantPalette(pixels)

        assertNotNull(palette)
        val primary = Color(palette!!.primary)
        assertTrue("面积更大的红色应该是主色：$primary", primary.red > primary.blue)
    }
}
