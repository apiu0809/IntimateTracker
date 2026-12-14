package com.mysecret.intimatetracker.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ChipShapes
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.PartnerEntity
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.ui.theme.PartnerColors

/** 筛选选项的圆角半径：与主题 `shapes.small` 一致，左右两侧同半径。 */
private val FilterChipCorner = 12.dp
private val FilterChipShape = RoundedCornerShape(FilterChipCorner)

/** 左侧色条的宽度：只是圆角矩形最左边的一小条，超出的部分会被圆角自然裁掉。 */
private val FilterBarWidth = 5.dp

/**
 * 「和谁」筛选的共享内容区：5 色参考块 + 「未筛选 / 已选 X/5」+ 彩色 chip。
 *
 * 日历 / 历史 / 统计三处共用这一个组件，保证色块、左缘色条、「选满置灰」与文案一致；
 * 颜色只按 [WhoSelection] 的槽位（= 勾选顺序）取 [PartnerColors] 的色板。
 * 日历环色规则不在这里，留在 `ui/calendar/RingColor.kt`。
 *
 * @param who 当前「和谁」选择
 * @param partners 可筛选伴侣（含已删除 / 已归档），chip 文案用 [filterLabel]
 * @param onTogglePartner 勾选 / 取消一个伴侣
 * @param onToggleSolo 勾选 / 取消「一个人」
 */
@Composable
fun WhoFilterSection(
    who: WhoSelection,
    partners: List<PartnerEntity>,
    onTogglePartner: (String) -> Unit,
    onToggleSolo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val light = PartnerColors.isLightTheme()
    val palette = PartnerColors.paletteFor(light)
    // 色板用满后未选中的选项置灰不可点；取消任意一个已选项即恢复
    val full = who.isFull
    // 圆角矩形（左右同半径）；选中后只在它最左边贴一条色条，色条不改变选项轮廓
    val chipShapes = ChipShapes(FilterChipShape, FilterChipShape, FilterChipShape)

    Column(modifier = modifier) {
        // 先给 5 个颜色参考块：勾选后才真正占其中一个槽位，未选时只是色板说明
        Row(verticalAlignment = Alignment.CenterVertically) {
            palette.forEach { color ->
                Box(
                    Modifier
                        .size(16.dp)
                        .background(color, RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.size(5.dp))
            }
            Spacer(Modifier.size(3.dp))
            Text(
                text = if (who.isActive) {
                    stringResource(R.string.calendar_filter_selected, who.activeCount, palette.size)
                } else {
                    stringResource(R.string.calendar_filter_unselected)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))

        FlowChips {
            FilterColorChip(
                selected = who.onlySolo,
                enabled = who.onlySolo || !full,
                color = who.soloSlot?.let { palette.getOrNull(it) },
                shapes = chipShapes,
                onClick = onToggleSolo,
                label = stringResource(R.string.filter_solo),
            )
            partners.forEach { partner ->
                val slot = who.partnerSlots[partner.id]
                FilterColorChip(
                    selected = slot != null,
                    enabled = slot != null || !full,
                    color = slot?.let { palette.getOrNull(it) },
                    shapes = chipShapes,
                    onClick = { onTogglePartner(partner.id) },
                    label = partner.filterLabel(),
                )
            }
        }
    }
}

/**
 * 筛选选项：选中后沿 chip 的**左缘**铺一条色条，和参考图一致。
 *
 * 做法是把 chip 自己的圆角矩形用色条色铺满、只保留最左边 [FilterBarWidth] 宽的一条：
 * 色条因此完全落在圆角矩形内（左右圆角同半径，左侧也不会被收小），
 * 既不会超出轮廓，也不会在角上被裁成月牙。未选时不显示颜色。
 */
@Composable
private fun FilterColorChip(
    selected: Boolean,
    enabled: Boolean,
    color: Color?,
    shapes: ChipShapes,
    onClick: () -> Unit,
    label: String,
) {
    Box {
        FilterChip(
            selected = selected,
            enabled = enabled,
            onClick = onClick,
            label = { Text(label) },
            shapes = shapes,
        )
        if (color != null) {
            Canvas(Modifier.matchParentSize()) {
                // chip 外层还有 48dp 触摸区，色条按 chip 的视觉高度（32dp）居中绘制
                val visualHeight = FilterChipDefaults.Height.toPx()
                val top = (size.height - visualHeight) / 2f
                val corner = FilterChipCorner.toPx()
                clipRect(
                    left = 0f,
                    top = top,
                    right = FilterBarWidth.toPx(),
                    bottom = top + visualHeight,
                ) {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(0f, top),
                        size = Size(size.width, visualHeight),
                        cornerRadius = CornerRadius(corner, corner),
                    )
                }
            }
        }
    }
}

@Composable
private fun FlowChips(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}
