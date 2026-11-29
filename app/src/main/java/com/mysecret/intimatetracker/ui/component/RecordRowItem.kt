package com.mysecret.intimatetracker.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.domain.RecordClock
import com.mysecret.intimatetracker.ui.theme.PartnerColors
import java.io.File

/**
 * 记录行：头像（伴侣头像 / 名字首字 / 无伴侣时爱心）+ 图标列 + 标题 + 副行 + 星级 + 箭头。
 * 日历与历史共用。
 *
 * 标题只回答「和谁」：有伴侣用名字（多人用「、」连接），没有伴侣就是「一个人」；
 * 具体时分放在副行第一项（`23:40 · 30 分钟 · 卧室 · 自慰`），不再用「时刻」占位。
 *
 * Expressive 化：圆角放大到主题 large；首次出现时用 spring 从略小、透明淡入到位；
 * 按下时整卡缩一点、底色深一档（尺寸交给 [pressScale]，颜色用 fastEffects 过渡）。
 */
@Composable
fun RecordRowItem(
    row: RecordListRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showIcons: Boolean = true,
) {
    val record = row.record
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hasPartner = row.partnerList.isNotEmpty()
    val title = if (hasPartner) {
        row.partnerList.joinToString("、")
    } else {
        stringResource(R.string.record_solo_title)
    }
    val subtitle = buildList {
        add(RecordClock.clock(record.timestamp))
        record.durationMinutes?.let { add("$it 分钟") }
        row.locationList.firstOrNull()?.let { add(it) }
        row.typeList.firstOrNull()?.let { add(it) }
    }.joinToString(" · ")

    val containerColor by animateColorAsState(
        targetValue = if (pressed) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "recordRowContainer",
    )

    // 进入动画：Lazy 列表里第一次组合时从 0 淡入、0.96 倍放大到位；关掉系统动画时直接显示。
    // 用 fastSpatial 让滚动时新出现的行很快到位，不会显得拖沓。
    val animationsEnabled = rememberAnimationsEnabled()
    val enterProgress = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val enterSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        if (animationsEnabled && enterProgress.value < 1f) {
            enterProgress.animateTo(targetValue = 1f, animationSpec = enterSpec)
        }
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = enterProgress.value
                val enterScale = 0.96f + 0.04f * enterProgress.value
                scaleX = enterScale
                scaleY = enterScale
            }
            .pressScale(interactionSource),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        interactionSource = interactionSource,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    row.partnerAvatarPath != null -> AsyncImage(
                        model = File(context.filesDir, row.partnerAvatarPath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    hasPartner -> Text(
                        text = row.partnerList.first().take(1),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Icon(
                        imageVector = Icons.Filled.Favorite,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.size(10.dp))

            if (showIcons) {
                Column(
                    modifier = Modifier.width(24.dp).height(34.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    row.icons.take(2).forEach { icon ->
                        Text(text = icon, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.size(8.dp))
            }

            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    // 强调体代替「字号 + 手写 SemiBold」：层级更明确，也不和主题字重打架。
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val noteLine = record.notes?.trim().orEmpty()
                if (noteLine.isNotEmpty()) {
                    Text(
                        text = noteLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            record.satisfaction?.takeIf { it > 0 }?.let { stars ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = PartnerColors.starColor(),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stars.toString(),
                        style = MaterialTheme.typography.titleSmallEmphasized,
                    )
                }
                Spacer(Modifier.size(4.dp))
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
