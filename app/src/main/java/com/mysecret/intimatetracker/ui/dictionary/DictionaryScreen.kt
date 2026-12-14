package com.mysecret.intimatetracker.ui.dictionary

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.DefaultDictionaries
import com.mysecret.intimatetracker.data.repo.DictionaryItem
import com.mysecret.intimatetracker.domain.model.DictionaryKind
import com.mysecret.intimatetracker.ui.component.AppFab
import com.mysecret.intimatetracker.ui.component.EmptyState
import com.mysecret.intimatetracker.ui.component.FormTextField
import com.mysecret.intimatetracker.ui.component.ScreenScaffold
import com.mysecret.intimatetracker.ui.component.pressScale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ---- 字典类型文案 ----

private fun DictionaryKind.titleRes(): Int = when (this) {
    DictionaryKind.SEX_TYPE -> R.string.dict_sex_type
    DictionaryKind.POSITION -> R.string.dict_position
    DictionaryKind.TOY -> R.string.dict_toy
    DictionaryKind.LOCATION -> R.string.dict_location
}

private fun DictionaryKind.addTitleRes(): Int = when (this) {
    DictionaryKind.SEX_TYPE -> R.string.dict_add_sex_type
    DictionaryKind.POSITION -> R.string.dict_add_position
    DictionaryKind.TOY -> R.string.dict_add_toy
    DictionaryKind.LOCATION -> R.string.dict_add_location
}



private fun DictionaryKind.editTitleRes(): Int = when (this) {
    DictionaryKind.SEX_TYPE -> R.string.dict_edit_sex_type
    DictionaryKind.POSITION -> R.string.dict_edit_position
    DictionaryKind.TOY -> R.string.dict_edit_toy
    DictionaryKind.LOCATION -> R.string.dict_edit_location
}

