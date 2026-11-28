package com.mysecret.intimatetracker.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mysecret.intimatetracker.ui.theme.PartnerColors

/**
 * 表单输入框：外框圆角取主题 large（26dp），18sp 正文、浮动标签。
 * 焦点态描边/容器颜色的过渡由 OutlinedTextField 内部按 motionScheme 的 fastEffects 完成，
 * 所以这里只换形状，不再额外包一层动画。
 * 伴侣页、字典弹窗、记录表单共用，改这里即可同时生效。
 */
@Composable
fun FormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    placeholder: String? = null,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = if (label != null) {
            { Text(label) }
        } else {
            null
        },
        placeholder = if (placeholder != null) {
            { Text(placeholder) }
        } else {
            null
        },
        singleLine = singleLine,
        minLines = minLines,
        shape = MaterialTheme.shapes.large,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * 表单选项框：与 [FormTextField] 同一套外框（主题 large 圆角、18sp 正文、浮动标签），
 * 点击整块区域弹出下拉菜单。[label] 为空时不画浮动标签（如记录表单，分组卡标题即标签）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> FormSelectField(
    value: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = if (label != null) {
                { Text(label) }
            } else {
                null
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            shape = MaterialTheme.shapes.large,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            // 菜单容器也跟着放大圆角，与输入框的柔和外框呼应。
            shape = MaterialTheme.shapes.large,
        ) {
            options.forEach { (item, text) ->
                // 1.5.0 的菜单项新重载：shape 决定按下时的高亮/水波形状。
                DropdownMenuItem(
                    onClick = {
                        onSelect(item)
                        expanded = false
                    },
                    text = { Text(text) },
                    shape = MaterialTheme.shapes.large,
                )
            }
        }
    }
}

/** 数值加减：右侧两个 tonal 填充图标按钮，按压反馈由组件按 motionScheme 处理。 */
@Composable
fun Stepper(
    value: Int,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    display: (Int) -> String = { it.toString() },
    range: IntRange = 0..99,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(display(value), style = MaterialTheme.typography.bodyLargeEmphasized)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalIconButton(
                onClick = onMinus,
                enabled = value > range.first,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "减少")
            }
            FilledTonalIconButton(
                onClick = onPlus,
                enabled = value < range.last,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "增加")
            }
        }
    }
}

/**
 * 星级评分：被点亮的星星会先压到 0.82 再弹回 1，弹簧取 motionScheme 的 fastSpatial；
 * 系统关掉动画时会直接落位，不做多余的运动。
 */
@Composable
fun StarRating(value: Int, onSelect: (Int) -> Unit, max: Int = 5) {
    val animationsEnabled = rememberAnimationsEnabled()
    val popSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    Row {
        repeat(max) { index ->
            val starValue = index + 1
            val selected = starValue <= value
            val scale = remember(starValue) { Animatable(1f) }
            LaunchedEffect(selected) {
                if (!animationsEnabled) {
                    scale.snapTo(1f)
                } else if (selected) {
                    scale.snapTo(0.82f)
                    scale.animateTo(targetValue = 1f, animationSpec = popSpec)
                }
            }
            IconButton(
                onClick = { onSelect(if (value == starValue) 0 else starValue) },
            ) {
                Icon(
                    imageVector = if (selected) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "$starValue 星",
                    tint = if (selected) {
                        PartnerColors.starColor()
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .size(26.dp)
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        },
                )
            }
        }
    }
}

@Composable
fun MultiChipGroup(
    items: List<Pair<String, String>>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { (id, label) ->
            FilterChip(
                selected = id in selected,
                onClick = { onToggle(id) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
fun SingleChipGroup(
    items: List<Pair<String, String>>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { (id, label) ->
            FilterChip(
                selected = id == selected,
                onClick = { onSelect(if (selected == id) null else id) },
                label = { Text(label) },
            )
        }
    }
}
