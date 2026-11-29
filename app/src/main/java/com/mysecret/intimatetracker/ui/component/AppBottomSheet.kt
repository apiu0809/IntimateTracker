package com.mysecret.intimatetracker.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 统一的应用内底部面板：一级容器底色、headlineSmall 强调体标题、右上可选文字操作。
 * 顶部两角取主题 extraLarge，底部两角保持直角 —— 面板底边贴着屏幕，留圆角反而会漏出底色。
 * 拖拽把手加宽，抓取目标更明显；展开/收起动效由 ModalBottomSheet 自己读 motionScheme 完成。
 * 筛选 / 简化输入 / 节奏详情共用，避免各页标题字号与内边距继续分叉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        // 与旧 rememberModalBottomSheetState(skipPartiallyExpanded = true) 等价：只允许收起/全展开。
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val expandedShape = MaterialTheme.shapes.extraLarge
    val sheetShape = if (expandedShape is RoundedCornerShape) {
        expandedShape.copy(
            bottomStart = CornerSize(0.dp),
            bottomEnd = CornerSize(0.dp),
        )
    } else {
        expandedShape
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        dragHandle = {
            BottomSheetDefaults.DragHandle(width = 64.dp, height = 4.dp)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    modifier = Modifier.weight(1f),
                )
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction, enabled = actionEnabled) {
                        Text(actionLabel)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