@Composable
fun DictionaryScreen(
    kind: DictionaryKind,
    onBack: () -> Unit,
    viewModel: DictionaryViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val deletedItems by viewModel.deletedItems.collectAsStateWithLifecycle()
    val currentEditor = viewModel.editor
    val conflict = viewModel.conflict
    val pendingDelete = viewModel.pendingDelete
    val motion = MaterialTheme.motionScheme
    val context = LocalContext.current

    LaunchedEffect(viewModel.notice) {
        val text = viewModel.notice
        if (text != null) {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            viewModel.clearNotice()
        }
    }

    ScreenScaffold(
        title = stringResource(kind.titleRes()),
        onBack = onBack,
        actions = {
            if (DefaultDictionaries.hasDefaults(kind)) {
                TextButton(
                    onClick = viewModel::restoreDefaults,
                    enabled = !viewModel.busy,
                ) {
                    Text(
                        text = stringResource(R.string.dict_restore_defaults),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        },
    ) { modifier ->
        Box(modifier = modifier.fillMaxSize()) {
            // 只有「在用 + 已删除」都为空时才是真正的空态；
            // 否则即使在用项全被删光，也要把底部的「已删除」区露出来，否则没法恢复。
            AnimatedContent(
                targetState = items.isEmpty() && deletedItems.isEmpty(),
                transitionSpec = {
                    fadeIn(animationSpec = motion.defaultEffectsSpec()) togetherWith
                        fadeOut(animationSpec = motion.fastEffectsSpec())
                },
                modifier = Modifier.fillMaxSize(),
                label = "dictionaryContent",
            ) { empty ->
                if (empty) {
                    EmptyState(text = stringResource(R.string.dict_empty))
                } else {
                    DictionaryReorderList(
                        items = items,
                        deletedItems = deletedItems,
                        onRestore = viewModel::restore,
                        onPurge = viewModel::askPurge,
                        onEdit = viewModel::openEdit,
                        onMove = viewModel::move,
                    )
                }
            }

            AppFab(
                contentDescription = stringResource(R.string.action_add),
                onClick = viewModel::openAdd,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 20.dp),
            )
        }
    }

    if (currentEditor != null) {
        DictionaryEditorDialog(
            title = stringResource(
                if (currentEditor.item == null) kind.addTitleRes() else kind.editTitleRes(),
            ),
            name = currentEditor.name,
            note = currentEditor.note,
            canDelete = currentEditor.item != null,
            saving = viewModel.busy,
            onNameChange = viewModel::onEditorNameChange,
            onNoteChange = viewModel::onEditorNoteChange,
            onDismiss = viewModel::dismissEditor,
            onDelete = { currentEditor.item?.let(viewModel::askDelete) },
            onSave = viewModel::save,
        )
    }

    conflict?.let { current ->
        val messageRes = when (current.kind) {
            DictionaryConflictKind.ADD_ACTIVE -> R.string.duplicate_dict_message
            DictionaryConflictKind.ADD_DELETED -> R.string.duplicate_dict_message_deleted
            DictionaryConflictKind.EDIT -> if (current.existing.deleted) {
                R.string.duplicate_dict_message_edit_deleted
            } else {
                R.string.duplicate_dict_message_edit
            }
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissConflict,
            title = { Text(stringResource(R.string.duplicate_title)) },
            text = {
                Text(stringResource(messageRes, current.existing.name))
            },
            confirmButton = {
                when (current.kind) {
                    DictionaryConflictKind.ADD_ACTIVE -> TextButton(
                        onClick = viewModel::editExistingFromConflict,
                    ) {
                        Text(stringResource(R.string.duplicate_edit_existing))
                    }

                    DictionaryConflictKind.ADD_DELETED -> TextButton(
                        onClick = viewModel::restoreFromConflict,
                        enabled = !viewModel.busy,
                    ) {
                        Text(stringResource(R.string.duplicate_restore_existing))
                    }

                    DictionaryConflictKind.EDIT -> TextButton(
                        onClick = viewModel::dismissConflict,
                    ) {
                        Text(stringResource(R.string.duplicate_back_to_edit))
                    }
                }
            },
            dismissButton = if (current.kind == DictionaryConflictKind.EDIT) {
                null
            } else {
                {
                    TextButton(onClick = viewModel::dismissConflict) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
    }

    viewModel.pendingPurge?.let { target ->
        AlertDialog(
            onDismissRequest = viewModel::cancelPurge,
            title = { Text(stringResource(R.string.action_purge)) },
            text = { Text(stringResource(R.string.purge_confirm_dict, target.name)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPurge) {
                    Text(
                        text = stringResource(R.string.action_purge),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelPurge) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.action_delete)) },
            text = { Text(stringResource(R.string.dict_delete_confirm, item.name)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDelete) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

// ---- 列表（拖动行尾手柄排序，复刻参考项目的选项管理） ----

private val RowHeight = 76.dp
private val HandleZoneWidth = 48.dp

private class DragState {
    var id by mutableStateOf<String?>(null)
    var startIndex = 0
    var startScroll = 0
    var offset by mutableFloatStateOf(0f)
    var target by mutableIntStateOf(0)
    var edge by mutableIntStateOf(0)

    fun translation(scroll: Int): Float = offset + (scroll - startScroll)

    fun stop() {
        id = null
        startIndex = 0
        startScroll = 0
        offset = 0f
        target = 0
        edge = 0
    }
}

@Composable
private fun DictionaryReorderList(
    items: List<DictionaryItem>,
    deletedItems: List<DictionaryItem>,
    onRestore: (DictionaryItem) -> Unit,
    onPurge: (DictionaryItem) -> Unit,
    onEdit: (DictionaryItem) -> Unit,
    onMove: (DictionaryItem, Int) -> Unit,
) {
    val density = LocalDensity.current
    val rowPx = with(density) { RowHeight.toPx() }
    val handlePx = with(density) { HandleZoneWidth.toPx() }
    val edgePx = with(density) { 64.dp.toPx() }
    val scrollStepPx = with(density) { 12.dp.toPx() }

    val scrollState = rememberScrollState()
    val haptics = LocalHapticFeedback.current

    val currentItems by rememberUpdatedState(items)
    val currentOnMove by rememberUpdatedState(onMove)
    val dragState = remember { DragState() }

    fun refreshTarget() {
        val count = currentItems.size
        if (count == 0) return
        val moved = (dragState.translation(scrollState.value) / rowPx).roundToInt()
        dragState.target = (dragState.startIndex + moved).coerceIn(0, count - 1)
    }

    // 拖到上下边缘时持续滚动，手感对齐参考项目的 ReorderableListView
    LaunchedEffect(dragState.id, dragState.edge) {
        if (dragState.id == null || dragState.edge == 0) return@LaunchedEffect
        while (true) {
            scrollState.scrollBy(dragState.edge * scrollStepPx)
            refreshTarget()
            delay(16)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .pointerInput(rowPx, handlePx) {
                val viewportHeight = size.height
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 只有落点在行尾手柄上才起拖，其余手势留给列表滚动与行点击
                    if (down.position.x < size.width - handlePx) return@awaitEachGesture
                    val index = (down.position.y / rowPx).toInt()
                    val item = currentItems.getOrNull(index) ?: return@awaitEachGesture
                    down.consume()

                    dragState.id = item.id
                    dragState.startIndex = index
                    dragState.startScroll = scrollState.value
                    dragState.offset = 0f
                    dragState.target = index
                    dragState.edge = 0
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                    val completed = drag(down.id) { change ->
                        // 先取位移再 consume：positionChange() 对被消费的事件返回零
                        dragState.offset += change.positionChange().y
                        change.consume()
                        refreshTarget()
                        val viewportTop = dragState.startIndex * rowPx + dragState.offset - dragState.startScroll
                        dragState.edge = when {
                            viewportTop < edgePx -> -1
                            viewportTop + rowPx > viewportHeight - edgePx -> 1
                            else -> 0
                        }
                    }
                    if (completed && dragState.target != dragState.startIndex) {
                        currentOnMove(item, dragState.target)
                    }
                    dragState.stop()
                }
            },
    ) {
        items.forEachIndexed { index, item ->
            key(item.id) {
                val dragging = dragState.id == item.id
                val shift = when {
                    dragging -> dragState.translation(scrollState.value)
                    dragState.id == null -> 0f
                    // 拖动中其余行让位，实时预览落点
                    dragState.startIndex < dragState.target &&
                        index in (dragState.startIndex + 1)..dragState.target -> -rowPx
                    dragState.startIndex > dragState.target &&
                        index in dragState.target until dragState.startIndex -> rowPx
                    else -> 0f
                }
                DictionaryRow(
                    item = item,
                    subtitle = subtitleFor(item),
                    dragging = dragging,
                    shift = shift,
                    onClick = { onEdit(item) },
                )
            }
        }
        if (items.isEmpty()) {
            Text(
                text = stringResource(R.string.dict_empty_active),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            )
        }
        if (deletedItems.isNotEmpty()) {
            DeletedDictionarySection(deletedItems, onRestore, onPurge)
        }
        Spacer(Modifier.height(96.dp))
    }
}

/** 管理页底部的「已删除」折叠区：点「恢复」即可把软删项放回列表。 */
@Composable
private fun DeletedDictionarySection(
    items: List<DictionaryItem>,
    onRestore: (DictionaryItem) -> Unit,
    onPurge: (DictionaryItem) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "deletedChevron",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.deleted_section, items.size),
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
            )
        }
        // 展开/收起走主题 motionScheme：弹簧高度 + 快节奏淡入淡出
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = motion.defaultSpatialSpec(),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = motion.fastEffectsSpec()),
            exit = shrinkVertically(
                animationSpec = motion.fastSpatialSpec(),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = motion.fastEffectsSpec()),
        ) {
            Column {
                items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyLarge,
                                textDecoration = TextDecoration.LineThrough,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            item.note?.takeIf { it.isNotBlank() }?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(onClick = { onRestore(item) }) {
                            Text(stringResource(R.string.action_restore))
                        }
                        IconButton(onClick = { onPurge(item) }) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.action_purge),
                                tint = colors.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun subtitleFor(item: DictionaryItem): String? =
    item.note?.takeIf { it.isNotBlank() }

@Composable
private fun DictionaryRow(
    item: DictionaryItem,
    subtitle: String?,
    dragging: Boolean,
    shift: Float,
    onClick: () -> Unit,
) {
    // 卡片圆角、被拿起时的阴影与放大都跟主题 token / motionScheme 走
    val cardShape = MaterialTheme.shapes.large
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val elevation by animateDpAsState(
        targetValue = if (dragging) 14.dp else 0.dp,
        animationSpec = motion.defaultSpatialSpec(),
        label = "dictRowElevation",
    )
    val scale by animateFloatAsState(
        targetValue = if (dragging) 1.02f else 1f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "dictRowScale",
    )
    val container by animateColorAsState(
        targetValue = if (dragging) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "dictRowContainer",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .zIndex(if (dragging) 1f else 0f)
            // 这一层只负责位移与缩放：阴影必须长在「卡片」上，不能长在整行上。
            // 行比卡片大（左右各 16dp 内边距、上下各 5dp），拿整行当阴影轮廓时
            // 投影是行边界的直角矩形，会在卡片四周露出一圈方角的灰边。
            .graphicsLayer {
                translationY = shift
                scaleX = scale
                scaleY = scale
            }
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .pressScale(interactionSource, pressedScale = if (dragging) 1f else 0.98f)
            .shadow(elevation = elevation, shape = cardShape)
            .clip(cardShape)
            .background(container)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
            ) { onClick() }
            .padding(start = 16.dp, end = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // 拖动手柄：按住即拖，无需长按；胶囊底让可拖动区域更明确
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.DragHandle,
                    contentDescription = stringResource(R.string.dict_drag_handle),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
// ---- 新增 / 编辑弹窗（输入框 / 选项框与「新增伴侣」同一套外框样式 + 胶囊保存按钮） ----

@Composable
private fun DictionaryEditorDialog(
    title: String,
    name: String,
    note: String,
    canDelete: Boolean,
    saving: Boolean,
    onNameChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(18.dp))
                FormTextField(
                    label = stringResource(R.string.dict_name),
                    value = name,
                    onValueChange = onNameChange,
                )
                Spacer(Modifier.height(8.dp))
                FormTextField(
                    label = stringResource(R.string.dict_note),
                    value = note,
                    onValueChange = onNoteChange,
                )
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canDelete) {
                        TextButton(onClick = onDelete, enabled = !saving) {
                            Text(
                                text = stringResource(R.string.action_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onSave,
                        enabled = name.isNotBlank() && !saving,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_save),
                            style = MaterialTheme.typography.labelLargeEmphasized,
                        )
                    }
                }
            }
        }
    }
}
