package com.mysecret.intimatetracker.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** 卡片静止时的圆角，与主题 shapes.extraLarge（32dp）同源；按下时收窄到 [SECTION_CARD_PRESSED_RADIUS]。 */
private val SECTION_CARD_RADIUS = 32.dp

/** 按下时的圆角：略微收紧，像是整张卡被压软了一点。 */
private val SECTION_CARD_PRESSED_RADIUS = 24.dp

/**
 * 表单分组卡：图标 + 标题在卡片内部，内容紧随其后。
 *
 * 圆角取主题 extraLarge、容器色仍是 surfaceContainer；[onClick] 非空时卡片可点击，
 * 按下瞬间圆角收紧、底色深一档 —— 形状走 motionScheme 的 fastSpatial 弹簧，
 * 颜色走 fastEffects，尺寸反馈交给 [pressScale]。
 */
@Composable
fun SectionCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    // 圆角/容器色都按 motionScheme 的节奏过渡：空间属性用 spatial spring，
    // 颜色用 effects spec，不再手写 tween/spring。
    val cornerRadius by animateDpAsState(
        targetValue = if (pressed) SECTION_CARD_PRESSED_RADIUS else SECTION_CARD_RADIUS,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "sectionCardCorner",
    )
    val containerColor by animateColorAsState(
        targetValue = if (pressed) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "sectionCardContainer",
    )

    val shape = RoundedCornerShape(cornerRadius)
    val cardModifier = modifier
        .fillMaxWidth()
        .then(if (onClick != null) Modifier.pressScale(interactionSource) else Modifier)

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = cardModifier,
            shape = shape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = containerColor),
            interactionSource = interactionSource,
        ) {
            SectionCardBody(icon = icon, title = title, trailing = trailing, content = content)
        }
    } else {
        Card(
            modifier = cardModifier,
            shape = shape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = containerColor),
        ) {
            SectionCardBody(icon = icon, title = title, trailing = trailing, content = content)
        }
    }
}

@Composable
private fun SectionCardBody(
    icon: ImageVector,
    title: String,
    trailing: @Composable (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                // 强调体自带更重一档的字重，标题不再额外叠加 fontWeight。
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        Spacer(Modifier.height(14.dp))
        content()
    }
}

/**
 * 预设值 chip（10 / 30 / 45 分钟这类）。
 *
 * 选中时圆角从 12dp 弹簧式地长成一根胶囊（高度 46dp → 半径 23dp），描边同时加粗到 2dp；
 * 形状与描边宽度走 fastSpatial，颜色走 fastEffects，切换时有明显的形态变化。
 */
@Composable
fun PresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 23.dp else 12.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "presetChipCorner",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 2.dp else 1.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "presetChipBorderWidth",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "presetChipBorder",
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            Color.Transparent
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "presetChipContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "presetChipContent",
    )

    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .height(46.dp)
            .clip(shape)
            .background(color = containerColor, shape = shape)
            .border(borderWidth, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = if (selected) {
                MaterialTheme.typography.bodyLargeEmphasized
            } else {
                MaterialTheme.typography.bodyLarge
            },
            color = contentColor,
        )
    }
}
