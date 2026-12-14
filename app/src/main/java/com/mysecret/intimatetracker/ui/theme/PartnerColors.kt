package com.mysecret.intimatetracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 日历 / 历史 / 统计「和谁」筛选共用的色板。
 *
 * 颜色不再按 id 哈希分配，而是由 [com.mysecret.intimatetracker.domain.WhoSelection] 在勾选时
 * 分配槽位（= 勾选顺序）后到这里取色：同一个槽位在深色 / 浅色主题下分别取
 * [palette] / [lightPalette] 的同一档。
 * 色板容量就是筛选上限（[com.mysecret.intimatetracker.domain.WHO_SELECTION_LIMIT]）——
 * 5 色 ⇒ 最多同时选 5 项；日历环色、筛选面板的 5 个参考色块与 chip 左缘色条都按槽位取这里的颜色。
 */
object PartnerColors {

    /** 深色主题下的亮色板。 */
    val palette: List<Color> = listOf(
        Color(0xFF6C5CE7), // 紫
        Color(0xFFE05A47), // 红
        Color(0xFFC0326F), // 品红
        Color(0xFFE8B75A), // 金
        Color(0xFF2E8B80), // 青
    )

    /** 浅色主题下压深一档，保证白底上的对比度。 */
    val lightPalette: List<Color> = listOf(
        Color(0xFF5145C4),
        Color(0xFFB93A29),
        Color(0xFF952150),
        Color(0xFF9A7418),
        Color(0xFF1E6A61),
    )

    /** 当前主题下槽位 → 颜色；两套色板槽位一一对应。 */
    fun paletteFor(lightTheme: Boolean): List<Color> = if (lightTheme) lightPalette else palette

    /** 当前是否浅色主题（以背景亮度判断，避免额外传参）。 */
    @Composable
    fun isLightTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f

    /** 记录行/详情用的星级金色：固定金色，不随种子变化（五颗星不该变成五颗蓝星）；浅色下加深。 */
    @Composable
    fun starColor(): Color = if (isLightTheme()) Color(0xFF9A7418) else Color(0xFFF0BE4E)
}
